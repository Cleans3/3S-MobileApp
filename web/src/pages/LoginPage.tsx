import { type FormEvent, useRef, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import { BrandIcon } from '../components/Icons';

interface LoginPageProps {
  onSuccess: () => Promise<void>;
  initialMessage?: string | null;
}

export default function LoginPage({ onSuccess, initialMessage = null }: LoginPageProps) {
  const userRef = useRef<HTMLInputElement>(null);
  const passRef = useRef<HTMLInputElement>(null);
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(initialMessage);
  const [busy, setBusy] = useState(false);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const cleanUser = username.trim();
    if (!cleanUser || !password) {
      setError('Vui lòng nhập tên đăng nhập và mật khẩu.');
      if (!cleanUser) userRef.current?.focus();
      else passRef.current?.focus();
      return;
    }

    setBusy(true);
    setError(null);
    try {
      await api.login(cleanUser, password);
      setPassword('');
      await onSuccess();
    } catch (err) {
      setPassword('');
      setError(toUserErrorMessage(err));
      passRef.current?.focus();
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-center">
      <div className="auth-card stack-md">
        <div className="row">
          <BrandIcon />
          <h1 className="page-title">ShelfTap — Cổng thủ thư</h1>
        </div>
        <p className="muted">Đăng nhập bằng tài khoản nhân viên thư viện.</p>

        <form className="stack-md" onSubmit={handleSubmit}>
          <div className="field">
            <label className="field-label" htmlFor="login-username">
              Tên đăng nhập
            </label>
            <input
              ref={userRef}
              id="login-username"
              name="username"
              type="text"
              className="input"
              autoComplete="username"
              autoFocus
              value={username}
              disabled={busy}
              onChange={(e) => setUsername(e.target.value)}
            />
          </div>

          <div className="field">
            <label className="field-label" htmlFor="login-password">
              Mật khẩu
            </label>
            <input
              ref={passRef}
              id="login-password"
              name="password"
              type="password"
              className="input"
              autoComplete="current-password"
              value={password}
              disabled={busy}
              onChange={(e) => setPassword(e.target.value)}
            />
          </div>

          {error ? (
            <div className="banner banner-error" role="alert">
              {error}
            </div>
          ) : null}

          <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy}>
            {busy ? 'Đang đăng nhập…' : 'Đăng nhập'}
          </button>
        </form>
      </div>
    </div>
  );
}
