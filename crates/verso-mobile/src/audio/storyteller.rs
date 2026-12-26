//! Storyteller v2 listening-position sync for an open `AudioSession`.
//!
//! Maps audiobook / Readaloud Listen-Only playback positions to and from
//! Readium locators (`totalProgression` + track `href` + `t=<seconds>`) and
//! talks to `verso-storyteller-sync` through [`StorytellerSyncHub`].

use std::sync::atomic::{AtomicU64, Ordering};

use verso_core::stats::tracker::Moment;
use verso_core::storyteller::StorytellerSource;
use verso_core::storyteller::sync::{
    OpenBookSync, ReadiumLocations, ReadiumLocator, StorytellerPosition, SyncEvent as CoreSyncEvent,
    SyncJob as CoreSyncJob,
};

use super::types::{AudioEvent, AudioPoint, AudioSyncOffer};
use super::{Phase, Session};

/// Offers within this many milliseconds of the current listening place are
/// treated as already there and settled without interrupting the listener.
const SAME_PLACE_MS: u64 = 5_000;

static NEXT_AUDIO_GEN: AtomicU64 = AtomicU64::new(1);

#[derive(Default)]
pub(super) struct StorytellerState {
    source: Option<StorytellerSource>,
    generation: u64,
    sign_out_epoch: u64,
    moved: bool,
    last_at_ms: u64,
    offer: Option<AudioSyncOffer>,
    told: Option<AudioSyncOffer>,
}

impl Session {
    pub(super) fn start_storyteller(&mut self) {
        let Some(source) = self.book.storyteller.clone() else { return };
        let generation = NEXT_AUDIO_GEN.fetch_add(1, Ordering::Relaxed);
        let epoch = self.storyteller_sync.sign_out_epoch();
        let last_at_ms = self.last_used.saturating_mul(1000);
        self.storyteller = StorytellerState {
            source: Some(source.clone()),
            generation,
            sign_out_epoch: epoch,
            moved: false,
            last_at_ms,
            offer: None,
            told: None,
        };
        let local = self.started.then(|| self.build_storyteller_position(last_at_ms)).flatten();
        self.storyteller_sync.set_open_audio(Some(OpenBookSync {
            book_id: self.book.id.clone(),
            source: source.clone(),
            generation,
            local,
        }));
        self.storyteller_sync.send(CoreSyncJob::Pull {
            book_id: self.book.id.clone(),
            source,
            local_timestamp_ms: (last_at_ms > 0).then_some(last_at_ms),
            generation,
        });
    }

    fn total_duration_ms(&self) -> u64 {
        let sum: u64 = self.lengths.iter().copied().sum();
        if sum > 0 { sum } else { self.tracks.iter().map(|t| t.duration_ms).sum() }
    }

    fn elapsed_ms_at(&self, track: usize, position_ms: u64) -> u64 {
        let before: u64 = self
            .lengths
            .iter()
            .take(track)
            .enumerate()
            .map(|(i, &len)| if len > 0 { len } else { self.tracks.get(i).map_or(0, |t| t.duration_ms) })
            .sum();
        before.saturating_add(position_ms)
    }

    fn build_storyteller_position(&self, timestamp_ms: u64) -> Option<StorytellerPosition> {
        let (track_idx, position_ms) = self.here;
        let track = self.tracks.get(track_idx)?;
        let track_len = self.lengths.get(track_idx).copied().filter(|&l| l > 0).unwrap_or(track.duration_ms);
        let total = self.total_duration_ms();
        let elapsed = self.elapsed_ms_at(track_idx, position_ms);
        let total_progression = if total > 0 { Some((elapsed as f64 / total as f64).clamp(0.0, 1.0)) } else { None };
        let progression =
            if track_len > 0 { Some((position_ms as f64 / track_len as f64).clamp(0.0, 1.0)) } else { None };
        let href = if !track.name.is_empty() {
            track.name.clone()
        } else {
            self.book.path.file_name().and_then(|n| n.to_str()).unwrap_or_default().to_owned()
        };
        let media_type = audio_media_type(&href).to_owned();
        let secs = position_ms as f64 / 1000.0;
        let locator = ReadiumLocator {
            href,
            media_type,
            title: (!track.title.is_empty()).then(|| track.title.clone()),
            locations: Some(ReadiumLocations {
                fragments: Some(vec![format!("t={secs:.3}")]),
                progression,
                total_progression,
                position: None,
                css_selector: None,
            }),
        };
        Some(StorytellerPosition { locator, timestamp: timestamp_ms })
    }

    pub(super) fn storyteller_moved(&mut self, now: Moment) {
        if self.storyteller.source.is_none() {
            return;
        }
        self.storyteller.moved = true;
        self.storyteller.last_at_ms = now.unix.saturating_mul(1000);
        if let Some(pos) = self.build_storyteller_position(self.storyteller.last_at_ms) {
            self.storyteller_sync.update_audio_position(&self.book.id, pos);
        }
    }

    pub(super) fn storyteller_push_or_flush(&mut self, now: Moment, closing: bool) {
        let Some(source) = self.storyteller.source.clone() else { return };
        if self.storyteller.moved {
            let ts = now.unix.saturating_mul(1000).max(self.storyteller.last_at_ms);
            if let Some(position) = self.build_storyteller_position(ts) {
                self.storyteller.moved = false;
                self.storyteller.last_at_ms = ts;
                self.storyteller_sync.send(CoreSyncJob::Push { book_id: self.book.id.clone(), source, position });
            }
        } else {
            self.storyteller_sync.send(CoreSyncJob::Flush);
        }
        if closing {
            self.storyteller_sync.set_open_audio(None);
            self.storyteller = StorytellerState::default();
        }
    }

    pub(super) fn storyteller_reconnected(&mut self) {
        if self.phase != Phase::Open {
            return;
        }
        let Some(source) = self.storyteller.source.clone() else { return };
        self.check_storyteller_sign_out();
        if self.storyteller.moved
            && let Some(position) = self.build_storyteller_position(self.storyteller.last_at_ms)
        {
            self.storyteller.moved = false;
            self.storyteller_sync.send(CoreSyncJob::Push {
                book_id: self.book.id.clone(),
                source: source.clone(),
                position,
            });
        }
        self.storyteller_sync.send(CoreSyncJob::Pull {
            book_id: self.book.id.clone(),
            source,
            local_timestamp_ms: (self.storyteller.last_at_ms > 0).then_some(self.storyteller.last_at_ms),
            generation: self.storyteller.generation,
        });
    }

    fn check_storyteller_sign_out(&mut self) {
        let epoch = self.storyteller_sync.sign_out_epoch();
        if epoch != self.storyteller.sign_out_epoch {
            self.storyteller.sign_out_epoch = epoch;
            if self.storyteller.offer.take().is_some() {
                self.tell_storyteller_offer();
            }
        }
    }

    pub(super) fn receive_storyteller(&mut self) {
        if self.phase != Phase::Open || self.storyteller.source.is_none() {
            return;
        }
        self.check_storyteller_sign_out();
        for event in self.storyteller_sync.take_audio_offers() {
            let CoreSyncEvent::Offer { book_id, generation, position, .. } = event else { continue };
            if book_id != self.book.id || generation.is_some_and(|g| g != self.storyteller.generation) {
                continue;
            }
            let Some((at, progress)) = self.resolve_audio_locator(&position.locator) else {
                self.storyteller_sync.send(CoreSyncJob::Settled {
                    book_id: self.book.id.clone(),
                    timestamp_ms: position.timestamp,
                    taken: false,
                });
                continue;
            };
            let current_ms = self.elapsed_ms_at(self.here.0, self.here.1);
            let target_ms = self.elapsed_ms_at(at.track as usize, at.position_ms);
            if current_ms.abs_diff(target_ms) <= SAME_PLACE_MS {
                self.storyteller_sync.send(CoreSyncJob::Settled {
                    book_id: self.book.id.clone(),
                    timestamp_ms: position.timestamp,
                    taken: false,
                });
                continue;
            }
            let chapter = self.chapter_at(at.track as usize, at.position_ms);
            self.storyteller.offer = Some(AudioSyncOffer { timestamp_ms: position.timestamp, chapter, progress, at });
            self.tell_storyteller_offer();
        }
    }

    fn resolve_audio_locator(&self, locator: &ReadiumLocator) -> Option<(AudioPoint, u32)> {
        if self.tracks.is_empty() {
            return None;
        }
        let total = self.total_duration_ms();
        // 1. Prefer track href + t=<seconds> fragment when present and matching a track.
        let clean = locator.clean_href();
        if !clean.is_empty()
            && let Some(secs) = extract_time_fragment(locator)
            && let Some(track_idx) = self.tracks.iter().position(|t| {
                t.name == clean || t.name.ends_with(&format!("/{clean}")) || clean.ends_with(&format!("/{}", t.name))
            })
        {
            let ms = (secs * 1000.0).round().max(0.0) as u64;
            let track_len =
                self.lengths.get(track_idx).copied().filter(|&l| l > 0).unwrap_or(self.tracks[track_idx].duration_ms);
            let clamped_ms = if track_len > 0 { ms.min(track_len) } else { ms };
            let elapsed = self.elapsed_ms_at(track_idx, clamped_ms);
            let progress = if total > 0 {
                ((elapsed as f64 / total as f64).clamp(0.0, 1.0) * 10_000.0).round() as u32
            } else {
                locator.total_progression().map_or(0, |p| (p * 10_000.0).round() as u32)
            };
            return Some((AudioPoint { track: track_idx as u32, position_ms: clamped_ms }, progress));
        }
        // 2. Fallback to totalProgression across the book's total duration.
        let p = locator.total_progression()?;
        let progress = (p * 10_000.0).round() as u32;
        if total == 0 {
            return Some((AudioPoint { track: 0, position_ms: 0 }, progress));
        }
        let target_ms = (p * total as f64).round() as u64;
        let mut remaining = target_ms;
        for (idx, track) in self.tracks.iter().enumerate() {
            let len = self.lengths.get(idx).copied().filter(|&l| l > 0).unwrap_or(track.duration_ms);
            if remaining <= len || idx + 1 == self.tracks.len() {
                let clamped = if len > 0 { remaining.min(len) } else { remaining };
                return Some((AudioPoint { track: idx as u32, position_ms: clamped }, progress));
            }
            remaining = remaining.saturating_sub(len);
        }
        None
    }

    fn chapter_at(&self, track: usize, position_ms: u64) -> String {
        let mut best = String::new();
        for c in self.chapters.list.iter() {
            if c.track < track || (c.track == track && c.start_ms <= position_ms) {
                best = c.title.clone();
            } else {
                break;
            }
        }
        best
    }

    pub(super) fn accept_sync_offer(&mut self) -> Option<AudioPoint> {
        let offer = self.storyteller.offer.take()?;
        self.storyteller.moved = false;
        self.storyteller.last_at_ms = self.storyteller.last_at_ms.max(offer.timestamp_ms);
        self.storyteller_sync.send(CoreSyncJob::Settled {
            book_id: self.book.id.clone(),
            timestamp_ms: offer.timestamp_ms,
            taken: true,
        });
        self.tell_storyteller_offer();
        Some(offer.at)
    }

    pub(super) fn dismiss_sync_offer(&mut self) -> bool {
        let Some(offer) = self.storyteller.offer.take() else { return false };
        self.storyteller_sync.send(CoreSyncJob::Settled {
            book_id: self.book.id.clone(),
            timestamp_ms: offer.timestamp_ms,
            taken: false,
        });
        self.tell_storyteller_offer();
        true
    }

    fn tell_storyteller_offer(&mut self) {
        if self.storyteller.offer != self.storyteller.told {
            self.storyteller.told.clone_from(&self.storyteller.offer);
            self.events.push(AudioEvent::SyncOffer { offer: self.storyteller.offer.clone() });
        }
    }
}

fn extract_time_fragment(locator: &ReadiumLocator) -> Option<f64> {
    if let Some(fragments) = locator.locations.as_ref().and_then(|l| l.fragments.as_ref()) {
        for raw in fragments {
            if let Some(rest) = raw.trim().strip_prefix("t=")
                && let Ok(secs) = rest.split(',').next().unwrap_or("").parse::<f64>()
                && secs.is_finite()
                && secs >= 0.0
            {
                return Some(secs);
            }
        }
    }
    if let Some((_, frag)) = locator.href.split_once("#t=")
        && let Ok(secs) = frag.split([',', '&']).next().unwrap_or("").parse::<f64>()
        && secs.is_finite()
        && secs >= 0.0
    {
        return Some(secs);
    }
    None
}

fn audio_media_type(href: &str) -> &'static str {
    let ext = href.rsplit('.').next().unwrap_or("").to_ascii_lowercase();
    match ext.as_str() {
        "m4b" | "m4a" | "mp4" | "aac" => "audio/mp4",
        "ogg" | "oga" | "opus" => "audio/ogg",
        "flac" => "audio/flac",
        "wav" => "audio/wav",
        _ => "audio/mpeg",
    }
}
