import { describe, expect, it } from 'vitest';
import { bookLists, memberLists } from './views';

describe('matchedBy to lists', () => {
  it('opens the loans of a member, plus reservations when that is what matched', () => {
    expect(memberLists(null)).toEqual(['loans']);
    expect(memberLists('PROFILE')).toEqual(['loans']);
    expect(memberLists('CARD')).toEqual(['loans']);
    expect(memberLists('LOAN')).toEqual(['loans']);
    expect(memberLists('RESERVATION')).toEqual(['loans', 'reservations']);
  });

  it('opens the copies of a book, plus both ticket lists for a ticket or member match', () => {
    expect(bookLists(null)).toEqual(['copies']);
    expect(bookLists('TITLE')).toEqual(['copies']);
    expect(bookLists('COPY')).toEqual(['copies']);
    expect(bookLists('TICKET')).toEqual(['copies', 'loans', 'reservations']);
    expect(bookLists('MEMBER')).toEqual(['copies', 'loans', 'reservations']);
  });
});
