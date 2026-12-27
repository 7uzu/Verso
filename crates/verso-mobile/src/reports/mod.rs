//! The phone's report bridge. Only verso-reports reads logs and queue files
//! or talks to the server. Every operation gets its own event, including an
//! exit's durable ingestion receipt. Kotlin may advance its exit watermark
//! (or remove a pending marker) only after that receipt says saved.
//!
//! While the linked folders or secrets are unknown, background work waits
//! for a wake from their loaders. Interactive diagnostics fail promptly.
//! Feedback without attachments needs only a network connection.

mod queue;
#[cfg(test)]
mod tests;
mod tombstone;
mod worker;

use crate::{
    MobileError,
    app::PhoneNetwork,
    bridge::{self, Bridge, Waker, dirty},
    credentials::SecretStore,
    jobs::JobWorker,
    settings::SavedSettings,
    source::Links,
};
use std::path::PathBuf;
use std::sync::{
    Arc, Mutex, OnceLock,
    atomic::{AtomicBool, AtomicU64, Ordering},
};
use verso_core::lock::MutexExt;

#[derive(uniffi::Record)]
pub struct ReportDevice {
    pub build_id: String,
    pub model: String,
    pub os: String,
    pub abi: String,
    pub low_ram: bool,
    /// Only DebugHarness supplies this. Release always passes null.
    pub debug_url: Option<String>,
}

/// One OS exit or one pending marker. Kotlin reads markers on its IO
/// dispatcher and keeps the original until Ingested confirms storage.
#[derive(uniffi::Enum)]
pub enum ExitReport {
    Crash { exit_json: String, tombstone: Option<Vec<u8>> },
    Anr { exit_json: String, trace: Option<String> },
    Oom { exit_json: String },
    Jvm { stack: String },
    Panic { stack: String },
}

#[derive(Clone, uniffi::Record)]
pub struct ReportFile {
    pub name: String,
    /// Binary attachments are listed by name only.
    pub text: Option<String>,
}

#[derive(Clone, uniffi::Record)]
pub struct PendingPrompt {
    pub id: String,
    pub created_at_unix: i64,
    pub files: Vec<ReportFile>,
}

#[derive(uniffi::Enum)]
pub enum ReportsEvent {
    Ingested { request_id: u64, saved: bool },
    Preview { request_id: u64, files: Option<Vec<ReportFile>> },
    Sent { request_id: u64, success: bool },
    Dismissed { request_id: u64, success: bool },
    WorkerGone,
}

enum Job {
    Ingest(u64, ExitReport),
    Flush,
    Resume,
    Send(u64, String),
    Dismiss(u64, String),
    Preview(u64),
    Feedback {
        id: u64,
        message: String,
        contact: Option<String>,
        logs: bool,
        preview: Option<u64>,
    },
    #[cfg(test)]
    Die,
}

pub(crate) struct Inputs {
    pub data: PathBuf,
    pub network: Arc<PhoneNetwork>,
    pub links: Arc<Links>,
    pub settings: Arc<SavedSettings>,
    pub secrets: Arc<OnceLock<Arc<SecretStore>>>,
}

#[derive(Default)]
struct Shared {
    waiting: AtomicBool,
    closed: AtomicBool,
    prompt: Mutex<Option<PendingPrompt>>,
}

#[derive(uniffi::Object)]
pub struct Reports {
    bridge: Arc<Bridge<ReportsEvent>>,
    jobs: JobWorker<Job>,
    shared: Arc<Shared>,
}

impl Reports {
    pub(crate) fn open(inputs: Inputs, device: ReportDevice, waker: Arc<dyn Waker>) -> Result<Arc<Self>, MobileError> {
        let bridge = Arc::new(Bridge::new(waker, dirty::REPORTS));
        let shared = Arc::new(Shared::default());
        let mut worker = worker::Worker::new(inputs, device, bridge.clone(), shared.clone());
        let jobs =
            JobWorker::spawn("verso-reports", bridge.clone(), ReportsEvent::WorkerGone, move |job| worker.handle(job))
                .map_err(|e| MobileError::Io { message: e.to_string() })?;
        jobs.detach();
        Ok(Arc::new(Self { bridge, jobs, shared }))
    }

    pub(crate) fn is_closed(&self) -> bool {
        self.shared.closed.load(Ordering::Acquire)
    }

    fn guarded<T>(&self, f: impl FnOnce() -> Result<T, MobileError>) -> Result<T, MobileError> {
        if self.is_closed() {
            return Err(MobileError::Closed);
        }
        let result = bridge::call("Reports", f);
        if matches!(result, Err(MobileError::Panicked { .. })) {
            self.shared.closed.store(true, Ordering::Release);
        }
        result
    }

    fn request(&self, job: impl FnOnce(u64) -> Job) -> Result<u64, MobileError> {
        self.guarded(|| {
            // A draft can outlive its worker. Never let its preview ID
            // select a different log snapshot after reopening Reports.
            static NEXT: AtomicU64 = AtomicU64::new(1);
            let id = NEXT.fetch_add(1, Ordering::Relaxed);
            self.jobs.send(job(id))?;
            Ok(id)
        })
    }
}

impl Drop for Reports {
    fn drop(&mut self) {
        self.shared.closed.store(true, Ordering::Release);
    }
}

#[uniffi::export]
impl Reports {
    pub fn ingest_exit(&self, report: ExitReport) -> Result<u64, MobileError> {
        self.request(|id| Job::Ingest(id, report))
    }

    /// Enqueue after startup ingestion, also when there were no new exits.
    pub fn flush_if_enabled(&self) -> Result<(), MobileError> {
        self.guarded(|| self.jobs.send(Job::Flush))
    }

    pub fn pending_prompt(&self) -> Result<Option<PendingPrompt>, MobileError> {
        self.guarded(|| Ok(self.shared.prompt.lock_unpoisoned().clone()))
    }

    /// Kotlin compares this on every drain. The prompt itself holds whole
    /// logs, too much to hand over again each time a book opens.
    pub fn pending_prompt_id(&self) -> Result<Option<String>, MobileError> {
        self.guarded(|| Ok(self.shared.prompt.lock_unpoisoned().as_ref().map(|prompt| prompt.id.clone())))
    }

    pub fn send_pending(&self, prompt_id: String) -> Result<u64, MobileError> {
        self.request(|id| Job::Send(id, prompt_id))
    }

    pub fn dismiss_pending(&self, prompt_id: String) -> Result<u64, MobileError> {
        self.request(|id| Job::Dismiss(id, prompt_id))
    }

    pub fn preview_feedback(&self) -> Result<u64, MobileError> {
        self.request(Job::Preview)
    }

    /// Pass the preview's request ID if the reader viewed logs. A stale
    /// preview fails closed instead of silently reading a different log.
    pub fn send_feedback(
        &self,
        message: String,
        contact: Option<String>,
        include_logs: bool,
        preview_id: Option<u64>,
    ) -> Result<u64, MobileError> {
        self.request(|id| Job::Feedback { id, message, contact, logs: include_logs, preview: preview_id })
    }

    pub fn drain(&self) -> Result<Vec<ReportsEvent>, MobileError> {
        self.guarded(|| {
            let events = self.bridge.drain();
            if events.iter().any(|e| matches!(e, ReportsEvent::WorkerGone)) {
                self.shared.closed.store(true, Ordering::Release);
            } else if self.shared.waiting.load(Ordering::Acquire) {
                // A failed send has its own WorkerGone wake. Still hand
                // over any operations that completed before that.
                let _ = self.jobs.send(Job::Resume);
            }
            Ok(events)
        })
    }
}
