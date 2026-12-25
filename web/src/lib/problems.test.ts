import { describe, expect, it } from 'vitest';
import type { Problem } from '../api/types';
import { addDays, copyStateLabel, paymentAmount } from './format';
import { noFreeCopyReasons, problemText } from './problems';

const problem = (code: string, extra: Partial<Problem> = {}): Problem => ({
  code,
  amountVnd: null,
  count: null,
  limit: null,
  until: null,
  ...extra
});

describe('problem texts', () => {
  it('carry the amount, the counts and the date', () => {
    expect(problemText(problem('UNPAID_FINE', { amountVnd: 12000 }))).toBe('Còn nợ tiền phạt 12.000 đ.');
    expect(problemText(problem('MEMBERSHIP_FEE_DUE', { amountVnd: 50000 }))).toBe('Chưa đóng phí thường niên 50.000 đ.');
    expect(problemText(problem('LOAN_LIMIT_REACHED', { count: 5, limit: 5 }))).toBe('Đã mượn 5/5 cuốn, đủ số tối đa.');
    expect(problemText(problem('OVERDUE_LOAN', { count: 2, until: '2026-12-01' }))).toContain('2 cuốn quá hạn (hạn sớm nhất 01/12/2026)');
    expect(problemText(problem('MEMBERSHIP_FEE_DUE', { amountVnd: 50000, until: '2026-12-01' }))).toContain('(hết hạn 01/12/2026)');
    expect(problemText(problem('OVERDUE_LOAN'))).toBe('Đang giữ cuốn quá hạn: trả trước rồi mới mượn tiếp.');
    expect(problemText(problem('RESERVED_BY_OTHER', { until: '2027-01-03' }))).toContain('03/01/2027');
    expect(problemText(problem('VALIDATION_FAILED', { until: '2027-01-08' }))).toContain('muộn nhất 08/01/2027');
  });

  it('name a suspended member and fall back to the error texts', () => {
    expect(problemText(problem('FORBIDDEN'))).toBe('Tài khoản đang bị tạm khóa.');
    expect(problemText(problem('IDENTITY_NOT_VERIFIED'))).toContain('CCCD');
    expect(problemText(problem('SOMETHING_NEW'))).toBe('Đã có lỗi xảy ra. Vui lòng thử lại.');
  });
});

describe('no free copy', () => {
  const copy = (status: 'LENDABLE' | 'WITHDRAWN' | 'LOST', onLoan = false, held = false) => ({ status, onLoan, held });

  it('counts what keeps the copies away, with the earliest due date', () => {
    expect(
      noFreeCopyReasons(
        [copy('LENDABLE', true), copy('LENDABLE', true), copy('LENDABLE', false, true), copy('WITHDRAWN'), copy('LOST')],
        ['2027-01-07', '2026-12-18', null]
      )
    ).toEqual([
      '2 bản đang mượn, hạn trả sớm nhất 18/12/2026.',
      '1 bản đang giữ cho người đặt trước: giao từ phiếu đặt trước.',
      '1 bản đã rút khỏi kho.',
      '1 bản đã mất.'
    ]);
  });

  it('says when a title has no copy at all', () => {
    expect(noFreeCopyReasons([], [])).toEqual(['Đầu sách này chưa có bản sao nào.']);
  });
});

describe('desk formats', () => {
  it('adds days across months and years', () => {
    expect(addDays('2026-12-25', 14)).toBe('2027-01-08');
  });

  it('names a copy state and signs a payment by its effect on the balance', () => {
    expect(copyStateLabel({ status: 'LENDABLE', onLoan: false, held: true })).toBe('Đang giữ chờ lấy');
    expect(paymentAmount({ amountVnd: 1000, effect: 'DEBIT' })).toBe('−1.000 đ');
    expect(paymentAmount({ amountVnd: 1000, effect: 'NONE' })).toBe('1.000 đ');
  });
});
