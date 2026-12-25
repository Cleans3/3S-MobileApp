import { type FormEvent, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import { formatDate, formatDateTime, formatVnd, parseVnd, paymentAmount, paymentLabel, todayIsoDate } from '../lib/format';
import { refreshAll, useLive } from '../lib/useLive';
import { MAX_CASH_TOPUP_VND, MIN_CASH_TOPUP_VND } from '../lib/validation';
import { ConfirmDialog, type ConfirmState } from './ConfirmDialog';
import { Pager } from './SearchBar';
import { DataTable, ListPanel } from './SplitView';
import { StatusBanner, type StatusMessage } from './StatusBanner';

const PAGE = 10;

/** Balance, annual fee, cash in and out at the desk, and every payment. */
export function PaymentsPanel({ memberId, memberName }: { memberId: string; memberName: string }) {
  const [page, setPage] = useState(0);
  const wallet = useLive(`wallet|${memberId}`, () => api.memberWallet(memberId));
  const payments = useLive(`payments|${memberId}|${page}`, () => api.memberPayments(memberId, page, PAGE));
  const [status, setStatus] = useState<StatusMessage | null>(null);
  const [confirm, setConfirm] = useState<ConfirmState | null>(null);
  const [busy, setBusy] = useState(false);

  function ask(amount: number, refund: boolean) {
    setConfirm({
      title: refund ? 'Hoàn tiền mặt' : 'Nạp tiền mặt',
      body: refund
        ? `Trả lại ${formatVnd(amount)} tiền mặt cho ${memberName} từ số dư ví?`
        : `Đã nhận ${formatVnd(amount)} tiền mặt từ ${memberName} và nạp vào ví?`,
      confirmLabel: refund ? 'Hoàn tiền' : 'Nạp tiền',
      onConfirm: async () => {
        setBusy(true);
        try {
          const updated = await (refund ? api.refundWallet(memberId, amount) : api.cashTopup(memberId, amount));
          setStatus({
            kind: 'ok',
            text: `Đã ${refund ? 'hoàn' : 'nạp'} ${formatVnd(amount)}. Số dư mới ${formatVnd(updated.balanceVnd)}.`
          });
          refreshAll();
        } catch (err) {
          setStatus({ kind: 'error', text: toUserErrorMessage(err) });
        } finally {
          setBusy(false);
        }
      }
    });
  }

  return (
    <ListPanel title="Lịch sử thanh toán" live={wallet}>
      {({ balanceVnd, feePaidUntil }) => (
        <>
          <p>
            Số dư <strong className="tabular">{formatVnd(balanceVnd)}</strong>
            {' · '}
            {feePaidUntil < todayIsoDate() ? 'Phí thường niên chưa đóng' : `Đã đóng phí đến ${formatDate(feePaidUntil)}`}
          </p>
          <MoneyForm
            id="cash-topup"
            label="Nạp tiền mặt (VND)"
            action="Nạp tiền"
            min={MIN_CASH_TOPUP_VND}
            max={MAX_CASH_TOPUP_VND}
            disabled={busy}
            onAmount={(amount) => ask(amount, false)}
          />
          {balanceVnd > 0 ? (
            <MoneyForm
              id="cash-refund"
              label="Hoàn tiền mặt (VND)"
              action="Hoàn tiền"
              min={1}
              max={balanceVnd}
              disabled={busy}
              onAmount={(amount) => ask(amount, true)}
            />
          ) : null}
          <StatusBanner status={status} />
          {payments.error ? <p className="text-danger">{payments.error}</p> : null}
          {payments.data ? (
            <>
              <DataTable head={['Thời điểm', 'Khoản', 'Số tiền']} empty="Chưa có giao dịch nào.">
                {payments.data.items.map((p, i) => (
                  <tr key={`${p.at}|${p.kind}|${p.refId ?? i}`}>
                    <td className="tabular">{formatDateTime(p.at)}</td>
                    <td>
                      {paymentLabel(p)}
                      {p.title ? <div className="muted">{p.title}</div> : null}
                    </td>
                    <td className="cell-num">{paymentAmount(p)}</td>
                  </tr>
                ))}
              </DataTable>
              {payments.data.total > PAGE ? (
                <Pager page={page} pages={Math.ceil(payments.data.total / PAGE)} onPage={setPage} />
              ) : null}
            </>
          ) : null}
          <ConfirmDialog request={confirm} busy={busy} onClose={() => setConfirm(null)} />
        </>
      )}
    </ListPanel>
  );
}

interface MoneyFormProps {
  id: string;
  label: string;
  action: string;
  min: number;
  max: number;
  disabled: boolean;
  onAmount: (amount: number) => void;
}

function MoneyForm({ id, label, action, min, max, disabled, onAmount }: MoneyFormProps) {
  const [text, setText] = useState('');
  const [error, setError] = useState<string | null>(null);

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const amount = parseVnd(text);
    if (amount === null || amount < min || amount > max) {
      setError(`Số tiền từ ${formatVnd(min)} đến ${formatVnd(max)}.`);
      return;
    }
    setError(null);
    setText('');
    onAmount(amount);
  }

  return (
    <form className="stack-sm" onSubmit={handleSubmit}>
      <div className="row">
        <label className="field-label" htmlFor={id}>
          {label}
        </label>
        <input
          id={id}
          className="input grow"
          inputMode="numeric"
          value={text}
          aria-invalid={Boolean(error)}
          onChange={(e) => setText(e.target.value)}
        />
        <button type="submit" className="btn" disabled={disabled}>
          {action}
        </button>
      </div>
      {error ? (
        <p className="text-danger" role="alert">
          {error}
        </p>
      ) : null}
    </form>
  );
}
