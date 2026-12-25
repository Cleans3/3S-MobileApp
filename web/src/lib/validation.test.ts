import { describe, expect, it } from 'vitest';
import {
  isValidTagId,
  normalizeTagOrNull,
  parsePositiveRangeInt,
  splitSemicolonList,
  validateCopyInput,
  validateAdminSetPassword,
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
        discounts: ['STUDENT'],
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
    expect(normalizeTagOrNull('  1d0401501a2b3c ')).toBe('1D0401501A2B3C');
    expect(normalizeTagOrNull('   ')).toBeNull();
    expect(splitSemicolonList(' A ; B; ; C ')).toEqual(['A', 'B', 'C']);
  });

  it('accepts 14- and 16-hex book tagIds and rejects other lengths', () => {
    expect(isValidTagId('E004010012345678')).toBe(true);
    expect(isValidTagId('04A1B2C3D4E5F6')).toBe(true);
    expect(isValidTagId('1d0401501a2b3c')).toBe(true);
    expect(isValidTagId('1D0401501A2B3')).toBe(false);
    expect(isValidTagId('1D0401501A2B3CD')).toBe(false);
    expect(isValidTagId('1D0401501A2B3CDEF')).toBe(false);
    expect(isValidTagId('04A1B2C3D4E5FG')).toBe(false);
    expect(isValidTagId('')).toBe(false);

    expect(validateCopyInput({ barcode: 'B-1', tagId: '1D0401501A2B3C', shelf: null }, false)).toEqual([]);
    expect(validateCopyInput({ barcode: 'B-1', tagId: 'E004010012345678', shelf: null }, false)).toEqual([]);
    expect(validateCopyInput({ barcode: 'B-1', tagId: null, shelf: null }, false)).toEqual([]);
    const bad15 = validateCopyInput({ barcode: 'B-1', tagId: '1D0401501A2B3CD', shelf: null }, false);
    expect(bad15).toHaveLength(1);
    expect(bad15[0]).toContain('14 hoặc 16');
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

describe('validateAdminSetPassword', () => {
  it('takes any non-blank password up to 128 characters', () => {
    expect(validateAdminSetPassword('1')).toBeNull();
    expect(validateAdminSetPassword('x'.repeat(128))).toBeNull();
    expect(validateAdminSetPassword('  ')).not.toBeNull();
    expect(validateAdminSetPassword('x'.repeat(129))).not.toBeNull();
  });
});
