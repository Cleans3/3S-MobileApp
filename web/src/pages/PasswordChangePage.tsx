import { type FormEvent, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import { StatusBanner, type StatusMessage } from '../components/StatusBanner';
import { STAFF_PASSWORD_MAX, STAFF_PASSWORD_MIN, validateStaffPassword } from '../lib/validation';

interface PasswordChangePageProps {
  forced: boolean;
  username: string;
  onCompleted: () => Promise<void>;
  onLogout?: () => void;
}

export default function PasswordChangePage({
  forced,
  username,
  onCompleted,
  onLogout
}: PasswordChangePageProps) {
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [status, setStatus] = useState<StatusMessage | null>(null);
  const [busy, setBusy] = useState(false);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (!currentPassword) {
      setStatus({ kind: 'error', text: 'Vui lòng nhập mật khẩu hiện tại.' });
      return;
    }
    const problem = validateStaffPassword(newPassword);
    if (problem) {
      setStatus({ kind: 'error', text: problem });
      return;
    }
    if (newPassword !== confirmPassword) {
      setStatus({ kind: 'error', text: 'Mật khẩu mới nhập lại không khớp.' });
      return;
    }

    setBusy(true);
    setStatus(null);
    try {
      await api.changeOwnPassword(currentPassword, newPassword);
      setCurrentPassword('');
      setNewPassword('');
      setConfirmPassword('');
      setStatus({
        kind: 'ok',
        text: 'Đã đổi mật khẩu thành công. Các phiên đăng nhập khác đã được thu hồi.'
      });
      await onCompleted();
    } catch (err) {
      setStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }

  const formCard = (
    <div className={forced ? 'auth-card stack-md' : 'panel stack-md'}>
      <h1 className="page-title">{forced ? 'Bắt buộc đổi mật khẩu' : 'Đổi mật khẩu'}</h1>
      <p className="muted">
        {forced
          ? `Tài khoản ${username} cần đặt mật khẩu mới (${STAFF_PASSWORD_MIN}–${STAFF_PASSWORD_MAX} ký tự) trước khi sử dụng hệ thống.`
          : `Đổi mật khẩu cho tài khoản ${username} (${STAFF_PASSWORD_MIN}–${STAFF_PASSWORD_MAX} ký tự). Các phiên đăng nhập khác sẽ bị thu hồi.`}
      </p>

      <form className="stack-md" onSubmit={handleSubmit}>
        <div className="field">
          <label className="field-label" htmlFor="pw-current">
            Mật khẩu hiện tại
          </label>
          <input
            id="pw-current"
            type="password"
            className="input"
            autoComplete="current-password"
            value={currentPassword}
            disabled={busy}
            onChange={(e) => setCurrentPassword(e.target.value)}
          />
        </div>

        <div className="field">
          <label className="field-label" htmlFor="pw-new">
            Mật khẩu mới
          </label>
          <input
            id="pw-new"
            type="password"
            className="input"
            autoComplete="new-password"
            value={newPassword}
            disabled={busy}
            onChange={(e) => setNewPassword(e.target.value)}
          />
        </div>

        <div className="field">
          <label className="field-label" htmlFor="pw-confirm">
            Nhập lại mật khẩu mới
          </label>
          <input
            id="pw-confirm"
            type="password"
            className="input"
            autoComplete="new-password"
            value={confirmPassword}
            disabled={busy}
            onChange={(e) => setConfirmPassword(e.target.value)}
          />
        </div>

        <StatusBanner status={status} />

        <div className="row-between">
          <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy}>
            {busy ? 'Đang lưu…' : 'Cập nhật mật khẩu'}
          </button>
          {forced && onLogout ? (
            <button type="button" className="btn" disabled={busy} onClick={onLogout}>
              Đăng xuất
            </button>
          ) : null}
        </div>
      </form>
    </div>
  );

  if (forced) {
    return <div className="auth-center">{formCard}</div>;
  }

  return (
    <div className="stack-md">
      {formCard}
    </div>
  );
}
