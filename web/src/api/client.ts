import { ApiError, CLIENT_ERRORS, parseApiError } from './errors';
import { isBlockedHeader } from '../lib/headers';
import { isValidTagId } from '../lib/validation';
import type { OpenApiDoc } from '../lib/openapi';
import type {
  ActiveRow,
  CardStatus,
  CopyEditInput,
  CopyFound,
  CopyItem,
  Fine,
  FineFilter,
  FineRow,
  Loan,
  CreatedMember,
  CreatedStaff,
  MemberDetail,
  MemberEditInput,
  MemberStatus,
  MemberSummary,
  NewCopyInput,
  NewMemberInput,
  OverdueRow,
  Page,
  Policy,
  PopularRow,
  ReauthResult,
  RequestLogPage,
  ResolveOutcome,
  ResolveResult,
  ReturnResult,
  Bills,
  DeskTitle,
  Payment,
  Ticket,
  TicketCheck,
  TicketCheckInput,
  TicketQuery,
  SessionItem,
  StaffItem,
  StaffMe,
  StaffRole,
  TitleDetail,
  TitleInput,
  TokenPair,
  Wallet
} from './types';

const DEVICE_ID_STORAGE_KEY = 'shelftap_staff_device_id';
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const HEX_16_RE = /^[0-9A-F]{16}$/;
const REFRESH_MARGIN_MS = 30_000;
const REQUEST_TIMEOUT_MS = 15_000;

export interface ClientOptions {
  fetchImpl?: typeof fetch;
  now?: () => number;
  getDeviceId?: () => string;
  onSessionExpired?: () => void;
  onPasswordChangeRequired?: () => void;
  onStepUpRequired?: () => Promise<boolean>;
}

function defaultGetDeviceId(): string {
  try {
    const existing = globalThis.localStorage?.getItem(DEVICE_ID_STORAGE_KEY);
    if (existing && UUID_RE.test(existing)) {
      return existing;
    }
    const created = globalThis.crypto.randomUUID();
    globalThis.localStorage?.setItem(DEVICE_ID_STORAGE_KEY, created);
    return created;
  } catch {
    return globalThis.crypto.randomUUID();
  }
}

function assertUuid(id: string): string {
  const clean = id.trim();
  if (!UUID_RE.test(clean)) {
    throw new ApiError(400, 'VALIDATION_FAILED');
  }
  return clean;
}

function assertHex16(value: string): string {
  const clean = value.trim().toUpperCase();
  if (!HEX_16_RE.test(clean)) {
    throw new ApiError(400, 'VALIDATION_FAILED');
  }
  return clean;
}

function assertTagId(value: string): string {
  const clean = value.trim().toUpperCase();
  if (!isValidTagId(clean)) {
    throw new ApiError(400, 'VALIDATION_FAILED');
  }
  return clean;
}

export class StaffApiClient {
  private readonly fetchImpl: typeof fetch;
  private readonly now: () => number;
  private readonly deviceId: string;

  private accessToken: string | null = null;
  private accessExpiresAt = 0;
  private mustChangePassword = false;
  private refreshInFlight: Promise<string> | null = null;
  private stepUpInFlight: Promise<boolean> | null = null;

  private onSessionExpired?: () => void;
  private onPasswordChangeRequired?: () => void;
  private onStepUpRequired?: () => Promise<boolean>;

  constructor(options: ClientOptions = {}) {
    this.fetchImpl = options.fetchImpl ?? ((input, init) => globalThis.fetch(input, init));
    this.now = options.now ?? (() => Date.now());
    this.deviceId = (options.getDeviceId ?? defaultGetDeviceId)();
    this.onSessionExpired = options.onSessionExpired;
    this.onPasswordChangeRequired = options.onPasswordChangeRequired;
    this.onStepUpRequired = options.onStepUpRequired;
  }

  setHandlers(handlers: Pick<ClientOptions, 'onSessionExpired' | 'onPasswordChangeRequired' | 'onStepUpRequired'>): void {
    this.onSessionExpired = handlers.onSessionExpired;
    this.onPasswordChangeRequired = handlers.onPasswordChangeRequired;
    this.onStepUpRequired = handlers.onStepUpRequired;
  }

  hasSession(): boolean {
    return this.accessToken !== null;
  }

  needsPasswordChange(): boolean {
    return this.mustChangePassword;
  }

  async login(username: string, password: string): Promise<TokenPair> {
    const cleanUser = username.trim();
    if (!cleanUser || !password) {
      throw new ApiError(401, 'INVALID_CREDENTIALS');
    }
    const res = await this.rawFetch('POST', '/api/staff/login', {
      body: { username: cleanUser, password, deviceId: this.deviceId },
      cookieClient: true
    });
    if (res.status === 400) {
      throw new ApiError(401, 'INVALID_CREDENTIALS');
    }
    if (!res.ok) {
      throw await parseApiError(res);
    }
    const pair = await this.readJson<TokenPair>(res);
    this.storeTokenPair(pair);
    return pair;
  }

  async tryRestoreSession(): Promise<boolean> {
    try {
      await this.refresh();
      return true;
    } catch (err) {
      if (err instanceof ApiError && (err.status === 400 || err.status === 401 || err.status === 403)) {
        return false;
      }
      throw err;
    }
  }

  async logout(): Promise<void> {
    this.clearSession();
    try {
      await this.rawFetch('POST', '/api/auth/logout', {
        body: {},
        cookieClient: true
      });
    } catch {
      // Best-effort server revocation; local memory state is already cleared.
    }
  }

  async reauth(password: string): Promise<void> {
    if (!password) {
      throw new ApiError(401, 'INVALID_CREDENTIALS');
    }
    let token = await this.ensureAccessToken();
    let res = await this.rawFetch('POST', '/api/staff/reauth', {
      body: { password },
      bearer: token
    });
    if (res.status === 401) {
      const err = await parseApiError(res);
      if (err.code !== 'INVALID_CREDENTIALS' && err.code !== 'ACCOUNT_LOCKED') {
        token = await this.refreshAfter401(token);
        res = await this.rawFetch('POST', '/api/staff/reauth', {
          body: { password },
          bearer: token
        });
      } else {
        throw err;
      }
    }
    if (!res.ok) {
      throw await parseApiError(res);
    }
    const data = await this.readJson<ReauthResult>(res);
    const ttl = data.expiresIn ?? data.accessExpiresIn ?? 0;
    if (!data.accessToken || ttl <= 0) {
      throw new ApiError(res.status, CLIENT_ERRORS.UNEXPECTED_RESPONSE);
    }
    this.accessToken = data.accessToken;
    this.accessExpiresAt = this.now() + ttl * 1000;
  }

  // ---- Staff identity & own password ----

  staffMe(): Promise<StaffMe> {
    return this.requestJson('GET', '/api/staff/me');
  }

  async changeOwnPassword(currentPassword: string, newPassword: string): Promise<void> {
    await this.requestVoid('POST', '/api/staff/me/password', { currentPassword, newPassword });
    this.mustChangePassword = false;
  }

  // ---- Members ----

  searchMembers(q: string, page = 0, size = 20): Promise<Page<MemberSummary>> {
    if (page < 0 || size < 1) {
      throw new ApiError(400, 'VALIDATION_FAILED');
    }
    const params = new URLSearchParams({
      q: q.trim(),
      page: String(page),
      size: String(Math.min(size, 50))
    });
    return this.requestJson('GET', `/api/members?${params.toString()}`);
  }

  createMember(input: NewMemberInput): Promise<CreatedMember> {
    return this.requestJson('POST', '/api/members', input);
  }

  memberDetail(memberId: string): Promise<MemberDetail> {
    return this.requestJson('GET', `/api/members/${assertUuid(memberId)}`);
  }

  updateMember(memberId: string, input: MemberEditInput): Promise<MemberDetail> {
    return this.requestJson('PUT', `/api/members/${assertUuid(memberId)}`, input);
  }

  setMemberStatus(memberId: string, status: MemberStatus): Promise<void> {
    return this.requestVoid('PUT', `/api/members/${assertUuid(memberId)}/status`, { status });
  }

  /** ADMIN only; the server asks for a fresh login (step-up) first. */
  deleteMember(memberId: string): Promise<void> {
    return this.requestVoid('DELETE', `/api/members/${assertUuid(memberId)}`);
  }

  /** ADMIN only, fresh login; any non-blank password up to 128 characters, no policy. */
  setMemberPassword(memberId: string, password: string): Promise<void> {
    return this.requestVoid('POST', `/api/members/${assertUuid(memberId)}/password`, { password });
  }

  memberSessions(memberId: string): Promise<SessionItem[]> {
    return this.requestJson('GET', `/api/members/${assertUuid(memberId)}/sessions`);
  }

  revokeMemberSessions(memberId: string): Promise<void> {
    return this.requestVoid('DELETE', `/api/members/${assertUuid(memberId)}/sessions`);
  }

  memberFines(memberId: string): Promise<Fine[]> {
    return this.requestJson('GET', `/api/members/${assertUuid(memberId)}/fines`);
  }

  memberWallet(memberId: string): Promise<Wallet> {
    return this.requestJson('GET', `/api/members/${assertUuid(memberId)}/wallet`);
  }

  cashTopup(memberId: string, amountVnd: number): Promise<Wallet> {
    return this.requestJson('POST', `/api/members/${assertUuid(memberId)}/wallet/cash-topup`, { amountVnd });
  }

  memberBills(memberId: string): Promise<Bills> {
    return this.requestJson('GET', `/api/members/${assertUuid(memberId)}/bills`);
  }

  /** Fresh login: cash back from the balance. */
  refundWallet(memberId: string, amountVnd: number): Promise<Wallet> {
    return this.requestJson('POST', `/api/members/${assertUuid(memberId)}/wallet/refund`, { amountVnd });
  }

  memberPayments(memberId: string, page = 0, size = 20): Promise<Page<Payment>> {
    return this.requestJson('GET', `/api/members/${assertUuid(memberId)}/payments?page=${page}&size=${size}`);
  }

  setCardStatus(cardId: string, status: CardStatus): Promise<void> {
    return this.requestVoid('PUT', `/api/cards/${assertHex16(cardId)}/status`, { status });
  }

  // ---- Tickets ----

  deskTickets(query: TicketQuery = {}): Promise<Page<Ticket>> {
    const params = new URLSearchParams();
    if (query.q?.trim()) params.set('q', query.q.trim());
    params.set('status', query.status ?? 'OPEN');
    if (query.memberId) params.set('memberId', assertUuid(query.memberId));
    if (query.titleId) params.set('titleId', assertUuid(query.titleId));
    params.set('page', String(query.page ?? 0));
    params.set('size', String(Math.min(query.size ?? 20, 50)));
    return this.requestJson('GET', `/api/desk/tickets?${params.toString()}`);
  }

  deskTicket(ticketId: string): Promise<Ticket> {
    return this.requestJson('GET', `/api/desk/tickets/${assertUuid(ticketId)}`);
  }

  /** Every reason the member, copy or date would be refused; either side may be left out. */
  checkTicket(input: TicketCheckInput): Promise<TicketCheck> {
    return this.requestJson('POST', '/api/desk/tickets/check', input);
  }

  createTicket(memberId: string, copyId: string, dueDate?: string): Promise<Ticket> {
    return this.requestJson('POST', '/api/desk/tickets', {
      memberId: assertUuid(memberId),
      copyId: assertUuid(copyId),
      dueDate
    });
  }

  handOverTicket(ticketId: string, copyId?: string, dueDate?: string): Promise<Ticket> {
    return this.requestJson('POST', `/api/desk/tickets/${assertUuid(ticketId)}/hand-over`, { copyId, dueDate });
  }

  returnTicket(ticketId: string): Promise<ReturnResult> {
    return this.requestJson('POST', `/api/desk/tickets/${assertUuid(ticketId)}/return`);
  }

  /** The librarian's one decision on a lost or damaged book; chargeVnd absent = the suggested amount. */
  resolveTicket(ticketId: string, outcome: ResolveOutcome, chargeVnd?: number): Promise<ResolveResult> {
    return this.requestJson('POST', `/api/desk/tickets/${assertUuid(ticketId)}/resolve`, { outcome, chargeVnd });
  }

  cancelTicket(ticketId: string): Promise<void> {
    return this.requestVoid('POST', `/api/desk/tickets/${assertUuid(ticketId)}/cancel`);
  }

  payFine(fineId: string): Promise<Fine> {
    return this.requestJson('POST', `/api/fines/${assertUuid(fineId)}/pay`);
  }

  // ---- Catalog ----

  searchDeskTitles(q: string, page = 0, size = 20): Promise<Page<DeskTitle>> {
    const params = new URLSearchParams({ q: q.trim(), page: String(page), size: String(Math.min(size, 50)) });
    return this.requestJson('GET', `/api/desk/titles?${params.toString()}`);
  }

  titleDetail(titleId: string): Promise<TitleDetail> {
    return this.requestJson('GET', `/api/titles/${assertUuid(titleId)}`);
  }

  createTitle(input: TitleInput): Promise<TitleDetail> {
    return this.requestJson('POST', '/api/titles', input);
  }

  updateTitle(titleId: string, input: TitleInput): Promise<TitleDetail> {
    return this.requestJson('PUT', `/api/titles/${assertUuid(titleId)}`, input);
  }

  deleteTitle(titleId: string): Promise<void> {
    return this.requestVoid('DELETE', `/api/titles/${assertUuid(titleId)}`);
  }

  titleCopies(titleId: string): Promise<CopyItem[]> {
    return this.requestJson('GET', `/api/titles/${assertUuid(titleId)}/copies`);
  }

  createCopy(titleId: string, input: NewCopyInput): Promise<CopyItem> {
    const body: Record<string, unknown> = { barcode: input.barcode.trim() };
    if (input.tagId) body.tagId = assertTagId(input.tagId);
    if (input.shelf) body.shelf = input.shelf.trim();
    return this.requestJson('POST', `/api/titles/${assertUuid(titleId)}/copies`, body);
  }

  updateCopy(copyId: string, input: CopyEditInput): Promise<CopyItem> {
    return this.requestJson('PUT', `/api/copies/${assertUuid(copyId)}`, {
      barcode: input.barcode.trim(),
      tagId: input.tagId ? assertTagId(input.tagId) : null,
      shelf: input.shelf ? input.shelf.trim() : null,
      status: input.status
    });
  }

  /** A LOST copy is back: lendable again, its lost-book charge voided or refunded. */
  copyFound(copyId: string): Promise<CopyFound> {
    return this.requestJson('POST', `/api/desk/copies/${assertUuid(copyId)}/found`);
  }

  // ---- Fines & Reports ----

  fines(status: FineFilter, page = 0, size = 20): Promise<Page<FineRow>> {
    if (page < 0 || size < 1) {
      throw new ApiError(400, 'VALIDATION_FAILED');
    }
    const params = new URLSearchParams({
      status,
      page: String(page),
      size: String(Math.min(size, 50))
    });
    return this.requestJson('GET', `/api/fines?${params.toString()}`);
  }

  overdueReport(): Promise<OverdueRow[]> {
    return this.requestJson('GET', '/api/reports/overdue');
  }

  popularReport(days: number, limit: number): Promise<PopularRow[]> {
    return this.requestJson('GET', `/api/reports/popular?days=${days}&limit=${limit}`);
  }

  activeMembersReport(days: number, limit: number): Promise<ActiveRow[]> {
    return this.requestJson('GET', `/api/reports/active-members?days=${days}&limit=${limit}`);
  }

  // ---- Admin ----

  requestLog(query: URLSearchParams, before: number | null = null): Promise<RequestLogPage> {
    const params = new URLSearchParams(query);
    if (before !== null) params.set('before', String(before));
    return this.requestJson('GET', `/api/admin/request-log?${params.toString()}`);
  }

  policy(): Promise<Policy> {
    return this.requestJson('GET', '/api/policy');
  }

  staffList(): Promise<StaffItem[]> {
    return this.requestJson('GET', '/api/staff');
  }

  createStaff(username: string, email: string, password: string, role: StaffRole): Promise<CreatedStaff> {
    return this.requestJson('POST', '/api/staff', { username: username.trim(), email: email.trim(), password, role });
  }

  updateStaff(staffId: string, role: StaffRole, active: boolean): Promise<StaffItem> {
    return this.requestJson('PUT', `/api/staff/${assertUuid(staffId)}`, { role, active });
  }

  resetStaffPassword(staffId: string, password: string): Promise<void> {
    return this.requestVoid('POST', `/api/staff/${assertUuid(staffId)}/password`, { password });
  }

  // ---- API docs (admin) ----

  openApiSpec(): Promise<OpenApiDoc> {
    return this.requestJson('GET', '/api/docs/openapi.json');
  }

  /** The API page's Try it: like the calls above (bearer, refresh, step-up) but a non-2xx answer comes back instead of throwing. */
  async explore(method: string, path: string, body?: unknown, headers: Record<string, string> = {}): Promise<{ status: number; text: string }> {
    if (!path.startsWith('/api/')) {
      throw new ApiError(400, 'VALIDATION_FAILED');
    }
    const res = await this.authedRequest(method, path, body, { headers });
    return { status: res.status, text: await res.text() };
  }

  // ---- Core transport with refresh-once & step-up retry ----

  private async requestJson<T>(method: string, path: string, body?: unknown): Promise<T> {
    const res = await this.authedRequest(method, path, body);
    return this.readJson<T>(res);
  }

  private async requestVoid(method: string, path: string, body?: unknown): Promise<void> {
    await this.authedRequest(method, path, body);
  }

  // explore set (the API page's Try it): extra request headers go out and a non-2xx answer is returned, not thrown.
  private async authedRequest(method: string, path: string, body?: unknown, explore?: { headers: Record<string, string> }): Promise<Response> {
    const keepErrors = explore !== undefined;
    const extra = explore?.headers;
    let token = await this.ensureAccessToken();
    let res = await this.rawFetch(method, path, { body, bearer: token, extra });

    if (res.status === 401) {
      token = await this.refreshAfter401(token);
      res = await this.rawFetch(method, path, { body, bearer: token, extra });
    }

    if (res.status === 403) {
      const err = await parseApiError(keepErrors ? res.clone() : res);
      if (err.code === 'PASSWORD_CHANGE_REQUIRED') {
        this.mustChangePassword = true;
        this.onPasswordChangeRequired?.();
        throw err;
      }
      if (err.code === 'STEP_UP_REQUIRED' && this.onStepUpRequired) {
        const verified = await this.runStepUp();
        if (!verified) {
          throw new ApiError(403, CLIENT_ERRORS.STEP_UP_CANCELLED);
        }
        const freshToken = await this.ensureAccessToken();
        res = await this.rawFetch(method, path, { body, bearer: freshToken, extra });
        if (res.status === 401) {
          const retryToken = await this.refreshAfter401(freshToken);
          res = await this.rawFetch(method, path, { body, bearer: retryToken, extra });
        }
        if (!res.ok && !keepErrors) {
          throw await parseApiError(res);
        }
        return res;
      }
      if (keepErrors) return res;
      throw err;
    }

    if (res.status === 401) {
      const err = await parseApiError(res);
      this.clearSession();
      this.onSessionExpired?.();
      throw err;
    }

    if (!res.ok && !keepErrors) {
      throw await parseApiError(res);
    }
    return res;
  }

  private runStepUp(): Promise<boolean> {
    if (this.stepUpInFlight) {
      return this.stepUpInFlight;
    }
    const handler = this.onStepUpRequired;
    if (!handler) {
      return Promise.resolve(false);
    }
    this.stepUpInFlight = handler().finally(() => {
      this.stepUpInFlight = null;
    });
    return this.stepUpInFlight;
  }

  private async ensureAccessToken(): Promise<string> {
    if (!this.accessToken) {
      throw new ApiError(0, CLIENT_ERRORS.NOT_LOGGED_IN);
    }
    if (this.now() >= this.accessExpiresAt - REFRESH_MARGIN_MS) {
      try {
        return await this.refresh();
      } catch (err) {
        if (this.accessToken && this.now() < this.accessExpiresAt) {
          return this.accessToken;
        }
        throw err;
      }
    }
    return this.accessToken;
  }

  private async refreshAfter401(rejectedToken: string): Promise<string> {
    if (!this.accessToken) {
      throw new ApiError(401, 'TOKEN_INVALID');
    }
    if (this.accessToken !== rejectedToken) {
      return this.accessToken;
    }
    try {
      return await this.refresh();
    } catch (err) {
      if (err instanceof ApiError && (err.status === 400 || err.status === 401 || err.status === 403)) {
        this.onSessionExpired?.();
      }
      throw err;
    }
  }

  private refresh(): Promise<string> {
    if (this.refreshInFlight) {
      return this.refreshInFlight;
    }
    this.refreshInFlight = (async () => {
      const res = await this.rawFetch('POST', '/api/auth/refresh', {
        body: { deviceId: this.deviceId },
        cookieClient: true
      });
      if (!res.ok) {
        const err = await parseApiError(res);
        if (res.status === 400 || res.status === 401 || res.status === 403) {
          this.clearSession();
        }
        throw err;
      }
      const pair = await this.readJson<TokenPair>(res);
      this.storeTokenPair(pair);
      return pair.accessToken;
    })().finally(() => {
      this.refreshInFlight = null;
    });
    return this.refreshInFlight;
  }

  private storeTokenPair(pair: TokenPair): void {
    if (!pair.accessToken || typeof pair.accessExpiresIn !== 'number' || pair.accessExpiresIn <= 0) {
      throw new ApiError(200, CLIENT_ERRORS.UNEXPECTED_RESPONSE);
    }
    this.accessToken = pair.accessToken;
    this.accessExpiresAt = this.now() + pair.accessExpiresIn * 1000;
    this.mustChangePassword = Boolean(pair.mustChangePassword);
  }

  private clearSession(): void {
    this.accessToken = null;
    this.accessExpiresAt = 0;
    this.mustChangePassword = false;
  }

  private async rawFetch(
    method: string,
    path: string,
    opts: { body?: unknown; bearer?: string; cookieClient?: boolean; extra?: Record<string, string> }
  ): Promise<Response> {
    const headers: Record<string, string> = {};
    for (const [name, value] of Object.entries(opts.extra ?? {})) {
      if (!isBlockedHeader(name)) headers[name] = value;
    }
    headers.Accept = 'application/json, application/problem+json';
    if (opts.cookieClient) {
      headers['X-ShelfTap-Client'] = 'web';
    }
    if (opts.bearer) {
      headers.Authorization = `Bearer ${opts.bearer}`;
    }
    let bodyStr: string | undefined;
    if (opts.body !== undefined) {
      headers['Content-Type'] = 'application/json';
      bodyStr = JSON.stringify(opts.body);
    }
    const controller = new AbortController();
    const timer = globalThis.setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
    try {
      return await this.fetchImpl(path, {
        method,
        headers,
        body: bodyStr,
        credentials: 'same-origin',
        signal: controller.signal
      });
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') {
        throw new ApiError(0, CLIENT_ERRORS.TIMEOUT);
      }
      throw new ApiError(0, CLIENT_ERRORS.NETWORK_ERROR);
    } finally {
      globalThis.clearTimeout(timer);
    }
  }

  private async readJson<T>(res: Response): Promise<T> {
    try {
      return (await res.json()) as T;
    } catch {
      throw new ApiError(res.status, CLIENT_ERRORS.UNEXPECTED_RESPONSE);
    }
  }
}

export const api = new StaffApiClient();
