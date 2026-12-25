import { type FormEvent, useState } from 'react';
import { api } from '../api/client';
import { toUserErrorMessage } from '../api/errors';
import type { Discount, MemberDetail, MemberEditInput } from '../api/types';
import { discountLabel, todayIsoDate } from '../lib/format';
import { refreshAll } from '../lib/useLive';
import { validateMemberEdit, validateNewMember } from '../lib/validation';
import { GeneratedPasswordField, PasswordResult, usePasswordField } from './GeneratedPasswordField';
import { Modal } from './Modal';

const DISCOUNTS: Discount[] = ['STUDENT', 'STAFF'];

interface MemberFormProps {
  /** Edit this member; absent registers a new one. */
  member?: MemberDetail;
  /** `message` is what to tell the staff; the new or saved member's id comes with it. */
  onSaved: (memberId: string, message: string) => void;
  onClose: () => void;
}

export function MemberForm({ member, onSaved, onClose }: MemberFormProps) {
  const [form, setForm] = useState<MemberEditInput>(() => ({
    fullName: member?.fullName ?? '',
    email: member?.email ?? '',
    dateOfBirth: member?.dateOfBirth ?? '',
    cccd: member?.cccd ?? '',
    phone: member?.phone ?? '',
    discounts: member?.discounts ?? []
  }));
  const password = usePasswordField();
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [created, setCreated] = useState<{ email: string; password: string; emailSent: boolean } | null>(null);
  const set = (patch: Partial<MemberEditInput>) => setForm((prev) => ({ ...prev, ...patch }));

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const cleaned: MemberEditInput = {
      ...form,
      fullName: form.fullName.trim(),
      email: form.email.trim(),
      cccd: form.cccd.trim(),
      phone: form.phone.trim()
    };
    const input = { ...cleaned, initialPassword: password.value };
    const problems = member ? validateMemberEdit(cleaned, todayIsoDate()) : validateNewMember(input, todayIsoDate());
    if (problems.length > 0) {
      setError(problems.join(' '));
      return;
    }
    setBusy(true);
    setError(null);
    try {
      if (member) {
        const saved = await api.updateMember(member.memberId, cleaned);
        const cardNote = saved.cards.length > 0 ? ' Hồ sơ trên thẻ chỉ cập nhật được trên ứng dụng desktop.' : '';
        onSaved(saved.memberId, `Đã cập nhật hồ sơ ${saved.fullName}.${cardNote}`);
        onClose();
      } else {
        const result = await api.createMember(input);
        setCreated({ email: input.email, password: input.initialPassword, emailSent: result.emailSent });
        onSaved(result.memberId, `Đã đăng ký thành viên ${input.fullName}.`);
      }
      refreshAll();
    } catch (err) {
      setError(toUserErrorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  if (created) {
    return (
      <Modal title="Đã đăng ký thành viên" onClose={onClose}>
        <PasswordResult {...created} />
        <div className="dialog-actions">
          <button type="button" className="btn btn-primary" onClick={onClose}>
            Đóng
          </button>
        </div>
      </Modal>
    );
  }

  const field = (id: string, label: string, key: Exclude<keyof MemberEditInput, 'discounts'>, type = 'text') => (
    <div className="field">
      <label className="field-label" htmlFor={id}>
        {label}
      </label>
      <input
        id={id}
        type={type}
        className="input"
        autoComplete="off"
        maxLength={key === 'cccd' ? 12 : undefined}
        inputMode={key === 'cccd' ? 'numeric' : undefined}
        value={form[key]}
        onChange={(e) => set({ [key]: key === 'cccd' ? e.target.value.replace(/\D/g, '') : e.target.value })}
      />
    </div>
  );

  return (
    <Modal title={member ? 'Sửa hồ sơ thành viên' : 'Đăng ký thành viên'} busy={busy} onClose={onClose}>
      <form className="stack-md" noValidate onSubmit={handleSubmit}>
        <div className="form-grid">
          {field('member-name', 'Họ tên', 'fullName')}
          {field('member-email', 'Email', 'email', 'email')}
          {field('member-dob', 'Ngày sinh', 'dateOfBirth', 'date')}
          {field('member-cccd', 'CCCD (12 số)', 'cccd')}
          {field('member-phone', 'Số điện thoại', 'phone', 'tel')}
        </div>
        <fieldset className="fieldset">
          <legend className="field-label">Giảm phí thường niên</legend>
          {DISCOUNTS.map((discount) => (
            <label key={discount} className="checkbox-label">
              <input
                type="checkbox"
                checked={form.discounts.includes(discount)}
                onChange={(e) =>
                  set({
                    discounts: e.target.checked
                      ? [...form.discounts, discount]
                      : form.discounts.filter((d) => d !== discount)
                  })
                }
              />
              {discountLabel(discount)}
            </label>
          ))}
        </fieldset>
        {member ? null : <GeneratedPasswordField id="member-password" label="Mật khẩu ban đầu" field={password} disabled={busy} />}
        {error ? (
          <div className="banner banner-error" role="alert">
            {error}
          </div>
        ) : null}
        <div className="dialog-actions">
          <button type="button" className="btn" disabled={busy} onClick={onClose}>
            Hủy
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy}>
            {member ? 'Lưu thay đổi' : 'Đăng ký'}
          </button>
        </div>
      </form>
    </Modal>
  );
}
