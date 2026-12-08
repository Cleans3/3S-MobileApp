"""Tables of the frame numbers of every function, every window, BASE and NOW, from the unrecorded pass (stats/*.json).

    python summarize.py            prints Markdown tables (one per window, and one across windows) to stdout
    python summarize.py --json     prints the same numbers as JSON (used by make_compare.py)
"""
import json
import os
import statistics
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import record_steps as rs  # noqa: E402

sys.stdout.reconfigure(encoding='utf-8')


def load(window, build):
    d = os.path.join(rs.OUT, window, build, 'stats')
    out = {}
    if os.path.isdir(d):
        for f in sorted(os.listdir(d)):
            if f.endswith('.json'):
                j = json.load(open(os.path.join(d, f), encoding='utf-8'))
                out[j['step']] = j
    return out


def cell(j):
    if not j:
        return None
    if j.get('skip'):
        return {'skip': j['skip']}
    n = j.get('numbers') or {}
    if not n.get('frames'):        # the page did not move at all (a pass made before that case was a skip)
        return {'skip': 'không có khung nào: trang vừa khít cửa sổ, không có gì để cuộn'}
    c = {k: n.get(k) for k in ('frames', 'p50', 'p90', 'p99', 'janky_pct')}
    if (j.get('extra') or {}).get('start_ms'):
        c['start_ms'] = j['extra']['start_ms']
    return c


def collect():
    windows = [w for w in rs.WINDOWS if os.path.isdir(os.path.join(rs.OUT, w))]
    data = {}
    for w in windows:
        data[w] = {b: {k: cell(v) for k, v in load(w, b).items()} for b in ('base', 'now')}
    return windows, data


def fmt(c, key):
    if c is None:
        return '·'
    if 'skip' in c:
        return 'bỏ qua'
    v = c.get(key)
    if v is None:
        return '–'
    return ('%.1f%%' % v) if key == 'janky_pct' else str(int(round(v)))


def main():
    windows, data = collect()
    if '--json' in sys.argv:
        print(json.dumps(data, ensure_ascii=False, indent=1))
        return
    order = [x['name'] for x in rs.STEPS['now']]
    for w in windows:
        print('\n### %s: %s\n' % (w, rs.WINDOWS[w][2]))
        print('| Chức năng | Bản đầu p50 / p90 ms | Bản đầu giật | Bản mới p50 / p90 ms | Bản mới giật | Khung (đầu / mới) |')
        print('|---|---|---|---|---|---|')
        for s in order:
            b, n = data[w]['base'].get(s), data[w]['now'].get(s)
            if b is None and n is None:
                continue
            if (n or {}).get('skip') and (b is None or b.get('skip')):
                continue
            print('| `%s` | %s / %s | %s | %s / %s | %s | %s / %s |' % (
                s, fmt(b, 'p50'), fmt(b, 'p90'), fmt(b, 'janky_pct'), fmt(n, 'p50'), fmt(n, 'p90'), fmt(n, 'janky_pct'),
                fmt(b, 'frames'), fmt(n, 'frames')))
    # across windows: median of p90 and of janky over the windows, per step, BASE vs NOW
    print('\n### Trung vị qua %d cỡ màn\n' % len(windows))
    print('| Chức năng | Số cỡ (đầu / mới) | p90 trung vị ms (đầu → mới) | Giật trung vị (đầu → mới) | Khởi động ms (đầu → mới) |')
    print('|---|---|---|---|---|')
    for s in order:
        row = {}
        for b in ('base', 'now'):
            cs = [data[w][b].get(s) for w in windows]
            cs = [c for c in cs if c and 'skip' not in c and c.get('p90') is not None]
            row[b] = cs
        if not row['base'] and not row['now']:
            continue

        def med(cs, k):
            v = [c[k] for c in cs if c.get(k) is not None]
            return statistics.median(v) if v else None

        def f(v, pct=False):
            return '–' if v is None else ('%.1f%%' % v if pct else str(int(round(v))))
        print('| `%s` | %d / %d | %s → %s | %s → %s | %s → %s |' % (
            s, len(row['base']), len(row['now']), f(med(row['base'], 'p90')), f(med(row['now'], 'p90')),
            f(med(row['base'], 'janky_pct'), True), f(med(row['now'], 'janky_pct'), True),
            f(med(row['base'], 'start_ms')), f(med(row['now'], 'start_ms'))))


if __name__ == '__main__':
    main()
