//! The place its audiobook is at, offered in this book (`crate::handoff`).

use verso_core::audio::handoff::{Handoff, Spot, TextOutline, TextPlace};

use super::history::Leave;
use super::open::Job;
use super::types::{ReaderEvent, ReaderHandoff};
use super::{Phase, Session};
use crate::handoff::{Ask, Found, Step};

impl Session {
    fn outline(&self) -> TextOutline<'_> {
        TextOutline::new(&self.toc, self.text.as_deref(), &self.hidden, self.pages)
    }

    /// The page shown, as the audiobook can look for it. None before the first.
    pub(super) fn spot(&self) -> Option<Spot> {
        let page = self.shown.as_ref().filter(|page| page.generation == self.cache.generation)?;
        (self.phase == Phase::Open).then(|| self.outline().spot(page.number, self.page_offset(page), page.progress))
    }

    /// Everything a place is found by is there, and a page to compare it with.
    fn can_hand_off(&self) -> bool {
        self.laid_out()
            && self.jump == 0
            && !self.contents_pending
            && (self.fixed || self.text.is_some())
            && self.shown.as_ref().is_some_and(|page| page.generation == self.cache.generation)
    }

    pub(super) fn request_handoff(&mut self, request_id: u64, ask: Ask) {
        let replaced = self.handoff.ask(request_id, ask);
        self.no_handoff(replaced);
        self.step_handoff();
    }

    /// Takes the request under way as far as it goes now.
    pub(super) fn step_handoff(&mut self) {
        if self.phase == Phase::Ended {
            let left = self.handoff.end();
            return self.no_handoff(left);
        }
        if !self.can_hand_off() {
            return;
        }
        match self.handoff.step() {
            Some(Step::Look(request_id, ask)) => {
                let job = Job::Handoff { request_id, ask, used: self.last_used };
                if self.jobs.send(job).is_err() {
                    self.handoff_found(request_id, None);
                }
            }
            Some(Step::Decide(request_id, found)) => {
                let offer = self.offer(&found);
                self.offered = offer.is_some().then_some(found.spot);
                self.events.push(ReaderEvent::Handoff { request_id, offer });
            }
            None => {}
        }
    }

    pub(super) fn handoff_found(&mut self, request_id: u64, found: Option<Found>) {
        let without = self.handoff.found(request_id, found);
        if without.is_some() {
            self.offered = None;
        }
        self.no_handoff(without);
    }

    fn no_handoff(&mut self, request: Option<u64>) {
        self.events.extend(request.map(|request_id| ReaderEvent::Handoff { request_id, offer: None }));
    }

    fn offer(&self, found: &Found) -> Option<ReaderHandoff> {
        let (here, outline) = (self.spot()?, self.outline());
        let Handoff { place, matched, chapter, progress } = outline.find(&found.spot)?;
        let page = 10_000 / self.hidden.main_total(self.pages).clamp(1, 10_000) as u32;
        let same = outline.find(&here).is_some_and(|now| now.chapter == chapter);
        found.is_worth(matched, here.progress(), progress, page, same).then(|| ReaderHandoff {
            from: found.from.clone(),
            matched: matched.into(),
            chapter: chapter.map(|(_, name)| name).unwrap_or_default(),
            progress,
            label: self.page_numbering().point_label(place.page, place.offset),
        })
    }

    /// The layout may be another than the one it was offered in.
    pub(super) fn accept_handoff(&mut self) -> bool {
        if !self.laid_out() {
            return false;
        }
        let Some(found) = self.offered.take().and_then(|spot| self.outline().find(&spot)) else { return false };
        self.reader_moves(true);
        self.remember(Leave::Jump);
        let TextPlace { page, offset } = found.place;
        let Some(offset) = offset else { return self.go_to(page, 0, false) };
        // The engine finds the first page that starts at an offset or after
        // it. One page back, that is the page with the place on it, or the one
        // before: going on may repeat a few lines but skips none.
        let page_length = self.text.as_ref().map_or(0, |text| text.length / self.pages.max(1) as u64);
        let chapter =
            found.chapter.and_then(|(i, _)| self.text.as_ref()?.starts.get(&self.toc.get(i)?.position.0).copied());
        self.jump_to_offset(offset.saturating_sub(page_length).max(chapter.unwrap_or(0)));
        true
    }
}
