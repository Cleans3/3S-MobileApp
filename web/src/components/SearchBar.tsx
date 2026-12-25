import { type FormEvent, type ReactNode, useCallback, useEffect, useRef, useState } from 'react';
import type { Page } from '../api/types';
import { useLive, type Live } from '../lib/useLive';

export const PAGE_SIZE = 20;

export interface Search<T> extends Live<Page<T>> {
  /** null until something was searched for */
  query: string | null;
  page: number;
  submit: (q: string) => void;
  clear: () => void;
  setPage: (page: number) => void;
}

/** The result list behind a search bar; a fresh search with exactly one hit picks it. */
export function useSearch<T>(load: (q: string, page: number, size: number) => Promise<Page<T>>, onOnlyHit: (item: T) => void): Search<T> {
  const [search, setSearch] = useState<{ q: string; page: number } | null>(null);
  const live = useLive(search ? `${search.page}|${search.q}` : null, () => load(search?.q ?? '', search?.page ?? 0, PAGE_SIZE));
  const pickPending = useRef(false);
  const { data, reload } = live;

  useEffect(() => {
    if (!data || !pickPending.current) return;
    pickPending.current = false;
    const only = data.total === 1 ? data.items[0] : undefined;
    if (only) onOnlyHit(only);
  }, [data]);

  const submit = useCallback(
    (q: string) => {
      pickPending.current = true;
      if (search?.q === q && search.page === 0) reload();
      else setSearch({ q, page: 0 });
    },
    [search, reload]
  );

  return {
    ...live,
    query: search?.q ?? null,
    page: search?.page ?? 0,
    submit,
    clear: useCallback(() => setSearch(null), []),
    setPage: (page) => setSearch((prev) => (prev ? { ...prev, page } : prev))
  };
}

interface SearchBarProps {
  label: string;
  placeholder: string;
  createLabel: string;
  onSearch: (q: string) => void;
  onCreate: () => void;
  /** Called when the box is emptied. */
  onClear?: () => void;
}

/** A USB scanner types a code and Enter here; the text stays selected so the next scan replaces it. */
export function SearchBar({ label, placeholder, createLabel, onSearch, onCreate, onClear }: SearchBarProps) {
  const [value, setValue] = useState('');
  const inputRef = useRef<HTMLInputElement>(null);

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    onSearch(value.trim());
    inputRef.current?.select();
  }

  return (
    <form className="search-bar" role="search" onSubmit={handleSubmit}>
      <input
        ref={inputRef}
        type="search"
        aria-label={label}
        className="input grow"
        placeholder={placeholder}
        maxLength={100}
        autoFocus
        value={value}
        onChange={(e) => {
          setValue(e.target.value);
          if (e.target.value === '') onClear?.();
        }}
      />
      <button type="submit" className="btn btn-primary">
        Tìm
      </button>
      <button type="button" className="btn btn-create" onClick={onCreate}>
        {createLabel}
      </button>
    </form>
  );
}

interface ResultListProps<T> {
  search: Search<T>;
  /** e.g. "thành viên" */
  noun: string;
  itemKey: (item: T) => string;
  selectedKey: string | null;
  onChoose: (item: T) => void;
  render: (item: T) => ReactNode;
}

export function ResultList<T>({ search, noun, itemKey, selectedKey, onChoose, render }: ResultListProps<T>) {
  const { data, error, page } = search;
  if (search.query === null) return null;
  const pages = data ? Math.max(1, Math.ceil(data.total / PAGE_SIZE)) : 1;

  return (
    <section className="stack-sm" aria-label="Kết quả tìm kiếm">
      {error ? <LoadError message={error} onRetry={search.reload} /> : null}
      <p className="muted tabular" role="status">
        {data ? (data.total === 0 ? `Không tìm thấy ${noun} nào.` : `${data.total} ${noun}`) : error ? '' : 'Đang tìm…'}
      </p>
      {data && data.items.length > 0 ? (
        <ul className="result-list">
          {data.items.map((item) => (
            <li key={itemKey(item)}>
              <button type="button" className="result-row" aria-current={selectedKey === itemKey(item)} onClick={() => onChoose(item)}>
                {render(item)}
              </button>
            </li>
          ))}
        </ul>
      ) : null}
      {data && pages > 1 ? (
        <Pager page={page} pages={pages} onPage={search.setPage} />
      ) : null}
    </section>
  );
}

export function Pager({ page, pages, onPage }: { page: number; pages: number; onPage: (page: number) => void }) {
  return (
    <div className="row-between">
      <span className="muted tabular">
        Trang {page + 1}/{pages}
      </span>
      <div className="row">
        <button type="button" className="btn btn-sm" disabled={page <= 0} onClick={() => onPage(page - 1)}>
          Trang trước
        </button>
        <button type="button" className="btn btn-sm" disabled={page + 1 >= pages} onClick={() => onPage(page + 1)}>
          Trang sau
        </button>
      </div>
    </div>
  );
}

export function LoadError({ message, onRetry }: { message: string; onRetry: () => void }) {
  return (
    <div className="banner banner-error row-between" role="alert">
      <span>{message}</span>
      <button type="button" className="btn btn-sm" onClick={onRetry}>
        Thử lại
      </button>
    </div>
  );
}
