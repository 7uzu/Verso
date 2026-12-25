//! Whose turn it is to write a book's record. `verso-position` is a book's
//! only writer (architecture.md §5), but on the phone two sessions can want
//! one: a `ReaderSession` and an `AudioSession` of the same readaloud.
//!
//! A session claims its book on the bridge thread as it opens, so claims queue
//! in the order of the calls. Its worker waits for the claim's turn before it
//! reads the saved record, and only then does the session make its
//! `position::Writer`. The claim is dropped after the writer has flushed and
//! ended, wherever that happens: on the closing thread, or with a job that a
//! dead thread never took. The next session thus reads everything the last one
//! wrote, and no two writers live at once. The call that claims also ends the
//! session in the way (`App`), or the turn wouldn't come.

use std::collections::{HashMap, VecDeque};
use std::sync::{Arc, Condvar, Mutex, PoisonError};

use verso_core::lock::MutexExt;

#[derive(Default)]
pub(crate) struct Turns {
    queues: Mutex<Queues>,
    changed: Condvar,
}

#[derive(Default)]
struct Queues {
    last: u64,
    /// The claims of each book, the one whose turn it is first.
    books: HashMap<String, VecDeque<u64>>,
}

/// A session's place in its book's queue; dropping it leaves the queue.
pub(crate) struct Claim(Ticket);

/// Waits for a [`Claim`]'s turn on the session's worker.
#[derive(Clone)]
pub(crate) struct Ticket {
    turns: Arc<Turns>,
    book: String,
    number: u64,
}

impl Turns {
    pub(crate) fn claim(self: &Arc<Self>, book: &str) -> Claim {
        let mut queues = self.queues.lock_unpoisoned();
        queues.last += 1;
        let number = queues.last;
        queues.books.entry(book.to_owned()).or_default().push_back(number);
        Claim(Ticket { turns: self.clone(), book: book.to_owned(), number })
    }
}

impl Claim {
    pub(crate) fn ticket(&self) -> Ticket {
        self.0.clone()
    }
}

impl Ticket {
    /// Blocks until every earlier claim is gone; false when this one is.
    pub(crate) fn wait(&self) -> bool {
        let mut queues = self.turns.queues.lock_unpoisoned();
        loop {
            match queues.books.get(&self.book).and_then(|queue| queue.iter().position(|&n| n == self.number)) {
                Some(0) => return true,
                None => return false,
                Some(_) => queues = self.turns.changed.wait(queues).unwrap_or_else(PoisonError::into_inner),
            }
        }
    }
}

impl Drop for Claim {
    fn drop(&mut self) {
        let Ticket { turns, book, number } = &self.0;
        let mut queues = turns.queues.lock_unpoisoned();
        if let Some(queue) = queues.books.get_mut(book) {
            queue.retain(|n| n != number);
            if queue.is_empty() {
                queues.books.remove(book);
            }
        }
        drop(queues);
        turns.changed.notify_all();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_book_goes_to_its_claims_in_order_and_a_dropped_one_stops_waiting() {
        let turns = Arc::new(Turns::default());
        let first = turns.claim("a");
        assert!(turns.claim("b").ticket().wait(), "another book");
        let (second, third) = (turns.claim("a"), turns.claim("a"));
        let waits = [second.ticket(), third.ticket()].map(|ticket| std::thread::spawn(move || ticket.wait()));
        drop(second);
        let [second, third_waits] = waits;
        assert!(!second.join().unwrap());
        assert!(!third_waits.is_finished(), "the first still has the book");
        assert!(first.ticket().wait());
        drop(first);
        assert!(third_waits.join().unwrap());
        drop(third);
        assert!(turns.queues.lock().unwrap().books.is_empty());
    }
}
