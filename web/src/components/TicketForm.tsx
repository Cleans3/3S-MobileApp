import { type FormEvent, useEffect, useRef, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import type { DeskTitle, MemberSummary, Ticket } from '../api/types';
import { addDays, copyStateLabel, formatDate, isFreeCopy, todayIsoDate } from '../lib/format';
import { problemText } from '../lib/problems';
import { whyNoFreeCopy } from '../lib/transfer';
import { refreshAll, useLive } from '../lib/useLive';
import { Modal } from './Modal';
import { ProblemList } from './ProblemsModal';
import { LoadError, ResultList, useSearch } from './SearchBar';

interface TicketFormProps {
  /** Hand this waiting or ready ticket over; absent creates a new one. */
  ticket?: Ticket;
  memberId?: string;
  titleId?: string;
  copyId?: string;
  onDone: (ticket: Ticket) => void;
  onClose: () => void;
}

export function TicketForm({ ticket, onDone, onClose, ...filled }: TicketFormProps) {
  const [memberId, setMemberId] = useState<string | null>(ticket?.memberId ?? filled.memberId ?? null);
  const [copyId, setCopyId] = useState<string | null>(filled.copyId ?? null);
  const [date, setDate] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const sides = useRef<HTMLDivElement>(null);

  // A USB scanner types into whatever has focus: keep it on the first side still to be chosen.
  useEffect(() => {
    sides.current?.querySelector<HTMLElement>('[data-autofocus]')?.focus();
  }, [memberId, copyId]);

  const policy = useLive('policy', () => api.policy());
  const today = todayIsoDate();
  const latest = policy.data ? addDays(today, policy.data.loanDays) : '';
  // Absent means "today + loanDays" to the server, which counts in the library's time zone.
  const dueDate = date && date !== latest ? date : undefined;

  const ready = ticket ? ticket.status === 'READY' || copyId !== null : memberId !== null && copyId !== null;
  const known = ticket !== undefined || memberId !== null || copyId !== null;
  const check = useLive(known ? `check|${ticket?.ticketId}|${memberId}|${copyId}|${dueDate}` : null, () =>
    api.checkTicket(
      ticket
        ? { ticketId: ticket.ticketId, copyId: copyId ?? undefined, dueDate }
        : { memberId: memberId ?? undefined, copyId: copyId ?? undefined, dueDate }
    )
  );
  const problems = {
    member: check.data?.member.map(problemText) ?? [],
    copy: check.data?.copy.map(problemText) ?? [],
    date: check.data?.date.map(problemText) ?? []
  };
  const blocked = !ready || !check.data || problems.member.length + problems.copy.length + problems.date.length > 0;

  async function confirm() {
    setBusy(true);
    setError(null);
    try {
      const done = ticket
        ? await api.handOverTicket(ticket.ticketId, copyId ?? undefined, dueDate)
        : await api.createTicket(memberId ?? '', copyId ?? '', dueDate);
      refreshAll();
      onDone(done);
      onClose();
    } catch (err) {
      setError(toUserErrorMessage(err));
      check.reload();
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal title={ticket ? `Giao sách · ${ticket.code}` : 'Tạo phiếu mượn'} busy={busy} onClose={onClose}>
      <div ref={sides} className="stack-md">
        <section className="stack-sm" aria-label="Thành viên">
          <h3 className="section-title">Thành viên</h3>
          {ticket ? (
            <p>{ticket.memberName}</p>
          ) : memberId ? (
            <ChosenMember id={memberId} onChange={() => setMemberId(null)} />
          ) : (
            <MemberPicker onPick={setMemberId} />
          )}
          <ProblemList problems={problems.member} />
        </section>

        <section className="stack-sm" aria-label="Sách">
          <h3 className="section-title">Sách</h3>
          {ticket?.status === 'READY' ? (
            <p>
              {ticket.title} · mã vạch <span className="mono">{ticket.barcode}</span>
              {ticket.fromShelf ? ` · lấy từ kệ ${ticket.shelf ?? ''}` : ''}
            </p>
          ) : (
            <CopyPicker fixedTitleId={ticket?.titleId} titleId={filled.titleId} copyId={copyId} onPick={setCopyId} />
          )}
          <ProblemList problems={problems.copy} />
        </section>
      </div>

      <div className="field">
        <label className="field-label" htmlFor="ticket-due">
          Ngày trả
        </label>
        <input
          id="ticket-due"
          type="date"
          className="input"
          min={addDays(today, 1)}
          max={latest}
          value={date || latest}
          onChange={(e) => setDate(e.target.value)}
        />
        {latest ? <span className="muted">Muộn nhất {formatDate(latest)}</span> : null}
        <ProblemList problems={problems.date} />
      </div>

      {policy.error ? <LoadError message={policy.error} onRetry={policy.reload} /> : null}
      {check.error ? <LoadError message={check.error} onRetry={check.reload} /> : null}
      {error ? (
        <div className="banner banner-error" role="alert">
          {error}
        </div>
      ) : null}

      <div className="dialog-actions">
        <button type="button" className="btn" disabled={busy} onClick={onClose}>
          Hủy
        </button>
        <button type="button" className="btn btn-primary" disabled={busy || blocked} aria-busy={busy} onClick={() => void confirm()}>
          {ticket ? 'Giao sách' : 'Tạo phiếu'}
        </button>
      </div>
    </Modal>
  );
}

function PickerSearch({ label, placeholder, onSearch }: { label: string; placeholder: string; onSearch: (q: string) => void }) {
  const [value, setValue] = useState('');
  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (value.trim()) onSearch(value.trim());
  }
  return (
    <form className="row" role="search" onSubmit={handleSubmit}>
      <input
        type="search"
        className="input grow"
        aria-label={label}
        placeholder={placeholder}
        maxLength={100}
        data-autofocus
        value={value}
        onChange={(e) => setValue(e.target.value)}
      />
      <button type="submit" className="btn">
        Tìm
      </button>
    </form>
  );
}

function ChosenMember({ id, onChange }: { id: string; onChange: () => void }) {
  const member = useLive(`picked-member|${id}`, () => api.memberDetail(id));
  return (
    <div className="row-between">
      <span>{member.data ? `${member.data.fullName} · ${member.data.email}` : (member.error ?? 'Đang tải…')}</span>
      <button type="button" className="btn btn-sm" onClick={onChange}>
        Đổi thành viên
      </button>
    </div>
  );
}

function MemberPicker({ onPick }: { onPick: (memberId: string) => void }) {
  const choose = (m: MemberSummary) => onPick(m.memberId);
  const search = useSearch((q, page, size) => api.searchMembers(q, page, size), choose);
  return (
    <>
      <PickerSearch label="Tìm thành viên" placeholder="Tên, SĐT, CCCD, số thẻ…" onSearch={search.submit} />
      <ResultList
        search={search}
        noun="thành viên"
        itemKey={(m) => m.memberId}
        selectedKey={null}
        onChoose={choose}
        render={(m) => (
          <>
            <strong>{m.fullName}</strong>
            <span className="muted">{m.email}</span>
          </>
        )}
      />
    </>
  );
}

interface CopyPickerProps {
  /** Set by the ticket: only copies of this title. */
  fixedTitleId?: string;
  /** Filled in by the page the staff came from. */
  titleId?: string;
  copyId: string | null;
  onPick: (copyId: string | null) => void;
}

function CopyPicker({ fixedTitleId, titleId: startTitleId, copyId, onPick }: CopyPickerProps) {
  const [picked, setPicked] = useState<{ titleId: string; matchedCopyId: string | null } | null>(() => {
    const titleId = fixedTitleId ?? startTitleId;
    return titleId ? { titleId, matchedCopyId: null } : null;
  });

  function chooseTitle(t: DeskTitle) {
    onPick(null);
    setPicked({ titleId: t.titleId, matchedCopyId: t.matchedCopyId });
  }
  const search = useSearch((q, page, size) => api.searchDeskTitles(q, page, size), chooseTitle);

  if (!picked) {
    return (
      <>
        <PickerSearch label="Tìm sách" placeholder="Quét mã vạch, hoặc tên sách, ISBN…" onSearch={search.submit} />
        <ResultList
          search={search}
          noun="đầu sách"
          itemKey={(t) => t.titleId}
          selectedKey={null}
          onChoose={chooseTitle}
          render={(t) => (
            <>
              <strong>{t.title}</strong>
              <span className="muted">
                còn {t.copiesAvailable}/{t.copiesTotal} bản
              </span>
            </>
          )}
        />
      </>
    );
  }

  return (
    <CopyChoice
      key={picked.titleId}
      titleId={picked.titleId}
      matchedCopyId={picked.matchedCopyId}
      copyId={copyId}
      onPick={onPick}
      onChangeTitle={
        fixedTitleId
          ? undefined
          : () => {
              onPick(null);
              setPicked(null);
              search.clear();
            }
      }
    />
  );
}

interface CopyChoiceProps {
  titleId: string;
  matchedCopyId: string | null;
  copyId: string | null;
  onPick: (copyId: string) => void;
  onChangeTitle?: () => void;
}

function CopyChoice({ titleId, matchedCopyId, copyId, onPick, onChangeTitle }: CopyChoiceProps) {
  const title = useLive(`picked-title|${titleId}`, () => api.titleDetail(titleId));
  const copies = useLive(`picked-copies|${titleId}`, () => api.titleCopies(titleId));
  const [autoDone, setAutoDone] = useState(false);

  // The scanned copy, or else the first free one, is picked for the staff.
  useEffect(() => {
    if (!copies.data || autoDone) return;
    setAutoDone(true);
    if (copyId) return;
    const auto = matchedCopyId ?? copies.data.find(isFreeCopy)?.copyId;
    if (auto) onPick(auto);
  }, [copies.data]);

  const chosen = copies.data?.find((c) => c.copyId === copyId);
  const others = copies.data?.filter((c) => isFreeCopy(c) && c.copyId !== copyId) ?? [];
  const nothingFree = copies.data && !chosen && others.length === 0 ? copies.data : null;
  const why = useLive(nothingFree ? `why|${titleId}` : null, () => whyNoFreeCopy(titleId, nothingFree ?? []));

  return (
    <>
      <div className="row-between">
        <strong>{title.data?.title ?? title.error ?? 'Đang tải…'}</strong>
        {onChangeTitle ? (
          <button type="button" className="btn btn-sm" onClick={onChangeTitle}>
            Đổi sách
          </button>
        ) : null}
      </div>
      {copies.error ? <LoadError message={copies.error} onRetry={copies.reload} /> : null}
      {chosen ? (
        <p className="chosen-copy">
          Bản đã chọn: <strong className="mono">{chosen.barcode}</strong>
          {chosen.shelf ? ` · kệ ${chosen.shelf}` : ''} · {copyStateLabel(chosen)}
        </p>
      ) : null}
      {others.length > 0 ? (
        <div className="row copy-list" role="group" aria-label={chosen ? 'Đổi sang bản rảnh khác' : 'Chọn bản sao'}>
          {others.map((c) => (
            <button key={c.copyId} type="button" className="btn btn-sm mono" onClick={() => onPick(c.copyId)}>
              {c.barcode}
            </button>
          ))}
        </div>
      ) : null}
      {why.data ? <ProblemList problems={why.data} /> : null}
      {why.error ? <LoadError message={why.error} onRetry={why.reload} /> : null}
    </>
  );
}
