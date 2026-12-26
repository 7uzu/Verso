//! The place its ebook is at, offered in this audiobook (`crate::handoff`).

use verso_core::audio::handoff::{AudioOutline, Handoff, Spot};
use verso_core::store::audio::Track;

use super::open::Job;
use super::{AudioEvent, AudioHandoff, AudioPoint, Phase, Session};
use crate::handoff::{Ask, Found, Step};

/// The least a chapter's match can tell apart: a minute, or in a short book
/// a hundredth.
const STEP_MS: u64 = 60_000;
const MAX_STEP: u64 = 100;

impl Session {
    /// The tracks with the lengths the player found where the files say none.
    fn with_outline<T>(&self, f: impl FnOnce(&AudioOutline<'_>) -> T) -> T {
        let tracks: Vec<Track<'_>> = self
            .tracks
            .iter()
            .zip(&self.lengths)
            .map(|(track, &duration_ms)| Track { name: &track.name, duration_ms })
            .collect();
        f(&AudioOutline::new(&tracks, &self.chapters))
    }

    /// Where the audio is, as the ebook can look for it. None in a book never
    /// played.
    pub(super) fn spot(&self) -> Option<Spot> {
        (self.phase == Phase::Open && self.started).then(|| self.with_outline(|o| o.spot(self.here.0, self.here.1)))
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
        if !self.chapters_read {
            return;
        }
        match self.handoff.step() {
            Some(Step::Look(request_id, ask)) => {
                let job = Job::Handoff { request_id, ask, used: self.last_used };
                if self.jobs.as_ref().is_none_or(|jobs| jobs.send(job).is_err()) {
                    self.handoff_found(request_id, None);
                }
            }
            Some(Step::Decide(request_id, found)) => {
                let offer = self.offer(&found);
                self.events.push(AudioEvent::Handoff { request_id, offer });
            }
            None => {}
        }
    }

    pub(super) fn handoff_found(&mut self, request_id: u64, found: Option<Found>) {
        let without = self.handoff.found(request_id, found);
        self.no_handoff(without);
    }

    fn no_handoff(&mut self, request: Option<u64>) {
        self.events.extend(request.map(|request_id| AudioEvent::Handoff { request_id, offer: None }));
    }

    fn offer(&self, found: &Found) -> Option<AudioHandoff> {
        self.with_outline(|outline| {
            let here = outline.spot(self.here.0, self.here.1);
            let Handoff { place, matched, chapter, progress } = outline.find(&found.spot)?;
            // At the beginning by default, a book never played is in no chapter.
            let same = self.started && outline.find(&here).is_some_and(|now| now.chapter == chapter);
            let total = self.lengths.iter().fold(0u64, |sum, &ms| sum.saturating_add(ms));
            let step = (STEP_MS * 10_000).checked_div(total).unwrap_or(MAX_STEP).min(MAX_STEP) as u32;
            found.is_worth(matched, here.progress(), progress, step, same).then(|| AudioHandoff {
                from: found.from.clone(),
                matched: matched.into(),
                chapter: chapter.map(|(_, name)| name).unwrap_or_default(),
                progress,
                at: AudioPoint { track: place.track_index, position_ms: place.position_ms },
            })
        })
    }
}
