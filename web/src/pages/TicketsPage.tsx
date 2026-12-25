import { type ReactNode, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import type { Fine, Page, ResolveOutcome, ResolveResult, ReturnResult, Ticket } from '../api/types';
import { BookCover } from '../components/BookCover';
import { ConfirmDialog, type ConfirmState } from '../components/ConfirmDialog';
import { ResolveModal } from '../components/ResolveModal';
import { LoadError, ResultList, SearchBar, useSearch } from '../components/SearchBar';
import { DataTable, ListPanel, SplitView } from '../components/SplitView';
import type { StatusMessage } from '../components/StatusBanner';
import { TicketForm } from '../components/TicketForm';
import { TicketListPanel, ticketDates } from '../components/TicketListPanel';
import {
  copyStateLabel,
  discountLabel,
  fineKindLabel,
  formatDate,
  formatDateTime,
  formatVnd,
  memberStatusLabel,
  overdueNote,
  reportKindLabel,
  reportSourceLabel,
  ticketSourceLabel,
  ticketStatusLabel
} from '../lib/format';
import { navigateTo } from '../lib/router';
import { useEntryQuery } from '../lib/useEntryQuery';
import { notify } from '../lib/toast';
import { type Live, refreshAll, useLive } from '../lib/useLive';
import type { TicketList } from '../lib/views';

const LISTS: { key: TicketList; label: string }[] = [
  { key: 'member', label: 'Thành viên' },
  { key: 'book', label: 'Sách' }
];

export default function TicketsPage() {
  const entry = useEntryQuery();
  const [selected, setSelected] = useState<string | null>(entry.get('ticketId'));
  const [creating, setCreating] = useState<{ memberId?: string; titleId?: string; copyId?: string } | null>(() =>
    entry.has('new')
      ? {
          memberId: entry.get('memberId') ?? undefined,
          titleId: entry.get('titleId') ?? undefined,
          copyId: entry.get('copyId') ?? undefined
        }
      : null
  );

  function choose(t: Ticket) {
    notify(null);
    setSelected(t.ticketId);
  }
  const search = useSearch((q, page, size) => api.deskTickets({ q, page, size }), choose);
  // The desk's work lists, shown until something is searched for.
  const idle = search.query === null;
  const ready = useLive(idle ? 'ready' : null, () => api.deskTickets({ status: 'READY', size: 50 }));
  const reported = useLive(idle ? 'reported' : null, () => api.deskTickets({ status: 'REPORTED', size: 50 }));

  return (
    <div className="stack-md">
      <h1 className="page-title">Phiếu mượn</h1>
      <SearchBar
        label="Tìm phiếu mượn"
        placeholder="Mã phiếu, tên, SĐT, CCCD, số thẻ, tên sách, ISBN, mã vạch hoặc tag"
        createLabel="Tạo phiếu mượn"
        onSearch={search.submit}
        onClear={search.clear}
        onCreate={() => setCreating({})}
      />
      <ResultList
        search={search}
        noun="phiếu"
        itemKey={(t) => t.ticketId}
        selectedKey={selected}
        onChoose={choose}
        render={(t) => <TicketRow ticket={t} />}
      />
      {idle ? (
        <div className="two-col">
          <WorkList
            title="Chờ lấy"
            live={ready}
            empty="Không có sách nào đang chờ lấy."
            selected={selected}
            onChoose={choose}
            render={(t) => <TicketRow ticket={t} />}
          />
          <WorkList
            title={`Cần xác nhận${reported.data ? ` (${reported.data.total})` : ''}`}
            live={reported}
            empty="Không có báo mất hay hỏng nào chờ xác nhận."
            selected={selected}
            onChoose={choose}
            render={(t) => <ReportRow ticket={t} />}
          />
        </div>
      ) : null}

      {selected ? <TicketView key={selected} ticketId={selected} onOpen={setSelected} /> : null}

      {creating ? (
        <TicketForm
          {...creating}
          onClose={() => setCreating(null)}
          onDone={(t) => {
            setSelected(t.ticketId);
            notify({ kind: 'ok', text: `Đã giao "${t.title}" cho ${t.memberName}, hạn trả ${formatDate(t.dueAt)}.` });
          }}
        />
      ) : null}
    </div>
  );
}

interface WorkListProps {
  title: string;
  live: Live<Page<Ticket>>;
  empty: string;
  selected: string | null;
  onChoose: (t: Ticket) => void;
  render: (t: Ticket) => ReactNode;
}

function WorkList({ title, live, empty, selected, onChoose, render }: WorkListProps) {
  return (
    <ListPanel title={title} live={live}>
      {({ items, total }) =>
        items.length === 0 ? (
          <p className="muted">{empty}</p>
        ) : (
          <>
            <ul className="result-list">
              {items.map((t) => (
                <li key={t.ticketId}>
                  <button type="button" className="result-row" aria-current={selected === t.ticketId} onClick={() => onChoose(t)}>
                    {render(t)}
                  </button>
                </li>
              ))}
            </ul>
            {total > items.length ? <p className="muted">Còn {total - items.length} phiếu nữa chưa hiện.</p> : null}
          </>
        )
      }
    </ListPanel>
  );
}

/** A row of the "Cần xác nhận" list: who has the book, what was reported, by whom and since when. */
function ReportRow({ ticket: t }: { ticket: Ticket }) {
  return (
    <>
      <strong>
        <span className="mono">{t.code}</span> · {t.title}
      </strong>
      <span className="muted">
        {t.memberName}
        {t.report ? ` · ${reportSourceLabel(t.report, t.overdueDays)} · từ ${formatDate(t.report.reportedAt)}` : ''}
      </span>
      {t.report ? (
        <span className="badges">
          <span className="badge badge-danger">{reportKindLabel(t.report.kind)}</span>
        </span>
      ) : null}
    </>
  );
}

function TicketRow({ ticket: t }: { ticket: Ticket }) {
  return (
    <>
      <strong>
        <span className="mono">{t.code}</span> · {t.title}
      </strong>
      <span className="muted">
        {t.memberName ?? '(phiếu đã đóng)'}
        {t.barcode ? ` · mã vạch ${t.barcode}` : ''}
        {t.shelf ? ` · kệ ${t.shelf}${t.fromShelf ? ' (lấy từ kệ)' : ''}` : ''}
        {' · '}
        {ticketDates(t)}
      </span>
      <span className="badges">
        <span className={`badge ${t.status === 'READY' ? 'badge-warn' : t.status === 'BORROWED' ? 'badge-ok' : 'badge-neutral'}`}>
          {ticketStatusLabel(t.status)}
        </span>
        {t.overdueDays > 0 ? <span className="badge badge-danger">Quá hạn {t.overdueDays} ngày</span> : null}
        {t.report ? <span className="badge badge-danger">Báo {reportKindLabel(t.report.kind).toLowerCase()}</span> : null}
      </span>
    </>
  );
}

function returnMessage(res: ReturnResult): StatusMessage {
  const fine = res.fine ? ` Trả quá hạn, tiền phạt ${formatVnd(res.fine.amountVnd)}.` : '';
  // Said first: the copy must not go back on the open shelf.
  if (res.heldFor) {
    return {
      kind: 'info',
      text: `Bản này đang được giữ cho ${res.heldFor.fullName} (đặt trước) đến ${formatDate(res.heldFor.holdUntil)}: hãy để lên kệ sách đặt trước, không xếp lại kệ.${fine}`
    };
  }
  return res.fine
    ? { kind: 'error', text: `Đã trả sách quá hạn: ${res.loan.title}. Tiền phạt phát sinh: ${formatVnd(res.fine.amountVnd)}.` }
    : { kind: 'ok', text: `Đã trả sách đúng hạn: ${res.loan.title} (${res.loan.barcode}). Không ai chờ: xếp lại kệ.` };
}

const RESOLVED: Record<ResolveOutcome, string> = {
  LOST: 'Đã ghi nhận mất sách',
  DAMAGED_MAJOR: 'Đã ghi nhận hỏng nặng, bản sao rút khỏi kho',
  DAMAGED_MINOR: 'Đã ghi nhận hỏng nhẹ, nhận lại sách',
  DISMISS: 'Đã đóng báo cáo, bạn đọc tiếp tục mượn'
};

function resolveMessage(res: ResolveResult, outcome: ResolveOutcome): StatusMessage {
  const owed = [res.charge, res.overdueFine]
    .filter((f): f is Fine => f !== null && f.amountVnd > 0)
    .map((f) => `${fineKindLabel(f.kind).toLowerCase()} ${formatVnd(f.amountVnd)}`);
  const money = owed.length > 0 ? ` Phải trả (trong app hoặc tại quầy): ${owed.join(', ')}.` : outcome === 'DISMISS' ? '' : ' Không thu tiền.';
  const done = `${RESOLVED[outcome]}: phiếu ${res.ticket.code}.${money}`;
  // Said first: the copy must not go back on the open shelf.
  if (res.heldFor) {
    return {
      kind: 'info',
      text: `Bản này đang được giữ cho ${res.heldFor.fullName} (đặt trước) đến ${formatDate(res.heldFor.holdUntil)}: hãy để lên kệ sách đặt trước, không xếp lại kệ. ${done}`
    };
  }
  return { kind: owed.length > 0 ? 'error' : 'ok', text: done };
}

function TicketView({ ticketId, onOpen }: { ticketId: string; onOpen: (ticketId: string) => void }) {
  const live = useLive(`ticket|${ticketId}`, () => api.deskTicket(ticketId));
  const [fines, setFines] = useState<Fine[]>([]);
  const [confirm, setConfirm] = useState<ConfirmState | null>(null);
  const [handingOver, setHandingOver] = useState(false);
  const [resolving, setResolving] = useState(false);
  const [busy, setBusy] = useState(false);

  async function act(action: () => Promise<StatusMessage>) {
    setBusy(true);
    try {
      notify(await action());
      refreshAll();
    } catch (err) {
      notify({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }

  const ticket = live.data;
  if (!ticket) {
    return live.error ? <LoadError message={live.error} onRetry={live.reload} /> : <p className="muted">Đang tải phiếu…</p>;
  }
  const open = ticket.status === 'WAITING' || ticket.status === 'READY';

  function cancel(t: Ticket) {
    setConfirm({
      title: 'Huỷ phiếu',
      body: `Huỷ phiếu ${t.code} (${t.title}) của ${t.memberName}?`,
      confirmLabel: 'Huỷ phiếu',
      danger: true,
      onConfirm: () =>
        act(async () => {
          await api.cancelTicket(t.ticketId);
          return { kind: 'ok', text: `Đã huỷ phiếu ${t.code}.` };
        })
    });
  }

  const giveBack = () =>
    act(async () => {
      const res = await api.returnTicket(ticketId);
      setFines(res.fine ? [res.fine] : []);
      return returnMessage(res);
    });

  function payFine(fine: Fine) {
    const amount = fine.amountVnd;
    setConfirm({
      title: 'Ghi nhận thu tiền phạt',
      body: `Ghi nhận đã thu khoản ${fineKindLabel(fine.kind).toLowerCase()} ${formatVnd(amount)}?`,
      confirmLabel: 'Xác nhận đã thu',
      onConfirm: () =>
        act(async () => {
          const paid = await api.payFine(fine.fineId);
          setFines((all) => all.map((f) => (f.fineId === paid.fineId ? paid : f)));
          return { kind: 'ok', text: `Đã ghi nhận thu tiền phạt ${formatVnd(amount)}.` };
        })
    });
  }

  const info = (
    <>
      <h2 className="section-title mono">{ticket.code}</h2>
      <div className="badges">
        <span className="badge badge-neutral">{ticketStatusLabel(ticket.status)}</span>
        <span className="badge badge-neutral">{ticketSourceLabel(ticket.source)}</span>
      </div>
      {live.error ? <LoadError message={live.error} onRetry={live.reload} /> : null}
      <dl className="kv-grid">
        <dt>Thành viên</dt>
        <dd>{ticket.memberName ?? '(phiếu đã đóng)'}</dd>
        <dt>Sách</dt>
        <dd>{ticket.title}</dd>
        <dt>Mã vạch</dt>
        <dd className="mono">{ticket.barcode ?? '—'}</dd>
        <dt>Kệ</dt>
        <dd>
          {ticket.shelf ?? '—'}
          {ticket.status === 'READY' && ticket.fromShelf ? ' (sách còn trên kệ, lấy ra)' : ''}
        </dd>
        <dt>Ngày tạo</dt>
        <dd className="tabular">{formatDateTime(ticket.createdAt)}</dd>
        {ticket.holdUntil ? (
          <>
            <dt>Giữ đến</dt>
            <dd className="tabular">{formatDateTime(ticket.holdUntil)}</dd>
          </>
        ) : null}
        {ticket.outAt ? (
          <>
            <dt>Ngày mượn</dt>
            <dd className="tabular">{formatDate(ticket.outAt)}</dd>
            <dt>Hạn trả</dt>
            <dd className="tabular">
              {formatDate(ticket.dueAt)}
              {overdueNote(ticket) ? <div className="text-danger">{overdueNote(ticket)}</div> : null}
            </dd>
            <dt>Đã gia hạn</dt>
            <dd className="tabular">{ticket.renewals} lần</dd>
          </>
        ) : null}
        {ticket.returnedAt ? (
          <>
            <dt>Ngày trả</dt>
            <dd className="tabular">{formatDateTime(ticket.returnedAt)}</dd>
          </>
        ) : null}
        {ticket.report ? (
          <>
            <dt>Báo {reportKindLabel(ticket.report.kind).toLowerCase()}</dt>
            <dd className="text-danger">
              {reportSourceLabel(ticket.report, ticket.overdueDays)} · từ {formatDateTime(ticket.report.reportedAt)}
            </dd>
          </>
        ) : null}
      </dl>
      <div className="row">
        {open ? (
          <>
            <button type="button" className="btn btn-primary" disabled={busy} onClick={() => setHandingOver(true)}>
              Giao sách
            </button>
            <button type="button" className="btn btn-danger" disabled={busy} onClick={() => cancel(ticket)}>
              Huỷ
            </button>
          </>
        ) : null}
        {ticket.status === 'BORROWED' ? (
          <>
            <button type="button" className="btn btn-primary" disabled={busy} aria-busy={busy} onClick={() => void giveBack()}>
              Nhận trả
            </button>
            <button type="button" className={`btn ${ticket.report ? 'btn-danger' : ''}`} disabled={busy} onClick={() => setResolving(true)}>
              Mất / hỏng
            </button>
          </>
        ) : null}
      </div>
      {fines
        .filter((f) => !f.paidAt)
        .map((f) => (
          <button key={f.fineId} type="button" className="btn" disabled={busy} onClick={() => payFine(f)}>
            Ghi nhận đã thu {fineKindLabel(f.kind).toLowerCase()} {formatVnd(f.amountVnd)}
          </button>
        ))}
    </>
  );

  return (
    <>
      <SplitView
        info={info}
        lists={LISTS}
        initial={['member', 'book']}
        render={(list) =>
          list === 'member' ? <MemberPanel ticket={ticket} onOpen={onOpen} /> : <BookPanel titleId={ticket.titleId} copyId={ticket.copyId} />
        }
      />
      {handingOver ? (
        <TicketForm
          ticket={ticket}
          onClose={() => setHandingOver(false)}
          onDone={(t) => notify({ kind: 'ok', text: `Đã giao sách, hạn trả ${formatDate(t.dueAt)}.` })}
        />
      ) : null}
      {resolving ? (
        <ResolveModal
          ticket={ticket}
          onClose={() => setResolving(false)}
          onDone={(res, outcome) => {
            setFines([res.charge, res.overdueFine].filter((f): f is Fine => f !== null));
            notify(resolveMessage(res, outcome));
          }}
        />
      ) : null}
      <ConfirmDialog request={confirm} busy={busy} onClose={() => setConfirm(null)} />
    </>
  );
}

function MemberPanel({ ticket, onOpen }: { ticket: Ticket; onOpen: (ticketId: string) => void }) {
  const id = ticket.memberId;
  const member = useLive(id ? `ticket-member|${id}` : null, () => api.memberDetail(id ?? ''));
  if (!id) {
    return (
      <section className="panel">
        <h2 className="section-title">Thành viên</h2>
        <p className="muted">Phiếu đã đóng: không xem được người mượn.</p>
      </section>
    );
  }
  return (
    <div className="stack-md">
      <ListPanel title="Thành viên" live={member}>
        {(m) => (
          <>
            <p>
              <strong>{m.fullName}</strong> · {m.email} · {m.phone ?? '—'}
            </p>
            <div className="badges">
              <span className={`badge ${m.status === 'ACTIVE' ? 'badge-ok' : 'badge-danger'}`}>{memberStatusLabel(m.status)}</span>
              {m.discounts.map((d) => (
                <span key={d} className="badge badge-neutral">
                  {discountLabel(d)}
                </span>
              ))}
            </div>
            <div>
              <button type="button" className="btn btn-sm" onClick={() => navigateTo('members', { memberId: id })}>
                Mở hồ sơ
              </button>
            </div>
          </>
        )}
      </ListPanel>
      <TicketListPanel
        title="Phiếu đang mở của thành viên"
        of={{ memberId: id }}
        statuses={['BORROWED', 'READY', 'WAITING']}
        highlightId={ticket.ticketId}
        empty="Không có phiếu nào đang mở."
        onOpen={onOpen}
      />
    </div>
  );
}

function BookPanel({ titleId, copyId }: { titleId: string; copyId: string | null }) {
  const live = useLive(`ticket-book|${titleId}`, async () => {
    const [title, copies] = await Promise.all([api.titleDetail(titleId), api.titleCopies(titleId)]);
    return { title, copies };
  });
  return (
    <ListPanel title="Sách" live={live}>
      {({ title, copies }) => (
        <>
          <BookCover url={title.coverUrl} />
          <p>
            <strong>{title.title}</strong> · {title.authors.join(', ')} · còn {title.copiesAvailable}/{title.copiesTotal} bản
          </p>
          <DataTable head={['Mã vạch', 'Kệ', 'Tình trạng']} empty="Đầu sách này chưa có bản sao.">
            {copies.map((c) => (
              <tr key={c.copyId} className={c.copyId === copyId ? 'highlight' : undefined}>
                <td className="mono">{c.barcode}</td>
                <td>{c.shelf ?? ''}</td>
                <td>{copyStateLabel(c)}</td>
              </tr>
            ))}
          </DataTable>
          <div>
            <button type="button" className="btn btn-sm" onClick={() => navigateTo('books', { titleId })}>
              Mở sách
            </button>
          </div>
        </>
      )}
    </ListPanel>
  );
}
