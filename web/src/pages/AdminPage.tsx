import { type FormEvent, useCallback, useEffect, useRef, useState } from 'react';
import { api } from '../api/client';
import { ApiError, toUserErrorMessage } from '../api/errors';
import type { Policy, StaffItem, StaffMe, StaffRole } from '../api/types';
import { GeneratedPasswordField, PasswordResult, usePasswordField } from '../components/GeneratedPasswordField';
import { StatusBanner, type StatusMessage } from '../components/StatusBanner';
import { formatDateTime, discountLabel, formatVnd, orDash, staffRoleLabel } from '../lib/format';
import {
  ADMIN_SET_PASSWORD_MAX,
  STAFF_PASSWORD_MAX,
  STAFF_PASSWORD_MIN,
  validateAdminSetPassword,
  validateCreateStaff
} from '../lib/validation';

interface AdminPageProps {
  me: StaffMe;
  onOwnSessionEnded: () => Promise<void>;
}

type ModalMode =
  | { kind: 'create' }
  | { kind: 'edit'; staff: StaffItem }
  | { kind: 'password'; staff: StaffItem }
  | { kind: 'created'; username: string; email: string; password: string; emailSent: boolean }
  | null;

export default function AdminPage({ me, onOwnSessionEnded }: AdminPageProps) {
  const [staffRows, setStaffRows] = useState<StaffItem[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [policy, setPolicy] = useState<Policy | null>(null);
  const [staffStatus, setStaffStatus] = useState<StatusMessage | null>(null);
  const [policyStatus, setPolicyStatus] = useState<StatusMessage | null>(null);
  const [busy, setBusy] = useState(false);

  const [modal, setModal] = useState<ModalMode>(null);
  const [formUsername, setFormUsername] = useState('');
  const [formEmail, setFormEmail] = useState('');
  const [formPassword, setFormPassword] = useState('');
  const createPassword = usePasswordField();
  const [formRole, setFormRole] = useState<StaffRole>('LIBRARIAN');
  const [formActive, setFormActive] = useState(true);
  const [modalError, setModalError] = useState<string | null>(null);

  const dialogRef = useRef<HTMLDialogElement>(null);

  const loadAll = useCallback(async () => {
    setBusy(true);
    try {
      const [list, pol] = await Promise.all([api.staffList(), api.policy()]);
      setStaffRows(list);
      setPolicy(pol);
      setStaffStatus({ kind: 'ok', text: `${list.length} tài khoản.` });
      setPolicyStatus({ kind: 'info', text: 'Chỉ xem. Quy định được đặt trong cấu hình máy chủ.' });
    } catch (err) {
      setStaffStatus({ kind: 'error', text: toUserErrorMessage(err) });
      setPolicyStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }, []);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (modal && !dialog.open) {
      dialog.showModal();
    } else if (!modal && dialog.open) {
      dialog.close();
    }
  }, [modal]);

  const selected = staffRows.find((s) => s.staffId === selectedId) ?? null;

  function openCreate() {
    setFormUsername('');
    setFormEmail('');
    createPassword.reset();
    setFormRole('LIBRARIAN');
    setModalError(null);
    setModal({ kind: 'create' });
  }

  function openEdit(item: StaffItem) {
    setFormRole(item.role);
    setFormActive(item.active);
    setModalError(null);
    setModal({ kind: 'edit', staff: item });
  }

  function openPassword(item: StaffItem) {
    setFormPassword('');
    setModalError(null);
    setModal({ kind: 'password', staff: item });
  }

  async function handleModalSubmit(e: FormEvent) {
    e.preventDefault();
    if (!modal || modal.kind === 'created') return;
    setModalError(null);

    if (modal.kind === 'create') {
      const errs = validateCreateStaff(formUsername, formEmail, createPassword.value, formRole);
      if (errs.length > 0) {
        setModalError(errs.join(' '));
        return;
      }
      setBusy(true);
      try {
        const password = createPassword.value;
        const created = await api.createStaff(formUsername, formEmail, password, formRole);
        createPassword.reset();
        // The dialog stays open on the result so the password can still be copied if the mail did not go out.
        setModal({
          kind: 'created',
          username: created.username,
          email: formEmail.trim(),
          password,
          emailSent: created.emailSent
        });
        setStaffStatus({
          kind: 'ok',
          text: `Đã tạo tài khoản ${created.username} (bắt buộc đổi mật khẩu ở lần đăng nhập đầu).`
        });
        await loadAll();
      } catch (err) {
        setModalError(toUserErrorMessage(err));
      } finally {
        setBusy(false);
      }
      return;
    }

    if (modal.kind === 'edit') {
      setBusy(true);
      try {
        const updated = await api.updateStaff(modal.staff.staffId, formRole, formActive);
        setModal(null);
        setStaffStatus({ kind: 'ok', text: `Đã cập nhật tài khoản ${updated.username}.` });
        await loadAll();
      } catch (err) {
        if (err instanceof ApiError && err.code === 'CONFLICT') {
          setModalError('Không thể tự hạ quyền hoặc tự khóa tài khoản của chính mình.');
        } else {
          setModalError(toUserErrorMessage(err));
        }
      } finally {
        setBusy(false);
      }
      return;
    }

    const problem = validateAdminSetPassword(formPassword);
    if (problem) {
      setModalError(problem);
      return;
    }
    const target = modal.staff;
    setBusy(true);
    try {
      await api.resetStaffPassword(target.staffId, formPassword);
      setFormPassword('');
      setModal(null);
      if (target.staffId === me.staffId) {
        await onOwnSessionEnded();
        return;
      }
      setStaffStatus({
        kind: 'ok',
        text: `Đã đặt lại mật khẩu của ${target.username}. Các phiên đăng nhập đã bị thu hồi.`
      });
      await loadAll();
    } catch (err) {
      setModalError(toUserErrorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="split-grid">
      <section className="panel stack-md">
        <div className="page-header">
          <h1 className="page-title">Tài khoản nhân viên</h1>
          <div className="row">
            <button type="button" className="btn btn-primary" disabled={busy} onClick={openCreate}>
              Thêm tài khoản
            </button>
            <button type="button" className="btn" disabled={busy} onClick={() => void loadAll()}>
              Tải lại
            </button>
          </div>
        </div>

        <StatusBanner status={staffStatus} />

        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>Tên đăng nhập</th>
                <th>Email</th>
                <th>Vai trò</th>
                <th>Trạng thái</th>
                <th>Ngày tạo</th>
              </tr>
            </thead>
            <tbody>
              {staffRows.length === 0 ? (
                <tr>
                  <td colSpan={5} className="muted">
                    Chưa có dữ liệu.
                  </td>
                </tr>
              ) : (
                staffRows.map((s) => (
                  <tr
                    key={s.staffId}
                    className={`clickable ${selectedId === s.staffId ? 'selected' : ''}`}
                    onClick={() => setSelectedId(s.staffId)}
                  >
                    <td>{s.username}</td>
                    <td>{orDash(s.email)}</td>
                    <td>{staffRoleLabel(s.role)}</td>
                    <td>
                      <span className={`badge ${s.active ? 'badge-ok' : 'badge-danger'}`}>
                        {s.active ? 'Hoạt động' : 'Đã khóa'}
                      </span>
                    </td>
                    <td className="tabular">{formatDateTime(s.createdAt)}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>

        <div className="row">
          <button
            type="button"
            className="btn"
            disabled={busy || !selected}
            onClick={() => selected && openEdit(selected)}
          >
            Sửa vai trò / khóa
          </button>
          <button
            type="button"
            className="btn"
            disabled={busy || !selected}
            onClick={() => selected && openPassword(selected)}
          >
            Đặt lại mật khẩu
          </button>
        </div>
      </section>

      <section className="panel stack-md">
        <h2 className="section-title">Quy định mượn trả (chỉ xem)</h2>
        {policy ? (
          <dl className="kv-grid">
            <dt>Thời hạn mượn</dt>
            <dd>{policy.loanDays} ngày</dd>
            <dt>Số sách tối đa</dt>
            <dd>{policy.maxLoans} cuốn</dd>
            <dt>Gia hạn tối đa</dt>
            <dd>{policy.maxRenewals} lần</dd>
            <dt>Tiền phạt</dt>
            <dd>{formatVnd(policy.finePerDayVnd)} mỗi ngày quá hạn</dd>
            <dt>Mất / hỏng sách</dt>
            <dd className="stack-sm">
              <span>Giá đền mặc định: {formatVnd(policy.replacementDefaultVnd)} (mất hoặc hỏng nặng)</span>
              <span>Hỏng nhẹ: {policy.minorDamagePercent}% giá đền</span>
            </dd>
            <dt>Phí thường niên</dt>
            <dd className="stack-sm">
              <span>Mức cơ bản: {formatVnd(policy.annualFeeBaseVnd)}/năm</span>
              {(['STUDENT', 'STAFF'] as const).map((d) => (
                <span key={d}>
                  {discountLabel(d)}: {formatVnd(policy.annualFeeVnd[d])}/năm (giảm {policy.discountPercent[d]}%)
                </span>
              ))}
            </dd>
          </dl>
        ) : (
          <p className="muted">Đang tải quy định…</p>
        )}
        <StatusBanner status={policyStatus} />
      </section>

      <dialog
        ref={dialogRef}
        className="dialog"
        onCancel={(e) => {
          e.preventDefault();
          if (!busy) setModal(null);
        }}
      >
        {modal?.kind === 'created' ? (
          <div className="dialog-body stack-md">
            <h2 className="dialog-title">Đã tạo tài khoản {modal.username}</h2>
            <PasswordResult email={modal.email} password={modal.password} emailSent={modal.emailSent} />
            <div className="dialog-actions">
              <button type="button" className="btn btn-primary" onClick={() => setModal(null)}>
                Đóng
              </button>
            </div>
          </div>
        ) : modal ? (
          <form className="dialog-body stack-md" onSubmit={handleModalSubmit}>
            <h2 className="dialog-title">
              {modal.kind === 'create'
                ? 'Thêm tài khoản nhân viên'
                : modal.kind === 'edit'
                  ? `Sửa tài khoản ${modal.staff.username}`
                  : `Đặt lại mật khẩu của ${modal.staff.username}`}
            </h2>

            {modal.kind === 'create' ? (
              <div className="field">
                <label className="field-label" htmlFor="staff-username">
                  Tên đăng nhập
                </label>
                <input
                  id="staff-username"
                  type="text"
                  className="input"
                  value={formUsername}
                  onChange={(e) => setFormUsername(e.target.value)}
                />
              </div>
            ) : null}

            {modal.kind === 'create' ? (
              <div className="field">
                <label className="field-label" htmlFor="staff-email">
                  Email (nhận mật khẩu ban đầu)
                </label>
                <input
                  id="staff-email"
                  type="email"
                  className="input"
                  autoComplete="off"
                  value={formEmail}
                  onChange={(e) => setFormEmail(e.target.value)}
                />
              </div>
            ) : null}

            {modal.kind === 'create' ? (
              <GeneratedPasswordField
                id="staff-password"
                label={`Mật khẩu ban đầu (${STAFF_PASSWORD_MIN}–${STAFF_PASSWORD_MAX} ký tự)`}
                field={createPassword}
                disabled={busy}
              />
            ) : null}

            {modal.kind === 'password' ? (
              <div className="field">
                <label className="field-label" htmlFor="staff-password">
                  Mật khẩu mới (tối đa {ADMIN_SET_PASSWORD_MAX} ký tự, không có quy định khác)
                </label>
                <input
                  id="staff-password"
                  type="password"
                  className="input"
                  autoComplete="new-password"
                  value={formPassword}
                  onChange={(e) => setFormPassword(e.target.value)}
                />
              </div>
            ) : null}

            {modal.kind === 'create' || modal.kind === 'edit' ? (
              <div className="field">
                <label className="field-label" htmlFor="staff-role">
                  Vai trò
                </label>
                <select
                  id="staff-role"
                  className="select"
                  value={formRole}
                  onChange={(e) => setFormRole(e.target.value as StaffRole)}
                >
                  <option value="LIBRARIAN">Thủ thư</option>
                  <option value="ADMIN">Quản trị viên</option>
                </select>
              </div>
            ) : null}

            {modal.kind === 'edit' ? (
              <label className="checkbox-label">
                <input
                  type="checkbox"
                  checked={formActive}
                  onChange={(e) => setFormActive(e.target.checked)}
                />
                <span>Đang hoạt động (bỏ chọn để khóa tài khoản)</span>
              </label>
            ) : null}

            {modalError ? (
              <div className="banner banner-error" role="alert">
                {modalError}
              </div>
            ) : null}

            <div className="dialog-actions">
              <button type="button" className="btn" disabled={busy} onClick={() => setModal(null)}>
                Hủy
              </button>
              <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy}>
                {busy ? 'Đang lưu…' : 'Lưu'}
              </button>
            </div>
          </form>
        ) : null}
      </dialog>
    </div>
  );
}
