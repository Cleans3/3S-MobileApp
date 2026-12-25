import type { CardStatus, CopyItem, CopyStatus, Discount, FineKind, LoanReport, Payment, StaffRole, Ticket, TicketStatus } from '../api/types';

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

/** `yyyy-MM-dd` plus whole days. */
export function addDays(isoDate: string, days: number): string {
  const date = new Date(`${isoDate}T00:00:00Z`);
  date.setUTCDate(date.getUTCDate() + days);
  return date.toISOString().slice(0, 10);
}

/** Whether a copy can be handed to anyone right now. */
export function isFreeCopy(copy: Pick<CopyItem, 'status' | 'onLoan' | 'held'>): boolean {
  return copy.status === 'LENDABLE' && !copy.onLoan && !copy.held;
}

export function copyStateLabel(copy: Pick<CopyItem, 'status' | 'onLoan' | 'held'>): string {
  if (copy.status !== 'LENDABLE') return copyStatusLabel(copy.status);
  return copy.onLoan ? 'Đang mượn' : copy.held ? 'Đang giữ chờ lấy' : 'Rảnh';
}

export function discountLabel(discount: Discount | string): string {
  switch (discount) {
    case 'STUDENT':
      return 'Sinh viên';
    case 'STAFF':
      return 'Cán bộ';
    default:
      return discount;
  }
}

export function ticketStatusLabel(status: TicketStatus | string): string {
  switch (status) {
    case 'WAITING':
      return 'Đang chờ sách';
    case 'READY':
      return 'Chờ lấy';
    case 'BORROWED':
      return 'Đang mượn';
    case 'RETURNED':
      return 'Đã trả';
    case 'CANCELLED':
      return 'Đã huỷ';
    case 'EXPIRED':
      return 'Hết hạn giữ';
    case 'LOST':
      return 'Mất sách';
    default:
      return status;
  }
}

/** What a fine is for; an older server sends no kind, which can only be an overdue fine. */
export function fineKindLabel(kind: FineKind | string | null | undefined): string {
  switch (kind ?? 'OVERDUE') {
    case 'OVERDUE':
      return 'Quá hạn';
    case 'LOST':
      return 'Mất sách';
    case 'DAMAGED':
      return 'Hỏng sách';
    default:
      return kind ?? '';
  }
}

export function reportKindLabel(kind: LoanReport['kind']): string {
  return kind === 'LOST' ? 'Mất' : 'Hỏng';
}

/** Who opened a report: the member, or the maintenance run after a long overdue (the days are the loan's now). */
export function reportSourceLabel(report: LoanReport, overdueDays: number): string {
  return report.source === 'MEMBER' ? 'Bạn đọc' : `Hệ thống: quá hạn ${overdueDays} ngày`;
}

export function ticketSourceLabel(source: Ticket['source']): string {
  return source === 'RESERVATION' ? 'Đặt trước' : source === 'SELF' ? 'Tự mượn' : 'Tại quầy';
}

export function paymentLabel(payment: Pick<Payment, 'kind' | 'method'> & { fineKind?: Payment['fineKind'] }): string {
  const kind =
    payment.kind === 'FINE'
      ? `Tiền phạt ${fineKindLabel(payment.fineKind).toLowerCase()}`
      : { TOPUP: 'Nạp ví', ANNUAL_FEE: 'Phí thường niên', REFUND: 'Hoàn tiền' }[payment.kind];
  const method = { QR: 'QR', CASH: 'tiền mặt', BALANCE: 'từ số dư' }[payment.method];
  return `${kind ?? payment.kind} · ${method ?? payment.method}`;
}

/** +x when the balance grew, −x when it shrank, plain for money that never touched it. */
export function paymentAmount(payment: Pick<Payment, 'amountVnd' | 'effect'>): string {
  const sign = payment.effect === 'CREDIT' ? '+' : payment.effect === 'DEBIT' ? '−' : '';
  return sign + formatVnd(payment.amountVnd);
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
