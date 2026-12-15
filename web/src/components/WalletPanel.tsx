import { type FormEvent, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import type { Wallet } from '../api/types';
import { formatDate, formatDateTime, formatVnd, parseVnd, todayIsoDate, walletKindLabel } from '../lib/format';
import { MAX_CASH_TOPUP_VND, MIN_CASH_TOPUP_VND } from '../lib/validation';
import { ConfirmDialog, type ConfirmState } from './ConfirmDialog';
import { StatusBanner, type StatusMessage } from './StatusBanner';

interface WalletPanelProps {
  memberId: string | null;
  memberName: string | null;
  wallet: Wallet | null;
  onWalletUpdated: (wallet: Wallet) => void;
}

export function WalletPanel({ memberId, memberName, wallet, onWalletUpdated }: WalletPanelProps) {
  const [amountInput, setAmountInput] = useState('');
  const [busy, setBusy] = useState(false);
  const [status, setStatus] = useState<StatusMessage | null>(null);
  const [confirmState, setConfirmState] = useState<ConfirmState | null>(null);

  const feeDue = wallet ? wallet.feePaidUntil < todayIsoDate() : false;

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (!memberId || !memberName) {
      setStatus({ kind: 'error', text: 'Chưa chọn thành viên.' });
      return;
    }
    const parsed = parseVnd(amountInput);
    if (parsed === null || parsed < MIN_CASH_TOPUP_VND || parsed > MAX_CASH_TOPUP_VND) {
      setStatus({
        kind: 'error',
        text: `Số tiền nạp từ ${formatVnd(MIN_CASH_TOPUP_VND)} đến ${formatVnd(MAX_CASH_TOPUP_VND)}.`
      });
      return;
    }
    setConfirmState({
      title: 'Xác nhận nạp tiền mặt',
      body: `Xác nhận đã nhận ${formatVnd(parsed)} tiền mặt từ ${memberName} và nạp vào ví?`,
      confirmLabel: 'Xác nhận nạp tiền',
      onConfirm: async () => {
        setBusy(true);
        try {
          const updated = await api.cashTopup(memberId, parsed);
          setAmountInput('');
          onWalletUpdated(updated);
          setStatus({
            kind: 'ok',
            text: `Đã nạp ${formatVnd(parsed)} tiền mặt. Số dư mới ${formatVnd(updated.balanceVnd)}.`
          });
        } catch (err) {
          setStatus({ kind: 'error', text: toUserErrorMessage(err) });
        } finally {
          setBusy(false);
        }
      }
    });
  }

  return (
    <section className="stack-sm">
      <h3 className="section-title">Ví &amp; phí thường niên</h3>
      {wallet ? (
        <>
          <div className="row-between">
            <div>
              <strong>Số dư:</strong> <span className="tabular">{formatVnd(wallet.balanceVnd)}</span>
            </div>
            <div className={feeDue ? 'text-danger' : 'text-ok'}>
              {feeDue
                ? `Phí thường niên: Chưa đóng, cần ${formatVnd(wallet.annualFeeVnd)}`
                : `Phí thường niên: đã đóng đến ${formatDate(wallet.feePaidUntil)} (${formatVnd(wallet.annualFeeVnd)}/năm)`}
            </div>
          </div>

          <form className="row" onSubmit={handleSubmit}>
            <label className="field-label" htmlFor="cash-topup-amount">
              Nạp tiền mặt (VND)
            </label>
            <input
              id="cash-topup-amount"
              type="text"
              inputMode="numeric"
              className="input grow"
              placeholder="10.000 – 2.000.000"
              value={amountInput}
              disabled={busy}
              onChange={(e) => setAmountInput(e.target.value)}
            />
            <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy}>
              Nạp tiền mặt
            </button>
          </form>

          <StatusBanner status={status} />

          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr>
                  <th>Thời điểm</th>
                  <th>Loại giao dịch</th>
                  <th className="cell-num">Số tiền</th>
                  <th className="cell-num">Số dư sau</th>
                </tr>
              </thead>
              <tbody>
                {wallet.transactions.length === 0 ? (
                  <tr>
                    <td colSpan={4} className="muted">
                      Chưa có giao dịch nào.
                    </td>
                  </tr>
                ) : (
                  wallet.transactions.map((tx) => (
                    <tr key={tx.txId}>
                      <td className="tabular">{formatDateTime(tx.at)}</td>
                      <td>{walletKindLabel(tx.kind)}</td>
                      <td className="cell-num">
                        {tx.amountVnd > 0 ? '+' : ''}
                        {formatVnd(tx.amountVnd)}
                      </td>
                      <td className="cell-num">{formatVnd(tx.balanceAfter)}</td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </>
      ) : (
        <p className="muted">Chọn một thành viên để xem ví.</p>
      )}
      <ConfirmDialog request={confirmState} busy={busy} onClose={() => setConfirmState(null)} />
    </section>
  );
}
