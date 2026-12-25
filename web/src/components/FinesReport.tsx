import { useCallback, useEffect, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import type { FineFilter, FineRow, Page } from '../api/types';
import { ConfirmDialog, type ConfirmState } from '../components/ConfirmDialog';
import { StatusBanner, type StatusMessage } from '../components/StatusBanner';
import { fineKindLabel, formatDateTime, formatVnd } from '../lib/format';

const PAGE_SIZE = 20;

/** The library-wide fines list, a section of the reports page. */
export function FinesReport() {
  const [filter, setFilter] = useState<FineFilter>('UNPAID');
  const [page, setPage] = useState(0);
  const [data, setData] = useState<Page<FineRow> | null>(null);
  const [status, setStatus] = useState<StatusMessage | null>(null);
  const [busy, setBusy] = useState(false);
  const [confirmState, setConfirmState] = useState<ConfirmState | null>(null);

  const load = useCallback(async (targetFilter: FineFilter, targetPage: number) => {
    setBusy(true);
    try {
      const res = await api.fines(targetFilter, targetPage, PAGE_SIZE);
      if (res.items.length === 0 && targetPage > 0) {
        setPage(targetPage - 1);
        return;
      }
      setData(res);
      setStatus(res.total === 0 ? { kind: 'info', text: 'Không có khoản phạt nào.' } : null);
    } catch (err) {
      setStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }, []);

  useEffect(() => {
    void load(filter, page);
  }, [filter, page, load]);

  function handlePay(row: FineRow) {
    setConfirmState({
      title: 'Ghi nhận thu tiền phạt',
      body: `Ghi nhận đã thu khoản phạt ${formatVnd(row.amountVnd)}${row.fullName ? ` của ${row.fullName}` : ''}?`,
      confirmLabel: 'Xác nhận đã thu',
      onConfirm: async () => {
        setBusy(true);
        try {
          const paid = await api.payFine(row.fineId);
          setStatus({ kind: 'ok', text: `Đã ghi nhận thu tiền phạt ${formatVnd(paid.amountVnd)}.` });
          await load(filter, page);
        } catch (err) {
          setStatus({ kind: 'error', text: toUserErrorMessage(err) });
          setBusy(false);
        }
      }
    });
  }

  const totalPages = data ? Math.max(1, Math.ceil(data.total / PAGE_SIZE)) : 1;

  return (
    <section className="stack-sm">
      <div className="row">
        <label className="field-label" htmlFor="fines-filter">
          Trạng thái
        </label>
        <select
          id="fines-filter"
          className="select"
          value={filter}
          disabled={busy}
          onChange={(e) => {
            setFilter(e.target.value as FineFilter);
            setPage(0);
          }}
        >
          <option value="UNPAID">Chưa thu</option>
          <option value="PAID">Đã thu</option>
          <option value="ALL">Tất cả</option>
        </select>
        <button type="button" className="btn" disabled={busy} onClick={() => void load(filter, page)}>
          Tải lại
        </button>
      </div>

      <StatusBanner status={status} />

      <div className="table-wrap">
        <table className="data-table">
          <thead>
            <tr>
              <th>Thành viên</th>
              <th>Tên sách</th>
              <th>Loại</th>
              <th className="cell-num">Số tiền</th>
              <th>Trạng thái</th>
              <th>Thao tác</th>
            </tr>
          </thead>
          <tbody>
            {!data || data.items.length === 0 ? (
              <tr>
                <td colSpan={6} className="muted">
                  {busy ? 'Đang tải…' : 'Không có dữ liệu.'}
                </td>
              </tr>
            ) : (
              data.items.map((row) => (
                <tr key={row.fineId}>
                  <td>{row.fullName ?? '(thành viên đã xóa dữ liệu)'}</td>
                  <td>{row.title ?? '—'}</td>
                  <td>{fineKindLabel(row.kind)}</td>
                  <td className="cell-num">{formatVnd(row.amountVnd)}</td>
                  <td>
                    {row.paidAt ? (
                      <span className="badge badge-ok">Đã thu ({formatDateTime(row.paidAt)})</span>
                    ) : (
                      <span className="badge badge-danger">Chưa thu</span>
                    )}
                  </td>
                  <td>
                    {!row.paidAt ? (
                      <button type="button" className="btn btn-sm" disabled={busy} onClick={() => handlePay(row)}>
                        Ghi nhận đã thu
                      </button>
                    ) : null}
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      <div className="row-between">
        <span className="muted tabular">
          Trang {page + 1}/{totalPages} · {data?.total ?? 0} khoản
        </span>
        <div className="row">
          <button type="button" className="btn btn-sm" disabled={busy || page <= 0} onClick={() => setPage((p) => p - 1)}>
            Trang trước
          </button>
          <button
            type="button"
            className="btn btn-sm"
            disabled={busy || page + 1 >= totalPages}
            onClick={() => setPage((p) => p + 1)}
          >
            Trang sau
          </button>
        </div>
      </div>

      <ConfirmDialog request={confirmState} busy={busy} onClose={() => setConfirmState(null)} />
    </section>
  );
}
