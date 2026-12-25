//! What lofty reads: MP4 and Vorbis comment tags, and every format's duration.
//!
//! lofty's own limits don't bound a hostile file: its allocation limit is per
//! buffer and several readers grow theirs past it (Ogg packets over many
//! pages, `read_to_end`). So it reads through a [`View`] with a byte budget,
//! which bounds everything built from what was read; ID3v2, where its parser
//! recurses, never reaches it (see `id3`); and a panic is caught.

use std::io::{self, Read, Seek, SeekFrom};
use std::panic::{AssertUnwindSafe, catch_unwind};

use anyhow::Result;
use lofty::config::{GlobalOptions, ParseOptions, apply_global_options};
use lofty::file::AudioFile;
use lofty::flac::FlacFile;
use lofty::mp4::{AtomData, AtomIdent, Ilst, Mp4File};
use lofty::mpeg::MpegFile;
use lofty::ogg::tag::VorbisComments;
use lofty::ogg::{OggPictureStorage, OpusFile, SpeexFile, VorbisFile};
use lofty::picture::{Picture, PictureType};
use lofty::tag::Accessor;

use super::check::Codec;
use super::text::clean;
use super::{IMAGE_LIMIT, Parsed, number};

/// The most bytes lofty may read from one file: room for a 12 MiB cover in
/// base64 and the sample tables of a long book.
pub(super) const READ_BUDGET: u64 = 32 * 1024 * 1024;
/// lofty's largest single buffer: the cover in base64, with its field name.
const ALLOCATION_LIMIT: usize = 20 * 1024 * 1024;

/// The file from `start`, readable for [`READ_BUDGET`] bytes.
struct View<R> {
    inner: R,
    start: u64,
    left: u64,
    /// The file's own read or seek failed: not the same as a damaged file.
    failed: Option<io::Error>,
}

impl<R> View<R> {
    fn note<T>(&mut self, result: io::Result<T>) -> io::Result<T> {
        if let Err(e) = &result
            && !matches!(e.kind(), io::ErrorKind::Interrupted | io::ErrorKind::InvalidInput)
        {
            // The code too: callers tell a failing disk from a damaged file by it.
            self.failed = Some(match e.raw_os_error() {
                Some(code) => io::Error::from_raw_os_error(code),
                None => io::Error::new(e.kind(), e.to_string()),
            });
        }
        result
    }
}

impl<R: Read> Read for View<R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        if self.left == 0 && !buf.is_empty() {
            return Err(io::Error::other("audio tags are too large"));
        }
        let len = (buf.len() as u64).min(self.left) as usize;
        let read = self.inner.read(&mut buf[..len]);
        let read = self.note(read)?;
        self.left -= read as u64;
        Ok(read)
    }
}

impl<R: Seek> Seek for View<R> {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        let at = match to {
            SeekFrom::Start(at) => super::seek_to(&mut self.inner, at.saturating_add(self.start)),
            SeekFrom::Current(by) => self.inner.seek_relative(by).and_then(|()| self.inner.stream_position()),
            SeekFrom::End(_) => self.inner.seek(to),
        };
        let at = self.note(at)?;
        at.checked_sub(self.start).ok_or_else(|| io::ErrorKind::InvalidInput.into())
    }
}

#[derive(Clone, Copy)]
pub(super) enum Container {
    Mp4,
    Ogg(Codec),
    Flac,
    Mpeg,
}

/// Adds what lofty reads of the file from `start` to `out`. A file lofty
/// can't parse keeps what it has: it plays all the same.
pub(super) fn read<R: Read + Seek>(reader: R, start: u64, container: Container, out: &mut Parsed) -> Result<()> {
    let mut view = View { inner: reader, start, left: READ_BUDGET, failed: None };
    view.seek(SeekFrom::Start(0))?;
    // Per thread, so set on whichever one reads.
    let mut global = GlobalOptions::new();
    global.allocation_limit(ALLOCATION_LIMIT).use_custom_resolvers(false);
    apply_global_options(global);
    let parsed = catch_unwind(AssertUnwindSafe(|| parse(&mut view, container, out)));
    if let Some(e) = view.failed {
        return Err(e.into());
    }
    match parsed {
        Ok(Ok(())) => {}
        Ok(Err(e)) => log::warn!("audio tags not read: {e}"),
        Err(_) => log::warn!("audio tags not read: the reader panicked"),
    }
    Ok(())
}

fn parse<R: Read + Seek>(
    view: &mut View<R>,
    container: Container,
    out: &mut Parsed,
) -> Result<(), lofty::error::FileParseError> {
    // MP3's tags are read by `id3`.
    let options = ParseOptions::new().read_tags(!matches!(container, Container::Mpeg));
    let duration = match container {
        Container::Mp4 => {
            let file = Mp4File::read_from(view, options)?;
            if let Some(ilst) = file.ilst() {
                mp4(ilst, out);
            }
            file.properties().duration()
        }
        Container::Ogg(Codec::Vorbis) => {
            let file = VorbisFile::read_from(view, options)?;
            comments(file.vorbis_comments(), out);
            file.properties().duration()
        }
        Container::Ogg(Codec::Opus) => {
            let file = OpusFile::read_from(view, options)?;
            comments(file.vorbis_comments(), out);
            file.properties().duration()
        }
        Container::Ogg(Codec::Speex) => {
            let file = SpeexFile::read_from(view, options)?;
            comments(file.vorbis_comments(), out);
            file.properties().duration()
        }
        // lofty has no reader for FLAC in Ogg.
        Container::Ogg(Codec::Flac) => return Ok(()),
        Container::Flac => {
            let file = FlacFile::read_from(view, options)?;
            if let Some(tag) = file.vorbis_comments() {
                comments(tag, out);
            }
            pictures(file.pictures().iter().map(|(p, _)| p), out);
            file.properties().duration()
        }
        Container::Mpeg => MpegFile::read_from(view, options)?.properties().duration(),
    };
    out.info.duration_ms = duration.as_millis().try_into().unwrap_or(0);
    Ok(())
}

fn set(field: &mut String, value: Option<&str>) {
    if field.is_empty()
        && let Some(value) = value
    {
        *field = clean(value);
    }
}

fn mp4(ilst: &Ilst, out: &mut Parsed) {
    let values = |ident: AtomIdent<'static>| {
        ilst.get(&ident).into_iter().flat_map(|atom| atom.data()).filter_map(|data| match data {
            AtomData::UTF8(s) | AtomData::UTF16(s) => Some(clean(s)),
            _ => None,
        })
    };
    let value = |ident| values(ident).find(|v| !v.is_empty()).unwrap_or_default();
    let named = |code: &[u8; 4]| value(AtomIdent::Fourcc(*code));
    let free = |name: &'static str| value(AtomIdent::Freeform { mean: "com.apple.iTunes".into(), name: name.into() });
    let or = |a: String, b: String| if a.is_empty() { b } else { a };
    let info = &mut out.info;
    info.title = named(b"\xa9nam");
    info.album = named(b"\xa9alb");
    info.authors = values(AtomIdent::Fourcc(*b"\xa9ART")).filter(|a| !a.is_empty()).collect();
    if info.authors.is_empty() {
        info.authors.extend(Some(named(b"aART")).filter(|a| !a.is_empty()));
    }
    info.narrator = or(or(named(b"\xa9nrt"), free("NARRATOR")), named(b"\xa9wrt"));
    info.language = free("LANGUAGE");
    info.series = or(free("SERIES"), named(b"\xa9mvn"));
    info.series_index = free("SERIES-PART");
    if info.series_index.is_empty() {
        let movement = ilst.get(&AtomIdent::Fourcc(*b"\xa9mvi")).into_iter().flat_map(|atom| atom.data()).next();
        info.series_index = match movement {
            Some(AtomData::SignedInteger(n)) => n.to_string(),
            Some(AtomData::UnsignedInteger(n)) => n.to_string(),
            _ => String::new(),
        };
    }
    info.number = ilst.track();
    info.disc = ilst.disk();
    pictures(ilst.pictures().into_iter().flatten(), out);
}

fn comments(tag: &VorbisComments, out: &mut Parsed) {
    let info = &mut out.info;
    set(&mut info.title, tag.get("TITLE"));
    set(&mut info.album, tag.get("ALBUM"));
    if info.authors.is_empty() {
        info.authors = tag.get_all("ARTIST").map(clean).filter(|a| !a.is_empty()).collect();
    }
    if info.authors.is_empty() {
        info.authors.extend(tag.get("ALBUMARTIST").map(clean).filter(|a| !a.is_empty()));
    }
    set(&mut info.narrator, tag.get("NARRATOR"));
    set(&mut info.narrator, tag.get("COMPOSER"));
    set(&mut info.language, tag.get("LANGUAGE"));
    set(&mut info.series, tag.get("SERIES"));
    set(&mut info.series, tag.get("MVNM"));
    set(&mut info.series_index, tag.get("SERIES-PART"));
    set(&mut info.series_index, tag.get("MVIN"));
    info.number = info.number.or_else(|| tag.get("TRACKNUMBER").and_then(number));
    info.disc = info.disc.or_else(|| tag.get("DISCNUMBER").and_then(number));
    pictures(tag.pictures().iter().map(|(p, _)| p), out);
}

/// The front cover, else the first picture.
fn pictures<'a>(found: impl Iterator<Item = &'a Picture>, out: &mut Parsed) {
    for picture in found {
        if picture.data().is_empty() || picture.data().len() as u64 > IMAGE_LIMIT {
            continue;
        }
        out.info.has_cover = true;
        let front = picture.pic_type() == PictureType::CoverFront;
        if out.wants_cover && (out.picture.is_none() || (front && !out.front)) {
            out.picture = Some(picture.data().to_vec());
            out.front = front;
        }
    }
}
