import { type FormEvent, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import type { ResolveOutcome, ResolveResult, Ticket } from '../api/types';
import { formatDate, formatVnd, overdueNote, parseVnd, reportKindLabel, reportSourceLabel } from '../lib/format';
import { refreshAll } from '../lib/useLive';
import { MAX_CHARGE_VND } from '../lib/validation';
import { Modal } from './Modal';

const OUTCOMES: { key: ResolveOutcome; label: string }[] = [
  { key: 'LOST', label: 'Mất' },
  { key: 'DAMAGED_MAJOR', label: 'Hỏng nặng' },
  { key: 'DAMAGED_MINOR', label: 'Hỏng nhẹ' },
  { key: 'DISMISS', label: 'Không có vấn đề' }
];

export interface ResolveDraft {
  outcome: ResolveOutcome | null;
  /** What the librarian typed; null = untouched, the box shows the current suggestion. */
  amount: string | null;
}

/** Preselected from the report: a damage report starts at the cheaper outcome, the librarian raises it after looking. */
export function initialDraft(ticket: Pick<Ticket, 'report'>): ResolveDraft {
  const kind = ticket.report?.kind;
  return { outcome: kind === 'LOST' ? 'LOST' : kind === 'DAMAGED' ? 'DAMAGED_MINOR' : null, amount: null };
}

export function suggestedVnd(ticket: Pick<Ticket, 'charges'>, outcome: ResolveOutcome | null): number | null {
  const c = ticket.charges;
  if (!c) return null;
  switch (outcome) {
    case 'LOST':
      return c.lostVnd;
    case 'DAMAGED_MAJOR':
      return c.majorVnd;
    case 'DAMAGED_MINOR':
      return c.minorVnd;
    default:
      return null;
  }
}

/** The amount box: the edit when there is one, else the suggestion of the ticket as last loaded. */
export function shownAmount(draft: ResolveDraft, ticket: Pick<Ticket, 'charges'>): string {
  if (draft.amount !== null) return draft.amount;
  const suggested = suggestedVnd(ticket, draft.outcome);
  return suggested === null ? '' : String(suggested);
}

/** chargeVnd to send: undefined = the server's own suggestion, null = the box holds no valid amount. */
export function chargeToSend(draft: ResolveDraft): number | undefined | null {
  if (draft.outcome === 'DISMISS' || draft.amount === null) return undefined;
  const amount = parseVnd(draft.amount);
  return amount !== null && amount <= MAX_CHARGE_VND ? amount : null;
}

function consequence(outcome: ResolveOutcome, amount: number | null): string {
  const money = amount === null ? 'thu tiền đền theo mức gợi ý' : amount === 0 ? 'không thu tiền' : `thu ${formatVnd(amount)}`;
  switch (outcome) {
    case 'LOST':
      return `Đóng phiếu, bản sao ghi là mất, ${money}.`;
    case 'DAMAGED_MAJOR':
      return `Đóng phiếu, bản sao rút khỏi kho, ${money}.`;
    case 'DAMAGED_MINOR':
      return `Đóng phiếu như nhận trả, bản sao vẫn cho mượn (giữ cho người đặt trước nếu có), ${money}.`;
    case 'DISMISS':
      return 'Đóng báo cáo, bạn đọc tiếp tục mượn sách. Không thu tiền.';
  }
}

interface ResolveModalProps {
  /** The live ticket: a refresh replaces it, never the librarian's edit. */
  ticket: Ticket;
  onDone: (result: ResolveResult, outcome: ResolveOutcome) => void;
  onClose: () => void;
}

export function ResolveModal({ ticket, onDone, onClose }: ResolveModalProps) {
  const [draft, setDraft] = useState(() => initialDraft(ticket));
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const outcomes = OUTCOMES.filter((o) => o.key !== 'DISMISS' || ticket.report !== null);
  const charged = draft.outcome !== null && draft.outcome !== 'DISMISS';
  const charge = chargeToSend(draft);
  const amount = charge === undefined ? suggestedVnd(ticket, draft.outcome) : charge;
  const overdue = overdueNote(ticket);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (draft.outcome === null || charge === null) return;
    setBusy(true);
    setError(null);
    try {
      const result = await api.resolveTicket(ticket.ticketId, draft.outcome, charge);
      refreshAll();
      onDone(result, draft.outcome);
      onClose();
    } catch (err) {
      setError(toUserErrorMessage(err));
      setBusy(false);
    }
  }

  return (
    <Modal title={`Mất / hỏng · ${ticket.code}`} busy={busy} onClose={onClose}>
      <form className="stack-md" noValidate onSubmit={handleSubmit}>
        <p>
          {ticket.title} · {ticket.memberName}
          {ticket.report ? (
            <span className="muted">
              {' '}
              · báo {reportKindLabel(ticket.report.kind).toLowerCase()} ({reportSourceLabel(ticket.report, ticket.overdueDays)}) từ{' '}
              {formatDate(ticket.report.reportedAt)}
            </span>
          ) : null}
        </p>
        <fieldset className="fieldset">
          <legend className="field-label">Kết quả</legend>
          {outcomes.map((o) => (
            <label key={o.key} className="checkbox-label">
              <input
                type="radio"
                name="resolve-outcome"
                value={o.key}
                checked={draft.outcome === o.key}
                disabled={busy}
                onChange={() => setDraft({ outcome: o.key, amount: null })}
              />
              {o.label}
            </label>
          ))}
        </fieldset>
        {charged ? (
          <div className="field">
            <label className="field-label" htmlFor="resolve-amount">
              Tiền đền (VND, 0 = không thu)
            </label>
            <input
              id="resolve-amount"
              className="input tabular"
              inputMode="numeric"
              autoComplete="off"
              disabled={busy}
              value={shownAmount(draft, ticket)}
              onChange={(e) => setDraft({ ...draft, amount: e.target.value })}
            />
            {charge === null ? <span className="text-danger">Nhập số tiền từ 0 đến {formatVnd(MAX_CHARGE_VND)}.</span> : null}
          </div>
        ) : null}
        {draft.outcome ? (
          <p>
            {consequence(draft.outcome, amount)}
            {overdue && draft.outcome !== 'DISMISS' ? ` Kèm phạt quá hạn như khi trả (${overdue.toLowerCase()}).` : ''}
          </p>
        ) : (
          <p className="muted">Chọn một kết quả.</p>
        )}
        {error ? (
          <div className="banner banner-error" role="alert">
            {error}
          </div>
        ) : null}
        <div className="dialog-actions">
          <button type="button" className="btn" disabled={busy} onClick={onClose}>
            Hủy
          </button>
          <button
            type="submit"
            className="btn btn-primary"
            disabled={busy || draft.outcome === null || charge === null}
            aria-busy={busy}
          >
            Xác nhận
          </button>
        </div>
      </form>
    </Modal>
  );
}
