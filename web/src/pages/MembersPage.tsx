import { type FormEvent, useCallback, useEffect, useRef, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import type {
  Fine,
  Loan,
  MemberCard,
  MemberDetail,
  MemberEditInput,
  MemberSummary,
  MemberType,
  NewMemberInput,
  Page,
  SessionItem,
  Wallet
} from '../api/types';
import { ConfirmDialog, type ConfirmState } from '../components/ConfirmDialog';
import { GeneratedPasswordField, PasswordResult, usePasswordField } from '../components/GeneratedPasswordField';
import { IdentityBadge, MemberProfileRows } from '../components/MemberProfileRows';
import { StatusBanner, type StatusMessage } from '../components/StatusBanner';
import { WalletPanel } from '../components/WalletPanel';
import {
  cardStatusLabel,
  formatDate,
  formatDateTime,
  formatVnd,
  isOverdue,
  overdueNote,
  memberStatusLabel,
  memberTypeLabel,
  orDash,
  todayIsoDate
} from '../lib/format';
import { navigateTo } from '../lib/router';
import {
  ADMIN_SET_PASSWORD_MAX,
  MEMBER_PASSWORD_MAX,
  MEMBER_PASSWORD_MIN,
  validateAdminSetPassword,
  validateMemberEdit,
  validateNewMember
} from '../lib/validation';

interface CreatedNotice {
  fullName: string;
  memberId: string;
  email: string;
  password: string;
  emailSent: boolean;
}

interface MembersPageProps {
  selectedMember: MemberSummary | null;
  onSelectMember: (member: MemberSummary | null) => void;
  /** ADMIN only: shows the delete-account button. */
  canDelete?: boolean;
}

interface FullDetail {
  detail: MemberDetail;
  loans: Loan[];
  fines: Fine[];
  wallet: Wallet;
  sessions: SessionItem[];
}

const PAGE_SIZE = 20;

export default function MembersPage({ selectedMember, onSelectMember, canDelete = false }: MembersPageProps) {
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(0);
  const [results, setResults] = useState<Page<MemberSummary> | null>(null);
  const [searchStatus, setSearchStatus] = useState<StatusMessage | null>(null);
  const [searchBusy, setSearchBusy] = useState(false);

  const [full, setFull] = useState<FullDetail | null>(null);
  const [detailStatus, setDetailStatus] = useState<StatusMessage | null>(null);
  const [detailBusy, setDetailBusy] = useState(false);
  const [confirmState, setConfirmState] = useState<ConfirmState | null>(null);
  const [newPassword, setNewPassword] = useState('');

  // Edit modal state
  const editDialogRef = useRef<HTMLDialogElement>(null);
  const [editOpen, setEditOpen] = useState(false);
  const [editForm, setEditForm] = useState<MemberEditInput>({
    fullName: '',
    email: '',
    dateOfBirth: '',
    cccd: '',
    phone: '',
    memberType: 'STUDENT'
  });
  const [editError, setEditError] = useState<string | null>(null);
  const [editBusy, setEditBusy] = useState(false);

  // Registration form state
  const [regForm, setRegForm] = useState<NewMemberInput>({
    fullName: '',
    email: '',
    dateOfBirth: '',
    cccd: '',
    phone: '',
    memberType: 'STUDENT',
    initialPassword: ''
  });
  const regPassword = usePasswordField();
  const [createdNotice, setCreatedNotice] = useState<CreatedNotice | null>(null);
  const [regStatus, setRegStatus] = useState<StatusMessage | null>(null);
  const [regBusy, setRegBusy] = useState(false);

  const runSearch = useCallback(async (q: string, p: number) => {
    setSearchBusy(true);
    try {
      const res = await api.searchMembers(q, p, PAGE_SIZE);
      setResults(res);
      setSearchStatus({
        kind: res.items.length === 0 ? 'info' : 'ok',
        text: res.items.length === 0
          ? 'Không tìm thấy thành viên nào.'
          : `Tìm thấy ${res.total} thành viên.`
      });
      if (res.items.length === 1 && res.items[0]) {
        onSelectMember(res.items[0]);
      }
    } catch (err) {
      setSearchStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setSearchBusy(false);
    }
  }, [onSelectMember]);

  const loadMemberDetail = useCallback(async (memberId: string) => {
    setNewPassword('');
    setDetailBusy(true);
    try {
      const [detail, loans, fines, wallet, sessions] = await Promise.all([
        api.memberDetail(memberId),
        api.memberLoans(memberId),
        api.memberFines(memberId),
        api.memberWallet(memberId),
        api.memberSessions(memberId)
      ]);
      setFull({ detail, loans, fines, wallet, sessions });
    } catch (err) {
      setFull(null);
      setDetailStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setDetailBusy(false);
    }
  }, []);

  useEffect(() => {
    if (selectedMember) {
      void loadMemberDetail(selectedMember.memberId);
    } else {
      setFull(null);
    }
  }, [selectedMember, loadMemberDetail]);

  useEffect(() => {
    const dialog = editDialogRef.current;
    if (!dialog) return;
    if (editOpen && !dialog.open) dialog.showModal();
    else if (!editOpen && dialog.open) dialog.close();
  }, [editOpen]);

  function handleSearchSubmit(e: FormEvent) {
    e.preventDefault();
    setPage(0);
    void runSearch(query, 0);
  }

  function openEditModal(d: MemberDetail) {
    setEditForm({
      fullName: d.fullName,
      email: d.email,
      dateOfBirth: d.dateOfBirth ?? '',
      cccd: d.cccd ?? '',
      phone: d.phone ?? '',
      memberType: d.memberType
    });
    setEditError(null);
    setEditOpen(true);
  }

  async function handleEditSubmit(e: FormEvent) {
    e.preventDefault();
    if (!full) return;
    const cleaned: MemberEditInput = {
      ...editForm,
      fullName: editForm.fullName.trim(),
      email: editForm.email.trim(),
      cccd: editForm.cccd.trim(),
      phone: editForm.phone.trim()
    };
    const probs = validateMemberEdit(cleaned, todayIsoDate());
    if (probs.length > 0) {
      setEditError(probs.join(' '));
      return;
    }
    setEditBusy(true);
    setEditError(null);
    try {
      const saved = await api.updateMember(full.detail.memberId, cleaned);
      setEditOpen(false);
      setDetailStatus({
        kind: 'ok',
        text: `Đã cập nhật hồ sơ ${saved.fullName}.${saved.cards.length > 0 ? ' Hồ sơ trên thẻ vật lý chỉ cập nhật được trên ứng dụng desktop.' : ''}`
      });
      if (results) {
        const masked = saved.cccd ? `********${saved.cccd.slice(-4)}` : null;
        setResults({
          ...results,
          items: results.items.map((item) =>
            item.memberId === saved.memberId
              ? {
                  ...item,
                  fullName: saved.fullName,
                  email: saved.email,
                  memberType: saved.memberType,
                  status: saved.status,
                  cccdMasked: masked,
                  identityVerified: saved.identityVerified
                }
              : item
          )
        });
      }
      await loadMemberDetail(saved.memberId);
    } catch (err) {
      setEditError(toUserErrorMessage(err));
    } finally {
      setEditBusy(false);
    }
  }

  function handleToggleSuspend(d: MemberDetail) {
    const suspend = d.status !== 'SUSPENDED';
    const nextStatus = suspend ? 'SUSPENDED' : 'ACTIVE';
    setConfirmState({
      title: suspend ? 'Tạm khóa thành viên' : 'Mở khóa thành viên',
      body: suspend
        ? `Tạm khóa thành viên ${d.fullName}? Thành viên sẽ bị đăng xuất khỏi mọi thiết bị và không mượn, gia hạn hay đặt trước được.`
        : `Mở khóa thành viên ${d.fullName}?`,
      confirmLabel: suspend ? 'Tạm khóa' : 'Mở khóa',
      danger: suspend,
      onConfirm: async () => {
        setDetailBusy(true);
        try {
          await api.setMemberStatus(d.memberId, nextStatus);
          setDetailStatus({
            kind: 'ok',
            text: suspend ? `Đã tạm khóa ${d.fullName}.` : `Đã mở khóa ${d.fullName}.`
          });
          if (results) {
            setResults({
              ...results,
              items: results.items.map((item) =>
                item.memberId === d.memberId ? { ...item, status: nextStatus } : item
              )
            });
          }
          await loadMemberDetail(d.memberId);
        } catch (err) {
          setDetailStatus({ kind: 'error', text: toUserErrorMessage(err) });
          setDetailBusy(false);
        }
      }
    });
  }

  async function handleSetPassword(e: FormEvent, d: MemberDetail) {
    e.preventDefault();
    const problem = validateAdminSetPassword(newPassword);
    if (problem) {
      setDetailStatus({ kind: 'error', text: problem });
      return;
    }
    setDetailBusy(true);
    try {
      await api.setMemberPassword(d.memberId, newPassword);
      setNewPassword('');
      setDetailStatus({ kind: 'ok', text: `Đã đặt mật khẩu mới cho ${d.fullName}. Mọi phiên đăng nhập của thành viên đã kết thúc.` });
    } catch (err) {
      setDetailStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setDetailBusy(false);
    }
  }

  function handleDelete(d: MemberDetail) {
    setConfirmState({
      title: 'Xóa tài khoản',
      body: `Xóa vĩnh viễn tài khoản của ${d.fullName} (${d.email})? Thẻ, phiên đăng nhập và đặt trước bị xóa; lịch sử mượn đã trả được ẩn danh. Không hoàn tác được.`,
      confirmLabel: 'Xóa tài khoản',
      danger: true,
      onConfirm: async () => {
        setDetailBusy(true);
        try {
          await api.deleteMember(d.memberId);
          if (results) {
            setResults({ ...results, items: results.items.filter((item) => item.memberId !== d.memberId) });
          }
          onSelectMember(null);
          setDetailStatus({ kind: 'ok', text: `Đã xóa tài khoản ${d.fullName}.` });
        } catch (err) {
          setDetailStatus({ kind: 'error', text: toUserErrorMessage(err) });
        } finally {
          setDetailBusy(false);
        }
      }
    });
  }

  function handleMarkCardLost(card: MemberCard) {
    if (!full) return;
    setConfirmState({
      title: 'Báo mất thẻ',
      body: `Báo mất thẻ ${card.cardId} của ${full.detail.fullName}? Thẻ sẽ bị khóa vĩnh viễn và các phiên đăng nhập từ thẻ bị thu hồi.`,
      confirmLabel: 'Báo mất thẻ',
      danger: true,
      onConfirm: async () => {
        setDetailBusy(true);
        try {
          await api.setCardStatus(card.cardId, 'LOST');
          setDetailStatus({ kind: 'ok', text: `Đã báo mất thẻ ${card.cardId}.` });
          await loadMemberDetail(full.detail.memberId);
        } catch (err) {
          setDetailStatus({ kind: 'error', text: toUserErrorMessage(err) });
          setDetailBusy(false);
        }
      }
    });
  }

  function handleRevokeSessions(d: MemberDetail) {
    setConfirmState({
      title: 'Đăng xuất mọi thiết bị',
      body: `Thu hồi tất cả ${d.fullName ? `(${full?.sessions.length ?? 0}) ` : ''}phiên đăng nhập của ${d.fullName}?`,
      confirmLabel: 'Thu hồi tất cả phiên',
      danger: true,
      onConfirm: async () => {
        setDetailBusy(true);
        try {
          await api.revokeMemberSessions(d.memberId);
          setDetailStatus({ kind: 'ok', text: `Đã thu hồi mọi phiên đăng nhập của ${d.fullName}.` });
          await loadMemberDetail(d.memberId);
        } catch (err) {
          setDetailStatus({ kind: 'error', text: toUserErrorMessage(err) });
          setDetailBusy(false);
        }
      }
    });
  }

  function handlePayFine(fine: Fine) {
    if (!full) return;
    setConfirmState({
      title: 'Ghi nhận thu tiền phạt',
      body: `Ghi nhận đã thu khoản phạt ${formatVnd(fine.amountVnd)} của ${full.detail.fullName}?`,
      confirmLabel: 'Xác nhận đã thu',
      onConfirm: async () => {
        setDetailBusy(true);
        try {
          const paid = await api.payFine(fine.fineId);
          setDetailStatus({ kind: 'ok', text: `Đã ghi nhận thu tiền phạt ${formatVnd(paid.amountVnd)}.` });
          await loadMemberDetail(full.detail.memberId);
        } catch (err) {
          setDetailStatus({ kind: 'error', text: toUserErrorMessage(err) });
          setDetailBusy(false);
        }
      }
    });
  }

  async function handleRegister(e: FormEvent) {
    e.preventDefault();
    const cleaned: NewMemberInput = {
      ...regForm,
      fullName: regForm.fullName.trim(),
      email: regForm.email.trim(),
      cccd: regForm.cccd.trim(),
      phone: regForm.phone.trim(),
      initialPassword: regPassword.value
    };
    const probs = validateNewMember(cleaned, todayIsoDate());
    if (probs.length > 0) {
      setRegStatus({ kind: 'error', text: probs.join(' ') });
      return;
    }
    setRegBusy(true);
    setRegStatus(null);
    try {
      const created = await api.createMember(cleaned);
      setRegForm({
        fullName: '',
        email: '',
        dateOfBirth: '',
        cccd: '',
        phone: '',
        memberType: 'STUDENT',
        initialPassword: ''
      });
      regPassword.reset();
      setCreatedNotice({
        fullName: cleaned.fullName,
        memberId: created.memberId,
        email: cleaned.email,
        password: cleaned.initialPassword,
        emailSent: created.emailSent
      });
      setRegStatus({ kind: 'ok', text: `Đã đăng ký thành viên ${cleaned.fullName} (mã ${created.memberId}).` });
      await runSearch(cleaned.cccd, 0);
    } catch (err) {
      setRegStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setRegBusy(false);
    }
  }

  const totalPages = results ? Math.max(1, Math.ceil(results.total / PAGE_SIZE)) : 1;
  const unpaidTotal = full
    ? full.fines.filter((f) => !f.paidAt).reduce((sum, f) => sum + f.amountVnd, 0)
    : 0;

  return (
    <div className="split-grid">
      <div className="stack-md">
        <section className="panel stack-md">
          <h1 className="page-title">Thành viên</h1>
          <form className="row" onSubmit={handleSearchSubmit}>
            <input
              type="search"
              aria-label="Tìm thành viên"
              className="input grow"
              placeholder="Họ tên, email, SĐT hoặc đủ 12 số CCCD (để trống để xem tất cả)"
              value={query}
              disabled={searchBusy}
              onChange={(e) => setQuery(e.target.value)}
            />
            <button type="submit" className="btn btn-primary" disabled={searchBusy}>
              Tìm
            </button>
          </form>

          <StatusBanner status={searchStatus} />

          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr>
                  <th>Họ tên</th>
                  <th>Email</th>
                  <th>Loại</th>
                  <th>Trạng thái</th>
                  <th>CCCD</th>
                </tr>
              </thead>
              <tbody>
                {!results || results.items.length === 0 ? (
                  <tr>
                    <td colSpan={5} className="muted">
                      Bấm Tìm để xem danh sách thành viên.
                    </td>
                  </tr>
                ) : (
                  results.items.map((m) => (
                    <tr
                      key={m.memberId}
                      className={`clickable ${selectedMember?.memberId === m.memberId ? 'selected' : ''}`}
                      onClick={() => onSelectMember(m)}
                    >
                      <td>
                        {m.fullName} <IdentityBadge verified={m.identityVerified} />
                      </td>
                      <td>{m.email}</td>
                      <td>{memberTypeLabel(m.memberType)}</td>
                      <td>
                        <span className={`badge ${m.status === 'ACTIVE' ? 'badge-ok' : 'badge-danger'}`}>
                          {memberStatusLabel(m.status)}
                        </span>
                      </td>
                      <td className="mono">{orDash(m.cccdMasked)}</td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>

          {results ? (
            <div className="row-between">
              <span className="muted tabular">
                Trang {page + 1}/{totalPages} · {results.total} thành viên
              </span>
              <div className="row">
                <button
                  type="button"
                  className="btn btn-sm"
                  disabled={searchBusy || page <= 0}
                  onClick={() => {
                    const next = page - 1;
                    setPage(next);
                    void runSearch(query, next);
                  }}
                >
                  Trang trước
                </button>
                <button
                  type="button"
                  className="btn btn-sm"
                  disabled={searchBusy || page + 1 >= totalPages}
                  onClick={() => {
                    const next = page + 1;
                    setPage(next);
                    void runSearch(query, next);
                  }}
                >
                  Trang sau
                </button>
              </div>
            </div>
          ) : null}
        </section>

        <details className="details-box">
          <summary>Đăng ký thành viên mới</summary>
          <form className="stack-md" onSubmit={handleRegister}>
            <div className="form-grid">
              <div className="field">
                <label className="field-label" htmlFor="reg-name">
                  Họ tên
                </label>
                <input
                  id="reg-name"
                  type="text"
                  className="input"
                  value={regForm.fullName}
                  onChange={(e) => setRegForm({ ...regForm, fullName: e.target.value })}
                />
              </div>
              <div className="field">
                <label className="field-label" htmlFor="reg-email">
                  Email
                </label>
                <input
                  id="reg-email"
                  type="email"
                  className="input"
                  value={regForm.email}
                  onChange={(e) => setRegForm({ ...regForm, email: e.target.value })}
                />
              </div>
              <div className="field">
                <label className="field-label" htmlFor="reg-dob">
                  Ngày sinh
                </label>
                <input
                  id="reg-dob"
                  type="date"
                  className="input"
                  value={regForm.dateOfBirth}
                  onChange={(e) => setRegForm({ ...regForm, dateOfBirth: e.target.value })}
                />
              </div>
              <div className="field">
                <label className="field-label" htmlFor="reg-cccd">
                  CCCD (12 số)
                </label>
                <input
                  id="reg-cccd"
                  type="text"
                  inputMode="numeric"
                  maxLength={12}
                  className="input"
                  value={regForm.cccd}
                  onChange={(e) => setRegForm({ ...regForm, cccd: e.target.value.replace(/\D/g, '') })}
                />
              </div>
              <div className="field">
                <label className="field-label" htmlFor="reg-phone">
                  Số điện thoại
                </label>
                <input
                  id="reg-phone"
                  type="tel"
                  className="input"
                  value={regForm.phone}
                  onChange={(e) => setRegForm({ ...regForm, phone: e.target.value })}
                />
              </div>
              <div className="field">
                <label className="field-label" htmlFor="reg-type">
                  Loại thành viên
                </label>
                <select
                  id="reg-type"
                  className="select"
                  value={regForm.memberType}
                  onChange={(e) => setRegForm({ ...regForm, memberType: e.target.value as MemberType })}
                >
                  <option value="STUDENT">Sinh viên</option>
                  <option value="STAFF">Cán bộ</option>
                  <option value="PUBLIC">Bạn đọc ngoài</option>
                </select>
              </div>
            </div>

            <GeneratedPasswordField
              id="reg-pw"
              label={`Mật khẩu ban đầu (${MEMBER_PASSWORD_MIN}–${MEMBER_PASSWORD_MAX} ký tự, gửi qua email cho thành viên)`}
              field={regPassword}
              disabled={regBusy}
            />

            <StatusBanner status={regStatus} />

            {createdNotice ? (
              <div className="stack-md">
                <PasswordResult
                  email={createdNotice.email}
                  password={createdNotice.password}
                  emailSent={createdNotice.emailSent}
                />
                <div>
                  <button type="button" className="btn btn-sm" onClick={() => setCreatedNotice(null)}>
                    Xong, ẩn mật khẩu
                  </button>
                </div>
              </div>
            ) : null}

            <div>
              <button type="submit" className="btn btn-primary" disabled={regBusy} aria-busy={regBusy}>
                {regBusy ? 'Đang đăng ký…' : 'Đăng ký thành viên'}
              </button>
            </div>
          </form>
        </details>
      </div>

      <section className="panel stack-md">
        <div className="row-between">
          <h2 className="section-title">Chi tiết thành viên</h2>
          {full ? (
            <button type="button" className="btn btn-sm" onClick={() => navigateTo('circulation')}>
              Mượn / trả cho thành viên này
            </button>
          ) : null}
        </div>

        <StatusBanner status={detailStatus} />

        {!full ? (
          <p className="muted">{detailBusy ? 'Đang tải hồ sơ…' : 'Chọn một thành viên ở danh sách bên trái.'}</p>
        ) : (
          <>
            <dl className="kv-grid">
              <dt>Họ tên</dt>
              <dd>{full.detail.fullName}</dd>
              <dt>Email</dt>
              <dd>{full.detail.email}</dd>
              <MemberProfileRows detail={full.detail} />
              <dt>Loại</dt>
              <dd>{memberTypeLabel(full.detail.memberType)}</dd>
              <dt>Trạng thái</dt>
              <dd>
                <span className={`badge ${full.detail.status === 'ACTIVE' ? 'badge-ok' : 'badge-danger'}`}>
                  {memberStatusLabel(full.detail.status)}
                </span>{' '}
                <IdentityBadge verified={full.detail.identityVerified} />
              </dd>
              <dt>Mã thành viên</dt>
              <dd className="mono">{full.detail.memberId}</dd>
            </dl>

            <div className="row">
              <button type="button" className="btn" disabled={detailBusy} onClick={() => openEditModal(full.detail)}>
                Sửa hồ sơ
              </button>
              <button
                type="button"
                className={`btn ${full.detail.status === 'SUSPENDED' ? '' : 'btn-danger'}`}
                disabled={detailBusy}
                onClick={() => handleToggleSuspend(full.detail)}
              >
                {full.detail.status === 'SUSPENDED' ? 'Mở khóa thành viên' : 'Tạm khóa thành viên'}
              </button>
              {canDelete ? (
                <button type="button" className="btn btn-danger" disabled={detailBusy} onClick={() => handleDelete(full.detail)}>
                  Xóa tài khoản
                </button>
              ) : null}
            </div>

            {canDelete ? (
              <form className="row" onSubmit={(e) => void handleSetPassword(e, full.detail)}>
                <label className="field-label" htmlFor="member-new-password">
                  Mật khẩu mới
                </label>
                <input
                  id="member-new-password"
                  type="text"
                  className="input"
                  autoComplete="off"
                  maxLength={ADMIN_SET_PASSWORD_MAX}
                  value={newPassword}
                  onChange={(e) => setNewPassword(e.target.value)}
                />
                <button type="submit" className="btn" disabled={detailBusy}>
                  Đặt mật khẩu
                </button>
              </form>
            ) : null}

            <section className="stack-sm">
              <h3 className="section-title">Thẻ đã phát hành</h3>
              <div className="hardware-note">
                Phát hành thẻ mới, đăng ký khóa công khai, mở khóa PIN và ghi hồ sơ lên thẻ cần đầu đọc thẻ — chỉ có trên ứng dụng desktop (desktop app only).
              </div>
              <div className="table-wrap">
                <table className="data-table">
                  <thead>
                    <tr>
                      <th>Số thẻ</th>
                      <th>Trạng thái</th>
                      <th>Ngày phát hành</th>
                      <th>Khóa công khai</th>
                      <th>Thao tác</th>
                    </tr>
                  </thead>
                  <tbody>
                    {full.detail.cards.length === 0 ? (
                      <tr>
                        <td colSpan={5} className="muted">
                          Chưa có thẻ.
                        </td>
                      </tr>
                    ) : (
                      full.detail.cards.map((c) => (
                        <tr key={c.cardId}>
                          <td className="mono">{c.cardId}</td>
                          <td>
                            <span
                              className={`badge ${
                                c.status === 'ACTIVE'
                                  ? 'badge-ok'
                                  : c.status === 'BLOCKED'
                                    ? 'badge-warn'
                                    : 'badge-danger'
                              }`}
                            >
                              {cardStatusLabel(c.status)}
                            </span>
                          </td>
                          <td className="tabular">{formatDateTime(c.issuedAt)}</td>
                          <td>{c.keyRegistered ? 'Đã đăng ký' : 'Chưa'}</td>
                          <td>
                            {c.status === 'ACTIVE' || c.status === 'BLOCKED' ? (
                              <button
                                type="button"
                                className="btn btn-sm btn-danger"
                                disabled={detailBusy}
                                onClick={() => handleMarkCardLost(c)}
                              >
                                Báo mất
                              </button>
                            ) : null}
                          </td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </section>

            <section className="stack-sm">
              <div className="row-between">
                <h3 className="section-title">Phiên đăng nhập ({full.sessions.length})</h3>
                <button
                  type="button"
                  className="btn btn-sm btn-danger"
                  disabled={detailBusy || full.sessions.length === 0}
                  onClick={() => handleRevokeSessions(full.detail)}
                >
                  Đăng xuất mọi thiết bị
                </button>
              </div>
              <div className="table-wrap">
                <table className="data-table">
                  <thead>
                    <tr>
                      <th>Thiết bị</th>
                      <th>Phương thức</th>
                      <th>Đăng nhập</th>
                      <th>Dùng gần nhất</th>
                    </tr>
                  </thead>
                  <tbody>
                    {full.sessions.length === 0 ? (
                      <tr>
                        <td colSpan={4} className="muted">
                          Không có phiên đăng nhập nào.
                        </td>
                      </tr>
                    ) : (
                      full.sessions.map((s) => (
                        <tr key={s.sessionId}>
                          <td>{s.deviceName ?? '(không rõ)'}</td>
                          <td>{s.method === 'CARD' ? 'Thẻ' : 'Mật khẩu'}</td>
                          <td className="tabular">{formatDateTime(s.createdAt)}</td>
                          <td className="tabular">{formatDateTime(s.lastUsedAt)}</td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </section>

            <section className="stack-sm">
              <h3 className="section-title">Sách đang mượn ({full.loans.length})</h3>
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
                    {full.loans.length === 0 ? (
                      <tr>
                        <td colSpan={4} className="muted">
                          Không có sách đang mượn.
                        </td>
                      </tr>
                    ) : (
                      full.loans.map((l) => (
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

            <section className="stack-sm">
              <div className="row-between">
                <h3 className="section-title">Tiền phạt</h3>
                <span className={unpaidTotal > 0 ? 'text-danger' : 'text-ok'}>
                  Tiền phạt chưa trả: {formatVnd(unpaidTotal)}
                </span>
              </div>
              <div className="table-wrap">
                <table className="data-table">
                  <thead>
                    <tr>
                      <th className="cell-num">Số tiền</th>
                      <th>Trạng thái</th>
                      <th>Thao tác</th>
                    </tr>
                  </thead>
                  <tbody>
                    {full.fines.length === 0 ? (
                      <tr>
                        <td colSpan={3} className="muted">
                          Không có khoản phạt nào.
                        </td>
                      </tr>
                    ) : (
                      full.fines.map((f) => (
                        <tr key={f.fineId}>
                          <td className="cell-num">{formatVnd(f.amountVnd)}</td>
                          <td>
                            {f.paidAt ? (
                              <span className="badge badge-ok">Đã thu ({formatDateTime(f.paidAt)})</span>
                            ) : (
                              <span className="badge badge-danger">Chưa thu</span>
                            )}
                          </td>
                          <td>
                            {!f.paidAt ? (
                              <button
                                type="button"
                                className="btn btn-sm"
                                disabled={detailBusy}
                                onClick={() => handlePayFine(f)}
                              >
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
            </section>

            <WalletPanel
              memberId={full.detail.memberId}
              memberName={full.detail.fullName}
              wallet={full.wallet}
              onWalletUpdated={(wallet) => setFull((prev) => (prev ? { ...prev, wallet } : prev))}
            />
          </>
        )}
      </section>

      <dialog
        ref={editDialogRef}
        className="dialog"
        onCancel={(e) => {
          e.preventDefault();
          if (!editBusy) setEditOpen(false);
        }}
      >
        <form className="dialog-body stack-md" onSubmit={handleEditSubmit}>
          <h2 className="dialog-title">Sửa hồ sơ thành viên</h2>
          <div className="field">
            <label className="field-label" htmlFor="edit-name">
              Họ tên
            </label>
            <input
              id="edit-name"
              type="text"
              className="input"
              value={editForm.fullName}
              onChange={(e) => setEditForm({ ...editForm, fullName: e.target.value })}
            />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="edit-email">
              Email
            </label>
            <input
              id="edit-email"
              type="email"
              className="input"
              value={editForm.email}
              onChange={(e) => setEditForm({ ...editForm, email: e.target.value })}
            />
          </div>
          <div className="form-grid">
            <div className="field">
              <label className="field-label" htmlFor="edit-dob">
                Ngày sinh
              </label>
              <input
                id="edit-dob"
                type="date"
                className="input"
                value={editForm.dateOfBirth}
                onChange={(e) => setEditForm({ ...editForm, dateOfBirth: e.target.value })}
              />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="edit-cccd">
                CCCD (12 số)
              </label>
              <input
                id="edit-cccd"
                type="text"
                inputMode="numeric"
                maxLength={12}
                className="input"
                value={editForm.cccd}
                onChange={(e) => setEditForm({ ...editForm, cccd: e.target.value.replace(/\D/g, '') })}
              />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="edit-phone">
                Số điện thoại
              </label>
              <input
                id="edit-phone"
                type="tel"
                className="input"
                value={editForm.phone}
                onChange={(e) => setEditForm({ ...editForm, phone: e.target.value })}
              />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="edit-type">
                Loại thành viên
              </label>
              <select
                id="edit-type"
                className="select"
                value={editForm.memberType}
                onChange={(e) => setEditForm({ ...editForm, memberType: e.target.value as MemberType })}
              >
                <option value="STUDENT">Sinh viên</option>
                <option value="STAFF">Cán bộ</option>
                <option value="PUBLIC">Bạn đọc ngoài</option>
              </select>
            </div>
          </div>

          {editError ? (
            <div className="banner banner-error" role="alert">
              {editError}
            </div>
          ) : null}

          <div className="dialog-actions">
            <button type="button" className="btn" disabled={editBusy} onClick={() => setEditOpen(false)}>
              Hủy
            </button>
            <button type="submit" className="btn btn-primary" disabled={editBusy} aria-busy={editBusy}>
              {editBusy ? 'Đang lưu…' : 'Lưu thay đổi'}
            </button>
          </div>
        </form>
      </dialog>

      <ConfirmDialog request={confirmState} busy={detailBusy} onClose={() => setConfirmState(null)} />
    </div>
  );
}
