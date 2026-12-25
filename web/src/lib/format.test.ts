import { describe, expect, it } from 'vitest';
import { fineKindLabel, overdueNote, paymentLabel, ticketStatusLabel } from './format';

describe('overdueNote', () => {
  it('says the days late and the fine so far of an open overdue loan', () => {
    const note = overdueNote({ overdueDays: 16, fineDueVnd: 16000 });
    expect(note).toContain('Quá hạn 16 ngày');
    expect(note).toContain('phạt tạm tính');
    expect(note).toMatch(/16[.,\s ]?000/);
  });

  it('is null for a loan that is not overdue, or from a server without the fields', () => {
    expect(overdueNote({ overdueDays: 0, fineDueVnd: 0 })).toBeNull();
    expect(overdueNote({})).toBeNull();
  });
});

describe('fine kinds', () => {
  it('name what a fine or a payment is for; no kind from an older server means overdue', () => {
    expect(fineKindLabel('LOST')).toBe('Mất sách');
    expect(fineKindLabel('DAMAGED')).toBe('Hỏng sách');
    expect(fineKindLabel(null)).toBe('Quá hạn');
    expect(paymentLabel({ kind: 'FINE', method: 'BALANCE', fineKind: 'DAMAGED' })).toBe('Tiền phạt hỏng sách · từ số dư');
    expect(paymentLabel({ kind: 'TOPUP', method: 'CASH', fineKind: null })).toBe('Nạp ví · tiền mặt');
    expect(ticketStatusLabel('LOST')).toBe('Mất sách');
  });
});
