//! Audio bookmarks: page bookmarks of a place in the audio, with no text
//! position. The range and quotation are empty; `audio_ms` into track
//! `audio_track` (named `audio_file` in a folder) is the place, and
//! `chapter` is the chapter's name as saved when the bookmark was made.
//! `fingerprint` is never empty, so no build takes one for a bookmark
//! awaiting its opening words; older builds list it as unresolved.
//!
//! Text checks skip them (`document/thread/placement`), page marks never
//! show them and clippings sync, which sends highlights only, never sends
//! them. With no reader open `toggle` writes them; a reader holding the book
//! (a readaloud) adds `Annotation::audio_bookmark` itself and finds the ones
//! at a place with `at`.
use super::{Annotation, Attribution, Collection, Kind, digest};
use crate::library::{Book, fingerprint, format::BookFormat};
use crate::store::Store;
use crate::store::audio::{AudioPlace, Track};
use anyhow::Result;
use serde::{Deserialize, Deserializer};
use serde_json::Value;

// A bad value costs itself, never the record. A bad time stays a time, so the
// record stays an audio bookmark.
pub(super) fn lenient_ms<'de, D: Deserializer<'de>>(d: D) -> Result<Option<u64>, D::Error> {
    let value = Value::deserialize(d)?;
    Ok((!value.is_null()).then(|| value.as_u64().unwrap_or(0)))
}
pub(super) fn lenient_track<'de, D: Deserializer<'de>>(d: D) -> Result<Option<u32>, D::Error> {
    Ok(Value::deserialize(d)?.as_u64().and_then(|n| n.try_into().ok()))
}
pub(super) fn lenient_file<'de, D: Deserializer<'de>>(d: D) -> Result<Option<String>, D::Error> {
    Ok(Value::deserialize(d)?.as_str().map(str::to_owned))
}

/// The tracks an audiobook's places are found in; none for other books,
/// whose bookmarks keep their saved places.
pub fn known_tracks(book: &Book) -> Vec<Track<'_>> {
    if book.format() == Some(BookFormat::Audio) { crate::store::audio::tracks(book) } else { Vec::new() }
}

/// A time into a track as shown: "14:22", or "1:04:22" from an hour on.
pub fn timestamp(ms: u64) -> String {
    let secs = ms / 1000;
    let (h, m, s) = (secs / 3600, secs / 60 % 60, secs % 60);
    if h > 0 { format!("{h}:{m:02}:{s:02}") } else { format!("{m}:{s:02}") }
}

/// An audio bookmark's label: "14:22 · Ch. 3", the time alone without a
/// chapter.
pub(super) fn label(ms: u64, chapter: &str) -> String {
    let chapter = super::export::one_line(chapter);
    let time = timestamp(ms);
    if chapter.is_empty() { time } else { format!("{time} · {chapter}") }
}

impl Annotation {
    /// Whether it marks a place in the audio, with none in the text.
    pub fn is_audio(&self) -> bool {
        self.audio_ms.is_some()
    }

    /// The track and time into it: where `tracks` have the saved place
    /// (`AudioPlace::find`), else as saved. None for a text entry.
    pub fn audio_position(&self, tracks: &[Track]) -> Option<(usize, u64)> {
        let place = AudioPlace {
            track_index: self.audio_track.unwrap_or(0),
            track: self.audio_file.clone().unwrap_or_default(),
            position_ms: self.audio_ms?,
        };
        Some(place.find(tracks).unwrap_or((place.track_index as usize, place.position_ms)))
    }

    /// [`label`] of an audio bookmark, None for a text entry.
    pub fn audio_label(&self, tracks: &[Track]) -> Option<String> {
        self.audio_position(tracks).map(|(_, ms)| label(ms, &self.chapter))
    }

    /// A new audio bookmark (not yet saved) at `place` of the book with this
    /// annotation identity and content fingerprint, which must not be empty.
    pub fn audio_bookmark(book: &str, fingerprint: &str, place: &AudioPlace, chapter: String) -> Self {
        let nanos = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap_or_default().as_nanos();
        let id = digest(format!("{book}:{nanos}:audio:{}:{}", place.track_index, place.position_ms).as_bytes());
        Self {
            version: 1,
            kind: Kind::Bookmark,
            style: Default::default(),
            color: Default::default(),
            id,
            book: book.to_owned(),
            fingerprint: fingerprint.to_owned(),
            range: crate::document::TextRange {
                start: crate::document::Position(String::new()),
                end: crate::document::Position(String::new()),
            },
            quotation: String::new(),
            created: super::created_now(),
            chapter,
            note: None,
            provenance: None,
            audio_ms: Some(place.position_ms),
            audio_track: Some(place.track_index),
            audio_file: (!place.track.is_empty()).then(|| place.track.clone()),
        }
    }
}

/// The ids of the audio bookmarks at `place`: in the same track, by name or
/// without one by index, and in the same second, so with the same time shown.
/// Both as saved: `AudioPlace::find` gives a track that is gone another one's
/// place, and removing by it would take that track's bookmarks along.
pub fn at(records: &[Annotation], place: &AudioPlace) -> Vec<String> {
    let same_track = |a: &Annotation| {
        let name = a.audio_file.as_deref().unwrap_or_default();
        name == place.track && (!name.is_empty() || a.audio_track.unwrap_or(0) == place.track_index)
    };
    records
        .iter()
        .filter(|a| a.audio_ms.is_some_and(|ms| ms / 1000 == place.position_ms / 1000) && same_track(a))
        .map(|a| a.id.clone())
        .collect()
}

/// What [`toggle`] did or needs.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Toggled {
    /// A bookmark was added, with this id.
    Added(String),
    /// Every bookmark there was removed.
    Removed,
    /// One there has a note: ask, then toggle with `confirmed`.
    Confirm,
    /// A reader holds the book: it makes the change.
    Held,
}

/// Toggles the bookmark at `place` of `book` and commits it, unless a reader
/// holds the book. `chapter` names a new bookmark's chapter. Reads and writes
/// files: not for a thread that mustn't block.
pub fn toggle(store: &Store, book: &Book, place: &AudioPlace, chapter: String, confirmed: bool) -> Result<Toggled> {
    let key = if book.annotation_id.is_empty() { &book.id } else { &book.annotation_id };
    // Before the edit, which holds up every reader that is opening.
    let fingerprint = if book.fingerprint.is_empty() {
        fingerprint::of_library_book(store, book, &store.library().books, &|| false)?
    } else {
        book.fingerprint.clone()
    };
    let owners = store.annotation_owners().clone();
    let result = owners.edit(key, || -> Result<Toggled> {
        let mut c = Collection::load(store, key)?;
        let there = at(&c.records, place);
        let toggled = if there.is_empty() {
            let new = Annotation::audio_bookmark(key, &fingerprint, place, chapter);
            let id = new.id.clone();
            c.add(new);
            Toggled::Added(id)
        } else {
            if !confirmed && c.records.iter().any(|a| there.contains(&a.id) && a.note.is_some()) {
                return Ok(Toggled::Confirm);
            }
            there.iter().for_each(|id| c.remove(id));
            Toggled::Removed
        };
        c.manifest.book = Some(Attribution::of(book));
        c.commit(store, key)?;
        Ok(toggled)
    });
    result.unwrap_or(Ok(Toggled::Held))
}

#[cfg(test)]
mod tests;
