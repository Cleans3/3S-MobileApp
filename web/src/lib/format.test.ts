import { describe, expect, it } from 'vitest';
import { overdueNote } from './format';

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
