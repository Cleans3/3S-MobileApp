import { type FormEvent, useCallback, useEffect, useMemo, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import { StatusBanner, type StatusMessage } from '../components/StatusBanner';
import {
  buildRequestHeaders,
  buildRequestUrl,
  exampleValue,
  filterGroups,
  groupOperations,
  headerParams,
  parseOperations,
  schemaRows,
  typeLabel,
  type OpenApiDoc,
  type Operation,
  type Schema
} from '../lib/openapi';

const RESULT_MAX_CHARS = 100_000;

function SchemaTable({ doc, schema }: { doc: OpenApiDoc; schema: Schema }) {
  const rows = schemaRows(doc, schema);
  if (rows.length === 0) {
    return <p className="mono">{typeLabel(schema)}</p>;
  }
  return (
    <div className="table-wrap">
      <table className="data-table">
        <thead>
          <tr>
            <th>Trường</th>
            <th>Kiểu</th>
            <th>Bắt buộc</th>
            <th>Mô tả</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((r, i) => (
            <tr key={`${i}-${r.name}`}>
              <td className={`mono api-depth-${r.depth}`}>{r.name}</td>
              <td className="mono">{r.type}</td>
              <td>{r.required ? 'có' : ''}</td>
              <td className="muted">{r.description}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function prettyJson(text: string): string {
  try {
    return JSON.stringify(JSON.parse(text), null, 2);
  } catch {
    return text;
  }
}

interface TryResult {
  status: number;
  ms: number;
  text: string;
}

function TryIt({ op, doc }: { op: Operation; doc: OpenApiDoc }) {
  const isRead = op.method === 'GET';
  const pathParams = op.params.filter((p) => p.in === 'path');
  const queryParams = op.params.filter((p) => p.in === 'query');
  const headerFields = headerParams(op);
  const [pathValues, setPathValues] = useState<Record<string, string>>({});
  const [queryValues, setQueryValues] = useState<Record<string, string>>({});
  const [headerValues, setHeaderValues] = useState<Record<string, string>>({});
  const [bodyText, setBodyText] = useState(() =>
    op.body ? JSON.stringify(exampleValue(doc, op.body), null, 2) : ''
  );
  const [confirmed, setConfirmed] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<TryResult | null>(null);
  const idPrefix = `try-${op.method}-${op.path.replace(/\W+/g, '-')}`;

  async function send(e: FormEvent) {
    e.preventDefault();
    setError(null);
    const built = buildRequestUrl(op, pathValues, queryValues);
    if (!built.ok) {
      setError(`Thiếu tham số bắt buộc: ${built.missing}.`);
      return;
    }
    const headers = buildRequestHeaders(op, headerValues);
    if (!headers.ok) {
      setError(`Thiếu tham số bắt buộc: ${headers.missing}.`);
      return;
    }
    let body: unknown;
    if (op.body && bodyText.trim()) {
      try {
        body = JSON.parse(bodyText);
      } catch {
        setError('Nội dung JSON không hợp lệ.');
        return;
      }
    }
    setBusy(true);
    setResult(null);
    const started = performance.now();
    try {
      const res = await api.explore(op.method, built.url, body, headers.headers);
      setResult({ ...res, ms: Math.round(performance.now() - started) });
    } catch (err) {
      setError(toUserErrorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  const textFor = (map: Record<string, string>, set: (v: Record<string, string>) => void, name: string) => ({
    value: map[name] ?? '',
    onChange: (e: { target: { value: string } }) => set({ ...map, [name]: e.target.value })
  });

  return (
    <form className="stack-sm" onSubmit={send}>
      <h4 className="api-subtitle">Thử gọi</h4>
      {pathParams.length + queryParams.length + headerFields.length > 0 ? (
        <div className="form-grid">
          {[...pathParams, ...queryParams, ...headerFields].map((p) => {
            const isPath = p.in === 'path';
            const isHeader = p.in === 'header';
            const bind = isPath
              ? textFor(pathValues, setPathValues, p.name)
              : isHeader
                ? textFor(headerValues, setHeaderValues, p.name)
                : textFor(queryValues, setQueryValues, p.name);
            return (
              <div className="field" key={`${p.in}-${p.name}`}>
                <label className="field-label" htmlFor={`${idPrefix}-${p.in}-${p.name}`}>
                  {p.name} <span className="muted">({isPath ? 'đường dẫn' : isHeader ? 'header' : 'truy vấn'}{p.required || isPath ? ', bắt buộc' : ''})</span>
                </label>
                <div className="row">
                  <input id={`${idPrefix}-${p.in}-${p.name}`} type="text" className="input grow" {...bind} />
                  {isHeader && p.name.toLowerCase() === 'idempotency-key' ? (
                    <button
                      type="button"
                      className="btn btn-sm"
                      onClick={() => setHeaderValues({ ...headerValues, [p.name]: crypto.randomUUID() })}
                    >
                      Tạo mới
                    </button>
                  ) : null}
                </div>
              </div>
            );
          })}
        </div>
      ) : null}
      {op.body ? (
        <div className="field">
          <label className="field-label" htmlFor={`${idPrefix}-body`}>
            Nội dung yêu cầu (JSON)
          </label>
          <textarea
            id={`${idPrefix}-body`}
            className="input api-body"
            rows={8}
            spellCheck={false}
            value={bodyText}
            onChange={(e) => setBodyText(e.target.value)}
          />
        </div>
      ) : null}
      {!isRead ? (
        <label className="checkbox-label">
          <input type="checkbox" checked={confirmed} onChange={(e) => setConfirmed(e.target.checked)} />
          <span>Tôi hiểu yêu cầu {op.method} này gửi tới máy chủ thật và có thể thay đổi dữ liệu.</span>
        </label>
      ) : null}
      <div className="row">
        <button type="submit" className="btn btn-primary" disabled={busy || (!isRead && !confirmed)} aria-busy={busy}>
          {busy ? 'Đang gửi…' : 'Gửi yêu cầu'}
        </button>
      </div>
      {error ? (
        <div className="banner banner-error" role="alert">
          {error}
        </div>
      ) : null}
      {result ? (
        <div className="stack-sm" role="status">
          <div className="row">
            <span className={`badge ${result.status < 400 ? 'badge-ok' : 'badge-danger'}`}>{result.status}</span>
            <span className="muted tabular">{result.ms} ms</span>
          </div>
          <pre className="api-pre">
            {result.text.length > RESULT_MAX_CHARS
              ? `${prettyJson(result.text.slice(0, RESULT_MAX_CHARS))}\n… (đã cắt bớt)`
              : prettyJson(result.text) || '(không có nội dung)'}
          </pre>
        </div>
      ) : null}
    </form>
  );
}

function OperationCard({ op, doc }: { op: Operation; doc: OpenApiDoc }) {
  const [open, setOpen] = useState(false);
  const panelId = `op-${op.method}-${op.path.replace(/\W+/g, '-')}`;
  return (
    <div className="api-op">
      <button type="button" className="api-op-head" aria-expanded={open} aria-controls={panelId} onClick={() => setOpen(!open)}>
        <span className={`api-method api-method-${op.method.toLowerCase()}`}>{op.method}</span>
        <span className="mono api-path">{op.path}</span>
        <span className="muted grow">{op.summary}</span>
        {op.deprecated ? <span className="badge badge-warn">Đã lỗi thời</span> : null}
      </button>
      {open ? (
        <div className="api-op-body stack-md" id={panelId}>
          {op.description ? <p>{op.description}</p> : null}
          <p>
            <span className={`badge ${op.needsAuth ? 'badge-neutral' : 'badge-ok'}`}>
              {op.needsAuth ? 'Cần đăng nhập (Bearer JWT)' : 'Công khai'}
            </span>
          </p>

          {op.params.length > 0 ? (
            <section>
              <h4 className="api-subtitle">Tham số</h4>
              <div className="table-wrap">
                <table className="data-table">
                  <thead>
                    <tr>
                      <th>Tên</th>
                      <th>Vị trí</th>
                      <th>Kiểu</th>
                      <th>Bắt buộc</th>
                      <th>Mô tả</th>
                    </tr>
                  </thead>
                  <tbody>
                    {op.params.map((p) => (
                      <tr key={`${p.in}-${p.name}`}>
                        <td className="mono">{p.name}</td>
                        <td>{p.in}</td>
                        <td className="mono">{typeLabel(p.schema)}</td>
                        <td>{p.required || p.in === 'path' ? 'có' : ''}</td>
                        <td className="muted">{p.description ?? ''}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </section>
          ) : null}

          {op.body ? (
            <section>
              <h4 className="api-subtitle">
                Nội dung yêu cầu <span className="muted">({typeLabel(op.body)}{op.bodyRequired ? ', bắt buộc' : ''})</span>
              </h4>
              <SchemaTable doc={doc} schema={op.body} />
            </section>
          ) : null}

          {op.responses.length > 0 ? (
            <section className="stack-sm">
              <h4 className="api-subtitle">Phản hồi</h4>
              {op.responses.map((r) => (
                <div key={r.code} className="stack-sm">
                  <div className="row">
                    <span className={`badge ${r.code.startsWith('2') ? 'badge-ok' : 'badge-neutral'}`}>{r.code}</span>
                    <span className="muted">{r.description}</span>
                    {r.schema ? <span className="mono">{typeLabel(r.schema)}</span> : null}
                  </div>
                  {r.schema ? <SchemaTable doc={doc} schema={r.schema} /> : null}
                </div>
              ))}
            </section>
          ) : null}

          <TryIt op={op} doc={doc} />
        </div>
      ) : null}
    </div>
  );
}

export default function ApiDocsPage() {
  const [doc, setDoc] = useState<OpenApiDoc | null>(null);
  const [status, setStatus] = useState<StatusMessage | null>(null);
  const [query, setQuery] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    setBusy(true);
    try {
      setDoc(await api.openApiSpec());
      setStatus(null);
    } catch (err) {
      setStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const groups = useMemo(() => (doc ? groupOperations(parseOperations(doc)) : []), [doc]);
  const shown = useMemo(() => filterGroups(groups, query), [groups, query]);
  const total = groups.reduce((n, g) => n + g.ops.length, 0);

  return (
    <section className="panel stack-md">
      <div className="page-header">
        <h1 className="page-title">Tài liệu API</h1>
        <button type="button" className="btn" disabled={busy} onClick={() => void load()}>
          Tải lại
        </button>
      </div>
      <p className="muted">
        {doc?.info?.title ?? 'ShelfTap API'}
        {doc?.info?.version ? ` · phiên bản ${doc.info.version}` : ''}
        {doc ? ` · ${total} endpoint` : ''}. Tài liệu được sinh tự động từ mã nguồn máy chủ; hợp đồng chính thức nằm trong server/API.md.
      </p>
      <StatusBanner status={status} />
      {doc ? (
        <>
          <div className="field">
            <label className="field-label" htmlFor="api-search">
              Tìm endpoint
            </label>
            <input
              id="api-search"
              type="search"
              className="input"
              placeholder="Đường dẫn, mô tả hoặc phương thức…"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
            />
          </div>
          {shown.length === 0 ? <p className="muted">Không có endpoint nào khớp.</p> : null}
          {shown.map((g) => (
            <section key={g.tag} className="stack-sm">
              <h2 className="section-title">
                {g.tag} <span className="muted">({g.ops.length})</span>
              </h2>
              {g.ops.map((op) => (
                <OperationCard key={op.key} op={op} doc={doc} />
              ))}
            </section>
          ))}
        </>
      ) : busy ? (
        <p className="muted">Đang tải tài liệu…</p>
      ) : null}
    </section>
  );
}
