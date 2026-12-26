//! Storyteller downloads: the `verso-storyteller` thread.
//!
//! Jobs run one at a time, in order, and each accepted one has exactly one
//! outcome ([`Downloads::take_done`]), a cancelled or panicked one too. The
//! thread lives only while there are jobs.
//!
//! A file streams into intake's part file beside the shared free-space
//! reserve, is checked like any received book, and enters the library through
//! its worker, marked with its [`StorytellerSource`]. A book the library
//! already has, byte for byte, is marked instead of kept twice.
//!
//! Books go to `storyteller/` in the books folder. The scan makes tracks side
//! by side one audiobook, so an audiobook gets a folder of its own there,
//! unless it is one `.m4b`. The server sends an audiobook of several files as
//! a ZIP: it is unpacked into a hidden folder first, its files laid flat, since
//! folders inside would split the book. Every name is made here or cleaned,
//! and an entry that would leave the folder refuses the whole archive.
//!
//! ponytail: the ZIP and its unpacked files are on storage together, so a
//! large audiobook briefly needs twice its size. Unpacking while it streams
//! would save that, but the ZIP's sizes only come at its end.

use std::cell::RefCell;
use std::collections::VecDeque;
use std::ffi::OsStr;
use std::fs::File;
use std::io::{self, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::Instant;

use zip::ZipArchive;

use super::client::{Client, Error, Login, is_uuid};
use super::{Edition, StorytellerSource};
use crate::device::Waker;
use crate::download::Pacer;
use crate::library::audiobook::{MAX_BYTES, MAX_TRACKS, TrackFile, cover_rank};
use crate::library::format::{BookFormat, is_audio_name, split_name};
use crate::library::intake::{self, MAX_BOOK_BYTES, PartFile, StrideReservation};
use crate::library::worker::{audio_folders, stamp};
use crate::library::{Book, audio, collections, files, fingerprint, source};
use crate::lock::MutexExt;
use crate::net::{Answer, FetchError, SaveError};
use crate::network::{self, CONNECT_WAIT, Network, Unreached};
use crate::opds::client::{ClientError, content_disposition_filename};
use crate::opds::downloads::{clean_stem, fit_name};
use crate::store::Store;

/// Where downloads go in the books folder.
const FOLDER: &str = "storyteller";
/// Where an audiobook is unpacked, in [`FOLDER`]. Hidden, so no scan looks.
const STAGING: &str = ".verso-storyteller";
/// Files in an audiobook's ZIP, pictures and notes included.
const MAX_ENTRIES: usize = 4 * MAX_TRACKS;
const MAX_ENTRY_NAME: usize = 1024;
const ZIP: &[u8] = b"PK\x03\x04";
/// What telling an audio file by its bytes takes.
const HEAD: usize = 36;

/// A book to download.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Download {
    pub source: StorytellerSource,
    /// For the file's name.
    pub title: String,
    pub author: String,
    /// As the catalogue has it: for progress, and to hold room early.
    pub size: Option<u64>,
}

/// Why a download wasn't accepted.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Refused {
    /// The book's id isn't a UUID.
    BadBook,
    /// The same edition is waiting or running.
    AlreadyQueued,
}

/// Why a download ended without a book. No text in it names an address.
#[derive(Clone, Debug, PartialEq)]
pub enum DownloadError {
    Unreached(Unreached),
    Server(Error),
    TooLarge,
    /// No room beside the reserve.
    SpaceFull,
    /// Not the book it should be, or damaged.
    Invalid(String),
    Io(String),
    /// Nothing is saved until Verso starts again (`Store::freeze`).
    Frozen,
    Cancelled,
    /// It panicked.
    Stopped,
}

impl DownloadError {
    /// For the log.
    pub fn kind(&self) -> String {
        match self {
            Self::Server(e) => e.kind(),
            Self::Invalid(why) => format!("invalid: {why}"),
            e => format!("{e:?}"),
        }
    }
}

impl From<Error> for DownloadError {
    fn from(e: Error) -> Self {
        match e {
            Error::Request(ClientError::Save(SaveError::Cancelled)) => Self::Cancelled,
            // The chunk check found no room.
            Error::Request(ClientError::Save(SaveError::Stalled)) => Self::SpaceFull,
            Error::Request(ClientError::Save(SaveError::Io(e))) => e.into(),
            Error::Request(ClientError::Fetch(FetchError::TooLarge(_))) => Self::TooLarge,
            e => Self::Server(e),
        }
    }
}

impl From<io::Error> for DownloadError {
    fn from(e: io::Error) -> Self {
        Self::Io(e.to_string())
    }
}

impl From<intake::Error> for DownloadError {
    fn from(e: intake::Error) -> Self {
        match e {
            intake::Error::SpaceFull => Self::SpaceFull,
            intake::Error::TooLarge(_) => Self::TooLarge,
            intake::Error::SpaceUnreadable(e) | intake::Error::Io { error: e, .. } => e.into(),
            e @ (intake::Error::Name(_) | intake::Error::Invalid(_) | intake::Error::Metadata { .. }) => {
                Self::Invalid(e.to_string())
            }
            e => Self::Io(e.to_string()),
        }
    }
}

fn invalid(why: impl ToString) -> DownloadError {
    DownloadError::Invalid(why.to_string())
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Step {
    Queued,
    /// Getting on the network and asking.
    Preparing,
    /// Of the size the catalogue gave, None when it gave none.
    Downloading {
        done: u64,
        total: Option<u64>,
    },
    /// Checking, unpacking and adding to the library.
    Finishing,
}

/// A download that waits or runs.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Running {
    pub id: u64,
    pub source: StorytellerSource,
    pub step: Step,
}

/// How a download ended: the library book's id, or None when the file is saved
/// but no library was running to take it. The next scan finds it.
#[derive(Clone, Debug, PartialEq)]
pub struct Done {
    pub id: u64,
    pub source: StorytellerSource,
    pub result: Result<Option<String>, DownloadError>,
}

#[derive(Clone)]
struct Job {
    id: u64,
    download: Download,
    login: Login,
    cancel: Arc<AtomicBool>,
}

impl Job {
    fn is_cancelled(&self) -> bool {
        self.cancel.load(Ordering::Relaxed)
    }

    fn check(&self) -> Result<(), DownloadError> {
        if self.is_cancelled() { Err(DownloadError::Cancelled) } else { Ok(()) }
    }

    /// The name its file or folder starts from: `Title - Author`.
    fn stem(&self) -> String {
        let Download { title, author, .. } = &self.download;
        let stem = if author.trim().is_empty() { title.clone() } else { format!("{title} - {author}") };
        // A leading dot would hide the book from the library.
        let stem = clean_stem(&stem).trim_start_matches(['.', ' ']).to_owned();
        if stem.is_empty() { self.download.source.edition.as_str().to_owned() } else { stem }
    }
}

#[derive(Default)]
struct State {
    queue: VecDeque<Job>,
    working: Option<(Job, Step)>,
    done: Vec<Done>,
    /// Whether the thread runs. It clears this under the lock when it finds no
    /// more jobs.
    thread: bool,
    last_id: u64,
    revision: u64,
    pacer: Pacer,
}

pub struct Downloads {
    store: Store,
    network: Arc<dyn Network>,
    waker: Waker,
    state: Mutex<State>,
}

impl Downloads {
    /// `waker` is called when [`Self::revision`] moved.
    pub fn new(store: &Store, network: Arc<dyn Network>, waker: Waker) -> Arc<Self> {
        Arc::new(Self { store: store.catalog_context(), network, waker, state: Mutex::default() })
    }

    /// Queues a download under `login` and returns its id.
    pub fn download(self: &Arc<Self>, download: Download, login: Login) -> Result<u64, Refused> {
        if !is_uuid(&download.source.book_uuid) {
            return Err(Refused::BadBook);
        }
        let mut state = self.state.lock_unpoisoned();
        let running = state.working.iter().map(|(job, _)| job);
        if state.queue.iter().chain(running).any(|job| job.download.source == download.source && !job.is_cancelled()) {
            return Err(Refused::AlreadyQueued);
        }
        state.last_id += 1;
        let id = state.last_id;
        state.queue.push_back(Job { id, download, login, cancel: Arc::default() });
        if !state.thread {
            let this = self.clone();
            let started = std::thread::Builder::new().name("verso-storyteller".into()).spawn(move || this.work());
            state.thread = started.is_ok();
            if let Err(e) = started {
                log::error!("starting Storyteller downloads: {e}");
                let failed = std::mem::take(&mut state.queue);
                state.done.extend(failed.into_iter().map(|job| Done {
                    id: job.id,
                    source: job.download.source,
                    result: Err(DownloadError::Io(e.to_string())),
                }));
            }
        }
        self.changed(state);
        Ok(id)
    }

    /// Stops download `id`. One that is already being added to the library may
    /// still finish.
    pub fn cancel(&self, id: u64) {
        self.cancel_where(|job| job.id == id);
    }

    pub fn cancel_all(&self) {
        self.cancel_where(|_| true);
    }

    fn cancel_where(&self, which: impl Fn(&Job) -> bool) {
        let mut state = self.state.lock_unpoisoned();
        if let Some((job, _)) = state.working.as_ref().filter(|(job, _)| which(job)) {
            job.cancel.store(true, Ordering::Relaxed);
        }
        let (cancelled, queue): (VecDeque<_>, _) = std::mem::take(&mut state.queue).into_iter().partition(|j| which(j));
        state.queue = queue;
        if cancelled.is_empty() {
            return;
        }
        state.done.extend(cancelled.into_iter().map(|job| Done {
            id: job.id,
            source: job.download.source,
            result: Err(DownloadError::Cancelled),
        }));
        self.changed(state);
    }

    /// Moves with every change of [`Self::running`] or [`Self::take_done`].
    pub fn revision(&self) -> u64 {
        self.state.lock_unpoisoned().revision
    }

    /// The downloads that run or wait, in order.
    pub fn running(&self) -> Vec<Running> {
        let state = self.state.lock_unpoisoned();
        let working = state.working.iter().map(|(job, step)| (job, *step));
        working
            .chain(state.queue.iter().map(|job| (job, Step::Queued)))
            .map(|(job, step)| Running { id: job.id, source: job.download.source.clone(), step })
            .collect()
    }

    /// The downloads that ended since the last call.
    pub fn take_done(&self) -> Vec<Done> {
        std::mem::take(&mut self.state.lock_unpoisoned().done)
    }

    fn changed(&self, mut state: MutexGuard<'_, State>) {
        state.revision += 1;
        drop(state);
        self.waker.wake();
    }

    fn work(&self) {
        loop {
            let job = {
                let mut state = self.state.lock_unpoisoned();
                let Some(job) = state.queue.pop_front() else {
                    state.thread = false;
                    return;
                };
                state.working = Some((job.clone(), Step::Preparing));
                self.changed(state);
                job
            };
            let started = Instant::now();
            // The phone goes on after a panic, and this job still needs its outcome.
            let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| self.run(&job)))
                .unwrap_or(Err(DownloadError::Stopped));
            match &result {
                Ok(_) => log::info!("Storyteller download: done in {:?}", started.elapsed()),
                Err(e) => log::info!("Storyteller download: stopped after {:?}: {}", started.elapsed(), e.kind()),
            }
            let mut state = self.state.lock_unpoisoned();
            state.working = None;
            state.done.push(Done { id: job.id, source: job.download.source, result });
            self.changed(state);
        }
    }

    /// Shows how far `job` is, downloads at most once a second.
    fn step(&self, step: Step) {
        let mut state = self.state.lock_unpoisoned();
        let progress = match step {
            Step::Downloading { done, total } => Some((done, total.unwrap_or(u64::MAX))),
            _ => None,
        };
        let due = state.pacer.due(progress, Instant::now());
        if let Some((_, shown)) = state.working.as_mut().filter(|(_, shown)| due && *shown != step) {
            *shown = step;
            self.changed(state);
        }
    }

    fn frozen(&self) -> bool {
        self.store.frozen() || self.store.live_data_edited()
    }

    fn run(&self, job: &Job) -> Result<Option<String>, DownloadError> {
        let Download { source, size, .. } = &job.download;
        // A saved index would overwrite the edits a restart is to read.
        if self.frozen() {
            return Err(DownloadError::Frozen);
        }
        let audiobook = source.edition == Edition::Audiobook;
        let cap = if audiobook { MAX_BYTES } else { MAX_BOOK_BYTES };
        if size.is_some_and(|size| size > cap) {
            return Err(DownloadError::TooLarge);
        }
        let dir = self.folder()?;
        let hold = network::reach(&*self.network, "a Storyteller download", CONNECT_WAIT, &|| job.is_cancelled());
        job.check()?;
        let _hold = hold.map_err(DownloadError::Unreached)?;

        intake::sweep_stale_parts(&dir);
        remove_staging(&dir)?;
        let room = RefCell::new(StrideReservation::new(self.store.space(), &dir, size.unwrap_or(0))?);
        let mut part = intake::create_part(&dir, intake::UPLOAD_PART)?;
        let (mut hasher, mut head, mut written) = (intake::Hasher::new(), Vec::new(), 0);
        let mut too_large = false;
        let saved = Client::for_downloads(&job.login).save(
            &source.book_uuid,
            source.edition,
            part.path(),
            cap,
            &mut |bytes, total| {
                let missing = HEAD.saturating_sub(head.len()).min(bytes.len());
                head.extend_from_slice(&bytes[..missing]);
                // Only a ZIP of tracks may be larger than one book.
                too_large = total > MAX_BOOK_BYTES && !head.starts_with(ZIP);
                if too_large || job.is_cancelled() || room.borrow_mut().cover(bytes.len() as u64).is_err() {
                    return false;
                }
                hasher.update(bytes);
                true
            },
            &mut |done| {
                room.borrow_mut().wrote(done - written);
                written = done;
                let total = size.filter(|size| *size >= done);
                self.step(Step::Downloading { done, total });
                !job.is_cancelled()
            },
        );
        drop(room);
        job.check()?;
        if too_large {
            return Err(DownloadError::TooLarge);
        }
        let answer = saved?;
        self.step(Step::Finishing);
        if audiobook && head.starts_with(ZIP) {
            self.add_tracks(job, &dir, part)
        } else {
            self.add_file(job, &dir, &mut part, &answer, &head, hasher)
        }
    }

    /// The folder for downloads, made on first use. It must be one that the
    /// library scans.
    fn folder(&self) -> Result<PathBuf, DownloadError> {
        let roots = self.store.library_folders();
        let books = self.store.paths().imports.as_ref().or(roots.first());
        let dir = books.ok_or_else(|| DownloadError::Io("no books folder".into()))?.join(FOLDER);
        std::fs::create_dir_all(&dir)?;
        Ok(intake::validate_destination(&dir.to_string_lossy(), &roots, intake::list_names)?)
    }

    fn library(&self) -> Arc<crate::library::LibraryIndex> {
        self.store.running_library_worker().map(|worker| worker.current()).unwrap_or_default()
    }

    /// Adds a downloaded EPUB or single audio file.
    fn add_file(
        &self,
        job: &Job,
        dir: &Path,
        part: &mut PartFile,
        answer: &Answer,
        head: &[u8],
        hasher: intake::Hasher,
    ) -> Result<Option<String>, DownloadError> {
        let (format, extension) = if job.download.source.edition == Edition::Audiobook {
            (BookFormat::Audio, audio_extension(answer, head).ok_or_else(|| invalid("not audio"))?)
        } else {
            (BookFormat::Epub, "epub".to_owned())
        };
        let name = intake::sanitize_book_name(&fit_name(&job.stem(), &extension))?;
        intake::sniff(format, &name, head)?;
        let metadata = intake::read_book_metadata(part.path(), format)?;
        let library = self.library();
        let fingerprint = fingerprint::of_stream(hasher.finish(), part.path(), Some(format), &library.books)
            .map_err(|e| DownloadError::Io(format!("{e:#}")))?;
        job.check()?;
        if let Some(id) = self.adopt(job, &library.books, &fingerprint) {
            return Ok(Some(id));
        }
        let own =
            if format == BookFormat::Audio && extension != "m4b" { Some(OwnFolder::create(dir, job)?) } else { None };
        let target = intake::finish_book_part(part, own.as_ref().map_or(dir, |own| &own.0), &name)?;
        self.add(job, intake::library_book(&target, metadata, fingerprint)?)
    }

    /// Unpacks a ZIP of tracks and adds them as one audiobook.
    fn add_tracks(&self, job: &Job, dir: &Path, part: PartFile) -> Result<Option<String>, DownloadError> {
        let staging = Staging::create(dir)?;
        let names = self.unpack(job, part.path(), &staging.0)?;
        drop(part);
        let cancelled = || job.is_cancelled();
        let mut files = Vec::with_capacity(names.tracks.len());
        for name in names.tracks {
            files.push(track_file(&staging.0, name)?);
        }
        // Read in the hidden folder, and given its place below.
        let mut book = if let [track] = &files[..] {
            let path = staging.0.join(&track.name);
            let metadata = intake::read_book_metadata(&path, BookFormat::Audio)?;
            let fingerprint = fingerprint::of_file(&path, Some(BookFormat::Audio), &self.library().books, &cancelled);
            intake::library_book(&path, metadata, self.read(job, fingerprint)?)?
        } else {
            let cover = names.cover.map(|name| track_file(&staging.0, name)).transpose()?;
            let ahead = &mut audio::ReadAhead::default();
            let book = audio_folders::linked_folder_book(&staging.0, &files, cover, false, None, ahead, &cancelled);
            let mut book = self.read(job, book)?;
            if !book.available {
                // The library would list each track as a book of its own.
                return Err(invalid("the tracks are of different books"));
            }
            let fingerprint = fingerprint::of_folder(&staging.0, files.iter(), &cancelled);
            book.fingerprint = self.read(job, fingerprint)?;
            book
        };
        job.check()?;
        if let Some(id) = self.adopt(job, &self.library().books, &book.fingerprint) {
            return Ok(Some(id));
        }
        let folder = staging.place(dir, job)?;
        book.path = if book.audio.is_some() { folder.clone() } else { folder.join(&files[0].name) };
        if book.audio.as_ref().is_some_and(|audio| audio.named_by_folder) {
            book.metadata.title = collections::name(&folder);
        }
        book.legacy_id = crate::store::book_id_with_size(&book.path, book.stamp.size).unwrap_or_default();
        self.add(job, book)
    }

    /// What reading the files gave, a cancelled read as such.
    fn read<T>(&self, job: &Job, result: anyhow::Result<T>) -> Result<T, DownloadError> {
        job.check()?;
        result.map_err(|e| match e.downcast::<io::Error>() {
            Ok(e) => e.into(),
            Err(e) => invalid(format!("{e:#}")),
        })
    }

    /// Unpacks the tracks and the cover picture of the ZIP at `from` into
    /// `to`.
    fn unpack(&self, job: &Job, from: &Path, to: &Path) -> Result<Names, DownloadError> {
        let mut zip = ZipArchive::new(BufReader::new(File::open(from)?)).map_err(invalid)?;
        if zip.len() > MAX_ENTRIES {
            return Err(invalid("too many files"));
        }
        // Every name is looked at before any is used.
        let (mut wanted, mut size) = (Vec::new(), 0u64);
        for i in 0..zip.len() {
            let entry = zip.by_index_raw(i).map_err(invalid)?;
            let Some(name) = flat_name(&entry.name().map_err(invalid)?).map_err(invalid)? else { continue };
            if entry.is_dir() || entry.is_symlink() {
                continue;
            }
            size = size.saturating_add(entry.size());
            wanted.push((i, name));
        }
        let tracks = wanted.iter().filter(|(_, name)| is_audio_name(name)).count();
        if tracks == 0 || tracks > MAX_TRACKS {
            return Err(invalid(format!("{tracks} tracks")));
        }
        if size > MAX_BYTES {
            return Err(DownloadError::TooLarge);
        }
        let mut room = StrideReservation::new(self.store.space(), to, size)?;
        let (mut names, mut total) = (Names::default(), 0u64);
        let mut buf = vec![0; 64 * 1024];
        for (i, mut name) in wanted {
            let track = is_audio_name(&name);
            // The library takes any `.m4b` for a whole book.
            if tracks > 1
                && let Some(stem) = name.strip_suffix(".m4b")
            {
                name = format!("{stem}.m4a");
            }
            if !track && names.cover.is_some() {
                continue;
            }
            let mut entry = zip.by_index(i).map_err(invalid)?;
            let mut out = File::options().write(true).create_new(true).open(to.join(&name)).map_err(|e| {
                if e.kind() == io::ErrorKind::AlreadyExists { invalid("two files of one name") } else { e.into() }
            })?;
            let mut length = 0u64;
            loop {
                job.check()?;
                let n = entry.read(&mut buf).map_err(invalid)?;
                if n == 0 {
                    break;
                }
                length += n as u64;
                total += n as u64;
                if length > MAX_BOOK_BYTES || total > MAX_BYTES {
                    return Err(DownloadError::TooLarge);
                }
                room.cover(n as u64)?;
                out.write_all(&buf[..n])?;
                room.wrote(n as u64);
            }
            out.sync_all()?;
            if track { names.tracks.push(name) } else { names.cover = Some(name) }
        }
        Ok(names)
    }

    /// Marks the library's own copy of these bytes as this download, if it has
    /// one, and returns its id.
    fn adopt(&self, job: &Job, books: &[Book], fingerprint: &str) -> Option<String> {
        let held = books.iter().find(|held| {
            // Its own files, which may be gone since the last scan.
            held.available && held.fingerprint == fingerprint && !source::is_linked(&held.path) && held.path.exists()
        })?;
        self.add(job, held.clone()).ok().flatten()
    }

    fn add(&self, job: &Job, mut book: Book) -> Result<Option<String>, DownloadError> {
        if self.frozen() {
            log::info!("Storyteller download: the file stays for the next scan (saving is stopped)");
            return Ok(None);
        }
        book.storyteller = Some(job.download.source.clone());
        match intake::add_book(&self.store, book) {
            Ok(book) => Ok(Some(book.id)),
            Err(intake::Error::WorkerStopped) => {
                log::info!("Storyteller download: the file stays for the next scan (no library worker)");
                Ok(None)
            }
            Err(e) => Err(e.into()),
        }
    }
}

/// The files unpacked from an audiobook's ZIP.
#[derive(Default)]
struct Names {
    tracks: Vec<String>,
    cover: Option<String>,
}

/// The name under which an audiobook's ZIP entry is unpacked, its folders made
/// part of it (`Disc 1/01.mp3` is `Disc 1 - 01.mp3`) and its extension in
/// lowercase; None for an entry that is no track or cover. An error for one
/// that would leave the folder.
fn flat_name(entry: &str) -> Result<Option<String>, &'static str> {
    if entry.len() > MAX_ENTRY_NAME || entry.starts_with('/') || entry.contains(['\\', '\0']) {
        return Err("a file with a bad path");
    }
    let parts: Vec<&str> = entry.split('/').filter(|part| !matches!(*part, "" | ".")).collect();
    if parts.contains(&"..") {
        return Err("a file with a bad path");
    }
    // Hidden files: macOS adds a `._01.mp3` that is no audio.
    if entry.ends_with('/') || parts.iter().any(|part| part.starts_with('.') || *part == "__MACOSX") {
        return Ok(None);
    }
    let Some(name) = parts.last() else { return Ok(None) };
    if cover_rank(name).is_some() {
        // A disc's own picture isn't the book's.
        return Ok((parts.len() == 1).then(|| name.to_ascii_lowercase()));
    }
    if !is_audio_name(name) {
        return Ok(None);
    }
    let whole = parts.join(" - ");
    let (stem, extension) = split_name(&whole);
    let name = fit_name(&clean_stem(stem), &extension.unwrap_or_default().to_ascii_lowercase());
    intake::sanitize_book_name(&name).map(Some).map_err(|_| "a file with a bad name")
}

/// The extension of a single audio file: the one the server names it with, if
/// its bytes agree, else what they call for.
fn audio_extension(answer: &Answer, head: &[u8]) -> Option<String> {
    let named = answer.content_disposition.as_deref().and_then(content_disposition_filename);
    named
        .filter(|name| is_audio_name(name) && audio::magic(name, head))
        .and_then(|name| split_name(&name).1.map(str::to_ascii_lowercase))
        .or_else(|| audio::extension(head).map(str::to_owned))
}

fn track_file(dir: &Path, name: String) -> Result<TrackFile, DownloadError> {
    let stamp = stamp(&std::fs::metadata(dir.join(&name))?).map_err(|e| DownloadError::Io(format!("{e:#}")))?;
    Ok(TrackFile { name, stamp })
}

/// A free name in `dir` for the folder of `job`'s audiobook.
fn free_folder(dir: &Path, job: &Job) -> Result<PathBuf, DownloadError> {
    // `fit_name` cuts it as it would a file's.
    let name = fit_name(&job.stem(), "m4b");
    let name = intake::sanitize_book_name(&name)?;
    let name = split_name(&name).0;
    let plain = dir.join(name);
    let free = |path: &Path| files::target_free(path, false).map_err(|e| DownloadError::Io(format!("{e:#}")));
    if intake::is_book_folder(name) && free(&plain)? {
        return Ok(plain);
    }
    files::next_free_name(dir, OsStr::new(name), false).map_err(|e| DownloadError::Io(format!("{e:#}")))
}

/// A new folder for one audio file. It goes again if it stays empty.
struct OwnFolder(PathBuf);

impl OwnFolder {
    fn create(dir: &Path, job: &Job) -> Result<Self, DownloadError> {
        let folder = free_folder(dir, job)?;
        std::fs::create_dir(&folder)?;
        Ok(Self(folder))
    }
}

impl Drop for OwnFolder {
    fn drop(&mut self) {
        // Fails when it has its file.
        let _ = std::fs::remove_dir(&self.0);
    }
}

/// The hidden folder an audiobook is unpacked into, deleted with what it holds
/// unless it gets its [`Self::place`].
struct Staging(PathBuf);

impl Staging {
    fn create(dir: &Path) -> Result<Self, DownloadError> {
        let path = dir.join(STAGING);
        std::fs::create_dir(&path)?;
        Ok(Self(path))
    }

    /// Makes it a visible folder of `dir`, and returns that.
    fn place(self, dir: &Path, job: &Job) -> Result<PathBuf, DownloadError> {
        let folder = free_folder(dir, job)?;
        intake::rename_noreplace(&self.0, &folder)?;
        Ok(folder)
    }
}

impl Drop for Staging {
    fn drop(&mut self) {
        let dir = self.0.parent().unwrap_or(Path::new(""));
        if let Err(e) = remove_staging(dir) {
            log::warn!("deleting an unpacked download: {e:?}");
        }
    }
}

/// Removes what an unpacking left in `dir`, a crashed one's too.
fn remove_staging(dir: &Path) -> Result<(), DownloadError> {
    match std::fs::remove_dir_all(dir.join(STAGING)) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e.into()),
        _ => Ok(()),
    }
}
