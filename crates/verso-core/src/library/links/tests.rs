use super::*;
use crate::library::audiobook::AudioBookMeta;
use crate::library::selection_tests;

/// Registers audio files as books while it lives.
fn store() -> (tempfile::TempDir, Store) {
    let dir = tempfile::tempdir().unwrap();
    let config = crate::config::CoreConfig { allow_audio: true, ..(*Store::at(dir.path().into()).config()).clone() };
    let paths = std::sync::Arc::new(crate::store::test_paths(dir.path().into()));
    let store = Store::new(paths, crate::config::SharedConfig::new(config), None);
    (dir, store)
}

fn book(path: &str, title: &str, author: &str) -> Book {
    let mut book = selection_tests::book(1);
    book.path = path.into();
    book.id = path.trim_start_matches('/').to_owned();
    book.metadata.title = title.into();
    book.metadata.authors = author.into();
    book.metadata.audio_version = crate::library::epub::READALOUD_VERSION;
    book
}
fn with(mut book: Book, edit: impl FnOnce(&mut crate::library::Metadata)) -> Book {
    edit(&mut book.metadata);
    book
}
fn index(books: &[Book]) -> LibraryIndex {
    LibraryIndex { books: books.to_vec(), ..Default::default() }
}
/// The ids `auto_link` pairs in a new library of `books`.
fn linked(books: &[Book]) -> Vec<(String, String)> {
    let (_dir, store) = store();
    let added = store.auto_link(&mut Matcher::default(), &index(books), store.book_saves()).unwrap();
    assert_eq!(store.book_links().unwrap().all(), added);
    added.into_iter().map(|link| (link.ebook_id, link.audio_id)).collect()
}
/// How sure `Matcher` is of the two, asked from both sides.
fn confidence(a: &Book, b: &Book) -> Confidence {
    let mut matcher = Matcher::default();
    matcher.sync(&index(&[a.clone(), b.clone()]));
    let [ab, ba] = [&a.id, &b.id].map(|id| matcher.ranked(&Links::default(), id)[0].confidence);
    assert_eq!(ab, ba);
    ab
}

#[test]
fn metadata_says_how_sure_a_match_is() {
    let (_dir, _store) = store();
    let ebook = |title, author| book("/books/a.epub", title, author);
    let audio = |title, author| book("/audio/b.m4b", title, author);
    use Confidence::*;
    let language = |book, tag: &str| with(book, |m| m.language = tag.into());
    let number = |book, n: &str| with(book, |m| m.series_index = n.into());
    let identifier = |book, id: &str| with(book, |m| m.identifier = id.into());
    let folder = |path: &str, title| {
        let mut book = book(path, title, "");
        book.audio = Some(Box::new(AudioBookMeta::default()));
        book
    };
    let dune = || ebook("Dune", "Frank Herbert");
    for (what, a, b, expected) in [
        ("same title and author", dune(), audio("Dune (Unabridged)", "Herbert, Frank"), Certain),
        ("subtitle in one", dune(), audio("Dune: A Novel", "Frank Herbert"), Certain),
        (
            "other subtitles",
            ebook("Mistborn: The Final Empire", "B S"),
            audio("Mistborn: The Hero of Ages", "B S"),
            Unlikely,
        ),
        ("other author", dune(), audio("Dune", "Brian Aldiss"), Unlikely),
        ("no author", dune(), audio("Dune", ""), Likely),
        (
            "similar title",
            ebook("The Sorcerer's Stones", "J. Rowling"),
            audio("The Sorcerers Stone", "Joanne Rowling"),
            Likely,
        ),
        (
            "ISBN",
            identifier(ebook("Dune", ""), "urn:isbn:0-441-17271-7"),
            identifier(audio("Der Wüstenplanet", ""), "9780441172719"),
            Certain,
        ),
        ("junk identifier", identifier(ebook("A", ""), "none"), identifier(audio("B", ""), "none"), Unlikely),
        ("same folder", book("/b/dune.epub", "Dune", ""), book("/b/dune.m4b", "Dune", ""), Certain),
        ("its folder of tracks", book("/b/Dune/dune.epub", "Dune", "X Y"), folder("/b/Dune", "Dune"), Certain),
        ("other language", language(dune(), "en-US"), language(audio("Dune", "Frank Herbert"), "deu"), Unlikely),
        ("language by name", language(dune(), "en"), language(audio("Dune", "Frank Herbert"), "English"), Certain),
        ("language unknown", language(dune(), "en"), language(audio("Dune", "Frank Herbert"), "und"), Certain),
        ("other series number", number(dune(), "1"), number(audio("Dune", "Frank Herbert"), "2.0"), Unlikely),
        ("other book", ebook("Dune, Book 1", "F H"), audio("Dune, Book 2", "F H"), Unlikely),
        ("other volume", ebook("Dune Vol. I", "F H"), audio("Dune Vol. 2", "F H"), Unlikely),
        ("a number in one", dune(), audio("Dune II", "Frank Herbert"), Unlikely),
        ("a first in one", dune(), audio("Dune: Part One", "Frank Herbert"), Likely),
        (
            "a number the series has",
            number(ebook("Edgedancer", "B S"), "2"),
            audio("Edgedancer, Book 2", "B S"),
            Certain,
        ),
        (
            "an ISBN of another language",
            language(identifier(dune(), "9780441172719"), "en"),
            language(identifier(audio("Dune", ""), "9780441172719"), "fr"),
            Unlikely,
        ),
    ] {
        assert_eq!(confidence(&a, &b), expected, "{what}");
    }
}

#[test]
fn only_books_that_fit_no_third_one_are_linked_by_themselves() {
    let (_dir, _store) = store();
    let (ebook, audio) = (book("/a.epub", "Dune", "Frank Herbert"), book("/a.m4b", "Dune", "Frank Herbert"));
    let pair = vec![("a.epub".to_owned(), "a.m4b".to_owned())];
    let other = book("/b.m4b", "Emma", "Jane Austen");
    assert_eq!(linked(&[ebook.clone(), audio.clone(), other]), pair);
    let twin = |path| book(path, "Dune", "Frank Herbert");
    assert_eq!(linked(&[ebook.clone(), audio.clone(), twin("/b.m4b")]), []);
    assert_eq!(linked(&[ebook.clone(), audio.clone(), twin("/b.epub")]), []);
    // A readaloud and a comic take no part, so they make no tie either.
    let readaloud = with(twin("/r.epub"), |m| m.has_readaloud = true);
    assert_eq!(linked(&[ebook.clone(), audio.clone(), readaloud, twin("/c.cbz")]), pair);
    // Nor does a book that is missing or not read yet.
    let missing = Book { available: false, ..twin("/m.epub") };
    let pending = Book { metadata_pending: true, ..twin("/p.epub") };
    assert_eq!(linked(&[ebook, audio, missing, pending]), pair);
}

#[test]
fn a_pass_runs_again_only_after_a_compared_field_changed() {
    let (dir, store) = store();
    // An EPUB from before overlays were looked for may be a readaloud.
    let unchecked = with(book("/a.epub", "Dune", "F H"), |m| m.audio_version = 0);
    let mut library = index(&[unchecked, book("/a.m4b", "Dune", "F H")]);
    let mut matcher = Matcher::default();
    let mut pass = |library: &LibraryIndex| store.auto_link(&mut matcher, library, store.book_saves()).unwrap().len();
    assert_eq!(pass(&library), 0);
    library.books[0].metadata.audio_version = crate::library::epub::READALOUD_VERSION;
    assert_eq!(pass(&library), 1);
    std::fs::remove_file(dir.path().join(FILE)).unwrap();
    library.books[1].cover = crate::library::Cover::Ready("key".into());
    assert_eq!(pass(&library), 0);
}

#[test]
fn refused_pairs_stay_apart_until_linked_by_hand() {
    let (_dir, store) = store();
    let books = [
        book("/a.epub", "Dune", "Frank Herbert"),
        book("/a.m4b", "Dune", "Frank Herbert"),
        book("/c/b.m4b", "Dune", ""),
    ];
    let library = index(&books);
    let now = store.book_saves();
    let auto = || store.auto_link(&mut Matcher::default(), &library, now).unwrap().len();
    let suggested = |id: &str| -> Vec<String> {
        let mut matcher = Matcher::default();
        matcher.sync(&library);
        matcher.suggestions(&store.book_links().unwrap(), id).into_iter().map(|c| c.id).collect()
    };
    assert_eq!(suggested("a.epub"), ["a.m4b", "c/b.m4b"], "best first");
    assert_eq!(auto(), 1);
    assert_eq!(suggested("a.epub"), [""; 0], "it has its partner");
    assert_eq!(suggested("c/b.m4b"), [""; 0], "and so is nobody else's");
    let link = store.unlink_book("a.m4b").unwrap().unwrap();
    assert_eq!((link.partner("a.m4b"), link.source), ("a.epub", LinkSource::Auto));
    assert_eq!((auto(), suggested("a.epub")), (0, vec!["c/b.m4b".into()]));
    store.dismiss_link("a.epub", "c/b.m4b").unwrap();
    assert_eq!((suggested("a.epub"), suggested("c/b.m4b")), (vec![], vec![]));
    // The user may still choose either; the other half of the old pair is free.
    store.link_books(&books[2], &books[0], now).unwrap();
    let replaced = store.link_books(&books[0], &books[1], now).unwrap();
    assert_eq!(replaced.iter().map(|l| l.audio_id.as_str()).collect::<Vec<_>>(), ["c/b.m4b"]);
    let links = store.book_links().unwrap();
    assert_eq!((links.all().len(), links.of("c/b.m4b")), (1, None));
    assert_eq!(links.of("a.epub").unwrap().source, LinkSource::Manual);
    store.dismiss_link("a.epub", "a.m4b").unwrap();
    assert_eq!(store.book_links().unwrap(), links, "a late answer doesn't refuse a linked pair");
    assert_eq!(store.link_books(&books[1], &books[2], now), Err(LinkError::NotAPair));
}

#[test]
fn a_deleted_book_loses_its_link_and_a_missing_one_keeps_it() {
    let (_dir, store) = store();
    let mut books = [
        book("/a.epub", "Dune", "Frank Herbert"),
        book("/a.m4b", "Dune", "Frank Herbert"),
        book("/b.m4b", "Dune", "Frank Herbert"),
    ];
    let before = store.book_saves();
    store.link_books(&books[0], &books[1], before).unwrap();
    store.dismiss_link("a.epub", "b.m4b").unwrap();
    let ranked = |books: &[Book], id: &str| {
        let mut matcher = Matcher::default();
        matcher.sync(&index(books));
        matcher.ranked(&store.book_links().unwrap(), id).len()
    };
    books[1].available = false;
    assert_eq!(store.auto_link(&mut Matcher::default(), &index(&books), before), Ok(vec![]));
    assert_eq!(ranked(&books, "a.epub"), 0);
    // Its entry gone for good, the link stays but no longer holds the partner.
    let without = [books[0].clone(), books[2].clone()];
    assert_eq!(store.auto_link(&mut Matcher::default(), &index(&without), before), Ok(vec![]));
    assert_eq!((store.book_links().unwrap().all().len(), ranked(&without, "a.epub")), (1, 1));

    store.remove_books(["a.epub"]).unwrap();
    assert_eq!(store.book_links().unwrap(), Links::default());
    // What was asked before the deletion comes too late.
    assert_eq!(store.link_books(&books[0], &books[1], before), Err(LinkError::Removed));
    books[1].available = true;
    assert_eq!(store.auto_link(&mut Matcher::default(), &index(&books[..2]), before), Ok(vec![]));
    assert_eq!(store.link_books(&books[0], &books[1], store.book_saves()), Ok(vec![]));
}

#[test]
fn a_bad_file_never_loses_links_silently() {
    let (dir, store) = store();
    let (path, bad) = (dir.path().join(FILE), dir.path().join("book-links.json.bad"));
    let good = r#"{"ebook_id":"a","audio_id":"b","source":"auto","created_at":5}"#;
    let file = |version: u32, links: &str| format!(r#"{{"version":{version},"links":[{links}],"dismissed":[]}}"#);
    // Refused and left alone.
    for refused in [file(2, good), " ".repeat(MAX_BYTES as usize + 1)] {
        std::fs::write(&path, &refused).unwrap();
        assert!(store.book_links().is_err() && store.dismiss_link("x", "y").is_err());
        store.remove_books(["a"]).unwrap();
        assert!(std::fs::read_to_string(&path).unwrap() == refused && !bad.exists());
    }
    // What makes sense is kept; the file is set aside by the first change.
    let second = good.replace(r#""a""#, r#""c""#);
    let unknown = good.replace(r#""a""#, r#""d""#).replace(r#""b""#, r#""e""#).replace("auto", "storyteller");
    for (text, kept) in [("{".to_owned(), 0), (file(1, &format!("{good},{second},7,{unknown}")), 2)] {
        std::fs::write(&path, &text).unwrap();
        assert_eq!(store.book_links().unwrap().all().len(), kept);
        assert!(!bad.exists(), "reading changes nothing");
        store.dismiss_link("x", "y").unwrap();
        assert_eq!(std::fs::read_to_string(&bad).unwrap(), text);
        std::fs::remove_file(&bad).unwrap();
        let links = store.book_links().unwrap();
        assert_eq!((links.all().len(), links.dismissed.len()), (kept, 1));
        assert!(links.of("d").is_none_or(|link| link.source == LinkSource::Manual));
    }
    // A change that wouldn't fit fails and changes nothing.
    let long = "x".repeat(MAX_BYTES as usize);
    let before = std::fs::read(&path).unwrap();
    assert!(store.dismiss_link(&long, "y").is_err());
    assert_eq!(std::fs::read(&path).unwrap(), before);
}

/// `cargo test -p verso-core --features audio --release matches_a_large -- --ignored --nocapture`
#[test]
#[ignore]
fn matches_a_large_library() {
    let (_dir, store) = store();
    let title = |i: usize| format!("The {} of {}: A Tale of the {}", i * 7919, i % 97, i % 13);
    let author = |i: usize| format!("Author{} Surname{}", i % 50, i % 5);
    let books: Vec<Book> = (0..5_000)
        .flat_map(|i| ["epub", "m4b"].map(|ext| book(&format!("/{i}.{ext}"), &title(i), &author(i))))
        .collect();
    let (library, mut matcher) = (index(&books), Matcher::default());
    for what in ["first pass", "unchanged"] {
        let started = std::time::Instant::now();
        let added = store.auto_link(&mut matcher, &library, 0).unwrap().len();
        println!("{what}: {added} links of {} books in {:?}", books.len(), started.elapsed());
    }
    let started = std::time::Instant::now();
    let ranked = matcher.ranked(&Links::default(), "7.epub").len();
    println!("one book: {ranked} ranked in {:?}", started.elapsed());
}
