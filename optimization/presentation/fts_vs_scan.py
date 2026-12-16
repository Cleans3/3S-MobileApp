#!/usr/bin/env python3
"""Why the app indexes the offline catalog: FTS4 (as in OfflineCatalog.kt) against a plain LIKE scan of the same folded text.

Same table shape, same folding, same two-step search (title first, then the rest, stop at 50) and the same kinds of query as
OfflineSearchBenchmark.kt. Runs SQLite on the computer, in a file, so the numbers only compare the two methods with each other;
they say nothing about a phone. The phone-side number is the benchmark's (optimization/offline-search.md).

  python3 optimization/presentation/fts_vs_scan.py
"""
import random
import re
import sqlite3
import tempfile
import time
import unicodedata
from pathlib import Path

BOOKS, WARMUP, QUERIES, LIMIT = 100_000, 30, 300, 50
BENCH = Path(__file__).resolve().parents[2] / 'android/app/src/androidTest/kotlin/shelftap/android/catalog/OfflineSearchBenchmark.kt'


def words(s):
    s = ''.join(c for c in unicodedata.normalize('NFD', s.replace('đ', 'd').replace('Đ', 'D')) if not unicodedata.combining(c))
    return re.findall('[a-z0-9]+', s.lower())


def vocab():
    """The word lists of the Android benchmark, read from its source so the two cannot drift apart."""
    src = BENCH.read_text(encoding='utf-8')

    def block(name):
        return re.search(rf'val {name} = (.*?)(?=\n        val |\n    }})', src, re.S).group(1)

    def split(name):
        return ''.join(re.findall(r'"([^"]*)"', block(name).rsplit('.split', 1)[0])).split()
    return split('SYLLABLES'), split('SURNAMES'), split('MIDDLE'), split('GIVEN'), re.findall(r'"([^"]+)"', block('SUBJECTS'))


def main():
    rnd = random.Random(42)
    syl, sur, mid, giv, subj = vocab()
    books = [(' '.join(rnd.choices(syl, k=rnd.randint(2, 5))),
              [f'{rnd.choice(sur)} {rnd.choice(mid)} {rnd.choice(giv)}' for _ in range(rnd.randint(1, 2))],
              rnd.choices(subj, k=rnd.randint(1, 2)), f'978{rnd.randrange(10**10):010d}') for _ in range(BOOKS)]

    def query(b):
        w, r = b[0].split(), rnd.randrange(100)
        if r < 40:
            return ' '.join(w[:1] + [w[1][:rnd.randint(2, 4)]])
        if r < 60:
            return rnd.choice(w)
        if r < 75:
            return ''.join(words(rnd.choice(w)))[:2]
        if r < 90:
            return f'{b[1][0].split()[0]} {b[1][0].split()[-1]}'
        return b[3][:rnd.randint(6, 9)]

    with tempfile.TemporaryDirectory() as d:
        db = sqlite3.connect(Path(d) / 'c.db')
        db.execute('CREATE TABLE book (id INTEGER PRIMARY KEY, title TEXT, ft TEXT, fr TEXT)')
        db.execute('CREATE VIRTUAL TABLE fts USING fts4(content="", prefix="2,3", title, rest)')
        for i, (t, a, s, isbn) in enumerate(books, 1):
            ft, fr = ' '.join(words(t)), ' '.join(words(' '.join(a + s))) + ' ' + isbn
            db.execute('INSERT INTO book VALUES (?, ?, ?, ?)', (i, t, ' ' + ft, ' ' + fr))
            db.execute('INSERT INTO fts (docid, title, rest) VALUES (?, ?, ?)', (i, ft, fr))
        db.commit()

        def fts(ws):
            q = 'SELECT id, title FROM book WHERE id IN (SELECT docid FROM fts WHERE fts MATCH ? LIMIT ?)'
            hit = db.execute(q, (' '.join(f'title:{w}*' for w in ws), LIMIT)).fetchall()
            if len(hit) < LIMIT:
                hit += db.execute(q, (' '.join(f'{w}*' for w in ws), LIMIT + len(hit))).fetchall()
            return {h[0] for h in hit}

        def scan(ws):
            def q(col):
                return 'SELECT id, title FROM book WHERE ' + ' AND '.join(f'{col} LIKE ?' for _ in ws) + ' LIMIT ?'
            args = [f'% {w}%' for w in ws]
            hit = db.execute(q('ft'), (*args, LIMIT)).fetchall()
            if len(hit) < LIMIT:
                hit += db.execute(q('(ft || fr)'), (*args, LIMIT + len(hit))).fetchall()
            return {h[0] for h in hit}

        qs = [words(query(rnd.choice(books))) for _ in range(WARMUP + QUERIES)]
        for q in qs[:WARMUP]:
            a, b = fts(q), scan(q)
            assert a and b and (len(a) >= LIMIT or a == b), q  # same books whenever the limit does not cut the answer
        for name, f in (('FTS4', fts), ('LIKE scan', scan)):
            ms = []
            for q in qs[WARMUP:]:
                t = time.perf_counter()
                f(q)
                ms.append((time.perf_counter() - t) * 1000)
            ms.sort()
            print(f'{name:10} books={BOOKS} queries={len(ms)} p50={ms[len(ms) // 2]:.2f} ms  p95={ms[int((len(ms) - 1) * .95)]:.2f} ms  max={ms[-1]:.2f} ms')


if __name__ == '__main__':
    main()
