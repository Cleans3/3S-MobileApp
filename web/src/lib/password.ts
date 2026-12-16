// Generated initial passwords for accounts created at the desk (web crypto, no Math.random).
// 56 characters: A-Z a-z 2-9 without the look-alikes 0 O o 1 l I.
const LOOK_ALIKES = '0O1lIo';
export const PASSWORD_ALPHABET = [...'ABCDEFGHIJKLMNOPQRSTUVWXYZ', ...'abcdefghijklmnopqrstuvwxyz', ...'0123456789']
  .filter((c) => !LOOK_ALIKES.includes(c))
  .join('');
export const GENERATED_PASSWORD_LENGTH = 16;

/** Returns a chunk of random bytes. */
export type RandomFill = () => Uint8Array;

const cryptoFill: RandomFill = () => crypto.getRandomValues(new Uint8Array(32));

/**
 * 16 characters from PASSWORD_ALPHABET with at least one lower-case letter, upper-case letter and digit.
 * Bytes at or above the largest multiple of the alphabet size are thrown away (rejection sampling), so every
 * character is equally likely. `fill` is injectable for tests only.
 */
export function generatePassword(fill: RandomFill = cryptoFill): string {
  const size = PASSWORD_ALPHABET.length;
  const limit = 256 - (256 % size);
  for (;;) {
    let out = '';
    while (out.length < GENERATED_PASSWORD_LENGTH) {
      for (const b of fill()) {
        if (b < limit && out.length < GENERATED_PASSWORD_LENGTH) out += PASSWORD_ALPHABET[b % size];
      }
    }
    if (/[a-z]/.test(out) && /[A-Z]/.test(out) && /\d/.test(out)) return out;
  }
}
