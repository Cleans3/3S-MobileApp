import { type ReactNode, useEffect, useRef, useState } from 'react';
import type { Live } from '../lib/useLive';
import { LoadError } from './SearchBar';

export interface ListChoice<K extends string> {
  key: K;
  label: string;
}

interface SplitViewProps<K extends string> {
  info: ReactNode;
  lists: ListChoice<K>[];
  initial: K[];
  render: (key: K) => ReactNode;
}

/** Info on the left (sticky), on the right the lists switched on by its toggle buttons. */
export function SplitView<K extends string>({ info, lists, initial, render }: SplitViewProps<K>) {
  const [open, setOpen] = useState<ReadonlySet<K>>(() => new Set(initial));
  const ref = useRef<HTMLDivElement>(null);

  // The search bar stays in view unless this would open (almost) below the fold.
  useEffect(() => {
    const view = ref.current;
    if (view && view.getBoundingClientRect().top > window.innerHeight - 200) view.scrollIntoView({ block: 'start' });
  }, []);

  return (
    <div className="split-view" ref={ref}>
      <aside className="panel info-panel stack-md">
        <div className="toggle-row" role="group" aria-label="Danh sách hiển thị">
          {lists.map(({ key, label }) => (
            <button
              key={key}
              type="button"
              className="btn btn-sm btn-toggle"
              aria-pressed={open.has(key)}
              onClick={() => {
                const next = new Set(open);
                if (!next.delete(key)) next.add(key);
                setOpen(next);
              }}
            >
              {label}
            </button>
          ))}
        </div>
        {info}
      </aside>
      <div className="stack-md split-lists">
        {lists.filter(({ key }) => open.has(key)).map(({ key }) => (
          <div key={key}>{render(key)}</div>
        ))}
      </div>
    </div>
  );
}

/** A panel around one loaded list: loading, error with retry, then the content. */
export function ListPanel<T>({ title, live, children }: { title: string; live: Live<T>; children: (data: T) => ReactNode }) {
  return (
    <section className="panel stack-sm">
      <h2 className="section-title">{title}</h2>
      {live.error ? <LoadError message={live.error} onRetry={live.reload} /> : null}
      {live.data !== null ? children(live.data) : live.error ? null : <p className="muted">Đang tải…</p>}
    </section>
  );
}

/** A table, or one line saying there is nothing. */
export function DataTable({ head, empty, children }: { head: string[]; empty: string; children: ReactNode[] }) {
  if (children.length === 0) return <p className="muted">{empty}</p>;
  return (
    <div className="table-wrap">
      <table className="data-table">
        <thead>
          <tr>
            {head.map((h, i) => (
              <th key={i} scope="col">
                {h}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>{children}</tbody>
      </table>
    </div>
  );
}
