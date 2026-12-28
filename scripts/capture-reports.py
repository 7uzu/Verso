#!/usr/bin/env python3
"""Capture the manual report sheet from Home without sending a report."""
import sim

OUT = sim.out_dir('reports')


def main():
    books = sim.books(OUT / 'books', 'search.epub')
    state = sim.state(OUT / 'state' / 'manual', books,
                      {'drawer_tiles': ['report', 'bluetooth', 'dark_mode', 'orientation',
                                        'refresh', 'transfer', 'settings']})
    sim.run(OUT / 'manual.png', ['--swipe', '636,20,636,900', '--tap', '196,431'],
            state, books)


if __name__ == '__main__':
    main()
