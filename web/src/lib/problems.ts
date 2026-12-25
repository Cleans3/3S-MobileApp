import { messageForErrorCode } from '../api/errors';
import type { CopyItem, Problem } from '../api/types';
import { formatDate, formatVnd } from './format';

/** One line of plain Vietnamese for a reason the ticket check gives, with the amount or date it carries. */
export function problemText({ code, amountVnd, count, limit, until }: Problem): string {
  const money = amountVnd === null ? '' : ` ${formatVnd(amountVnd)}`;
  const date = until === null ? null : formatDate(until);
  switch (code) {
    case 'UNPAID_FINE':
      return `Còn nợ tiền phạt${money}.`;
    case 'OVERDUE_LOAN':
      return `Đang giữ ${count === null ? '' : `${count} `}cuốn quá hạn${date ? ` (hạn sớm nhất ${date})` : ''}: trả trước rồi mới mượn tiếp.`;
    case 'LOAN_LIMIT_REACHED':
      return count === null || limit === null
        ? 'Đã mượn đủ số sách tối đa.'
        : `Đã mượn ${count}/${limit} cuốn, đủ số tối đa.`;
    case 'MEMBERSHIP_FEE_DUE':
      return `Chưa đóng phí thường niên${money}${date ? ` (hết hạn ${date})` : ''}.`;
    case 'FORBIDDEN':
      return 'Tài khoản đang bị tạm khóa.';
    case 'ALREADY_BORROWED_BY_YOU':
      return 'Thành viên đang mượn chính bản này.';
    case 'ALREADY_RESERVED':
      return 'Thành viên đang mượn hoặc đã đặt trước đầu sách này.';
    case 'COPY_NOT_AVAILABLE':
      return 'Bản này đang được mượn hoặc không cho mượn.';
    case 'RESERVED_BY_OTHER':
      return date ? `Bản này đang giữ cho người khác đến ${date}.` : 'Bản này đang giữ cho người khác.';
    case 'VALIDATION_FAILED':
      return date ? `Ngày trả không hợp lệ: muộn nhất ${date}.` : 'Ngày trả không hợp lệ.';
    default:
      return messageForErrorCode(code);
  }
}

/** Why a title with no free copy has none, with numbers. `dueDates` are those of its loans. */
export function noFreeCopyReasons(copies: Pick<CopyItem, 'status' | 'onLoan' | 'held'>[], dueDates: (string | null)[]): string[] {
  if (copies.length === 0) return ['Đầu sách này chưa có bản sao nào.'];
  const lendable = copies.filter((c) => c.status === 'LENDABLE');
  const onLoan = lendable.filter((c) => c.onLoan).length;
  const held = lendable.filter((c) => !c.onLoan && c.held).length;
  const withdrawn = copies.filter((c) => c.status === 'WITHDRAWN').length;
  const lost = copies.filter((c) => c.status === 'LOST').length;
  const earliest = dueDates.filter((d): d is string => d !== null).sort()[0];
  return [
    onLoan ? `${onLoan} bản đang mượn${earliest ? `, hạn trả sớm nhất ${formatDate(earliest)}` : ''}.` : null,
    held ? `${held} bản đang giữ cho người đặt trước: giao từ phiếu đặt trước.` : null,
    withdrawn ? `${withdrawn} bản đã rút khỏi kho.` : null,
    lost ? `${lost} bản đã mất.` : null
  ].filter((line): line is string => line !== null);
}
