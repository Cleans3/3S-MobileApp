import type { MemberMatch, TitleMatch } from '../api/types';

export type MemberList = 'loans' | 'reservations' | 'sessions' | 'fines' | 'payments';
export type BookList = 'copies' | 'loans' | 'reservations';
export type TicketList = 'member' | 'book';

/** The lists a member opens with: loans, plus the one that explains why the search matched. */
export function memberLists(matchedBy: MemberMatch | null): MemberList[] {
  return matchedBy === 'RESERVATION' ? ['loans', 'reservations'] : ['loans'];
}

/** A ticket or member match can be a loan or a reservation, so both lists open and the ticket is highlighted. */
export function bookLists(matchedBy: TitleMatch | null): BookList[] {
  return matchedBy === 'TICKET' || matchedBy === 'MEMBER' ? ['copies', 'loans', 'reservations'] : ['copies'];
}
