//! Android diagnostic capture. Never attach an unfiltered native tombstone.

#[cfg_attr(not(test), allow(dead_code))] // Used by the upcoming report ingestion worker.
mod tombstone;
