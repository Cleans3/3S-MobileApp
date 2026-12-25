import { type FormEvent, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import type { Bills, MemberDetail, MemberSummary } from '../api/types';
import { ConfirmDialog, type ConfirmState } from '../components/ConfirmDialog';
import { MemberForm } from '../components/MemberForm';
import { IdentityBadge, MemberProfileRows } from '../components/MemberProfileRows';
import { Modal } from '../components/Modal';
import { PaymentsPanel } from '../components/PaymentsPanel';
import { ProblemsModal } from '../components/ProblemsModal';
import { LoadError, ResultList, SearchBar, useSearch } from '../components/SearchBar';
import { DataTable, ListPanel, SplitView } from '../components/SplitView';
import { TicketListPanel } from '../components/TicketListPanel';
import {
  cardStatusLabel,
  discountLabel,
  fineKindLabel,
  formatDate,
  formatDateTime,
  formatVnd,
  memberStatusLabel
} from '../lib/format';
import { openNewTicket } from '../lib/transfer';
import { useEntryQuery } from '../lib/useEntryQuery';
import { notify } from '../lib/toast';
import { refreshAll, useLive } from '../lib/useLive';
import { ADMIN_SET_PASSWORD_MAX, validateAdminSetPassword } from '../lib/validation';
import { memberLists, type MemberList } from '../lib/views';

const LISTS: { key: MemberList; label: string }[] = [
  { key: 'loans', label: 'Sách đang mượn' },
  { key: 'reservations', label: 'Đặt trước' },
  { key: 'sessions', label: 'Phiên đăng nhập' },
  { key: 'fines', label: 'Tiền phạt' },
  { key: 'payments', label: 'Lịch sử thanh toán' }
];

const MATCH_HINT = { CARD: 'khớp thẻ', LOAN: 'khớp sách đang mượn', RESERVATION: 'khớp sách đặt trước', PROFILE: null };

interface Selection {
  id: string;
  lists: MemberList[];
  ticketId: string | null;
}

export default function MembersPage({ canDelete = false }: { canDelete?: boolean }) {
  const entry = useEntryQuery().get('memberId');
  const [selected, setSelected] = useState<Selection | null>(
    entry ? { id: entry, lists: memberLists(null), ticketId: null } : null
  );
  const [creating, setCreating] = useState(false);

  function choose(member: MemberSummary) {
    notify(null);
    setSelected({ id: member.memberId, lists: memberLists(member.matchedBy), ticketId: member.matchedTicketId });
  }
  const search = useSearch((q, page, size) => api.searchMembers(q, page, size), choose);

  return (
    <div className="stack-md">
      <h1 className="page-title">Thành viên</h1>
      <SearchBar
        label="Tìm thành viên"
        placeholder="Tên, email, SĐT, CCCD, số thẻ, mã phiếu hoặc mã sách"
        createLabel="Thêm thành viên"
        onSearch={search.submit}
        onCreate={() => setCreating(true)}
      />
      <ResultList
        search={search}
        noun="thành viên"
        itemKey={(m) => m.memberId}
        selectedKey={selected?.id ?? null}
        onChoose={choose}
        render={(m) => (
          <>
            <strong>{m.fullName}</strong>
            <span className="muted">
              {m.email} · <span className="mono">{m.cccdMasked ?? '—'}</span>
            </span>
            <span className="badges">
              {m.status === 'SUSPENDED' ? <span className="badge badge-danger">{memberStatusLabel(m.status)}</span> : null}
              {m.discounts.map((d) => (
                <span key={d} className="badge badge-neutral">
                  {discountLabel(d)}
                </span>
              ))}
              <IdentityBadge verified={m.identityVerified} />
              {m.matchedBy && MATCH_HINT[m.matchedBy] ? <span className="badge badge-warn">{MATCH_HINT[m.matchedBy]}</span> : null}
            </span>
          </>
        )}
      />

      {selected ? (
        <MemberView
          key={`${selected.id}|${selected.ticketId}|${selected.lists.join()}`}
          selection={selected}
          canDelete={canDelete}
          onDeleted={(name) => {
            setSelected(null);
            notify({ kind: 'ok', text: `Đã xóa tài khoản ${name}.` });
          }}
        />
      ) : null}

      {creating ? (
        <MemberForm
          onClose={() => setCreating(false)}
          onSaved={(id, text) => {
            notify({ kind: 'ok', text });
            setSelected({ id, lists: memberLists(null), ticketId: null });
          }}
        />
      ) : null}
    </div>
  );
}

interface MemberViewProps {
  selection: Selection;
  canDelete: boolean;
  onDeleted: (name: string) => void;
}

function MemberView({ selection: { id, lists, ticketId }, canDelete, onDeleted }: MemberViewProps) {
  const detail = useLive(`member|${id}`, () => api.memberDetail(id));
  const bills = useLive(`bills|${id}`, () => api.memberBills(id));
  const [confirm, setConfirm] = useState<ConfirmState | null>(null);
  const [modal, setModal] = useState<'edit' | 'password' | null>(null);
  const [problems, setProblems] = useState<string[] | null>(null);
  const [busy, setBusy] = useState(false);

  async function act(action: () => Promise<unknown>, done: string) {
    setBusy(true);
    try {
      await action();
      notify({ kind: 'ok', text: done });
      refreshAll();
    } catch (err) {
      notify({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }

  async function newTicket() {
    setBusy(true);
    try {
      setProblems(await openNewTicket({ memberId: id }));
    } catch (err) {
      notify({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }

  const member = detail.data;
  if (!member) {
    return detail.error ? <LoadError message={detail.error} onRetry={detail.reload} /> : <p className="muted">Đang tải hồ sơ…</p>;
  }
  const suspended = member.status === 'SUSPENDED';

  function toggleSuspend(m: MemberDetail) {
    setConfirm({
      title: suspended ? 'Mở khóa thành viên' : 'Tạm khóa thành viên',
      body: suspended
        ? `Mở khóa thành viên ${m.fullName}?`
        : `Tạm khóa thành viên ${m.fullName}? Thành viên bị đăng xuất khỏi mọi thiết bị và không mượn, gia hạn hay đặt trước được.`,
      confirmLabel: suspended ? 'Mở khóa' : 'Tạm khóa',
      danger: !suspended,
      onConfirm: () =>
        act(
          () => api.setMemberStatus(id, suspended ? 'ACTIVE' : 'SUSPENDED'),
          `Đã ${suspended ? 'mở khóa' : 'tạm khóa'} ${m.fullName}.`
        )
    });
  }

  function markLost(cardId: string, name: string) {
    setConfirm({
      title: 'Báo mất thẻ',
      body: `Báo mất thẻ ${cardId} của ${name}? Thẻ bị khóa vĩnh viễn và các phiên đăng nhập từ thẻ bị thu hồi.`,
      confirmLabel: 'Báo mất thẻ',
      danger: true,
      onConfirm: () => act(() => api.setCardStatus(cardId, 'LOST'), `Đã báo mất thẻ ${cardId}.`)
    });
  }

  function remove(m: MemberDetail) {
    setConfirm({
      title: 'Xóa tài khoản',
      body: `Xóa vĩnh viễn tài khoản của ${m.fullName} (${m.email})? Thẻ, phiên đăng nhập và đặt trước bị xóa; lịch sử mượn đã trả được ẩn danh. Không hoàn tác được.`,
      confirmLabel: 'Xóa tài khoản',
      danger: true,
      onConfirm: async () => {
        setBusy(true);
        try {
          await api.deleteMember(id);
          onDeleted(m.fullName);
          refreshAll();
        } catch (err) {
          notify({ kind: 'error', text: toUserErrorMessage(err) });
          setBusy(false);
        }
      }
    });
  }

  const card = member.card;
  const info = (
    <>
      <h2 className="section-title">{member.fullName}</h2>
      <div className="badges">
        <span className={`badge ${suspended ? 'badge-danger' : 'badge-ok'}`}>{memberStatusLabel(member.status)}</span>
        {member.discounts.map((d) => (
          <span key={d} className="badge badge-neutral">
            {discountLabel(d)}
          </span>
        ))}
        <IdentityBadge verified={member.identityVerified} />
      </div>
      <div className="row">
        <button type="button" className="btn btn-primary" disabled={busy} onClick={() => void newTicket()}>
          Tạo phiếu mượn
        </button>
        <button type="button" className="btn" disabled={busy} onClick={() => setModal('edit')}>
          Sửa hồ sơ
        </button>
        <button type="button" className="btn" disabled={busy} onClick={() => toggleSuspend(member)}>
          {suspended ? 'Mở khóa' : 'Tạm khóa'}
        </button>
        {canDelete ? (
          <>
            <button type="button" className="btn" disabled={busy} onClick={() => setModal('password')}>
              Đặt mật khẩu
            </button>
            <button type="button" className="btn btn-danger" disabled={busy} onClick={() => remove(member)}>
              Xóa tài khoản
            </button>
          </>
        ) : null}
      </div>
      <h3 className="field-label">Thẻ thành viên</h3>
      {card ? (
        <>
          <dl className="kv-grid">
            <dt>Số thẻ</dt>
            <dd className="mono">{card.cardId}</dd>
            <dt>Trạng thái</dt>
            <dd>
              <span className={`badge ${card.status === 'ACTIVE' ? 'badge-ok' : card.status === 'BLOCKED' ? 'badge-warn' : 'badge-danger'}`}>
                {cardStatusLabel(card.status)}
              </span>
            </dd>
            <dt>Phát hành</dt>
            <dd className="tabular">{formatDateTime(card.issuedAt)}</dd>
          </dl>
          {card.status === 'ACTIVE' || card.status === 'BLOCKED' ? (
            <button type="button" className="btn btn-sm btn-danger" disabled={busy} onClick={() => markLost(card.cardId, member.fullName)}>
              Báo mất thẻ
            </button>
          ) : null}
        </>
      ) : (
        <p>Thành viên chưa có thẻ.</p>
      )}
      <p className="muted">Phát hành và đọc thẻ trên ứng dụng desktop.</p>

      {detail.error ? <LoadError message={detail.error} onRetry={detail.reload} /> : null}
      <dl className="kv-grid">
        <dt>Email</dt>
        <dd>{member.email}</dd>
        <MemberProfileRows detail={member} />
        <dt>Ngày tạo</dt>
        <dd className="tabular">{formatDate(member.createdAt)}</dd>
      </dl>

      <h3 className="field-label">Còn phải trả</h3>
      {bills.error ? <LoadError message={bills.error} onRetry={bills.reload} /> : null}
      {bills.data ? <BillRows bills={bills.data} /> : bills.error ? null : <p className="muted">Đang tải…</p>}
    </>
  );

  return (
    <>
      <SplitView
        info={info}
        lists={LISTS}
        initial={lists}
        render={(list) => {
          switch (list) {
            case 'loans':
              return (
                <TicketListPanel
                  title="Sách đang mượn"
                  of={{ memberId: id }}
                  statuses={['BORROWED']}
                  highlightId={ticketId}
                  empty="Không có sách đang mượn."
                />
              );
            case 'reservations':
              return (
                <TicketListPanel
                  title="Đặt trước"
                  of={{ memberId: id }}
                  statuses={['READY', 'WAITING']}
                  highlightId={ticketId}
                  empty="Không có đặt trước."
                />
              );
            case 'sessions':
              return <SessionsPanel memberId={id} memberName={member.fullName} />;
            case 'fines':
              return <FinesPanel memberId={id} memberName={member.fullName} />;
            case 'payments':
              return <PaymentsPanel memberId={id} memberName={member.fullName} />;
          }
        }}
      />
      {modal === 'edit' ? (
        <MemberForm member={member} onClose={() => setModal(null)} onSaved={(_, text) => notify({ kind: 'ok', text })} />
      ) : null}
      {modal === 'password' ? (
        <PasswordModal
          member={member}
          onClose={() => setModal(null)}
          onDone={(text) => notify({ kind: 'ok', text })}
        />
      ) : null}
      {problems ? <ProblemsModal problems={problems} onClose={() => setProblems(null)} /> : null}
      <ConfirmDialog request={confirm} busy={busy} onClose={() => setConfirm(null)} />
    </>
  );
}

function BillRows({ bills }: { bills: Bills }) {
  return (
    <>
      {bills.items.length === 0 ? (
        <p className="text-ok">Không còn khoản nào.</p>
      ) : (
        <dl className="kv-grid">
          {bills.items.map((b, i) => (
            <div key={b.refId ?? i} className="kv-row">
              <dt>
                {b.kind === 'ANNUAL_FEE' ? 'Phí thường niên' : `Phạt ${fineKindLabel(b.fineKind).toLowerCase()}: ${b.title ?? 'sách đã trả'}`}
                {b.discountPercent ? ` (giảm ${b.discountPercent}%)` : ''}
              </dt>
              <dd className="tabular">{formatVnd(b.amountVnd)}</dd>
            </div>
          ))}
          <dt>Tổng</dt>
          <dd className="tabular text-danger">{formatVnd(bills.totalVnd)}</dd>
          {bills.shortfallVnd > 0 ? (
            <>
              <dt>Còn thiếu</dt>
              <dd className="tabular text-danger">{formatVnd(bills.shortfallVnd)}</dd>
            </>
          ) : null}
        </dl>
      )}
      <p className="muted">Số dư ví: {formatVnd(bills.balanceVnd)}</p>
    </>
  );
}

function SessionsPanel({ memberId, memberName }: { memberId: string; memberName: string }) {
  const live = useLive(`sessions|${memberId}`, () => api.memberSessions(memberId));
  const [confirm, setConfirm] = useState<ConfirmState | null>(null);
  const [busy, setBusy] = useState(false);

  function revoke() {
    setConfirm({
      title: 'Đăng xuất mọi thiết bị',
      body: `Thu hồi mọi phiên đăng nhập của ${memberName}?`,
      confirmLabel: 'Thu hồi tất cả phiên',
      danger: true,
      onConfirm: async () => {
        setBusy(true);
        try {
          await api.revokeMemberSessions(memberId);
          notify({ kind: 'ok', text: 'Đã thu hồi mọi phiên đăng nhập.' });
          refreshAll();
        } catch (err) {
          notify({ kind: 'error', text: toUserErrorMessage(err) });
        } finally {
          setBusy(false);
        }
      }
    });
  }

  return (
    <ListPanel title="Phiên đăng nhập" live={live}>
      {(sessions) => (
        <>
          <DataTable head={['Thiết bị', 'Phương thức', 'Đăng nhập', 'Dùng gần nhất']} empty="Không có phiên đăng nhập nào.">
            {sessions.map((s) => (
              <tr key={s.sessionId}>
                <td>{s.deviceName ?? '(không rõ)'}</td>
                <td>{s.method === 'PWD' ? 'Mật khẩu' : s.method === 'CARD' ? 'Thẻ' : 'CCCD'}</td>
                <td className="tabular">{formatDateTime(s.createdAt)}</td>
                <td className="tabular">{formatDateTime(s.lastUsedAt)}</td>
              </tr>
            ))}
          </DataTable>
          {sessions.length > 0 ? (
            <div>
              <button type="button" className="btn btn-sm btn-danger" disabled={busy} onClick={revoke}>
                Đăng xuất mọi thiết bị
              </button>
            </div>
          ) : null}
          <ConfirmDialog request={confirm} busy={busy} onClose={() => setConfirm(null)} />
        </>
      )}
    </ListPanel>
  );
}

function FinesPanel({ memberId, memberName }: { memberId: string; memberName: string }) {
  const live = useLive(`fines|${memberId}`, async () => {
    // A fine carries no title: the unpaid ones have it in the bills, the paid ones in the payments.
    // ponytail: the 50 newest payments; page through them if older paid fines must be named.
    const [fines, bills, payments] = await Promise.all([
      api.memberFines(memberId),
      api.memberBills(memberId),
      api.memberPayments(memberId, 0, 50)
    ]);
    const titles = new Map([...bills.items, ...payments.items].map((row) => [row.refId, row.title]));
    return fines.map((fine) => ({ ...fine, title: titles.get(fine.fineId) ?? 'Không còn thông tin' }));
  });
  const [confirm, setConfirm] = useState<ConfirmState | null>(null);
  const [busy, setBusy] = useState(false);

  function pay(fineId: string, amount: number) {
    setConfirm({
      title: 'Ghi nhận thu tiền phạt',
      body: `Ghi nhận đã thu khoản phạt ${formatVnd(amount)} của ${memberName}?`,
      confirmLabel: 'Xác nhận đã thu',
      onConfirm: async () => {
        setBusy(true);
        try {
          await api.payFine(fineId);
          notify({ kind: 'ok', text: `Đã ghi nhận thu tiền phạt ${formatVnd(amount)}.` });
          refreshAll();
        } catch (err) {
          notify({ kind: 'error', text: toUserErrorMessage(err) });
        } finally {
          setBusy(false);
        }
      }
    });
  }

  return (
    <ListPanel title="Tiền phạt" live={live}>
      {(fines) => (
        <>
          <DataTable head={['Sách', 'Loại', 'Số tiền', 'Trạng thái', 'Thao tác']} empty="Không có khoản phạt nào.">
            {fines.map((f) => (
              <tr key={f.fineId}>
                <td>{f.title}</td>
                <td>{fineKindLabel(f.kind)}</td>
                <td className="cell-num">{formatVnd(f.amountVnd)}</td>
                <td>
                  {f.paidAt ? (
                    <span className="badge badge-ok">Đã thu ({formatDateTime(f.paidAt)})</span>
                  ) : (
                    <span className="badge badge-danger">Chưa thu</span>
                  )}
                </td>
                <td>
                  {f.paidAt ? null : (
                    <button type="button" className="btn btn-sm" disabled={busy} onClick={() => pay(f.fineId, f.amountVnd)}>
                      Ghi nhận đã thu
                    </button>
                  )}
                </td>
              </tr>
            ))}
          </DataTable>
          <ConfirmDialog request={confirm} busy={busy} onClose={() => setConfirm(null)} />
        </>
      )}
    </ListPanel>
  );
}

function PasswordModal({ member, onClose, onDone }: { member: MemberDetail; onClose: () => void; onDone: (text: string) => void }) {
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const problem = validateAdminSetPassword(password);
    if (problem) {
      setError(problem);
      return;
    }
    setBusy(true);
    try {
      await api.setMemberPassword(member.memberId, password);
      onDone(`Đã đặt mật khẩu mới cho ${member.fullName}. Mọi phiên đăng nhập của thành viên đã kết thúc.`);
      onClose();
      refreshAll();
    } catch (err) {
      setError(toUserErrorMessage(err));
      setBusy(false);
    }
  }

  return (
    <Modal title={`Đặt mật khẩu cho ${member.fullName}`} busy={busy} onClose={onClose}>
      <form className="stack-md" onSubmit={handleSubmit}>
        <div className="field">
          <label className="field-label" htmlFor="member-new-password">
            Mật khẩu mới
          </label>
          <input
            id="member-new-password"
            className="input"
            autoComplete="off"
            autoFocus
            maxLength={ADMIN_SET_PASSWORD_MAX}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
          />
        </div>
        {error ? (
          <div className="banner banner-error" role="alert">
            {error}
          </div>
        ) : null}
        <div className="dialog-actions">
          <button type="button" className="btn" disabled={busy} onClick={onClose}>
            Hủy
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy}>
            Đặt mật khẩu
          </button>
        </div>
      </form>
    </Modal>
  );
}
