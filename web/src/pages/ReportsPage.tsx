import { type FormEvent, useCallback, useEffect, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import type { ActiveRow, OverdueRow, PopularRow } from '../api/types';
import { FinesReport } from '../components/FinesReport';
import { StatusBanner, type StatusMessage } from '../components/StatusBanner';
import { formatDate } from '../lib/format';
import { parsePositiveRangeInt } from '../lib/validation';

type ReportTab = 'overdue' | 'popular' | 'active' | 'fines';

const MAX_DAYS = 365;
const MAX_LIMIT = 100;

export default function ReportsPage() {
  const [tab, setTab] = useState<ReportTab>('overdue');
  const [busy, setBusy] = useState(false);

  const [overdue, setOverdue] = useState<OverdueRow[]>([]);
  const [overdueLoaded, setOverdueLoaded] = useState(false);
  const [overdueStatus, setOverdueStatus] = useState<StatusMessage | null>(null);

  const [popDays, setPopDays] = useState('30');
  const [popLimit, setPopLimit] = useState('10');
  const [popular, setPopular] = useState<PopularRow[]>([]);
  const [popStatus, setPopStatus] = useState<StatusMessage | null>(null);

  const [actDays, setActDays] = useState('30');
  const [actLimit, setActLimit] = useState('20');
  const [activeRows, setActiveRows] = useState<ActiveRow[]>([]);
  const [actStatus, setActStatus] = useState<StatusMessage | null>(null);

  const loadOverdue = useCallback(async () => {
    setBusy(true);
    try {
      const rows = await api.overdueReport();
      setOverdue(rows);
      setOverdueLoaded(true);
      setOverdueStatus({
        kind: rows.length === 0 ? 'info' : 'ok',
        text: rows.length === 0 ? 'Không có sách quá hạn.' : `${rows.length} lượt mượn quá hạn.`
      });
    } catch (err) {
      setOverdueStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }, []);

  useEffect(() => {
    if (!overdueLoaded) {
      void loadOverdue();
    }
  }, [overdueLoaded, loadOverdue]);

  async function handlePopular(e: FormEvent) {
    e.preventDefault();
    const d = parsePositiveRangeInt(popDays, MAX_DAYS);
    const l = parsePositiveRangeInt(popLimit, MAX_LIMIT);
    if (d === null || l === null) {
      setPopStatus({ kind: 'error', text: `Số ngày từ 1 đến ${MAX_DAYS}, số dòng từ 1 đến ${MAX_LIMIT}.` });
      return;
    }
    setBusy(true);
    try {
      const rows = await api.popularReport(d, l);
      setPopular(rows);
      setPopStatus({
        kind: rows.length === 0 ? 'info' : 'ok',
        text: rows.length === 0 ? `Không có lượt mượn trong ${d} ngày qua.` : `Top ${rows.length} đầu sách trong ${d} ngày qua.`
      });
    } catch (err) {
      setPopStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }

  async function handleActive(e: FormEvent) {
    e.preventDefault();
    const d = parsePositiveRangeInt(actDays, MAX_DAYS);
    const l = parsePositiveRangeInt(actLimit, MAX_LIMIT);
    if (d === null || l === null) {
      setActStatus({ kind: 'error', text: `Số ngày từ 1 đến ${MAX_DAYS}, số dòng từ 1 đến ${MAX_LIMIT}.` });
      return;
    }
    setBusy(true);
    try {
      const rows = await api.activeMembersReport(d, l);
      setActiveRows(rows);
      setActStatus({
        kind: rows.length === 0 ? 'info' : 'ok',
        text: rows.length === 0 ? `Không có lượt mượn trong ${d} ngày qua.` : `Top ${rows.length} thành viên trong ${d} ngày qua.`
      });
    } catch (err) {
      setActStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="panel stack-md">
      <h1 className="page-title">Báo cáo</h1>

      <div className="tabs-bar" role="tablist" aria-label="Loại báo cáo">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'overdue'}
          className="tab-btn"
          onClick={() => setTab('overdue')}
        >
          Sách quá hạn
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'popular'}
          className="tab-btn"
          onClick={() => setTab('popular')}
        >
          Sách mượn nhiều
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'active'}
          className="tab-btn"
          onClick={() => setTab('active')}
        >
          Thành viên mượn nhiều
        </button>
        <button type="button" role="tab" aria-selected={tab === 'fines'} className="tab-btn" onClick={() => setTab('fines')}>
          Tiền phạt
        </button>
      </div>

      {tab === 'fines' ? <FinesReport /> : null}

      {tab === 'overdue' ? (
        <section className="stack-sm">
          <div className="row">
            <button type="button" className="btn" disabled={busy} onClick={() => void loadOverdue()}>
              Tải lại
            </button>
          </div>
          <StatusBanner status={overdueStatus} />
          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr>
                  <th>Thành viên</th>
                  <th>Tên sách</th>
                  <th>Mã vạch</th>
                  <th>Hạn trả</th>
                  <th className="cell-num">Quá hạn (ngày)</th>
                </tr>
              </thead>
              <tbody>
                {overdue.length === 0 ? (
                  <tr>
                    <td colSpan={5} className="muted">
                      Không có dữ liệu.
                    </td>
                  </tr>
                ) : (
                  overdue.map((r) => (
                    <tr key={r.loanId} className="row-overdue">
                      <td>{r.fullName}</td>
                      <td>{r.title}</td>
                      <td className="mono">{r.barcode}</td>
                      <td className="tabular">{formatDate(r.dueAt)}</td>
                      <td className="cell-num">{r.daysOverdue}</td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </section>
      ) : null}

      {tab === 'popular' ? (
        <section className="stack-sm">
          <form className="row" onSubmit={handlePopular}>
            <label htmlFor="pop-days">Trong</label>
            <input
              id="pop-days"
              type="text"
              inputMode="numeric"
              className="input input-sm"
              value={popDays}
              onChange={(e) => setPopDays(e.target.value)}
            />
            <span>ngày qua, hiện</span>
            <input
              id="pop-limit"
              aria-label="Số dòng"
              type="text"
              inputMode="numeric"
              className="input input-sm"
              value={popLimit}
              onChange={(e) => setPopLimit(e.target.value)}
            />
            <span>dòng đầu</span>
            <button type="submit" className="btn btn-primary" disabled={busy}>
              Xem
            </button>
          </form>
          <StatusBanner status={popStatus} />
          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr>
                  <th>#</th>
                  <th>Tên sách</th>
                  <th className="cell-num">Lượt mượn</th>
                </tr>
              </thead>
              <tbody>
                {popular.length === 0 ? (
                  <tr>
                    <td colSpan={3} className="muted">
                      Bấm Xem để lập báo cáo.
                    </td>
                  </tr>
                ) : (
                  popular.map((r, i) => (
                    <tr key={r.titleId}>
                      <td className="tabular">{i + 1}</td>
                      <td>{r.title}</td>
                      <td className="cell-num">{r.loans}</td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </section>
      ) : null}

      {tab === 'active' ? (
        <section className="stack-sm">
          <form className="row" onSubmit={handleActive}>
            <label htmlFor="act-days">Trong</label>
            <input
              id="act-days"
              type="text"
              inputMode="numeric"
              className="input input-sm"
              value={actDays}
              onChange={(e) => setActDays(e.target.value)}
            />
            <span>ngày qua, hiện</span>
            <input
              id="act-limit"
              aria-label="Số dòng"
              type="text"
              inputMode="numeric"
              className="input input-sm"
              value={actLimit}
              onChange={(e) => setActLimit(e.target.value)}
            />
            <span>dòng đầu</span>
            <button type="submit" className="btn btn-primary" disabled={busy}>
              Xem
            </button>
          </form>
          <p className="muted">
            Thành viên đã tắt lưu lịch sử đọc không được tính, nên số lượt có thể thấp hơn thực tế.
          </p>
          <StatusBanner status={actStatus} />
          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr>
                  <th>#</th>
                  <th>Thành viên</th>
                  <th className="cell-num">Lượt mượn</th>
                </tr>
              </thead>
              <tbody>
                {activeRows.length === 0 ? (
                  <tr>
                    <td colSpan={3} className="muted">
                      Bấm Xem để lập báo cáo.
                    </td>
                  </tr>
                ) : (
                  activeRows.map((r, i) => (
                    <tr key={r.memberId}>
                      <td className="tabular">{i + 1}</td>
                      <td>{r.fullName}</td>
                      <td className="cell-num">{r.loans}</td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </section>
      ) : null}
    </div>
  );
}
