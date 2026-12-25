//! Audiobook files (`audio` feature): telling an audio file from what only
//! wears its extension, and refusing DRM and video.
//!
//! Files are untrusted. Every check reads a few bytes at a time, and the MP4
//! atom and Ogg page walks are bounded in depth and count.

use std::io::{Read, Seek, SeekFrom};
use std::path::Path;

use anyhow::Result;

use super::Metadata;
use super::format::split_name;

/// The deepest MP4 atom nesting followed.
const MAX_DEPTH: u32 = 16;
/// The most MP4 atoms read from one file.
const MAX_ATOMS: u32 = 10_000;
/// The most Ogg stream-start pages read (one per stream).
const MAX_OGG_STREAMS: u32 = 16;

/// Why an audio file is refused.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Refused {
    Drm,
    Video,
    /// Not the audio its name claims, or no audio track in it.
    NotAudio,
    Damaged,
}

impl std::fmt::Display for Refused {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(match self {
            Self::Drm => "DRM-protected audio can't be played",
            Self::Video => "this file holds video, not audio",
            Self::NotAudio => "not an audio file",
            Self::Damaged => "damaged audio file",
        })
    }
}

impl std::error::Error for Refused {}

/// Whether `first` (12 bytes or more) can start the audio file called `name`.
pub fn magic(name: &str, first: &[u8]) -> bool {
    let ext = split_name(name).1.unwrap_or_default().to_ascii_lowercase();
    match ext.as_str() {
        "m4b" | "m4a" => first.get(4..8) == Some(b"ftyp"),
        "mp3" => first.starts_with(b"ID3") || mpeg_frame(first),
        // Some taggers put ID3 before FLAC's own marker.
        "flac" => first.starts_with(b"fLaC") || first.starts_with(b"ID3"),
        "ogg" | "opus" => first.starts_with(b"OggS"),
        _ => false,
    }
}

/// An MPEG audio frame header: sync, then a version, layer, bitrate and
/// sample rate that aren't reserved.
fn mpeg_frame(first: &[u8]) -> bool {
    matches!(first, [0xff, b, c, ..]
        if b & 0xe0 == 0xe0 && b & 0x18 != 0x08 && b & 0x06 != 0 && c & 0xf0 != 0xf0 && c & 0x0c != 0x0c)
}

/// Refuses a file that isn't playable audio: wrong magic, an MP4 that is
/// DRM-protected or has no audio track, or an Ogg without an audio stream.
/// The bytes alone decide, since a book being received has no extension yet.
pub fn check<R: Read + Seek>(mut reader: R) -> Result<()> {
    let len = reader.seek(SeekFrom::End(0))?;
    let mut first = [0; 12];
    let head = &mut first[..len.min(12) as usize];
    read_at(&mut reader, 0, head)?;
    if head.starts_with(b"OggS") {
        ogg(&mut reader, len)
    } else if head.get(4..8) == Some(b"ftyp") {
        Mp4 { reader, atoms: 0, audio: false, video: false }.check(len)
    } else if head.starts_with(b"ID3") || head.starts_with(b"fLaC") || mpeg_frame(head) {
        Ok(())
    } else {
        Err(Refused::NotAudio.into())
    }
}

/// [`read_metadata`] with the title filled from the file name.
pub fn read(path: &Path) -> Result<Metadata> {
    let name = path.file_name().unwrap_or_default().to_string_lossy();
    Ok(Metadata { title: split_name(&name).0.to_owned(), ..read_metadata(path)? })
}

/// An audiobook's metadata, once [`check`] accepts it. No tags are read yet.
pub fn read_metadata(path: &Path) -> Result<Metadata> {
    read_metadata_from_reader(super::source::open(path)?)
}

pub fn read_metadata_from_reader<R: Read + Seek>(reader: R) -> Result<Metadata> {
    check(reader)?;
    Ok(Metadata { version: Metadata::VERSION, ..Metadata::default() })
}

fn read_at<R: Read + Seek>(reader: &mut R, at: u64, buf: &mut [u8]) -> Result<()> {
    reader.seek(SeekFrom::Start(at))?;
    reader.read_exact(buf)?;
    Ok(())
}

/// One MP4 atom: its type, and where its body starts and ends.
#[derive(Clone, Copy)]
struct Atom {
    kind: [u8; 4],
    body: u64,
    end: u64,
}

struct Mp4<R> {
    reader: R,
    atoms: u32,
    audio: bool,
    video: bool,
}

impl<R: Read + Seek> Mp4<R> {
    /// Reads the header of the atom at `at`, inside a parent ending at `end`.
    fn atom(&mut self, at: u64, end: u64) -> Result<Atom> {
        self.atoms += 1;
        if self.atoms > MAX_ATOMS {
            return Err(Refused::Damaged.into());
        }
        let mut head = [0; 8];
        read_at(&mut self.reader, at, &mut head)?;
        let [a, b, c, d, kind @ ..] = head;
        let (size, header) = match u32::from_be_bytes([a, b, c, d]) {
            // To the end of the parent.
            0 => (end - at, 8),
            // A 64-bit size follows the type.
            1 if end - at >= 16 => {
                let mut large = [0; 8];
                read_at(&mut self.reader, at + 8, &mut large)?;
                (u64::from_be_bytes(large), 16)
            }
            size => (u64::from(size), 8),
        };
        if size < header || size > end - at {
            return Err(Refused::Damaged.into());
        }
        Ok(Atom { kind, body: at + header, end: at + size })
    }

    fn check(mut self, len: u64) -> Result<()> {
        let mut at = 0;
        // Only up to `moov`: what follows it can't change the answer.
        while len - at >= 8 {
            let atom = self.atom(at, len)?;
            match &atom.kind {
                b"ftyp" if atom.end - atom.body >= 4 => {
                    let mut brand = [0; 4];
                    read_at(&mut self.reader, atom.body, &mut brand)?;
                    // Audible's own containers.
                    if matches!(&brand, b"aax " | b"aaxc") {
                        return Err(Refused::Drm.into());
                    }
                }
                b"moov" => {
                    self.walk(atom, 1)?;
                    return match (self.audio, self.video) {
                        (true, _) => Ok(()),
                        (false, true) => Err(Refused::Video.into()),
                        (false, false) => Err(Refused::NotAudio.into()),
                    };
                }
                _ => {}
            }
            at = atom.end;
        }
        Err(Refused::NotAudio.into())
    }

    /// The tracks under `parent`: their handler types and sample entries.
    fn walk(&mut self, parent: Atom, depth: u32) -> Result<()> {
        if depth > MAX_DEPTH {
            return Err(Refused::Damaged.into());
        }
        let mut at = parent.body;
        while parent.end - at >= 8 {
            let atom = self.atom(at, parent.end)?;
            match &atom.kind {
                b"moov" | b"trak" | b"mdia" | b"minf" | b"stbl" => self.walk(atom, depth + 1)?,
                b"hdlr" if atom.end - atom.body >= 12 => {
                    let mut handler = [0; 4];
                    read_at(&mut self.reader, atom.body + 8, &mut handler)?;
                    self.audio |= &handler == b"soun";
                    self.video |= &handler == b"vide";
                }
                // Version, flags and the entry count, then the entries.
                b"stsd" if atom.end - atom.body >= 8 => self.sample_entries(atom)?,
                _ => {}
            }
            at = atom.end;
        }
        Ok(())
    }

    fn sample_entries(&mut self, stsd: Atom) -> Result<()> {
        let mut at = stsd.body + 8;
        while stsd.end - at >= 8 {
            let entry = self.atom(at, stsd.end)?;
            match &entry.kind {
                b"enca" | b"aavd" | b"drms" | b"drmi" => return Err(Refused::Drm.into()),
                b"mp4a" | b"alac" if entry.end - entry.body >= 28 => self.protection(entry)?,
                _ => {}
            }
            at = entry.end;
        }
        Ok(())
    }

    /// Protection boxes inside an audio entry that doesn't name itself
    /// encrypted. They follow its fixed fields, longer in QuickTime's
    /// versions 1 and 2.
    fn protection(&mut self, entry: Atom) -> Result<()> {
        let mut version = [0; 2];
        read_at(&mut self.reader, entry.body + 8, &mut version)?;
        let fixed = match u16::from_be_bytes(version) {
            1 => 44,
            2 => 64,
            _ => 28,
        };
        let mut at = entry.body + fixed;
        while at <= entry.end && entry.end - at >= 8 {
            // Padding or a layout this doesn't know ends the look, not the book.
            let Ok(child) = self.atom(at, entry.end) else { break };
            if matches!(&child.kind, b"sinf" | b"adrm") {
                return Err(Refused::Drm.into());
            }
            at = child.end;
        }
        Ok(())
    }
}

/// An Ogg file starts with one stream-start page per stream, each opening
/// with its codec's identification.
fn ogg<R: Read + Seek>(reader: &mut R, len: u64) -> Result<()> {
    let (mut at, mut video) = (0, false);
    for _ in 0..MAX_OGG_STREAMS {
        let mut head = [0; 27];
        if len - at < 27 {
            break;
        }
        read_at(reader, at, &mut head)?;
        // Flag 2 marks a stream's first page.
        if !head.starts_with(b"OggS") || head[5] & 2 == 0 {
            break;
        }
        let mut lacing = [0; 255];
        let lacing = &mut lacing[..usize::from(head[26])];
        read_at(reader, at + 27, lacing)?;
        let body = at + 27 + lacing.len() as u64;
        let size: u64 = lacing.iter().map(|&n| u64::from(n)).sum();
        if size > len.saturating_sub(body) {
            return Err(Refused::Damaged.into());
        }
        let mut id = [0; 8];
        let id = &mut id[..size.min(8) as usize];
        read_at(reader, body, id)?;
        if [&b"\x01vorbis"[..], b"OpusHead", b"\x7fFLAC", b"Speex   "].iter().any(|codec| id.starts_with(codec)) {
            return Ok(());
        }
        video |= id.starts_with(b"\x80theora");
        at = body + size;
    }
    Err(if video { Refused::Video } else { Refused::NotAudio }.into())
}

#[cfg(test)]
mod tests;
