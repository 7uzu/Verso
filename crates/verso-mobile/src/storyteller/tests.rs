//! Host tests for the Storyteller object against a local server: logins, one
//! answer per request, and a download into the library. What the client and the
//! downloads refuse is tested in the core.

use std::time::{Duration, Instant};

use verso_core::net::test_server::{Reply as Serve, Request as Served, Server};

use super::*;
use crate::app::{App, AppConfig, NetworkLink};
use crate::credentials::tests::{FakeCipher, next_event};
use crate::library::tests::TestWaker;

const UUID: &str = "0b9f2a51-6c1e-4b7e-9d0a-3f1c2e4d5a6b";
const EPUB: &[u8] = include_bytes!("../../../verso/tests/fixtures/reader.epub");
const TOKEN: &str = "st_secret-token";
const PASSWORD: &str = "correct horse";

fn answers(request: &Served) -> Serve {
    if request.path == "/api/v2/token" {
        let right = request.param("password").as_deref() == Some(PASSWORD);
        let token = format!(r#"{{"access_token": "{TOKEN}", "token_type": "bearer"}}"#);
        return if right { Serve::Ok(token.into()) } else { Serve::Status(401) };
    }
    if request.authorization != format!("Bearer {TOKEN}") {
        return Serve::Status(401);
    }
    match request.path.split('?').next().unwrap() {
        "/api/v2/books" => Serve::Ok(
            format!(r#"[{{"uuid": "{UUID}", "title": "Reader", "ebook": {{"filepath": "/r.epub", "fileSize": 5}}}}]"#)
                .into(),
        ),
        "/api/v2/server/public" => Serve::Ok(br#"{"id": "server-7"}"#.to_vec()),
        path if path.ends_with("/files") => Serve::Ok(EPUB.to_vec()),
        path if path.ends_with("/cover") => Serve::Ok(b"\x89PNG\r\n\x1a\n".to_vec()),
        _ => Serve::Status(404),
    }
}

struct Bench {
    server: Server,
    dir: tempfile::TempDir,
    cipher: Arc<FakeCipher>,
    app: Arc<App>,
    storyteller: Arc<Storyteller>,
}

fn open(dir: &tempfile::TempDir, cipher: &Arc<FakeCipher>) -> (Arc<App>, Arc<Storyteller>) {
    let folder = |name: &str| dir.path().join(name).display().to_string();
    let app = App::new(AppConfig { files_dir: folder("files"), cache_dir: folder("cache") }, TestWaker::new()).unwrap();
    assert_eq!(app.storyteller().err(), Some(MobileError::NotReady), "no login was read yet");
    let credentials = app.open_credentials(folder("no_backup"), cipher.clone()).unwrap();
    next_event(&credentials);
    app.set_network_link(NetworkLink::Connected).unwrap();
    let storyteller = app.storyteller().unwrap();
    (app, storyteller)
}

impl Bench {
    fn new() -> Self {
        let (dir, cipher) = (tempfile::tempdir().unwrap(), FakeCipher::new());
        let (app, storyteller) = open(&dir, &cipher);
        Self { server: Server::answering(answers), dir, cipher, app, storyteller }
    }

    /// The first event that `find` takes.
    fn event<T>(&self, mut find: impl FnMut(StorytellerEvent) -> Option<T>) -> T {
        let deadline = Instant::now() + Duration::from_secs(10);
        loop {
            if let Some(found) = self.storyteller.drain().unwrap().into_iter().find_map(&mut find) {
                return found;
            }
            assert!(Instant::now() < deadline, "timed out waiting for a Storyteller event");
            std::thread::sleep(Duration::from_millis(5));
        }
    }

    fn answered(&self, id: Result<u64, MobileError>) -> Option<StorytellerProblem> {
        let id = id.unwrap();
        self.event(|event| match event {
            StorytellerEvent::Answered { request_id, problem } if request_id == id => Some(problem),
            _ => None,
        })
    }

    fn sign_in(&self, address: &str, password: &str) -> Option<StorytellerProblem> {
        self.answered(self.storyteller.sign_in(address.into(), " alice ".into(), password.into()))
    }

    fn setup(&self) -> (String, bool) {
        let StorytellerSetup { address, signed_in } = self.storyteller.setup().unwrap();
        (address, signed_in)
    }

    fn file(&self, name: &str) -> Vec<u8> {
        std::fs::read(self.dir.path().join(name)).unwrap_or_default()
    }
}

#[test]
fn a_login_is_kept_sealed_for_its_server_and_never_in_the_settings() {
    let mut bench = Bench::new();
    let address = bench.server.base.clone();
    for (typed, problem) in [
        ("", StorytellerProblem::NoAddress),
        ("books.test", StorytellerProblem::AddressScheme),
        ("https://me:pw@books.test", StorytellerProblem::AddressHasLogin),
    ] {
        assert_eq!(bench.sign_in(typed, PASSWORD), Some(problem), "{typed}");
    }
    assert_eq!(bench.sign_in(&address, ""), Some(StorytellerProblem::BadLogin));
    assert_eq!(bench.server.paths(), [""; 0]);
    assert_eq!(bench.sign_in(&address, "wrong"), Some(StorytellerProblem::LoginRejected));
    let test = |bench: &Bench| bench.answered(bench.storyteller.test_connection());
    assert_eq!((test(&bench), bench.setup()), (Some(StorytellerProblem::SignedOut), (String::new(), false)));

    assert_eq!(bench.sign_in(&format!("{address}/"), PASSWORD), None);
    assert_eq!((test(&bench), bench.setup()), (None, (address.clone(), true)));

    // A login that doesn't work leaves the old one.
    let token = bench.storyteller.sign_in_with_token(address.clone(), "st_other".into());
    assert_eq!(bench.answered(token), Some(StorytellerProblem::LoginRejected));
    // One that can't be saved, too.
    bench.cipher.set_down(true);
    let local = address.replace("127.0.0.1", "localhost");
    let token = bench.storyteller.sign_in_with_token(local.clone(), TOKEN.into());
    assert_eq!(bench.answered(token), Some(StorytellerProblem::Storage));
    bench.cipher.set_down(false);
    assert_eq!((test(&bench), bench.setup()), (None, (address.clone(), true)));

    let secrets = bench.file("no_backup/secrets.bin");
    assert!(!secrets.is_empty() && !secrets.windows(TOKEN.len()).any(|w| w == TOKEN.as_bytes()), "sealed");
    for name in ["files/verso/settings.json", "files/verso/verso.log"] {
        let text = String::from_utf8(bench.file(name)).unwrap();
        for secret in [TOKEN, PASSWORD, "alice", "st_other"] {
            assert!(!text.contains(secret), "{secret} in {name}");
        }
    }
    let settings = String::from_utf8(bench.file("files/verso/settings.json")).unwrap();
    assert!(settings.contains(&format!("\"storyteller_address\":\"{address}\"")), "{settings}");

    // Signed in after a restart, but not to an address that came otherwise.
    (bench.app, bench.storyteller) = open(&bench.dir, &bench.cipher);
    assert_eq!((test(&bench), bench.setup()), (None, (address.clone(), true)));
    bench.storyteller.session.settings.update(|file| file.storyteller_address = local.clone()).unwrap();
    let asked = bench.server.paths().len();
    assert_eq!((test(&bench), bench.setup()), (Some(StorytellerProblem::SignedOut), (local, false)));
    assert_eq!(bench.server.paths().len(), asked);

    bench.storyteller.session.settings.update(|file| file.storyteller_address = address.clone()).unwrap();
    assert_eq!(bench.answered(bench.storyteller.sign_out()), None);
    assert_eq!(bench.setup(), (address, false));
    (bench.app, bench.storyteller) = open(&bench.dir, &bench.cipher);
    assert!(!bench.setup().1, "for good");
}

#[test]
fn every_request_is_answered_and_a_download_reaches_the_library() {
    let bench = Bench::new();
    bench.app.library().unwrap();
    let request = StorytellerRequest {
        book_uuid: UUID.into(),
        edition: StorytellerEdition::Ebook,
        title: "Reader".into(),
        author: "Verso".into(),
        size: Some(EPUB.len() as u64),
    };
    let signed_out = bench.storyteller.download(request.clone());
    assert!(matches!(signed_out, Err(MobileError::InvalidInput { .. })), "{signed_out:?}");

    // Sent at once, each is answered, in order.
    let storyteller = &bench.storyteller;
    let ids = [
        storyteller.fetch_catalog(),
        storyteller.sign_in_with_token(bench.server.base.clone(), format!(" {TOKEN}\n")),
        storyteller.fetch_catalog(),
        storyteller.test_connection(),
    ]
    .map(Result::unwrap);
    let mut answers = Vec::new();
    bench.event(|event| {
        answers.push(match event {
            StorytellerEvent::Answered { request_id, problem } => (request_id, problem, 0),
            StorytellerEvent::Catalog { request_id, books } => (request_id, None, books.len()),
            StorytellerEvent::CatalogFailed { request_id, problem } => (request_id, Some(problem), 0),
            _ => return None,
        });
        (answers.len() == ids.len()).then_some(())
    });
    let expected = [(ids[0], Some(StorytellerProblem::SignedOut), 0), (ids[1], None, 0), (ids[2], None, 1)];
    assert_eq!(answers[..3], expected);
    assert_eq!(answers[3], (ids[3], None, 0));

    let cover = bench.storyteller.fetch_cover(UUID.into(), false, 300).unwrap();
    let image = bench.event(|event| match event {
        StorytellerEvent::Cover { request_id, image } if request_id == cover => Some(image),
        _ => None,
    });
    assert!(image.starts_with(b"\x89PNG"));

    let id = bench.storyteller.download(request).unwrap().unwrap();
    let mut book_id = None;
    let left = bench.event(|event| {
        match event {
            StorytellerEvent::Downloaded { download_id, book_id: added } => {
                assert_eq!(download_id, id);
                book_id = added;
            }
            StorytellerEvent::DownloadFailed { problem, .. } => panic!("{problem:?}"),
            StorytellerEvent::Downloads { downloads } if book_id.is_some() => return Some(downloads),
            _ => {}
        }
        None
    });
    assert_eq!(left, []);
    let worker = bench.app.store.running_library_worker().unwrap();
    let index = worker.current();
    let book = index.books.iter().find(|book| Some(&book.id) == book_id.as_ref()).unwrap();
    assert_eq!(book.storyteller.as_ref().unwrap().server_id, "server-7");
    assert!(book.path.starts_with(bench.app.paths.imports.as_ref().unwrap().join("storyteller")));
}

#[test]
fn covers_waiting_for_a_server_that_is_down_fail_with_the_first() {
    let bench = Bench::new();
    assert_eq!(bench.sign_in(&bench.server.base, PASSWORD), None);
    let session = bench.storyteller.session.clone();
    // Nothing listens there any more.
    let address = {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        format!("http://{}", listener.local_addr().unwrap())
    };
    session.settings.update(|file| file.storyteller_address = address.clone()).unwrap();
    session.secrets.update(|secrets| secrets.storyteller.address = address).unwrap();
    let asked = Arc::new(AtomicU64::new(2));
    let mut covers = Covers { session, asked, client: None, down: (0, StorytellerProblem::Offline) };
    let mut fetch = |request_id| {
        covers.fetch(&CoverJob { request_id, book_uuid: UUID.into(), audiobook: false, size: 0 }).unwrap_err()
    };
    assert_eq!(fetch(1), StorytellerProblem::Unreachable);
    bench.app.set_network_link(NetworkLink::Off).unwrap();
    assert_eq!(fetch(2), StorytellerProblem::Unreachable, "not asked again");
    assert_eq!(fetch(3), StorytellerProblem::Offline, "a later one is");
}
