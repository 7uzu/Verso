//! Times audio as it plays, into sittings of its own.
//!
//! The player calls `play` when audio starts and again every few seconds
//! while it plays, `pause` when it stops and `stop` at a barrier (close,
//! quit), then writes what `take` hands out as a reader does. Time is wall
//! clock time, not book time: 10 minutes at 2x speed are 10 minutes.
//!
//! Sittings merge, split at midnight and are dropped when short as reading's
//! are (`ReadingTracker`), but hold only `listening_secs`.

use super::{Moment, ReadingTracker};
use crate::stats::{SESSION_MERGE_GAP, Sitting, Totals, Zone};
use std::time::{Duration, Instant};

/// The most one call adds: a longer silence was a sleeping or stuck player,
/// not listening.
pub const MAX_TICK: Duration = Duration::from_secs(60);

/// Set in every listening sitting's key, so a book's writer never takes one
/// for a `ReadingTracker`'s of the same number.
const KEY: u64 = 1 << 63;

#[derive(Default)]
pub struct ListeningTracker {
    /// Holds the sittings; its page timing is unused.
    sittings: ReadingTracker,
    /// Up to when playing audio has been counted; None while it isn't.
    since: Option<Moment>,
}

impl ListeningTracker {
    pub fn with_zone(zone: Zone) -> Self {
        Self { sittings: ReadingTracker::with_zone(zone), since: None }
    }

    /// Audio is playing at `at`.
    pub fn play(&mut self, at: Moment) {
        self.sittings.last_checkpoint.get_or_insert(at.mono);
        self.count_to(at);
        self.since = Some(at);
    }

    /// The audio stopped.
    pub fn pause(&mut self, at: Moment) {
        self.count_to(at);
        self.since = None;
    }

    /// Close or quit: the sitting ends.
    pub fn stop(&mut self, at: Moment) {
        self.pause(at);
        self.sittings.end_sitting();
    }

    /// As `ReadingTracker::checkpoint_due`.
    pub fn checkpoint_due(&self, now: Instant) -> bool {
        self.sittings.checkpoint_due(now)
    }

    /// The sittings to write: those ended, and the open one when it grew.
    pub fn take(&mut self, now: Instant) -> Vec<Sitting> {
        let sittings = self.sittings.take(now).into_iter();
        sittings
            // A sliver before midnight can hold no whole second.
            .filter(|s| s.totals.secs > 0)
            .map(|s| Sitting {
                key: s.key | KEY,
                totals: Totals { listening_secs: s.totals.secs, ..Default::default() },
                ..s
            })
            .collect()
    }

    fn count_to(&mut self, to: Moment) {
        let Some(from) = self.since else { return };
        let took = to.mono.saturating_duration_since(from.mono).min(MAX_TICK);
        if took.is_zero() {
            return;
        }
        // The monotonic clock stands still while the device sleeps, so the
        // wall clock too says whether this goes on from the open sitting.
        let gap = SESSION_MERGE_GAP.as_secs();
        if self.sittings.open.as_ref().is_some_and(|open| from.unix.saturating_sub(open.end) > gap) {
            self.sittings.end_sitting();
        }
        self.sittings.add(from, to, took);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::stats::Day;

    /// A moment `mono` and `wall` seconds after the two clocks' starts.
    fn at(start: (Instant, u64), mono: u64, wall: u64) -> Moment {
        Moment { mono: start.0 + Duration::from_secs(mono), unix: start.1 + wall }
    }
    /// Plays from `from` to `to` on both clocks, with a tick every 10 s.
    fn play(t: &mut ListeningTracker, start: (Instant, u64), from: u64, to: u64) {
        for secs in (from..to).step_by(10) {
            t.play(at(start, secs, secs));
        }
        t.pause(at(start, to, to));
    }
    /// Stops and takes every sitting: day, start, end and seconds listened.
    fn spans(t: &mut ListeningTracker, start: (Instant, u64)) -> Vec<(String, u64, u64, u64)> {
        t.stop(at(start, 100_000, 100_000));
        t.take(start.0)
            .iter()
            .map(|s| {
                let d = s.dated.unwrap();
                assert!(s.key >= KEY && s.totals.secs == 0 && s.totals.pages == 0);
                (d.day.to_string(), d.start - start.1, d.end - start.1, s.totals.listening_secs)
            })
            .collect()
    }
    fn tracker() -> ListeningTracker {
        ListeningTracker::with_zone(|_| Some(0))
    }
    fn start(day: &str, secs: u64) -> (Instant, u64) {
        (Instant::now(), Day::parse(day).unwrap().start(0) + secs)
    }

    #[test]
    fn short_pauses_continue_a_sitting_and_long_ones_on_either_clock_end_it() {
        let start = start("2026-11-23", 36_000);
        let mut t = tracker();
        play(&mut t, start, 0, 60);
        play(&mut t, start, 360, 400); // five minutes later: the same sitting
        play(&mut t, start, 701, 720); // longer: another
        // The device slept an hour, which only the wall clock saw.
        t.play(at(start, 730, 4330));
        t.pause(at(start, 750, 4350));
        let day = "2026-11-23".to_string();
        assert_eq!(
            spans(&mut t, start),
            [(day.clone(), 0, 400, 100), (day.clone(), 701, 720, 19), (day, 4330, 4350, 20)]
        );
    }

    #[test]
    fn a_jump_between_calls_adds_at_most_the_cap() {
        let start = start("2026-11-23", 36_000);
        let mut t = tracker();
        t.play(at(start, 0, 0));
        // Nothing for two hours, then the calls go on.
        t.play(at(start, 7200, 7200));
        t.pause(at(start, 7220, 7220));
        let day = "2026-11-23".to_string();
        assert_eq!(spans(&mut t, start), [(day.clone(), 0, 60, 60), (day, 7200, 7220, 20)]);
    }

    #[test]
    fn playing_over_midnight_splits_the_time() {
        let start = start("2026-11-23", 86_400 - 30);
        let mut t = tracker();
        play(&mut t, start, 0, 75);
        assert_eq!(spans(&mut t, start), [("2026-11-23".into(), 0, 30, 30), ("2026-11-24".into(), 30, 75, 45)]);
    }
}
