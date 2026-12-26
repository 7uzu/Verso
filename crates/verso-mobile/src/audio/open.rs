//! Opening and closing: the session's own worker waits for the book's turn,
//! reads the saved state, then the files' chapters; a closing thread writes
//! what is left and lets the book go.

use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, Weak};

use verso_core::device;
use verso_core::library::Book;
use verso_core::library::audio::{Chapter, MAX_CHAPTERS, book_chapters, bookmark_chapter, read_track};
use verso_core::reader::status::ReadStatus;
use verso_core::stats::Title;
use verso_core::stats::tracker::Moment;
use verso_core::store::audio::{self as saved_audio, AudioPosition, playing_time_ms};
use verso_core::store::position::Writer;
use verso_core::store::{BookState, Store};

use super::bookmarks::{Reply, Work};
use super::{
    AudioChapter, AudioEvent, AudioFailure, AudioOpened, AudioPoint, AudioSession, AudioSource, AudioTrack, Phase,
    ReadaloudMode, Session,
};
use crate::bridge::{self, Bridge, Waker};
use crate::error::MobileError;
use crate::jobs::JobWorker;
use crate::library::{AudioKind, Library};
use crate::turns::{Claim, Ticket};

/// Work for the session's worker.
pub(super) enum Job {
    /// Reads what the book opens with, once it is this session's turn.
    Load(Ticket),
    Bookmark {
        request_id: u64,
        work: Work,
        reply: Reply,
    },
    #[cfg(test)]
    Panic,
}

/// What the session's threads tell it.
pub(super) enum Note {
    Loaded(Box<BookState>),
    LoadFailed(AudioFailure, String),
    Event(AudioEvent),
    /// The record after something else saved books, and `status_changes` when
    /// it was asked for.
    Record {
        saved: Box<BookState>,
        status_changes: u64,
    },
    Closed {
        saved: bool,
    },
    WorkerGone,
}

fn tracks(book: &Book, kind: AudioKind) -> Vec<AudioTrack> {
    if kind == AudioKind::Readaloud {
        return Vec::new();
    }
    let source = |path: PathBuf| AudioSource::File { path: path.display().to_string() };
    match &book.audio {
        Some(folder) => folder
            .tracks
            .iter()
            .map(|track| AudioTrack {
                source: source(book.path.join(&track.file.name)),
                name: track.file.name.clone(),
                title: track.title.clone(),
                duration_ms: track.duration_ms,
            })
            .collect(),
        None => vec![AudioTrack {
            source: source(book.path.clone()),
            name: String::new(),
            title: String::new(),
            duration_ms: book.metadata.duration_ms,
        }],
    }
}

/// `tracks` as places find them.
pub(super) fn named(tracks: &[AudioTrack]) -> Vec<saved_audio::Track<'_>> {
    tracks.iter().map(|t| saved_audio::Track { name: &t.name, duration_ms: t.duration_ms }).collect()
}

/// Tells whether the book was deleted since the session opened. Reads no file.
#[derive(Clone)]
pub(super) struct Removal {
    store: Store,
    book_id: String,
    /// `Store::book_saves` when the session opened.
    opened_at: u64,
}

impl Removal {
    pub(super) fn happened(&self) -> bool {
        self.store.book_removed_since(&self.book_id, self.opened_at)
    }
}

/// The worker's side: the files' chapters as far as they are read.
struct Files {
    store: Store,
    book: Book,
    bridge: Arc<Bridge<Note>>,
    stop: Arc<AtomicBool>,
    tracks: Vec<AudioTrack>,
    /// `Store::book_saves` when the book opened: a removal since ends its edits.
    opened_at: u64,
    chapters: Vec<Option<Vec<Chapter>>>,
    /// How many more chapters are kept in all.
    room: usize,
    /// The tracks still to read, the next one last.
    unread: Vec<usize>,
}

impl Files {
    fn load(&mut self, turn: &Ticket) {
        // The session ended before its turn came.
        if !turn.wait() {
            return;
        }
        let there = if self.book.audio.is_some() { self.book.path.is_dir() } else { self.book.path.is_file() };
        if !there {
            let detail = format!("{} isn't there", self.book.path.display());
            return self.bridge.post_always(Note::LoadFailed(AudioFailure::Missing, detail));
        }
        // As in the reader: only an unreadable record is an error.
        let saved = match self.store.book_state_to_edit(&self.book.id) {
            Ok(saved) => saved.unwrap_or_default(),
            Err(e) => {
                return self.bridge.post_always(Note::LoadFailed(AudioFailure::StateUnreadable, format!("{e:#}")));
            }
        };
        let place = saved.audio.as_ref().and_then(|audio| audio.place.as_ref());
        let first = place.and_then(|place| place.find(&named(&self.tracks))).map_or(0, |(track, _)| track);
        self.chapters = vec![None; self.tracks.len()];
        self.unread = (0..self.tracks.len()).rev().filter(|&track| track != first).collect();
        if !self.tracks.is_empty() {
            self.unread.push(first);
        }
        self.bridge.post_always(Note::Loaded(Box::new(saved)));
        if self.tracks.is_empty() {
            self.post_chapters(true);
        }
    }

    /// One track's chapters. A file that can't be read, or makes the parser
    /// panic, still plays: it just has none.
    fn read(&mut self, track: usize) -> &[Chapter] {
        let AudioSource::File { path } = &self.tracks[track].source;
        let slot = &mut self.chapters[track];
        if slot.is_none() {
            let read = bridge::call("reading a track's chapters", || {
                read_track(path.as_ref()).map_err(|e| MobileError::Io { message: format!("{e:#}") })
            });
            let mut own = read.map(|info| info.chapters).unwrap_or_else(|e| {
                log::warn!("no chapters from {path}: {e}");
                Vec::new()
            });
            if own.len() > self.room {
                own = Vec::new();
            }
            self.room -= own.len();
            *slot = Some(own);
        }
        slot.as_deref().unwrap_or_default()
    }

    /// Reads one more track; true while others are left.
    fn read_next(&mut self) -> bool {
        if self.stop.load(Ordering::Relaxed) {
            self.unread.clear();
        }
        let first = self.unread.len() == self.tracks.len();
        let Some(track) = self.unread.pop() else { return false };
        self.read(track);
        let complete = self.unread.is_empty();
        if first || complete {
            self.post_chapters(complete);
        }
        !complete
    }

    fn post_chapters(&self, complete: bool) {
        let chapters = if self.tracks.is_empty() { Vec::new() } else { book_chapters(&self.book, &self.chapters) };
        let chapters = chapters.into_iter().map(|c| AudioChapter {
            track: c.track as u32,
            start_ms: c.start_ms,
            duration_ms: c.duration_ms,
            title: c.title,
        });
        self.bridge.post_always(Note::Event(AudioEvent::Chapters { chapters: chapters.collect(), complete }));
    }

    fn bookmark(&mut self, request_id: u64, work: Work, reply: Reply) {
        let chapter = match &work {
            Work::Add(place) | Work::Toggle { place, .. } => {
                let track = place.track_index as usize;
                self.read(track);
                let own = self.chapters[track].as_deref().unwrap_or_default();
                bookmark_chapter(&self.book, own, track, place.position_ms)
            }
            Work::List | Work::Remove(_) => String::new(),
        };
        reply.answer(work.run(&self.store, &self.book, self.opened_at, chapter).note(request_id));
    }
}

/// What a session leaves to its closing thread. The fields drop in this order
/// when that thread can't start: the claim only after the writer.
struct Closing {
    writer: Option<Writer>,
    jobs: Option<JobWorker<Job>>,
    claim: Option<Claim>,
    library: Weak<Library>,
    removal: Removal,
    /// Everything owed reached the writer.
    settled: bool,
    reply: Reply,
}

impl Closing {
    fn run(self) {
        let Self { writer, jobs, claim, library, removal, settled, reply } = self;
        let saved = writer.as_ref().is_none_or(|writer| match writer.flush() {
            Ok(()) => true,
            Err(e) => {
                log::error!("closing the audio: {e:#}");
                false
            }
        });
        let wrote = writer.is_some();
        drop(writer);
        // Bookmark requests are done before a reader can take the annotations.
        drop(jobs);
        drop(claim);
        if wrote && let Some(library) = library.upgrade() {
            let _ = library.reload_home();
        }
        reply.answer(Note::Closed { saved: saved && settled && !removal.happened() });
    }
}

impl AudioSession {
    pub(crate) fn open(
        store: Store,
        library: &Arc<Library>,
        claim: Claim,
        book: Book,
        kind: AudioKind,
        waker: Arc<dyn Waker>,
    ) -> Result<Arc<Self>, MobileError> {
        let bridge = Arc::new(Bridge::new(waker));
        let stop = Arc::new(AtomicBool::new(false));
        let tracks = tracks(&book, kind);
        let opened_at = store.book_saves();
        let removal = Removal { store: store.worker_clone(), book_id: book.id.clone(), opened_at };
        let mut files = Files {
            store: store.worker_clone(),
            book: book.clone(),
            bridge: bridge.clone(),
            stop: stop.clone(),
            tracks: tracks.clone(),
            opened_at,
            chapters: Vec::new(),
            room: MAX_CHAPTERS,
            unread: Vec::new(),
        };
        let jobs = JobWorker::spawn_with_idle("verso-mobile-audio", bridge.clone(), Note::WorkerGone, move |job| {
            match job {
                Some(Job::Load(turn)) => files.load(&turn),
                Some(Job::Bookmark { request_id, work, reply }) => files.bookmark(request_id, work, reply),
                #[cfg(test)]
                Some(Job::Panic) => panic!("test panic"),
                None => return files.read_next(),
            }
            !files.unread.is_empty()
        })
        .map_err(|e| MobileError::Io { message: format!("starting the audio thread: {e}") })?;
        jobs.send(Job::Load(claim.ticket()))?;
        let session = Session {
            kind,
            book_saves: opened_at,
            removal,
            store,
            library: Arc::downgrade(library),
            bridge: bridge.clone(),
            jobs: Some(jobs),
            claim: Some(claim),
            stop,
            phase: Phase::Loading,
            events: Vec::new(),
            writer: None,
            tracks,
            status: ReadStatus::default(),
            status_changes: 0,
            stats: Default::default(),
            playing: false,
            went_on: false,
            ended: false,
            asked_at_start: false,
            heard: None,
            last_heard: (0, 0),
            last_save: None,
            started: false,
            closing: None,
            closed: None,
            flushes_at_close: Vec::new(),
            book,
        };
        let book_id = session.book.id.clone();
        Ok(Arc::new(Self { book_id, bridge, state: Mutex::new(session), next_request: AtomicU64::new(0) }))
    }
}

impl Session {
    pub(super) fn note(&mut self, note: Note) {
        match note {
            Note::Loaded(saved) if self.phase == Phase::Loading => self.open(&saved),
            Note::LoadFailed(reason, detail) if self.phase == Phase::Loading => {
                self.open_failed(reason, detail);
            }
            // Closed before the state was read.
            Note::Loaded(_) | Note::LoadFailed(..) => {}
            Note::Event(event) => self.events.push(event),
            Note::Record { saved, status_changes } => {
                if status_changes == self.status_changes {
                    self.status.changed_elsewhere(&saved);
                    // It was changed before the audio started, not during it.
                    if std::mem::take(&mut self.asked_at_start) {
                        self.status.audio_started();
                    }
                } else {
                    // Read before the session's own change: asked for again.
                    self.book_saves = u64::MAX;
                }
            }
            Note::Closed { saved } => self.closed(saved),
            Note::WorkerGone => self.lost(),
        }
    }

    fn open_failed(&mut self, reason: AudioFailure, detail: String) {
        log::warn!("not playing {}: {detail}", self.book.id);
        self.events.push(AudioEvent::OpenFailed { reason, detail });
        self.end(Moment::now());
    }

    fn open(&mut self, saved: &BookState) {
        self.phase = Phase::Open;
        let bridge = self.bridge.clone();
        let writer = Writer::new(self.store.clone(), self.book.id.clone(), device::Waker::new(move || bridge.wake()));
        writer.stats_title(Title::of(&self.book));
        self.writer = Some(writer);
        // After making the writer, which only respects a later deletion itself.
        if self.removal.happened() {
            return self.open_failed(AudioFailure::Missing, "it was deleted".into());
        }
        self.status = ReadStatus::opened(saved);
        let audio = saved.audio.as_ref();
        let place = audio.and_then(|a| a.place.as_ref()).and_then(|place| place.find(&named(&self.tracks)));
        self.started = place.is_some();
        let over = |(track, ms)| {
            saved.progress_is_audio() && saved.progress >= 10_000
                || AudioPosition::new(&named(&self.tracks), track, ms, 0, 0).progress >= 10_000
        };
        let again = self.status.finished() && !self.status.rereading();
        let place = place.filter(|&place| !(again && over(place)));
        self.events.push(AudioEvent::Opened {
            book: AudioOpened {
                kind: self.kind,
                tracks: self.tracks.clone(),
                duration_ms: playing_time_ms(&self.book),
                place: place.map(|(track, position_ms)| AudioPoint { track: track as u32, position_ms }),
                speed: audio.and_then(|a| a.speed),
                last_mode: audio.and_then(|a| a.last_mode).map(|mode| match mode {
                    saved_audio::ReadaloudMode::Read => ReadaloudMode::Read,
                    saved_audio::ReadaloudMode::Listen => ReadaloudMode::Listen,
                }),
            },
        });
    }

    /// Closes the book, however the session ends; `Closed` follows from the
    /// closing thread. Only the first call does anything.
    pub(super) fn end(&mut self, at: Moment) {
        if self.phase == Phase::Ended {
            return;
        }
        if self.phase == Phase::Loading {
            // Nothing was written, and the worker may still wait for its turn.
            self.claim = None;
        }
        self.phase = Phase::Ended;
        self.stop.store(true, Ordering::Relaxed);
        // Whatever panics here, the book is let go and `Closed` comes.
        let settled = bridge::call("saving the audio at the end", || {
            self.settle(at);
            Ok(())
        });
        let closing = Closing {
            writer: self.writer.take(),
            jobs: self.jobs.take(),
            claim: self.claim.take(),
            library: self.library.clone(),
            removal: self.removal.clone(),
            settled: settled.is_ok(),
            reply: Reply::new(&self.bridge, Note::Closed { saved: false }),
        };
        // Not the worker, which may be dead or reading a file.
        let spawned = std::thread::Builder::new().name("verso-mobile-audio-close".into()).spawn(|| closing.run());
        match spawned {
            Ok(closing) => self.closing = Some(closing),
            Err(e) => log::error!("closing the audio on the bridge thread: {e}"),
        }
    }

    /// Everything is written, or failed: answers what waited for it.
    fn closed(&mut self, saved: bool) {
        self.closed = Some(saved);
        let waiting = std::mem::take(&mut self.flushes_at_close);
        self.events.extend(waiting.into_iter().map(|request_id| AudioEvent::Flushed { request_id, saved }));
        self.events.push(AudioEvent::Closed { saved });
    }
}
