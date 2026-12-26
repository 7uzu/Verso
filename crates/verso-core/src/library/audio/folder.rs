//! Reading a folder audiobook's tracks.

use std::collections::HashMap;
use std::io::ErrorKind;
use std::path::Path;

use super::{COVER, TrackInfo, VERSION, read_tags};
use crate::library::audiobook::{AudioBookMeta, AudioTrack, MIN_TRACK_MS, TrackFile};
use crate::library::{Creator, Metadata};
use crate::library::{collections, source};

/// Reads the `files` of `dir` that `known`, the last read, doesn't have
/// unchanged, and counts them in `reads`. A file whose read may pass next time
/// is left out and goes to `errors`. `None` when `cancelled`, or when a linked
/// folder's provider doesn't answer.
pub fn read_folder(
    dir: &Path,
    files: &[TrackFile],
    known: Option<(&AudioBookMeta, &Metadata)>,
    reads: &mut usize,
    errors: &mut Vec<String>,
    cancelled: &impl Fn() -> bool,
) -> Option<(AudioBookMeta, Metadata)> {
    let mut old: HashMap<&str, &AudioTrack> = HashMap::new();
    let mut damaged: HashMap<&str, &TrackFile> = HashMap::new();
    if let Some((meta, _)) = known {
        old.extend(meta.tracks.iter().map(|t| (t.file.name.as_str(), t)));
        damaged.extend(meta.ignored.iter().map(|f| (f.name.as_str(), f)));
    }
    let mut meta = AudioBookMeta::default();
    let mut infos: HashMap<String, TrackInfo> = HashMap::new();
    for file in files {
        if let Some(&track) = old.get(file.name.as_str()).filter(|t| t.file == *file) {
            meta.tracks.push(track.clone());
            continue;
        }
        if damaged.get(file.name.as_str()).is_some_and(|f| *f == file) {
            meta.ignored.push(file.clone());
            continue;
        }
        if cancelled() {
            return None;
        }
        *reads += 1;
        match read_tags(&dir.join(&file.name)) {
            Ok(info) if (1..MIN_TRACK_MS).contains(&info.duration_ms) => meta.ignored.push(file.clone()),
            Ok(info) => {
                meta.tracks.push(AudioTrack {
                    file: file.clone(),
                    title: info.title.clone(),
                    album: info.album.clone(),
                    disc: info.disc,
                    number: info.number,
                    duration_ms: info.duration_ms,
                    has_cover: info.has_cover,
                });
                infos.insert(file.name.clone(), info);
            }
            Err(e) => match failed_io(&e) {
                Some(ErrorKind::NotFound) => {}
                // Each of the others could take as long.
                Some(ErrorKind::TimedOut) if source::is_linked(dir) => return None,
                Some(_) => errors.push(format!("Couldn't read {}: {e:#}", dir.join(&file.name).display())),
                None => {
                    log::info!("not an audiobook track: {}: {e:#}", dir.join(&file.name).display());
                    meta.ignored.push(file.clone());
                }
            },
        }
    }
    meta.sort();
    // The first track speaks for the book; the rest fill in what it lacks.
    let kept = known.map(|(_, metadata)| metadata).filter(|_| infos.len() < meta.tracks.len());
    let first_is_new = meta.tracks.first().is_some_and(|t| infos.contains_key(&t.file.name));
    let mut metadata = Metadata { synopsis: Some(false), ..Metadata::default() };
    let mut new = meta.tracks.iter().filter_map(|t| infos.get(&t.file.name));
    if first_is_new && let Some(info) = new.next() {
        fill(&mut metadata, info);
    }
    if let Some(old) = kept {
        fill_from(&mut metadata, old);
    }
    new.for_each(|info| fill(&mut metadata, info));
    // The album is the book's title when the tracks agree on one.
    let mut albums = meta.tracks.iter().map(|t| t.album.as_str()).filter(|a| !a.is_empty());
    let title = albums.next().filter(|title| albums.all(|album| album.to_lowercase() == title.to_lowercase()));
    meta.named_by_folder = title.is_none();
    metadata.title = title.map_or_else(|| collections::name(dir), str::to_owned);
    metadata.cover = meta.cover_track().map(|_| COVER.to_owned());
    metadata.duration_ms = meta.duration_ms();
    metadata.audio_version = VERSION;
    metadata.version = Metadata::VERSION;
    Some((meta, metadata))
}

/// The error of a read the storage or an app's provider failed, rather than
/// what the file holds.
pub(super) fn failed_io(e: &anyhow::Error) -> Option<ErrorKind> {
    e.chain()
        .filter_map(|c| c.downcast_ref::<std::io::Error>())
        .map(std::io::Error::kind)
        // What a seek or read past a damaged file's end gives.
        .find(|kind| !matches!(kind, ErrorKind::InvalidInput | ErrorKind::UnexpectedEof | ErrorKind::InvalidData))
}

fn fill(metadata: &mut Metadata, info: &TrackInfo) {
    let mut other = Metadata {
        authors: info.authors.join(", "),
        creators: info.authors.iter().map(|name| Creator { name: name.clone(), sort: String::new() }).collect(),
        language: info.language.clone(),
        narrator: info.narrator.clone(),
        ..Metadata::default()
    };
    (other.series, other.series_index) = (info.series.clone(), info.series_index.clone());
    fill_from(metadata, &other);
}

fn fill_from(metadata: &mut Metadata, other: &Metadata) {
    if metadata.authors.is_empty() {
        metadata.authors.clone_from(&other.authors);
        metadata.creators.clone_from(&other.creators);
    }
    if metadata.series.is_empty() {
        metadata.series.clone_from(&other.series);
        metadata.series_index.clone_from(&other.series_index);
    }
    for (field, value) in [(&mut metadata.language, &other.language), (&mut metadata.narrator, &other.narrator)] {
        if field.is_empty() {
            field.clone_from(value);
        }
    }
}
