import type { CardStatus, CopyStatus, MemberType, StaffRole, WalletTxKind } from '../api/types';

const vndFormatter = new Intl.NumberFormat('vi-VN');

export function formatVnd(amount: number): string {
  return `${vndFormatter.format(amount)} đ`;
}

export function parseVnd(text: string): number | null {
  const digits = text.replace(/[\s.,đ]/g, '');
  if (!digits || digits.length > 12 || !/^\d+$/.test(digits)) {
    return null;
  }
  return Number.parseInt(digits, 10);
}

/** Text of an optional field: "—" when the server has no value (e.g. a member who has not been identified yet). */
export function orDash(value: string | null | undefined): string {
  return value ? value : '—';
}

export function formatDate(value: string | null | undefined): string {
  if (!value) return '–';
  if (/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    const [y, m, d] = value.split('-');
    return `${d}/${m}/${y}`;
  }
  const dt = new Date(value);
  if (Number.isNaN(dt.getTime())) return value;
  const d = String(dt.getDate()).padStart(2, '0');
  const m = String(dt.getMonth() + 1).padStart(2, '0');
  const y = dt.getFullYear();
  return `${d}/${m}/${y}`;
}

export function formatDateTime(value: string | null | undefined): string {
  if (!value) return '–';
  const dt = new Date(value);
  if (Number.isNaN(dt.getTime())) return value;
  const d = String(dt.getDate()).padStart(2, '0');
  const m = String(dt.getMonth() + 1).padStart(2, '0');
  const y = dt.getFullYear();
  const hh = String(dt.getHours()).padStart(2, '0');
  const mm = String(dt.getMinutes()).padStart(2, '0');
  return `${d}/${m}/${y} ${hh}:${mm}`;
}

export function isOverdue(isoInstant: string | null | undefined): boolean {
  if (!isoInstant) return false;
  const t = Date.parse(isoInstant);
  return !Number.isNaN(t) && t < Date.now();
}

/** An open overdue loan's line: days late and the fine so far (recorded only when the book comes back). Null when not overdue. */
export function overdueNote(loan: { overdueDays?: number; fineDueVnd?: number }): string | null {
  if (!loan.overdueDays) return null;
  return `Quá hạn ${loan.overdueDays} ngày · phạt tạm tính ${formatVnd(loan.fineDueVnd ?? 0)}`;
}

export function todayIsoDate(): string {
  const now = new Date();
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, '0');
  const d = String(now.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

export function memberTypeLabel(type: MemberType | string): string {
  switch (type) {
    case 'STUDENT':
      return 'Sinh viên';
    case 'STAFF':
      return 'Cán bộ';
    case 'PUBLIC':
      return 'Bạn đọc ngoài';
    default:
      return type;
  }
}

export function memberStatusLabel(status: string): string {
  return status === 'ACTIVE' ? 'Hoạt động' : 'Tạm ngưng';
}

export function cardStatusLabel(status: CardStatus | string): string {
  switch (status) {
    case 'ACTIVE':
      return 'Đang dùng';
    case 'BLOCKED':
      return 'Bị khóa';
    case 'LOST':
      return 'Báo mất';
    case 'REVOKED':
      return 'Đã thu hồi';
    default:
      return status;
  }
}

export function copyStatusLabel(status: CopyStatus | string): string {
  switch (status) {
    case 'LENDABLE':
      return 'Cho mượn';
    case 'WITHDRAWN':
      return 'Đã rút khỏi kho';
    case 'LOST':
      return 'Mất';
    default:
      return status;
  }
}

export function staffRoleLabel(role: StaffRole | string): string {
  switch (role) {
    case 'ADMIN':
      return 'Quản trị viên';
    case 'LIBRARIAN':
      return 'Thủ thư';
    default:
      return role;
  }
}

export function walletKindLabel(kind: WalletTxKind | string): string {
  switch (kind) {
    case 'TOPUP_QR':
      return 'Nạp tiền bằng QR';
    case 'TOPUP_CASH':
      return 'Nạp tiền mặt';
    case 'ANNUAL_FEE':
      return 'Phí thường niên';
    case 'FINE_PAYMENT':
      return 'Trả tiền phạt';
    default:
      return kind;
  }
}
