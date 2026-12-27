//! The worker alone owns the queue. Its file names are enqueue times in
//! nanoseconds and double as opaque prompt IDs. Retry the exact gzip bytes.

use anyhow::Result;
use std::{
    fs,
    io::Read,
    path::{Path, PathBuf},
    time::{SystemTime, UNIX_EPOCH},
};
use verso_core::{
    report::{MAX_GZIP, Platform, ReportEnvelope, ReportKind},
    store::atomic_bytes,
};

const CAP: usize = 5;
const WEEK: u128 = 7 * 86400 * 1_000_000_000;

pub(super) fn now() -> u128 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos()
}

pub(super) struct Entry {
    pub id: String,
    pub report: ReportEnvelope,
    pub gzip: Vec<u8>,
    path: PathBuf,
}

impl Entry {
    pub fn delete(&self) -> Result<()> {
        Ok(fs::remove_file(&self.path)?)
    }
}

pub(super) struct Queue(pub PathBuf);

impl Queue {
    pub fn push(&self, bytes: &[u8], time: u128) -> Result<()> {
        let mut id = time;
        while self.0.join(format!("{id}.gz")).try_exists()? {
            id += 1;
        }
        atomic_bytes(&self.0.join(format!("{id}.gz")), bytes)?;
        let key = id.to_string();
        anyhow::ensure!(self.list(time)?.iter().any(|entry| entry.id == key), "report not retained");
        Ok(())
    }

    pub fn list(&self, time: u128) -> Result<Vec<Entry>> {
        let dir = match fs::read_dir(&self.0) {
            Ok(dir) => dir,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(vec![]),
            Err(e) => return Err(e.into()),
        };
        let mut paths = Vec::new();
        for item in dir {
            let item = item?;
            let path = item.path();
            if !item.file_type()?.is_file() || path.extension().is_some_and(|ext| ext == "tmp") {
                continue;
            }
            match timestamp(&path) {
                Some(id) if time.saturating_sub(id) < WEEK => paths.push((id, path)),
                _ => fs::remove_file(path)?,
            }
        }
        paths.sort_unstable();
        let mut entries = Vec::new();
        for (id, path) in paths.into_iter().rev() {
            if entries.len() == CAP {
                fs::remove_file(path)?;
                continue;
            }
            let mut gzip = Vec::new();
            fs::File::open(&path)?.take(MAX_GZIP as u64 + 1).read_to_end(&mut gzip)?;
            if let Ok(report) = ReportEnvelope::decode(&gzip)
                && diagnostic(&report)
            {
                entries.push(Entry { id: id.to_string(), report, gzip, path });
            } else {
                fs::remove_file(path)?;
            }
        }
        Ok(entries)
    }
}

fn timestamp(path: &Path) -> Option<u128> {
    let stem = path.file_name()?.to_str()?.strip_suffix(".gz")?;
    let id = stem.parse::<u128>().ok()?;
    (stem == id.to_string()).then_some(id)
}

fn diagnostic(report: &ReportEnvelope) -> bool {
    if report.platform != Platform::Android || report.feedback.is_some() {
        return false;
    }
    let diagnostic: Vec<_> = report
        .files
        .iter()
        .map(|file| file.name.as_str())
        .filter(|name| !matches!(*name, "verso.log" | "verso.log.old"))
        .collect();
    match (report.kind, diagnostic.as_slice()) {
        (ReportKind::Crash, ["exit.json", "tombstone.pb"]) => report
            .files
            .iter()
            .find(|f| f.name == "tombstone.pb")
            .and_then(|f| f.tombstone_bytes().ok())
            .is_some_and(|raw| super::tombstone::valid_filtered(&raw)),
        (ReportKind::Crash, ["crash.txt"] | ["exit.json"])
        | (ReportKind::Panic, ["panic.txt"])
        | (ReportKind::Anr, ["exit.json"] | ["exit.json", "anr.txt"]) => true,
        (ReportKind::Oom, ["exit.json"]) => report.files.len() == 1,
        _ => false,
    }
}
