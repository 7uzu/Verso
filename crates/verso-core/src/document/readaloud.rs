//! A page keeps its own clipped geometry. The timeline survives layout
//! changes, but no rectangles or page numbers are kept on the document.
use super::{CreDocument, Position, TextLine, TextRange};
use crate::geom::Rect;

#[derive(Debug, Clone)]
pub struct ReadaloudCueGeometry {
    /// Multiple clips may point to the same element. Store its shape once.
    pub cues: Vec<usize>,
    pub rects: Vec<Rect>,
    pub lines: Vec<Option<TextLine>>,
}

#[derive(Debug)]
pub struct Target {
    pub range: TextRange,
    pub first_page: usize,
    pub last_page: usize,
}

impl CreDocument {
    pub fn resolve_id(&mut self, spine: usize, id: &str) -> Option<Target> {
        let found = self.epub().resolve_id(spine, id)?;
        Some(Target {
            range: TextRange { start: Position(found.start), end: Position(found.end) },
            first_page: found.first_page,
            last_page: found.last_page,
        })
    }

    /// The innermost EPUB `(spine, id)` around `position` or the first one
    /// after it, up to `last_spine`. `id` is empty when the spine item has no
    /// element id at or after `position`.
    pub fn nearest_epub_id(&mut self, position: &Position, last_spine: usize) -> Option<(usize, String)> {
        self.epub().nearest_id(&position.0, last_spine, &|_, _| true)
    }

    /// The first cue of the narrated element around `position`, else of the
    /// next one. Books have many ids without a clip: notes, pages, headings.
    pub(super) fn nearest_cue(&mut self, position: &Position) -> Option<usize> {
        let timeline = self.readaloud.clone()?;
        // The rest of the book isn't searched after the last narrated chapter.
        let last = timeline.cues.iter().map(|cue| cue.spine).max()?;
        let narrated = |spine: usize, id: &str| !timeline.indices(spine, id).is_empty();
        let (spine, id) = self.epub().nearest_id(&position.0, last, &narrated)?;
        timeline.indices(spine, &id).first().copied()
    }

    pub(super) fn cue_page(&mut self, index: usize) -> Option<usize> {
        let timeline = self.readaloud.clone()?;
        let cue = timeline.cues.get(index)?;
        Some(self.resolve_id(cue.spine, &cue.id)?.first_page)
    }

    pub fn id_geometry(&mut self, page: usize, spine: usize, id: &str) -> Option<(Vec<Rect>, Vec<Option<TextLine>>)> {
        if self.epub().id_geometry(page, spine, id)? == 0 {
            return None;
        }
        Some((self.selection_rects().ok()?, self.selection_lines()))
    }

    /// The narrated elements on `page`; None before the book has its timeline.
    pub(super) fn cue_rects(&mut self, page: usize) -> Option<Vec<ReadaloudCueGeometry>> {
        let timeline = self.readaloud.clone()?;
        // Duplicate IDs resolve to the same node. Each target has a unique
        // first cue, so even a long cue list is copied only once per page.
        let mut seen = std::collections::HashSet::new();
        let shapes = self
            .epub()
            .page_ids(page)
            .into_iter()
            .filter_map(|(spine, id)| {
                let cues = timeline.indices(spine, &id);
                if !seen.insert(*cues.first()?) {
                    return None;
                }
                let (rects, lines) = self.id_geometry(page, spine, &id)?;
                Some(ReadaloudCueGeometry { cues: cues.to_vec(), rects, lines })
            })
            .collect();
        Some(shapes)
    }
}

#[cfg(test)]
pub(super) fn checks(engine: &super::CreEngine, layout: &super::Layout) {
    use super::{Document, Layout, PageLayout, typography::Typography};
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("spoken.epub");
    let timeline = std::sync::Arc::new(crate::audio::smil::tests::fixture(&path));
    for two_pages in [false, true] {
        let layout = Layout { width: if two_pages { 1200 } else { 600 }, ..layout.clone() };
        let pages = PageLayout { two_pages, ..Default::default() };
        let mut doc = engine.open(&path, &layout, Some((&Typography::default(), &pages))).unwrap();
        assert_eq!(doc.two_pages(), two_pages);
        doc.readaloud = Some(timeline.clone());
        assert!(doc.resolve_id(0, "missing").is_none());
        let a = doc.resolve_id(0, "s1").unwrap();
        let b = doc.resolve_id(1, "s1").unwrap();
        assert_ne!(a.range, b.range);
        let whole = doc.resolve_id(1, "").unwrap();
        // IDs without a clip are passed over, also into the next chapter. A
        // chapter's own clip counts only after its sentences.
        for (spine, id, cue) in
            [(0, "s1", 0), (0, "intro", 0), (0, "note", 0), (0, "end", 1), (1, "", 1), (1, "note", 1), (1, "end", 2)]
        {
            let start = doc.resolve_id(spine, id).unwrap().range.start;
            assert_eq!(doc.nearest_cue(&start), Some(cue), "{spine} {id}");
        }
        assert!(whole.first_page <= b.first_page && whole.last_page >= b.last_page);
        doc.go_to_page(b.first_page);
        doc.draw(&mut vec![255; (layout.width * layout.height) as usize], layout.width as usize, false).unwrap();
        let cues = doc.cue_rects(b.first_page).unwrap();
        for index in [1, 2] {
            let mut shapes = cues.iter().filter(|g| g.cues.contains(&index));
            let shape = shapes.next().unwrap();
            assert!(shapes.next().is_none());
            assert!(!shape.rects.is_empty());
            assert_eq!(shape.lines.len(), shape.rects.len());
        }
    }
}
