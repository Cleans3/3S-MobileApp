import type { CopyEditInput, MemberEditInput, NewCopyInput, NewMemberInput, StaffRole, TitleInput } from '../api/types';

const CCCD_RE = /^\d{12}$/;
const PHONE_RE = /^\+?\d{8,15}$/;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const TAG_RE = /^([0-9A-F]{14}|[0-9A-F]{16})$/;
const ISBN_RE = /^[0-9Xx-]{10,17}$/;
const USERNAME_RE = /^[A-Za-z0-9._-]{3,50}$/;
const HTTPS_URL_RE = /^https:\/\/\S+$/i;

export const STAFF_PASSWORD_MIN = 8;
export const STAFF_PASSWORD_MAX = 128;
export const MEMBER_PASSWORD_MIN = 8;
export const MEMBER_PASSWORD_MAX = 128;
export const MIN_CASH_TOPUP_VND = 10_000;
export const MAX_CASH_TOPUP_VND = 2_000_000;
export const MIN_REPLACEMENT_VND = 1_000;
/** Upper bound of a title's replacement price and of a lost/damaged charge. */
export const MAX_CHARGE_VND = 10_000_000;

function utf8ByteLength(text: string): number {
  return new TextEncoder().encode(text).length;
}

export function validateMemberEdit(input: MemberEditInput, todayIso: string): string[] {
  const errors: string[] = [];
  const name = input.fullName.trim();
  if (!name) {
    errors.push('Chưa nhập họ tên.');
  } else if (name.length > 100) {
    errors.push('Họ tên tối đa 100 ký tự.');
  } else if (utf8ByteLength(name) > 64) {
    errors.push('Họ tên quá dài để ghi lên thẻ (tối đa 64 byte UTF-8).');
  }

  if (!EMAIL_RE.test(input.email.trim())) {
    errors.push('Email không hợp lệ.');
  }

  if (!input.dateOfBirth || !/^\d{4}-\d{2}-\d{2}$/.test(input.dateOfBirth)) {
    errors.push('Chưa chọn ngày sinh.');
  } else if (input.dateOfBirth >= todayIso) {
    errors.push('Ngày sinh phải ở trong quá khứ.');
  }

  if (!CCCD_RE.test(input.cccd.trim())) {
    errors.push('CCCD phải gồm đúng 12 chữ số.');
  }

  const phone = input.phone.trim();
  if (!PHONE_RE.test(phone)) {
    errors.push('Số điện thoại phải gồm 8 đến 15 chữ số (có thể bắt đầu bằng +).');
  } else if (phone.length > 15) {
    errors.push('Số điện thoại quá dài để ghi lên thẻ (tối đa 15 ký tự, kể cả dấu +).');
  }
  return errors;
}

export function validateNewMember(input: NewMemberInput, todayIso: string): string[] {
  const errors = validateMemberEdit(input, todayIso);
  if (input.initialPassword.length < MEMBER_PASSWORD_MIN || input.initialPassword.length > MEMBER_PASSWORD_MAX) {
    errors.push(`Mật khẩu ban đầu phải dài từ ${MEMBER_PASSWORD_MIN} đến ${MEMBER_PASSWORD_MAX} ký tự.`);
  }
  return errors;
}

export function splitSemicolonList(text: string): string[] {
  return text
    .split(';')
    .map((s) => s.trim())
    .filter((s) => s.length > 0);
}

export function normalizeTagOrNull(text: string): string | null {
  const clean = text.trim().toUpperCase();
  return clean.length === 0 ? null : clean;
}

export function isValidTagId(tagId: string): boolean {
  return TAG_RE.test(tagId.trim().toUpperCase());
}

export function validateTitleInput(input: TitleInput): string[] {
  const errors: string[] = [];
  const isbn = input.isbn.trim();
  if (!isbn) {
    errors.push('Chưa nhập ISBN.');
  } else if (!ISBN_RE.test(isbn)) {
    errors.push('ISBN gồm 10 đến 17 ký tự: chữ số, X hoặc dấu gạch ngang.');
  }

  const title = input.title.trim();
  if (!title) {
    errors.push('Chưa nhập tên sách.');
  } else if (title.length > 300) {
    errors.push('Tên sách tối đa 300 ký tự.');
  }

  if (input.authors.length === 0 || input.authors.length > 20) {
    errors.push('Cần từ 1 đến 20 tác giả (cách nhau bằng dấu ;).');
  } else if (input.authors.some((a) => a.length > 200)) {
    errors.push('Tên mỗi tác giả tối đa 200 ký tự.');
  }

  const price = input.replacementPriceVnd;
  if (price !== undefined && price !== null && (price < MIN_REPLACEMENT_VND || price > MAX_CHARGE_VND)) {
    errors.push('Giá đền sách từ 1.000 đ đến 10.000.000 đ, hoặc để trống để dùng mức mặc định.');
  }

  if (input.subjects.length > 20 || input.subjects.some((s) => s.length > 100)) {
    errors.push('Tối đa 20 chủ đề, mỗi chủ đề tối đa 100 ký tự.');
  }

  if (input.coverUrl !== null) {
    if (!HTTPS_URL_RE.test(input.coverUrl)) {
      errors.push('Ảnh bìa phải là địa chỉ https:// hoặc để trống.');
    } else if (input.coverUrl.length > 500) {
      errors.push('Địa chỉ ảnh bìa tối đa 500 ký tự.');
    }
  }
  return errors;
}

export function validateCopyInput(input: NewCopyInput | CopyEditInput, editing: boolean): string[] {
  const errors: string[] = [];
  if (!input.barcode.trim()) {
    errors.push('Chưa nhập mã vạch.');
  } else if (input.barcode.trim().length > 40) {
    errors.push('Mã vạch tối đa 40 ký tự.');
  }

  if (input.tagId !== null && !TAG_RE.test(input.tagId)) {
    errors.push('Tag NFC phải gồm đúng 14 hoặc 16 ký tự hex (0-9, A-F) hoặc để trống.');
  }

  if (input.shelf !== null && input.shelf.length > 30) {
    errors.push('Kệ tối đa 30 ký tự.');
  }

  if (editing) {
    const status = (input as CopyEditInput).status;
    if (!['LENDABLE', 'WITHDRAWN', 'LOST'].includes(status)) {
      errors.push('Chưa chọn trạng thái.');
    }
  }
  return errors;
}

export function validateStaffPassword(password: string): string | null {
  if (password.length < STAFF_PASSWORD_MIN || password.length > STAFF_PASSWORD_MAX) {
    return `Mật khẩu phải dài từ ${STAFF_PASSWORD_MIN} đến ${STAFF_PASSWORD_MAX} ký tự.`;
  }
  return null;
}

export const ADMIN_SET_PASSWORD_MAX = 128;

/** A password an admin sets (staff reset, member password): no policy, only non-blank and the server's length cap. */
export function validateAdminSetPassword(password: string): string | null {
  if (password.trim() === '') return 'Chưa nhập mật khẩu.';
  if (password.length > ADMIN_SET_PASSWORD_MAX) return `Mật khẩu tối đa ${ADMIN_SET_PASSWORD_MAX} ký tự.`;
  return null;
}

export function validateCreateStaff(username: string, email: string, password: string, role: StaffRole): string[] {
  const errors: string[] = [];
  if (!USERNAME_RE.test(username.trim())) {
    errors.push('Tên đăng nhập dài 3 đến 50 ký tự, chỉ gồm chữ không dấu, chữ số, dấu chấm, gạch dưới và gạch ngang.');
  }
  const mail = email.trim();
  if (!EMAIL_RE.test(mail) || mail.length > 254) {
    errors.push('Email không hợp lệ.');
  }
  const pwProblem = validateStaffPassword(password);
  if (pwProblem) errors.push(pwProblem);
  if (role !== 'LIBRARIAN' && role !== 'ADMIN') {
    errors.push('Chưa chọn vai trò.');
  }
  return errors;
}

export function parsePositiveRangeInt(raw: string, max: number): number | null {
  const clean = raw.trim();
  if (!/^\d+$/.test(clean)) return null;
  const val = Number.parseInt(clean, 10);
  return val >= 1 && val <= max ? val : null;
}
