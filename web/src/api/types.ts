export type MemberType = 'STUDENT' | 'STAFF' | 'PUBLIC';
export type MemberStatus = 'ACTIVE' | 'SUSPENDED';
export type CardStatus = 'ACTIVE' | 'BLOCKED' | 'LOST' | 'REVOKED';
export type CopyStatus = 'LENDABLE' | 'WITHDRAWN' | 'LOST';
export type StaffRole = 'LIBRARIAN' | 'ADMIN';
export type FineFilter = 'UNPAID' | 'PAID' | 'ALL';
export type WalletTxKind = 'TOPUP_QR' | 'TOPUP_CASH' | 'ANNUAL_FEE' | 'FINE_PAYMENT';

export interface TokenPair {
  accessToken: string;
  accessExpiresIn: number;
  refreshToken: string | null;
  mustChangePassword: boolean;
}

export interface ReauthResult {
  accessToken: string;
  expiresIn?: number;
  accessExpiresIn?: number;
}

export interface StaffMe {
  staffId: string;
  username: string;
  email: string | null;
  role: StaffRole;
  mustChangePassword: boolean;
}

export interface StaffItem {
  staffId: string;
  username: string;
  email: string | null;
  role: StaffRole;
  active: boolean;
  createdAt: string;
}

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
}

export interface MemberSummary {
  memberId: string;
  fullName: string;
  email: string;
  memberType: MemberType;
  status: MemberStatus;
  cccdMasked: string | null;
  identityVerified: boolean;
}

export interface MemberCard {
  cardId: string;
  status: CardStatus;
  issuedAt: string;
  keyRegistered: boolean;
}

export interface MemberDetail {
  memberId: string;
  fullName: string;
  email: string;
  /** null for a member who registered in the app and has not been identified at the desk yet */
  dateOfBirth: string | null;
  cccd: string | null;
  phone: string | null;
  memberType: MemberType;
  status: MemberStatus;
  mustChangePassword: boolean;
  identityVerified: boolean;
  createdAt: string;
  cards: MemberCard[];
}

export interface CreatedMember {
  memberId: string;
  emailSent: boolean;
}

/** POST /api/staff answer: the StaffItem plus whether the password mail went out. */
export interface CreatedStaff extends StaffItem {
  emailSent: boolean;
}

export interface NewMemberInput {
  fullName: string;
  email: string;
  dateOfBirth: string;
  cccd: string;
  phone: string;
  memberType: MemberType;
  initialPassword: string;
}

export interface MemberEditInput {
  fullName: string;
  email: string;
  dateOfBirth: string;
  cccd: string;
  phone: string;
  memberType: MemberType;
}

export interface SessionItem {
  sessionId: string;
  deviceName: string | null;
  method: 'PWD' | 'CARD';
  createdAt: string;
  lastUsedAt: string;
  current: boolean;
}

export interface Loan {
  loanId: string;
  copyId: string;
  titleId: string;
  title: string;
  barcode: string;
  outAt: string;
  dueAt: string;
  returnedAt: string | null;
  renewals: number;
  renewable: boolean;
  /** Days past dueAt while the book is out (a started day counts); 0 when not overdue. */
  overdueDays: number;
  /** The fine a return now would charge: an estimate, recorded as a Fine only at the return. */
  fineDueVnd: number;
}

export interface Fine {
  fineId: string;
  loanId: string;
  amountVnd: number;
  paidAt: string | null;
}

export interface ReturnResult {
  loan: Loan;
  fine: Fine | null;
  /** The returned copy is now held for a reservation: it goes on the holds shelf, not back on the open shelf. */
  held: boolean;
  heldFor: HeldFor | null;
}

export interface HeldFor {
  reservationId: string;
  memberId: string;
  fullName: string;
  holdUntil: string;
}

/** A copy on the holds shelf (`GET /api/desk/holds`). */
export interface HoldRow {
  reservationId: string;
  titleId: string;
  title: string;
  copyId: string;
  barcode: string;
  shelf: string | null;
  memberId: string;
  fullName: string;
  readyAt: string;
  holdUntil: string;
  /** A shelf hold: the copy is still on the open shelf at `shelf` until the desk fetches it. */
  fromShelf: boolean;
}

/** One request of the server's request log (`GET /api/admin/request-log`). */
export interface RequestLogRow {
  id: number;
  at: string;
  method: string;
  route: string;
  status: number;
  errorCode: string | null;
  durationMs: number;
  actorType: 'MEMBER' | 'STAFF' | null;
  actorId: string | null;
  actorName: string | null;
  deviceId: string | null;
  deviceName: string | null;
  ip: string | null;
}

export interface RequestLogPage {
  items: RequestLogRow[];
  nextBefore: number | null;
}

export interface WalletTx {
  txId: string;
  amountVnd: number;
  kind: WalletTxKind;
  refId: string | null;
  balanceAfter: number;
  at: string;
}

export interface Wallet {
  balanceVnd: number;
  feePaidUntil: string;
  annualFeeVnd: number;
  transactions: WalletTx[];
}

export interface TitleSummary {
  titleId: string;
  isbn: string;
  title: string;
  authors: string[];
  subjects: string[];
  coverUrl: string | null;
  copiesAvailable: number;
}

export interface TitleDetail extends TitleSummary {
  copiesTotal: number;
}

export interface TitleInput {
  isbn: string;
  title: string;
  authors: string[];
  subjects: string[];
  coverUrl: string | null;
}

export interface CopyItem {
  copyId: string;
  titleId: string;
  barcode: string;
  tagId: string | null;
  shelf: string | null;
  status: CopyStatus;
  onLoan: boolean;
}

export interface NewCopyInput {
  barcode: string;
  tagId: string | null;
  shelf: string | null;
}

export interface CopyEditInput extends NewCopyInput {
  status: CopyStatus;
}

export interface FineRow {
  fineId: string;
  loanId: string | null;
  memberId: string | null;
  fullName: string | null;
  title: string | null;
  amountVnd: number;
  paidAt: string | null;
}

export interface OverdueRow {
  loanId: string;
  memberId: string;
  fullName: string;
  title: string;
  barcode: string;
  dueAt: string;
  daysOverdue: number;
}

export interface PopularRow {
  titleId: string;
  title: string;
  loans: number;
}

export interface ActiveRow {
  memberId: string;
  fullName: string;
  loans: number;
}

export interface Policy {
  loanDays: number;
  maxLoans: number;
  maxRenewals: number;
  finePerDayVnd: number;
  annualFeeVnd: Record<MemberType, number>;
}
