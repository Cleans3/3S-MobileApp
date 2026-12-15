import { type FormEvent, useEffect, useRef, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';

interface StepUpModalProps {
  open: boolean;
  username: string;
  onSuccess: () => void;
  onCancel: () => void;
}

export function StepUpModal({ open, username, onSuccess, onCancel }: StepUpModalProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open && !dialog.open) {
      setPassword('');
      setError(null);
      dialog.showModal();
      inputRef.current?.focus();
    } else if (!open && dialog.open) {
      dialog.close();
    }
  }, [open]);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (!password) {
      setError('Vui lòng nhập mật khẩu.');
      inputRef.current?.focus();
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await api.reauth(password);
      setPassword('');
      onSuccess();
    } catch (err) {
      setError(toUserErrorMessage(err));
      setPassword('');
      inputRef.current?.focus();
    } finally {
      setBusy(false);
    }
  }

  return (
    <dialog
      ref={dialogRef}
      className="dialog"
      onCancel={(e) => {
        e.preventDefault();
        if (!busy) onCancel();
      }}
    >
      <form className="dialog-body stack-md" onSubmit={handleSubmit}>
        <h2 className="dialog-title">Xác thực lại mật khẩu</h2>
        <p className="muted">
          Thao tác nhạy cảm yêu cầu nhập lại mật khẩu cho tài khoản <strong>{username}</strong>.
        </p>
        <div className="field">
          <label className="field-label" htmlFor="stepup-password">
            Mật khẩu hiện tại
          </label>
          <input
            ref={inputRef}
            id="stepup-password"
            name="password"
            type="password"
            className="input"
            autoComplete="current-password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            aria-invalid={Boolean(error)}
          />
        </div>
        {error ? (
          <div className="banner banner-error" role="alert">
            {error}
          </div>
        ) : null}
        <div className="dialog-actions">
          <button type="button" className="btn" disabled={busy} onClick={onCancel}>
            Hủy
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy}>
            {busy ? 'Đang xác thực…' : 'Xác nhận'}
          </button>
        </div>
      </form>
    </dialog>
  );
}
