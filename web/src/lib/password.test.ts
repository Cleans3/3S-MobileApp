import { describe, expect, it } from 'vitest';
import { GENERATED_PASSWORD_LENGTH, PASSWORD_ALPHABET, generatePassword } from './password';
import { MEMBER_PASSWORD_MAX, MEMBER_PASSWORD_MIN } from './validation';

describe('generatePassword', () => {
  it('has no look-alike characters in its alphabet', () => {
    expect(PASSWORD_ALPHABET).toHaveLength(56);
    for (const c of '0Oo1lI') expect(PASSWORD_ALPHABET).not.toContain(c);
    expect(new Set(PASSWORD_ALPHABET).size).toBe(56);
  });

  it('makes 16 alphabet characters with a lower, upper and digit, inside the client policy', () => {
    for (let i = 0; i < 500; i++) {
      const pw = generatePassword();
      expect(pw).toHaveLength(GENERATED_PASSWORD_LENGTH);
      expect(pw.length).toBeGreaterThanOrEqual(MEMBER_PASSWORD_MIN);
      expect(pw.length).toBeLessThanOrEqual(MEMBER_PASSWORD_MAX);
      expect(pw).toMatch(/^[A-HJ-NP-Za-km-np-z2-9]+$/);
      expect(pw).toMatch(/[a-z]/);
      expect(pw).toMatch(/[A-Z]/);
      expect(pw).toMatch(/\d/);
    }
  });

  it('differs between calls', () => {
    const seen = new Set(Array.from({ length: 50 }, () => generatePassword()));
    expect(seen.size).toBe(50);
  });

  it('discards bytes that would bias the choice (>= 224) instead of wrapping them', () => {
    // 224..255 would map to the first 32 characters twice as often; a source full of them must never be used.
    let calls = 0;
    const fill = () => {
      calls += 1;
      const chunk = new Uint8Array(32);
      if (calls === 1) return chunk.fill(255); // all rejected
      for (let i = 0; i < chunk.length; i++) chunk[i] = (i * 7 + calls) % 224; // all accepted, varied
      return chunk;
    };
    const pw = generatePassword(fill);
    expect(calls).toBeGreaterThan(1);
    expect(pw).toHaveLength(GENERATED_PASSWORD_LENGTH);
  });
});
