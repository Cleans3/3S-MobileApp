import { describe, expect, it } from 'vitest';
import {
  normalizeTagOrNull,
  parsePositiveRangeInt,
  splitSemicolonList,
  validateCreateStaff,
  validateNewMember,
  validateTitleInput
} from './validation';

describe('validation', () => {
  it('enforces 8-char minimum initial member password (S14)', () => {
    const errs = validateNewMember(
      {
        fullName: 'Nguyen Van A',
        email: 'a@example.com',
        dateOfBirth: '2000-01-01',
        cccd: '012345678901',
        phone: '0912345678',
        memberType: 'STUDENT',
        initialPassword: 'short-7'
      },
      '2026-12-15'
    );
    expect(errs).toHaveLength(1);
    expect(errs[0]).toContain('8');
  });

  it('enforces https-only coverUrl (S18)', () => {
    const errs = validateTitleInput({
      isbn: '978-0134685991',
      title: 'Effective Java',
      authors: ['Joshua Bloch'],
      subjects: ['Java'],
      coverUrl: 'http://insecure.example.com/cover.jpg'
    });
    expect(errs).toHaveLength(1);
    expect(errs[0]).toContain('https://');
  });

  it('normalizes tags and splits semicolon lists', () => {
    expect(normalizeTagOrNull('  e004010012345678 ')).toBe('E004010012345678');
    expect(normalizeTagOrNull('   ')).toBeNull();
    expect(splitSemicolonList(' A ; B; ; C ')).toEqual(['A', 'B', 'C']);
  });

  it('validates staff creation and report bounds', () => {
    expect(validateCreateStaff('ab', 'a@example.com', '123', 'LIBRARIAN')).toHaveLength(2);
    expect(validateCreateStaff('newlib', '', 'long-enough-pw', 'LIBRARIAN')).toEqual(['Email không hợp lệ.']);
    expect(validateCreateStaff('newlib', 'not-an-email', 'long-enough-pw', 'ADMIN')).toHaveLength(1);
    expect(validateCreateStaff('newlib', 'newlib@example.com', 'long-enough-pw', 'ADMIN')).toEqual([]);
    expect(parsePositiveRangeInt('30', 365)).toBe(30);
    expect(parsePositiveRangeInt('366', 365)).toBeNull();
  });
});
