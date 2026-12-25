//! Which folders the scan lists as one audiobook (`library::audiobook`).
//!
//! `scan` finds each folder with tracks directly in it, and `settle` decides
//! what it is, reading only files the last scan didn't. New folders are read
//! later (`Settled::Later`), like other new books, so a large audio library
//! doesn't hold up the rest. A folder keeps its book while a passing failure
//! hides part of it.
use super::scan::stamp;
use super::*;
use crate::library::audio;
use crate::library::audiobook::{AudioBookMeta, MAX_BYTES, MAX_TRACKS, TrackFile, total_stamp};

/// A folder with tracks directly in it.
pub(super) struct AudioFolder {
    pub path: PathBuf,
    /// The tracks' file names.
    pub tracks: Vec<String>,
    /// Whether a subfolder holds audio.
    pub nested: bool,
    /// Whether all of it could be listed.
    pub certain: bool,
}

pub(super) enum Settled {
    /// Its files are books of their own. The record, if one was just made,
    /// remembers what was read.
    Files(Option<Book>),
    /// One book, as read.
    Book(Book),
    /// To be read by [`read`]: a new folder, hidden until then, or one read by
    /// an older version, shown as it was.
    Later(Book, Vec<TrackFile>),
}

/// Decides what `folder` is. `old` finds an entry of the last scan. `None`
/// when `cancelled`.
pub(super) fn settle<'a>(
    folder: &AudioFolder,
    old: &impl Fn(&Path) -> Option<&'a Book>,
    reads: &mut usize,
    errors: &mut Vec<String>,
    cancelled: &impl Fn() -> bool,
) -> Option<Settled> {
    let cached = old(&folder.path).filter(|b| b.audio.is_some());
    if folder.nested || folder.tracks.len() > MAX_TRACKS || (folder.certain && folder.tracks.len() < 2) {
        return Some(Settled::Files(None));
    }
    let mut certain = folder.certain;
    let mut files = Vec::with_capacity(folder.tracks.len());
    for name in &folder.tracks {
        if cancelled() {
            return None;
        }
        let path = folder.path.join(name);
        match std::fs::symlink_metadata(&path) {
            Ok(meta) if meta.is_file() => match stamp(&meta) {
                Ok(stamp) => files.push(TrackFile { name: name.clone(), stamp }),
                Err(_) => certain = false,
            },
            Ok(_) => {}
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
            Err(_) => certain = false,
        }
    }
    if !certain {
        // Guessing from part of a folder would swap the book for its files.
        return Some(match cached.filter(|b| b.available) {
            Some(book) => Settled::Book(book.clone()),
            None => Settled::Files(None),
        });
    }
    if files.len() < 2 || total_stamp(files.iter().map(|f| &f.stamp)).size > MAX_BYTES {
        return Some(Settled::Files(None));
    }
    if let Some(book) = cached.filter(|b| !b.metadata_pending) {
        let meta = book.audio.as_ref().expect("filtered above");
        if book.metadata.audio_version < audio::VERSION {
            if book.available {
                return Some(Settled::Later(book.clone(), files));
            }
        } else if meta.describes(&files) {
            if !meta.is_one_book() {
                return Some(Settled::Files(None));
            }
            let mut book = book.clone();
            book.available = true;
            if meta.named_by_folder {
                // Renamed in the app, which moves the entry as it is.
                book.metadata.title = collections::name(&folder.path);
            }
            return Some(Settled::Book(book));
        }
    } else if files.iter().all(|f| old(&folder.path.join(&f.name)).is_none()) {
        let mut book = crate::library::intake::unread_book(&folder.path, total_stamp(files.iter().map(|f| &f.stamp)));
        // `fingerprint_books` hashes it once it is read.
        book.fingerprint_attempted = false;
        book.metadata.title = collections::name(&folder.path);
        book.audio = Some(Box::default());
        return Some(Settled::Later(book, files));
    }
    let book = read(&folder.path, &files, cached, reads, errors, cancelled)?;
    Some(if book.available { Settled::Book(book) } else { Settled::Files(Some(book)) })
}

/// The folder's book with its new and changed files read, keeping `cached`'s
/// identity. Not available when `files` don't make one book.
pub(super) fn read(
    path: &Path,
    files: &[TrackFile],
    cached: Option<&Book>,
    reads: &mut usize,
    errors: &mut Vec<String>,
    cancelled: &impl Fn() -> bool,
) -> Option<Book> {
    let known = cached
        .filter(|b| !b.metadata_pending && b.metadata.audio_version >= audio::VERSION)
        .and_then(|b| Some((b.audio.as_deref()?, &b.metadata)));
    let mut failed = Vec::new();
    let (meta, metadata): (AudioBookMeta, Metadata) =
        audio::read_folder(path, files, known, reads, &mut failed, cancelled)?;
    let incomplete = !failed.is_empty();
    failed.into_iter().for_each(|e| super::types::push_error(errors, e));
    if incomplete && let Some(book) = cached.filter(|b| b.available && !b.metadata_pending) {
        return Some(book.clone());
    }
    let stamp = meta.stamp();
    let mut book = match cached {
        Some(cached) => cached.clone(),
        None => crate::library::intake::unread_book(path, stamp.clone()),
    };
    let same_cover =
        known.is_some_and(|(old, _)| old.cover_track().map(|t| &t.file) == meta.cover_track().map(|t| &t.file));
    if book.stamp != stamp || !same_cover {
        book.cover = Cover::Pending;
    }
    // A changed folder hashes anew. One still to be read keeps what the scan
    // made of these files, when it looked like a moved book.
    if book.fingerprint.is_empty() || !cached.is_some_and(|b| b.metadata_pending) {
        (book.fingerprint, book.fingerprint_attempted) = (String::new(), false);
    }
    book.legacy_id = book_id_with_size(path, stamp.size).unwrap_or_default();
    book.available = meta.is_one_book();
    book.metadata_pending = false;
    book.error = None;
    book.stamp = stamp;
    book.metadata = metadata;
    book.audio = Some(Box::new(meta));
    Some(book)
}
