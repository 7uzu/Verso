//! Exercise the exported API against a real queue, cipher and loopback server.

use super::*;
use crate::{
    App, NetworkLink,
    credentials::tests::FakeCipher,
    library::tests::{TestWaker, test_app},
};
use std::{
    fs,
    time::{Duration, Instant},
};
use verso_core::{
    net::test_server::{Gate, Reply, Server},
    report::{Attachment, Redactor, ReportEnvelope},
};

fn open(app: &App, url: String) -> Arc<Reports> {
    app.reports(ReportDevice {
        build_id: "build".into(),
        model: "device".into(),
        os: "15".into(),
        abi: "arm64".into(),
        low_ram: false,
        debug_url: Some(url),
    })
    .unwrap()
}

fn until(mut f: impl FnMut() -> bool) {
    let deadline = Instant::now() + Duration::from_secs(10);
    while !f() {
        assert!(Instant::now() < deadline, "worker timeout");
        std::thread::sleep(Duration::from_millis(2));
    }
}

fn events(reports: &Reports, count: usize) -> Vec<ReportsEvent> {
    let mut received = Vec::new();
    until(|| {
        received.extend(reports.drain().unwrap());
        received.len() >= count
    });
    received
}

fn ready(app: &App) {
    app.links.restore();
    load_credentials(app);
}

fn load_credentials(app: &App) {
    let credentials =
        app.open_credentials(app.paths.data.join("secrets").display().to_string(), FakeCipher::new()).unwrap();
    until(|| !credentials.drain().unwrap().is_empty());
}

fn enable(app: &App) {
    let mut settings = app.settings().unwrap();
    settings.crash_reports = true;
    app.update_settings(settings).unwrap();
}

fn barrier(reports: &Reports) {
    let id = reports.preview_feedback().unwrap();
    assert!(
        matches!(events(reports, 1).as_slice(), [ReportsEvent::Preview { request_id, files: Some(_) }] if *request_id == id)
    );
}

#[test]
fn readiness_resumes_ingestion_and_feedback_sends_the_exact_preview() {
    let server = Server::start(vec![("/report", Reply::Status(202))]);
    let waker = TestWaker::new();
    let (_dir, app) = test_app(waker.clone());
    let data = &app.paths.data;
    let queue = queue::Queue(data.join("reports/queue"));
    let reports = open(&app, server.url("/report"));
    let secret = "private-key";
    let folder = "Secret Folder";
    fs::write(
        data.join("linked.json"),
        r#"{"version":1,"next":0,"folders":[{"uri":"content://u","authority":"u","label":"Secret Folder"}],"routes":{}}"#,
    ).unwrap();
    let raw = format!("{secret} {folder}");
    for file in ["verso.log", "verso.log.old"] {
        fs::write(data.join(file), &raw).unwrap();
    }
    let id = reports.ingest_exit(ExitReport::Crash { exit_json: raw.clone(), tombstone: None }).unwrap();
    reports.flush_if_enabled().unwrap();
    reports.preview_feedback().unwrap();
    assert!(matches!(events(&reports, 1).as_slice(), [ReportsEvent::Preview { files: None, .. }]));
    assert!(!queue.0.exists());

    let cipher = FakeCipher::new();
    let dir = data.join("secrets");
    let store = SecretStore::new(dir.clone(), cipher.clone(), Arc::new(SavedSettings::load(app.paths.clone())));
    store
        .update(|s| {
            s.deepl_key = Some(secret.into());
            s.sync.username = "redacted".into();
        })
        .unwrap();
    cipher.set_down(true);
    let credentials = app.open_credentials(dir.display().to_string(), cipher.clone()).unwrap();
    until(|| !credentials.drain().unwrap().is_empty());
    app.library().unwrap();
    until(|| app.links.folders().is_ok());
    reports.drain().unwrap();
    reports.preview_feedback().unwrap();
    assert!(matches!(events(&reports, 1).as_slice(), [ReportsEvent::Preview { files: None, .. }]));
    assert!(!queue.0.exists());
    cipher.set_down(false);
    waker.take();
    let _reopened = app.open_credentials(dir.display().to_string(), cipher).unwrap();
    waker.wait_for(dirty::REPORTS);
    assert!(
        matches!(events(&reports, 1).as_slice(), [ReportsEvent::Ingested { request_id, saved: true }] if *request_id == id)
    );
    until(|| reports.pending_prompt().unwrap().is_some());
    let queued = queue.list(queue::now()).unwrap();
    assert_eq!(queued.len(), 1);
    let attachments = &queued[0].report.files;
    assert_eq!(
        attachments.iter().map(|f| f.name.as_str()).collect::<Vec<_>>(),
        ["exit.json", "verso.log", "verso.log.old"]
    );
    for file in attachments {
        assert!(!file.content.contains(secret) && !file.content.contains(folder));
    }
    app.set_network_link(NetworkLink::Connected).unwrap();
    let preview = reports.preview_feedback().unwrap();
    let replies = events(&reports, 1);
    let [ReportsEvent::Preview { files: Some(files), .. }] = replies.as_slice() else { panic!("missing preview") };
    assert_eq!(files.len(), 2);
    assert!(server.paths().is_empty());
    fs::write(data.join("verso.log"), "after preview").unwrap();
    let first = reports.send_feedback("message".into(), None, true, Some(preview)).unwrap();
    let second = reports.send_feedback("second".into(), None, false, None).unwrap();
    let replies = events(&reports, 2);
    for (event, id) in replies.iter().zip([first, second]) {
        assert!(matches!(event, ReportsEvent::Sent { request_id, success: true } if *request_id == id));
    }
    let sent = ReportEnvelope::decode(&server.request(0).body_bytes).unwrap();
    assert_eq!(sent.files.len(), 2);
    for (file, shown) in sent.files.iter().zip(files) {
        assert_eq!(file.name, shown.name);
        assert_eq!(&file.content, shown.text.as_ref().unwrap());
        assert!(!file.content.contains(secret) && !file.content.contains(folder));
    }
    assert!(ReportEnvelope::decode(&server.request(1).body_bytes).unwrap().files.is_empty());
}

#[test]
fn feedback_without_logs_only_needs_network_even_before_loading_credentials_or_links() {
    let server = Server::start(vec![("/report", Reply::Status(202))]);
    let (_dir, app) = test_app(TestWaker::new());
    let reports = open(&app, server.url("/report"));
    reports.send_feedback("offline".into(), None, false, None).unwrap();
    assert!(matches!(events(&reports, 1).as_slice(), [ReportsEvent::Sent { success: false, .. }]));
    app.set_network_link(NetworkLink::Connected).unwrap();
    reports.send_feedback("with logs".into(), None, true, None).unwrap();
    reports.send_feedback("without logs".into(), None, false, None).unwrap();
    assert!(matches!(
        events(&reports, 2).as_slice(),
        [ReportsEvent::Sent { success: false, .. }, ReportsEvent::Sent { success: true, .. }]
    ));
    assert_eq!(server.paths(), ["/report"]);
    let sent = ReportEnvelope::decode(&server.request(0).body_bytes).unwrap();
    assert_eq!(sent.feedback.unwrap().message, "without logs");
    assert!(sent.files.is_empty());
}

#[test]
fn lost_credentials_block_diagnostics_until_replaced() {
    let server = Server::start(vec![("/report", Reply::Status(202))]);
    let waker = TestWaker::new();
    let (_dir, app) = test_app(waker.clone());
    let dir = app.paths.data.join("secrets");
    let old = SecretStore::new(dir.clone(), FakeCipher::new(), Arc::new(SavedSettings::load(app.paths.clone())));
    old.update(|s| s.deepl_key = Some("old-key".into())).unwrap();
    let cipher = FakeCipher::new();
    cipher.replace_key();
    let credentials = app.open_credentials(dir.display().to_string(), cipher).unwrap();
    until(|| !credentials.drain().unwrap().is_empty());
    app.links.restore();
    enable(&app);
    app.set_network_link(NetworkLink::Connected).unwrap();
    let reports = open(&app, server.url("/report"));
    reports.ingest_exit(ExitReport::Jvm { stack: "trace".into() }).unwrap();
    reports.flush_if_enabled().unwrap();
    reports.preview_feedback().unwrap();
    assert!(matches!(events(&reports, 1).as_slice(), [ReportsEvent::Preview { files: None, .. }]));
    assert!(server.paths().is_empty());

    waker.take();
    credentials.set_deepl_key("replacement".into()).unwrap();
    waker.wait_for(dirty::REPORTS);
    assert!(matches!(events(&reports, 1).as_slice(), [ReportsEvent::Ingested { saved: true, .. }]));
    barrier(&reports);
    assert_eq!(server.paths(), ["/report"]);
}

#[test]
fn restored_links_wake_an_already_unlocked_worker() {
    let waker = TestWaker::new();
    let (_dir, app) = test_app(waker.clone());
    load_credentials(&app);
    let reports = open(&app, String::new());
    reports.ingest_exit(ExitReport::Jvm { stack: "trace".into() }).unwrap();
    reports.preview_feedback().unwrap();
    assert!(matches!(events(&reports, 1).as_slice(), [ReportsEvent::Preview { files: None, .. }]));
    waker.take();
    app.library().unwrap();
    waker.wait_for(dirty::REPORTS);
    assert!(matches!(events(&reports, 1).as_slice(), [ReportsEvent::Ingested { saved: true, .. }]));
}

#[test]
fn queue_bounds_corruption_prompt_identity_and_durable_receipts() {
    let (_dir, app) = test_app(TestWaker::new());
    ready(&app);
    let server = Server::start(vec![("/report", Reply::Status(202))]);
    let reports = open(&app, server.url("/report"));
    let queue = queue::Queue(app.paths.data.join("reports/queue"));
    fs::create_dir_all(queue.0.parent().unwrap()).unwrap();
    fs::write(&queue.0, "blocks writes").unwrap();
    reports.ingest_exit(ExitReport::Jvm { stack: "trace".into() }).unwrap();
    assert!(matches!(events(&reports, 1).as_slice(), [ReportsEvent::Ingested { saved: false, .. }]));
    fs::remove_file(&queue.0).unwrap();
    fs::write(app.paths.data.join("verso.log"), "private log").unwrap();
    reports.ingest_exit(ExitReport::Oom { exit_json: "oom".into() }).unwrap();
    assert!(matches!(events(&reports, 1).as_slice(), [ReportsEvent::Ingested { saved: true, .. }]));
    barrier(&reports);
    assert!(reports.pending_prompt().unwrap().is_none());
    let mut oom = queue.list(queue::now()).unwrap().pop().unwrap().report;
    assert_eq!(oom.files.len(), 1);
    assert_eq!(oom.files[0].name, "exit.json");
    oom.files.push(Attachment::text("verso.log", "private log".into()));
    assert!(queue.push(&oom.encode(&Redactor::default()).unwrap(), queue::now()).is_err());
    for n in 0..6 {
        reports.ingest_exit(ExitReport::Panic { stack: n.to_string() }).unwrap();
    }
    events(&reports, 6);
    barrier(&reports);
    let tmp = queue.0.join("1.gz.tmp");
    fs::write(&tmp, "unfinished").unwrap();
    let corrupt = queue.0.join(format!("{}.gz", queue::now()));
    fs::write(&corrupt, "invalid").unwrap();
    let items = queue.list(queue::now()).unwrap();
    assert!(!corrupt.exists() && tmp.exists());
    assert_eq!(items.iter().map(|i| i.report.files[0].content.as_str()).collect::<Vec<_>>(), ["5", "4", "3", "2", "1"]);
    let prompt = reports.pending_prompt().unwrap().unwrap();
    assert_eq!(prompt.id, items[0].id);
    assert_eq!(reports.pending_prompt_id().unwrap().as_ref(), Some(&prompt.id));
    app.set_network_link(NetworkLink::Connected).unwrap();
    reports.dismiss_pending(prompt.id.clone()).unwrap();
    reports.send_pending(prompt.id).unwrap();
    assert!(matches!(
        events(&reports, 2).as_slice(),
        [ReportsEvent::Dismissed { success: true, .. }, ReportsEvent::Sent { success: false, .. }]
    ));
    assert!(server.paths().is_empty());
    reports.send_pending(items[1].id.clone()).unwrap();
    assert!(matches!(events(&reports, 1).as_slice(), [ReportsEvent::Sent { success: true, .. }]));
    assert_eq!(server.request(0).body_bytes, items[1].gzip);
    assert!(queue.list(queue::now() + 7 * 86400 * 1_000_000_000).unwrap().is_empty());
}

#[test]
fn reconnect_and_http_retirement() {
    for status in [202, 400, 413, 415, 429, 507, 500, 0] {
        let server = Server::start(vec![("/report", Reply::Status(status))]);
        let (_dir, app) = test_app(TestWaker::new());
        ready(&app);
        let url = if status == 0 { "http://127.0.0.1:0/".into() } else { server.url("/report") };
        let reports = open(&app, url);
        reports.ingest_exit(ExitReport::Jvm { stack: "stack".into() }).unwrap();
        events(&reports, 1);
        barrier(&reports);
        assert!(reports.pending_prompt().unwrap().is_some());
        let queue = queue::Queue(app.paths.data.join("reports/queue"));
        let expired = queue.0.join("1.gz");
        fs::write(&expired, &queue.list(queue::now()).unwrap()[0].gzip).unwrap();
        enable(&app);
        barrier(&reports);
        assert!(!expired.exists());
        assert!(reports.pending_prompt().unwrap().is_none());
        assert!(server.paths().is_empty());
        app.set_network_link(NetworkLink::Connected).unwrap();
        barrier(&reports);
        if status != 0 {
            assert_eq!(server.paths(), ["/report"]);
        }
        assert_eq!(queue.list(queue::now()).unwrap().is_empty(), matches!(status, 202 | 400 | 413 | 415));
    }
}

#[test]
fn worker_loss_preserves_prior_outcomes_and_close_detaches_http() {
    let (_dir, app) = test_app(TestWaker::new());
    ready(&app);
    let gate = Gate::new();
    let server = Server::start(vec![("/report", Reply::Gated(vec![1, 2], 1, gate.clone()))]);
    let reports = open(&app, server.url("/report"));
    let stale = reports.preview_feedback().unwrap();
    reports.jobs.send(Job::Die).unwrap();
    assert!(matches!(events(&reports, 2).as_slice(), [ReportsEvent::Preview { .. }, ReportsEvent::WorkerGone]));
    assert!(matches!(reports.preview_feedback(), Err(MobileError::Closed)));
    let reopened = open(&app, server.url("/report"));
    app.set_network_link(NetworkLink::Connected).unwrap();
    fs::write(app.paths.data.join("verso.log"), "new log").unwrap();
    barrier(&reopened);
    reopened.send_feedback("hi".into(), None, true, Some(stale)).unwrap();
    assert!(matches!(events(&reopened, 1).as_slice(), [ReportsEvent::Sent { success: false, .. }]));
    assert!(server.paths().is_empty());
    reopened.send_feedback("hi".into(), None, false, None).unwrap();
    until(|| !server.paths().is_empty());
    let start = Instant::now();
    drop(reopened);
    drop(app);
    gate.open();
    assert!(start.elapsed() < Duration::from_secs(2));
}
