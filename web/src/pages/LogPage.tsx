import { type FormEvent, useCallback, useEffect, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import type { RequestLogRow } from '../api/types';
import { StatusBanner, type StatusMessage } from '../components/StatusBanner';
import { formatDateTime } from '../lib/format';
import { type LogFilters, NO_FILTERS, toLogQuery } from '../lib/requestLog';

const FIELDS: Array<{ name: keyof LogFilters; label: string; type?: string }> = [
  { name: 'memberId', label: 'Mã thành viên' },
  { name: 'staffId', label: 'Mã nhân viên' },
  { name: 'deviceId', label: 'Mã thiết bị' },
  { name: 'route', label: 'Đường dẫn chứa' },
  { name: 'errorCode', label: 'Mã lỗi' },
  { name: 'status', label: 'Trạng thái HTTP' },
  { name: 'from', label: 'Từ lúc', type: 'datetime-local' },
  { name: 'to', label: 'Đến lúc', type: 'datetime-local' }
];

/** The server's request log, newest first (ADMIN only). Names and devices are buttons: one click filters by them. */
export default function LogPage() {
  const [form, setForm] = useState<LogFilters>(NO_FILTERS);
  const [query, setQuery] = useState(() => new URLSearchParams());
  const [rows, setRows] = useState<RequestLogRow[]>([]);
  const [nextBefore, setNextBefore] = useState<number | null>(null);
  const [status, setStatus] = useState<StatusMessage | null>(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(async (target: URLSearchParams, before: number | null) => {
    setBusy(true);
    try {
      const page = await api.requestLog(target, before);
      setRows((current) => (before === null ? page.items : [...current, ...page.items]));
      setNextBefore(page.nextBefore);
      setStatus(before === null && page.items.length === 0 ? { kind: 'info', text: 'Không có yêu cầu nào khớp bộ lọc.' } : null);
    } catch (err) {
      if (before === null) {
        setRows([]);
        setNextBefore(null);
      }
      setStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }, []);

  useEffect(() => {
    void load(query, null);
  }, [query, load]);

  function apply(filters: LogFilters) {
    setForm(filters);
    const result = toLogQuery(filters);
    if ('error' in result) {
      setStatus({ kind: 'error', text: result.error });
    } else {
      setQuery(result.query); // a new object, so the same filters load again
    }
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    apply(form);
  }

  return (
    <div className="panel stack-md">
      <h1 className="page-title">Nhật ký</h1>
      <p className="muted">Mỗi yêu cầu tới máy chủ trong 30 ngày qua. Không lưu nội dung gửi, chuỗi tìm kiếm hay mã sách.</p>

      <form className="row" onSubmit={handleSubmit}>
        {FIELDS.map((field) => (
          <label key={field.name} className="field">
            <span className="field-label">{field.label}</span>
            <input
              type={field.type ?? 'text'}
              className="input"
              value={form[field.name]}
              onChange={(e) => setForm({ ...form, [field.name]: e.target.value })}
            />
          </label>
        ))}
        <button type="submit" className="btn btn-primary" disabled={busy}>
          Lọc
        </button>
        <button type="button" className="btn" disabled={busy} onClick={() => apply(NO_FILTERS)}>
          Xóa bộ lọc
        </button>
      </form>

      <StatusBanner status={status} />

      <div className="table-wrap">
        <table className="data-table">
          <thead>
            <tr>
              <th>Thời gian</th>
              <th>Người dùng</th>
              <th>Thiết bị</th>
              <th>Yêu cầu</th>
              <th>Kết quả</th>
              <th className="cell-num">ms</th>
              <th>Địa chỉ</th>
            </tr>
          </thead>
          <tbody>
            {rows.length === 0 ? (
              <tr>
                <td colSpan={7} className="muted">
                  {busy ? 'Đang tải…' : 'Không có dữ liệu.'}
                </td>
              </tr>
            ) : (
              rows.map((row) => (
                <tr key={row.id}>
                  <td className="tabular">{formatDateTime(row.at)}</td>
                  <td>
                    {row.actorId ? (
                      <button
                        type="button"
                        className="btn btn-sm"
                        onClick={() =>
                          apply({ ...NO_FILTERS, [row.actorType === 'STAFF' ? 'staffId' : 'memberId']: row.actorId })
                        }
                      >
                        {row.actorName ?? '(tài khoản đã xóa)'}
                        {row.actorType === 'STAFF' ? ' (nhân viên)' : ''}
                      </button>
                    ) : (
                      '—'
                    )}
                  </td>
                  <td>
                    {row.deviceId ? (
                      <button
                        type="button"
                        className="btn btn-sm"
                        title={row.deviceId}
                        onClick={() => apply({ ...NO_FILTERS, deviceId: row.deviceId ?? '' })}
                      >
                        {row.deviceName ?? row.deviceId.slice(0, 8)}
                      </button>
                    ) : (
                      '—'
                    )}
                  </td>
                  <td className="mono">
                    {row.method} {row.route}
                  </td>
                  <td>
                    <span className={row.status < 400 ? 'badge badge-ok' : 'badge badge-danger'}>
                      {row.status}
                      {row.errorCode ? ` ${row.errorCode}` : ''}
                    </span>
                  </td>
                  <td className="cell-num">{row.durationMs}</td>
                  <td className="mono">{row.ip ?? '—'}</td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {nextBefore !== null ? (
        <div className="row">
          <button type="button" className="btn" disabled={busy} onClick={() => void load(query, nextBefore)}>
            Tải thêm
          </button>
        </div>
      ) : null}
    </div>
  );
}
