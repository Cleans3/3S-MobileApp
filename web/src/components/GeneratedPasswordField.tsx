import { useState } from 'react';
import { generatePassword } from '../lib/password';

export interface PasswordFieldState {
  value: string;
  manual: boolean;
  setValue: (value: string) => void;
  regenerate: () => void;
  startManual: () => void;
  reset: () => void;
}

/** Password input state: a generated password by default, empty and hand-typed after "Tự nhập". */
export function usePasswordField(): PasswordFieldState {
  const [value, setValue] = useState(() => generatePassword());
  const [manual, setManual] = useState(false);
  return {
    value,
    manual,
    setValue,
    regenerate: () => {
      setManual(false);
      setValue(generatePassword());
    },
    startManual: () => {
      setManual(true);
      setValue('');
    },
    reset: () => {
      setManual(false);
      setValue(generatePassword());
    }
  };
}

function CopyButton({ text, disabled }: { text: string; disabled?: boolean }) {
  const [copied, setCopied] = useState(false);
  async function copy() {
    try {
      await navigator.clipboard.writeText(text);
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {
      setCopied(false);
    }
  }
  return (
    <button type="button" className="btn btn-sm" disabled={disabled || text === ''} onClick={() => void copy()}>
      {copied ? 'Đã sao chép' : 'Sao chép'}
    </button>
  );
}

interface GeneratedPasswordFieldProps {
  id: string;
  label: string;
  field: PasswordFieldState;
  disabled?: boolean;
}

export function GeneratedPasswordField({ id, label, field, disabled }: GeneratedPasswordFieldProps) {
  return (
    <div className="field">
      <label className="field-label" htmlFor={id}>
        {label}
      </label>
      <div className="row">
        <input
          id={id}
          type={field.manual ? 'password' : 'text'}
          className={`input grow ${field.manual ? '' : 'mono'}`}
          autoComplete="new-password"
          spellCheck={false}
          readOnly={!field.manual}
          disabled={disabled}
          value={field.value}
          onChange={(e) => field.setValue(e.target.value)}
        />
        {field.manual ? null : <CopyButton text={field.value} disabled={disabled} />}
        <button type="button" className="btn btn-sm" disabled={disabled} onClick={field.regenerate}>
          Tạo lại
        </button>
        {field.manual ? null : (
          <button type="button" className="btn btn-sm" disabled={disabled} onClick={field.startManual}>
            Tự nhập
          </button>
        )}
      </div>
    </div>
  );
}

/** Outcome of creating an account: whether the mail went out, and the password to copy if it did not. */
export function emailResultText(email: string, emailSent: boolean): string {
  return emailSent
    ? `Đã gửi mật khẩu tới ${email}`
    : 'Không gửi được email — hãy đưa mật khẩu cho người dùng';
}

export function PasswordResult({ email, password, emailSent }: { email: string; password: string; emailSent: boolean }) {
  return (
    <div className="stack-md">
      <div className={`banner ${emailSent ? 'banner-ok' : 'banner-info'}`} role="status">
        {emailResultText(email, emailSent)}
      </div>
      <div className="field">
        <span className="field-label">Mật khẩu ban đầu (người dùng phải đổi ở lần đăng nhập đầu)</span>
        <div className="row">
          <input type="text" className="input grow mono" readOnly aria-label="Mật khẩu ban đầu" value={password} />
          <CopyButton text={password} />
        </div>
      </div>
    </div>
  );
}
