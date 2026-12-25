import { describe, expect, it } from 'vitest';
import type { Problem } from '../api/types';
import { addDays, copyStateLabel, paymentAmount } from './format';
import { problemText } from './problems';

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
