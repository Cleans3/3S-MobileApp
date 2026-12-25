/** Deprecated server value derived from the biggest discount; the web shows `discounts`. */
export type MemberType = 'STUDENT' | 'STAFF' | 'PUBLIC';
export type Discount = 'STUDENT' | 'STAFF';
export type MemberStatus = 'ACTIVE' | 'SUSPENDED';
export type CardStatus = 'ACTIVE' | 'BLOCKED' | 'LOST' | 'REVOKED';
export type CopyStatus = 'LENDABLE' | 'WITHDRAWN' | 'LOST';
export type StaffRole = 'LIBRARIAN' | 'ADMIN';
export type FineFilter = 'UNPAID' | 'PAID' | 'ALL';
export type WalletTxKind = 'TOPUP_QR' | 'TOPUP_CASH' | 'ANNUAL_FEE' | 'FINE_PAYMENT' | 'REFUND_CASH' | 'CHARGE_REFUND';
export type FineKind = 'OVERDUE' | 'LOST' | 'DAMAGED';
export type ResolveOutcome = 'LOST' | 'DAMAGED_MAJOR' | 'DAMAGED_MINOR' | 'DISMISS';
export type MemberMatch = 'PROFILE' | 'CARD' | 'LOAN' | 'RESERVATION';
export type TitleMatch = 'TITLE' | 'COPY' | 'TICKET' | 'MEMBER';
export type TicketStatus = 'WAITING' | 'READY' | 'BORROWED' | 'RETURNED' | 'CANCELLED' | 'EXPIRED' | 'LOST';
/** REPORTED: borrowed tickets with an open lost/damaged report, oldest report first. */
export type TicketFilter = 'OPEN' | 'WAITING' | 'READY' | 'BORROWED' | 'OVERDUE' | 'REPORTED';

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
  discounts: Discount[];
  /** Why the search matched this row; null for an empty query. */
  matchedBy: MemberMatch | null;
  matchedTicketId: string | null;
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
  discounts: Discount[];
  /** The one card that counts: ACTIVE or BLOCKED, else the newest. */
  card: MemberCard | null;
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
  discounts: Discount[];
  initialPassword: string;
}

export interface MemberEditInput {
  fullName: string;
  email: string;
  dateOfBirth: string;
  cccd: string;
  phone: string;
  discounts: Discount[];
}

export interface SessionItem {
  sessionId: string;
  deviceName: string | null;
  method: 'PWD' | 'CARD' | 'CCCD';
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
  ticketCode: string | null;
}

export interface Fine {
  fineId: string;
  loanId: string;
  kind: FineKind;
  amountVnd: number;
  paidAt: string | null;
}

/** A member's or the system's report that a borrowed book is lost or damaged. */
export interface LoanReport {
  kind: 'LOST' | 'DAMAGED';
  source: 'MEMBER' | 'SYSTEM';
  reportedAt: string;
}

/** The suggested charge of each outcome; only while the book is out. */
export interface Charges {
  lostVnd: number;
  majorVnd: number;
  minorVnd: number;
}

export interface ResolveResult {
  ticket: Ticket;
  charge: Fine | null;
  overdueFine: Fine | null;
  held: boolean;
  heldFor: HeldFor | null;
}

export interface CopyFound {
  copy: CopyItem;
  /** An unpaid lost-book charge that was deleted. */
  voidedVnd: number;
  /** A paid one credited back to the member's balance; 0 when the loan is no longer linked to the member. */
  refundedVnd: number;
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
  /** null = the policy's replacementDefaultVnd */
  replacementPriceVnd: number | null;
}

export interface TitleInput {
  isbn: string;
  title: string;
  authors: string[];
  subjects: string[];
  coverUrl: string | null;
  /** null = the default price; absent in a PUT keeps the stored one. */
  replacementPriceVnd?: number | null;
}

export interface CopyItem {
  copyId: string;
  titleId: string;
  barcode: string;
  tagId: string | null;
  shelf: string | null;
  status: CopyStatus;
  onLoan: boolean;
  /** Kept for a READY reservation. */
  held: boolean;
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
  kind: FineKind;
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
  annualFeeBaseVnd: number;
  discountPercent: Record<Discount, number>;
  replacementDefaultVnd: number;
  minorDamagePercent: number;
}

export interface Ticket {
  ticketId: string;
  code: string;
  status: TicketStatus;
  source: 'RESERVATION' | 'DESK' | 'SELF';
  createdAt: string;
  /** null on a closed ticket: staff never see reading history. */
  memberId: string | null;
  memberName: string | null;
  titleId: string;
  title: string;
  coverUrl: string | null;
  copyId: string | null;
  barcode: string | null;
  shelf: string | null;
  reservationId: string | null;
  loanId: string | null;
  /** The held copy is still on the open shelf at `shelf`. */
  fromShelf: boolean;
  holdUntil: string | null;
  outAt: string | null;
  dueAt: string | null;
  returnedAt: string | null;
  renewals: number;
  overdueDays: number;
  fineDueVnd: number;
  report: LoanReport | null;
  charges: Charges | null;
}

export interface TicketQuery {
  q?: string;
  status?: TicketFilter;
  memberId?: string;
  titleId?: string;
  page?: number;
  size?: number;
}

export interface TicketCheckInput {
  memberId?: string;
  copyId?: string;
  ticketId?: string;
  dueDate?: string;
}

export interface Problem {
  code: string;
  amountVnd: number | null;
  count: number | null;
  limit: number | null;
  until: string | null;
}

export interface TicketCheck {
  ok: boolean;
  member: Problem[];
  copy: Problem[];
  date: Problem[];
}

export interface DeskTitle extends TitleSummary {
  copiesTotal: number;
  replacementPriceVnd: number | null;
  matchedBy: TitleMatch | null;
  matchedCopyId: string | null;
  matchedTicketId: string | null;
}

export interface Bill {
  kind: 'ANNUAL_FEE' | 'FINE';
  fineKind: FineKind | null;
  refId: string | null;
  title: string | null;
  amountVnd: number;
  listPriceVnd: number | null;
  discountPercent: number | null;
  since: string;
}

export interface Bills {
  items: Bill[];
  totalVnd: number;
  balanceVnd: number;
  shortfallVnd: number;
}

export interface Payment {
  at: string;
  kind: 'TOPUP' | 'ANNUAL_FEE' | 'FINE' | 'REFUND';
  method: 'QR' | 'CASH' | 'BALANCE';
  /** always positive; `effect` says which way the balance moved */
  amountVnd: number;
  effect: 'CREDIT' | 'DEBIT' | 'NONE';
  fineKind: FineKind | null;
  refId: string | null;
  title: string | null;
}
