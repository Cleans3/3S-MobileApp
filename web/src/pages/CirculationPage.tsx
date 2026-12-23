import { type FormEvent, useCallback, useEffect, useRef, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import type { Fine, HoldRow, Loan, MemberSummary, ReturnResult, Wallet } from '../api/types';
import { ConfirmDialog, type ConfirmState } from '../components/ConfirmDialog';
import { StatusBanner, type StatusMessage } from '../components/StatusBanner';
import { WalletPanel } from '../components/WalletPanel';
import {
  formatDate,
  formatDateTime,
  formatVnd,
  isOverdue,
  overdueNote,
  memberStatusLabel
} from '../lib/format';
import { isValidTagId } from '../lib/validation';

interface CirculationPageProps {
  selectedMember: MemberSummary | null;
  onSelectMember: (member: MemberSummary | null) => void;
}

export default function CirculationPage({ selectedMember, onSelectMember }: CirculationPageProps) {
  const [query, setQuery] = useState('');
  const [members, setMembers] = useState<MemberSummary[]>([]);
  const [searchStatus, setSearchStatus] = useState<StatusMessage | null>(null);
  const [searchBusy, setSearchBusy] = useState(false);

  const [loans, setLoans] = useState<Loan[]>([]);
  const [fines, setFines] = useState<Fine[]>([]);
  const [wallet, setWallet] = useState<Wallet | null>(null);

  const [checkoutTag, setCheckoutTag] = useState('');
  const [checkoutBusy, setCheckoutBusy] = useState(false);
  const [checkoutStatus, setCheckoutStatus] = useState<StatusMessage | null>(null);
  const checkoutInputRef = useRef<HTMLInputElement>(null);

  const [returnTag, setReturnTag] = useState('');
  const [returnBusy, setReturnBusy] = useState(false);
  const [returnStatus, setReturnStatus] = useState<StatusMessage | null>(null);
  const [lastReturn, setLastReturn] = useState<ReturnResult | null>(null);
  const [confirmState, setConfirmState] = useState<ConfirmState | null>(null);
  const returnInputRef = useRef<HTMLInputElement>(null);

  // The holds shelf: copies kept for a member's reservation until they pick them up.
  const [holds, setHolds] = useState<HoldRow[] | null>(null);
  const [holdsStatus, setHoldsStatus] = useState<StatusMessage | null>(null);
  const loadHolds = useCallback(async () => {
    try {
      setHolds(await api.deskHolds());
      setHoldsStatus(null);
    } catch (err) {
      setHoldsStatus({ kind: 'error', text: toUserErrorMessage(err) });
    }
  }, []);
  useEffect(() => {
    void loadHolds();
  }, [loadHolds]);

  const loadMemberCirculation = useCallback(async (memberId: string) => {
    try {
      const [memberLoans, memberFines, memberWallet] = await Promise.all([
        api.memberLoans(memberId),
        api.memberFines(memberId),
        api.memberWallet(memberId)
      ]);
      setLoans(memberLoans);
      setFines(memberFines);
      setWallet(memberWallet);
    } catch (err) {
      setCheckoutStatus({ kind: 'error', text: toUserErrorMessage(err) });
    }
  }, []);

  useEffect(() => {
    if (selectedMember) {
      void loadMemberCirculation(selectedMember.memberId);
    } else {
      setLoans([]);
      setFines([]);
      setWallet(null);
    }
  }, [selectedMember, loadMemberCirculation]);

  async function handleSearch(e: FormEvent) {
    e.preventDefault();
    setSearchBusy(true);
    try {
      const page = await api.searchMembers(query, 0, 20);
      setMembers(page.items);
      if (page.items.length === 1 && page.items[0]) {
        onSelectMember(page.items[0]);
      }
      setSearchStatus({
        kind: page.items.length === 0 ? 'info' : 'ok',
        text: page.items.length === 0
          ? 'Không tìm thấy thành viên nào.'
          : `Tìm thấy ${page.items.length} thành viên${page.total > page.items.length ? ` (trong tổng ${page.total})` : ''}.`
      });
    } catch (err) {
      setSearchStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setSearchBusy(false);
    }
  }

  async function handleCheckout(e: FormEvent) {
    e.preventDefault();
    if (!selectedMember) {
      setCheckoutStatus({ kind: 'error', text: 'Chưa chọn thành viên.' });
      return;
    }
    const cleanTag = checkoutTag.trim().toUpperCase();
    if (!isValidTagId(cleanTag)) {
      setCheckoutStatus({ kind: 'error', text: 'Mã tag NFC phải gồm đúng 14 hoặc 16 ký tự hex (0-9, A-F).' });
      checkoutInputRef.current?.focus();
      return;
    }
    setCheckoutBusy(true);
    try {
      const loan = await api.deskCheckout(selectedMember.memberId, cleanTag);
      setCheckoutTag('');
      setCheckoutStatus({
        kind: 'ok',
        text: `Đã cho mượn: ${loan.title} (${loan.barcode}), hạn trả ${formatDate(loan.dueAt)}.`
      });
      await loadMemberCirculation(selectedMember.memberId);
      checkoutInputRef.current?.focus();
    } catch (err) {
      setCheckoutStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setCheckoutBusy(false);
    }
  }

  async function handleReturn(e: FormEvent) {
    e.preventDefault();
    const cleanTag = returnTag.trim().toUpperCase();
    if (!isValidTagId(cleanTag)) {
      setReturnStatus({ kind: 'error', text: 'Mã tag NFC phải gồm đúng 14 hoặc 16 ký tự hex (0-9, A-F).' });
      returnInputRef.current?.focus();
      return;
    }
    setReturnBusy(true);
    try {
      const res = await api.deskReturn(cleanTag);
      setReturnTag('');
      setLastReturn(res);
      if (res.heldFor) {
        // Said first and apart from the fine: the copy must not go back on the open shelf.
        setReturnStatus({
          kind: 'info',
          text: `Bản này đang được giữ cho ${res.heldFor.fullName} (đặt trước) đến ${formatDate(res.heldFor.holdUntil)}: hãy để lên kệ sách đặt trước, không xếp lại kệ.${
            res.fine ? ` Trả quá hạn, tiền phạt ${formatVnd(res.fine.amountVnd)}.` : ''
          }`
        });
      } else if (res.fine) {
        setReturnStatus({
          kind: 'error',
          text: `Đã trả sách quá hạn: ${res.loan.title}. Tiền phạt phát sinh: ${formatVnd(res.fine.amountVnd)}.`
        });
      } else {
        setReturnStatus({
          kind: 'ok',
          text: `Đã trả sách đúng hạn: ${res.loan.title} (${res.loan.barcode}).`
        });
      }
      if (selectedMember) {
        await loadMemberCirculation(selectedMember.memberId);
      }
      if (res.held) {
        await loadHolds();
      }
      returnInputRef.current?.focus();
    } catch (err) {
      setReturnStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setReturnBusy(false);
    }
  }

  function handlePayReturnedFine(fine: Fine) {
    setConfirmState({
      title: 'Ghi nhận thu tiền phạt',
      body: `Ghi nhận đã thu khoản phạt ${formatVnd(fine.amountVnd)}?`,
      confirmLabel: 'Xác nhận đã thu',
      onConfirm: async () => {
        setReturnBusy(true);
        try {
          const paid = await api.payFine(fine.fineId);
          setLastReturn((prev) => (prev ? { ...prev, fine: paid } : prev));
          setReturnStatus({ kind: 'ok', text: `Đã ghi nhận thu tiền phạt ${formatVnd(paid.amountVnd)}.` });
          if (selectedMember) {
            await loadMemberCirculation(selectedMember.memberId);
          }
        } catch (err) {
          setReturnStatus({ kind: 'error', text: toUserErrorMessage(err) });
        } finally {
          setReturnBusy(false);
        }
      }
    });
  }

  const unpaidTotal = fines.filter((f) => !f.paidAt).reduce((sum, f) => sum + f.amountVnd, 0);

  return (
    <div className="split-grid">
      <section className="panel stack-md">
        <h1 className="page-title">Mượn sách tại quầy</h1>
        <div className="hardware-note">
          Đọc thẻ / tag NFC bằng đầu đọc PC/SC chỉ có trên ứng dụng desktop (desktop app only). Trên web, nhập mã tag 14 hoặc 16 ký tự hex hoặc quét bằng đầu đọc USB giả lập bàn phím (Enter tự động gửi).
        </div>

        <form className="row" onSubmit={handleSearch}>
          <input
            type="search"
            aria-label="Tìm thành viên để cho mượn"
            className="input grow"
            placeholder="Họ tên, email, SĐT hoặc đủ 12 số CCCD"
            value={query}
            disabled={searchBusy}
            onChange={(e) => setQuery(e.target.value)}
          />
          <button type="submit" className="btn" disabled={searchBusy}>
            Tìm
          </button>
        </form>

        <StatusBanner status={searchStatus} />

        {members.length > 0 ? (
          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr>
                  <th>Họ tên</th>
                  <th>Email</th>
                  <th>CCCD</th>
                  <th>Trạng thái</th>
                </tr>
              </thead>
              <tbody>
                {members.map((m) => (
                  <tr
                    key={m.memberId}
                    className={`clickable ${selectedMember?.memberId === m.memberId ? 'selected' : ''}`}
                    onClick={() => onSelectMember(m)}
                  >
                    <td>{m.fullName}</td>
                    <td>{m.email}</td>
                    <td className="mono">{m.cccdMasked}</td>
                    <td>{memberStatusLabel(m.status)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : null}

        <div className="row-between">
          <div>
            <strong>Thành viên đang chọn: </strong>
            {selectedMember ? (
              <span>
                {selectedMember.fullName} ({selectedMember.email} · <span className="mono">{selectedMember.cccdMasked}</span>)
              </span>
            ) : (
              <span className="muted">Chưa chọn thành viên.</span>
            )}
          </div>
          {selectedMember ? (
            <span className={unpaidTotal > 0 ? 'text-danger' : 'text-ok'}>
              Tiền phạt chưa trả: {formatVnd(unpaidTotal)}
            </span>
          ) : null}
        </div>

        <form className="row" onSubmit={handleCheckout}>
          <label className="field-label" htmlFor="checkout-tag">
            Tag NFC (14 hoặc 16 hex)
          </label>
          <input
            ref={checkoutInputRef}
            id="checkout-tag"
            type="text"
            maxLength={16}
            className="input mono grow"
            placeholder="VD: E004010012345678"
            value={checkoutTag}
            disabled={checkoutBusy || !selectedMember}
            onChange={(e) => setCheckoutTag(e.target.value)}
          />
          <button
            type="submit"
            className="btn btn-primary"
            disabled={checkoutBusy || !selectedMember}
            aria-busy={checkoutBusy}
          >
            {checkoutBusy ? 'Đang xử lý…' : 'Cho mượn'}
          </button>
        </form>

        <StatusBanner status={checkoutStatus} />

        {selectedMember ? (
          <>
            <section className="stack-sm">
              <h2 className="section-title">Sách đang mượn ({loans.length})</h2>
              <div className="table-wrap">
                <table className="data-table">
                  <thead>
                    <tr>
                      <th>Tên sách</th>
                      <th>Mã vạch</th>
                      <th>Ngày mượn</th>
                      <th>Hạn trả</th>
                    </tr>
                  </thead>
                  <tbody>
                    {loans.length === 0 ? (
                      <tr>
                        <td colSpan={4} className="muted">
                          Không có sách đang mượn.
                        </td>
                      </tr>
                    ) : (
                      loans.map((l) => (
                        <tr key={l.loanId} className={isOverdue(l.dueAt) ? 'row-overdue' : undefined}>
                          <td>{l.title}</td>
                          <td className="mono">{l.barcode}</td>
                          <td className="tabular">{formatDate(l.outAt)}</td>
                          <td className="tabular">
                            {formatDate(l.dueAt)}
                            {overdueNote(l) && <div className="overdue-note">{overdueNote(l)}</div>}
                          </td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </section>

            <WalletPanel
              memberId={selectedMember.memberId}
              memberName={selectedMember.fullName}
              wallet={wallet}
              onWalletUpdated={(updated) => setWallet(updated)}
            />
          </>
        ) : null}
      </section>

      <section className="panel stack-md">
        <h2 className="page-title">Trả sách</h2>
        <p className="muted">
          Nhập hoặc quét tag NFC (14 hoặc 16 ký tự hex) của bản sách cần trả. Hệ thống tự kiểm tra quá hạn, tính tiền phạt (nếu có) và chuyển bản sách cho người đặt trước kế tiếp.
        </p>

        <form className="row" onSubmit={handleReturn}>
          <label className="field-label" htmlFor="return-tag">
            Tag NFC (14 hoặc 16 hex)
          </label>
          <input
            ref={returnInputRef}
            id="return-tag"
            type="text"
            maxLength={16}
            className="input mono grow"
            placeholder="VD: E004010012345678"
            value={returnTag}
            disabled={returnBusy}
            onChange={(e) => setReturnTag(e.target.value)}
          />
          <button type="submit" className="btn btn-primary" disabled={returnBusy} aria-busy={returnBusy}>
            {returnBusy ? 'Đang trả…' : 'Trả sách'}
          </button>
        </form>

        <StatusBanner status={returnStatus} />

        <section className="stack-sm">
          <h3 className="section-title">Kết quả trả sách gần nhất</h3>
          {lastReturn ? (
            <>
              <dl className="kv-grid">
                <dt>Tên sách</dt>
                <dd>{lastReturn.loan.title}</dd>
                <dt>Mã vạch</dt>
                <dd className="mono">{lastReturn.loan.barcode}</dd>
                <dt>Ngày mượn</dt>
                <dd className="tabular">{formatDate(lastReturn.loan.outAt)}</dd>
                <dt>Hạn trả</dt>
                <dd className="tabular">{formatDate(lastReturn.loan.dueAt)}</dd>
                <dt>Thời điểm trả</dt>
                <dd className="tabular">{formatDateTime(lastReturn.loan.returnedAt)}</dd>
                <dt>Đặt trước</dt>
                <dd>
                  {lastReturn.heldFor ? (
                    <span className="text-danger">
                      Giữ cho {lastReturn.heldFor.fullName} đến {formatDate(lastReturn.heldFor.holdUntil)}
                    </span>
                  ) : (
                    <span className="muted">Không ai chờ: xếp lại kệ</span>
                  )}
                </dd>
                <dt>Tiền phạt</dt>
                <dd>
                  {lastReturn.fine ? (
                    <span className={lastReturn.fine.paidAt ? 'text-ok' : 'text-danger'}>
                      {formatVnd(lastReturn.fine.amountVnd)}{' '}
                      {lastReturn.fine.paidAt
                        ? `(đã thu ${formatDateTime(lastReturn.fine.paidAt)})`
                        : '(chưa thu)'}
                    </span>
                  ) : (
                    <span className="text-ok">Không có</span>
                  )}
                </dd>
              </dl>
              {lastReturn.fine && !lastReturn.fine.paidAt ? (
                <div>
                  <button
                    type="button"
                    className="btn btn-primary"
                    disabled={returnBusy}
                    onClick={() => lastReturn.fine && handlePayReturnedFine(lastReturn.fine)}
                  >
                    Ghi nhận đã thu tiền phạt này
                  </button>
                </div>
              ) : null}
            </>
          ) : (
            <p className="muted">Chưa có lượt trả sách nào trong phiên này.</p>
          )}
        </section>
      </section>

      <section className="panel stack-md" aria-labelledby="holds-title">
        <div className="row">
          <h2 id="holds-title" className="section-title grow">
            Sách đang giữ chờ lấy{holds ? ` (${holds.length})` : ''}
          </h2>
          <button type="button" className="btn" onClick={() => void loadHolds()}>
            Tải lại
          </button>
        </div>
        <p className="muted">
          Bản sách được giữ cho thành viên đã đặt trước. Thành viên đến lấy thì mượn như thường; quá hạn giữ, bản sách chuyển cho người
          chờ kế tiếp hoặc trở lại kệ.
        </p>
        <StatusBanner status={holdsStatus} />
        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>Tên sách</th>
                <th>Mã vạch</th>
                <th>Kệ</th>
                <th>Giữ cho</th>
                <th>Giữ đến</th>
              </tr>
            </thead>
            <tbody>
              {!holds || holds.length === 0 ? (
                <tr>
                  <td colSpan={5} className="muted">
                    {holds ? 'Không có sách nào đang giữ.' : 'Đang tải…'}
                  </td>
                </tr>
              ) : (
                holds.map((h) => (
                  <tr key={h.reservationId}>
                    <td>{h.title}</td>
                    <td className="mono">{h.barcode}</td>
                    <td>
                      {h.shelf ?? '–'}
                      {h.fromShelf ? ' · lấy từ kệ' : ''}
                    </td>
                    <td>{h.fullName}</td>
                    <td className="tabular">{formatDateTime(h.holdUntil)}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </section>

      <ConfirmDialog request={confirmState} busy={returnBusy} onClose={() => setConfirmState(null)} />
    </div>
  );
}
