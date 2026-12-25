import { describe, expect, it, vi } from 'vitest';
import { StaffApiClient } from './client';
import { ApiError, CLIENT_ERRORS, messageForErrorCode } from './errors';

function jsonResponse(status: number, body?: unknown): Response {
  if (status === 204 || body === undefined) {
    return new Response(null, { status });
  }
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' }
  });
}

function problemResponse(status: number, code: string, detail = 'internal detail'): Response {
  return new Response(
    JSON.stringify({ type: 'about:blank', title: code, status, detail, code }),
    { status, headers: { 'Content-Type': 'application/problem+json' } }
  );
}

describe('StaffApiClient', () => {
  const deviceId = '11111111-1111-4111-8111-111111111111';

  it('sends X-ShelfTap-Client: web cookie header on login, refresh, logout and never sends refreshToken in refresh body', async () => {
    const calls: Array<{ url: string; method: string; headers: Record<string, string>; body: unknown }> = [];
    const fetchImpl = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const headers = (init?.headers ?? {}) as Record<string, string>;
      const parsedBody = init?.body ? JSON.parse(String(init.body)) : undefined;
      calls.push({ url: String(input), method: init?.method ?? 'GET', headers, body: parsedBody });
      if (String(input) === '/api/staff/login') {
        return jsonResponse(200, {
          accessToken: 'at-1',
          accessExpiresIn: 900,
          refreshToken: null,
          mustChangePassword: false
        });
      }
      if (String(input) === '/api/auth/refresh') {
        return jsonResponse(200, {
          accessToken: 'at-2',
          accessExpiresIn: 900,
          refreshToken: null,
          mustChangePassword: false
        });
      }
      if (String(input) === '/api/auth/logout') {
        return jsonResponse(204);
      }
      return jsonResponse(200, { staffId: 's1', username: 'lib1', role: 'LIBRARIAN', mustChangePassword: false });
    }) as unknown as typeof fetch;

    let clock = 1_000_000;
    const client = new StaffApiClient({
      fetchImpl,
      now: () => clock,
      getDeviceId: () => deviceId
    });

    await client.login('lib1', 'secret-password-15');
    expect(calls[0]?.headers['X-ShelfTap-Client']).toBe('web');
    expect(calls[0]?.body).toEqual({ username: 'lib1', password: 'secret-password-15', deviceId });

    // Advance near expiry to trigger proactive refresh
    clock += 880_000;
    const me = await client.staffMe();
    expect(me.username).toBe('lib1');
    expect(calls[1]?.url).toBe('/api/auth/refresh');
    expect(calls[1]?.headers['X-ShelfTap-Client']).toBe('web');
    expect(calls[1]?.body).toEqual({ deviceId });
    expect(calls[2]?.headers.Authorization).toBe('Bearer at-2');

    await client.logout();
    expect(calls[3]?.url).toBe('/api/auth/logout');
    expect(calls[3]?.headers['X-ShelfTap-Client']).toBe('web');
    expect(calls[3]?.body).toEqual({});
    expect(client.hasSession()).toBe(false);
  });

  it('refreshes once on 401 and coalesces concurrent 401 refreshes', async () => {
    let refreshCount = 0;
    let policiesServed = 0;
    const fetchImpl = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const headers = (init?.headers ?? {}) as Record<string, string>;
      if (String(input) === '/api/staff/login') {
        return jsonResponse(200, {
          accessToken: 'at-old',
          accessExpiresIn: 900,
          refreshToken: null,
          mustChangePassword: false
        });
      }
      if (String(input) === '/api/auth/refresh') {
        refreshCount++;
        return jsonResponse(200, {
          accessToken: 'at-new',
          accessExpiresIn: 900,
          refreshToken: null,
          mustChangePassword: false
        });
      }
      if (String(input) === '/api/policy') {
        if (headers.Authorization === 'Bearer at-old') {
          return problemResponse(401, 'TOKEN_INVALID');
        }
        policiesServed++;
        return jsonResponse(200, {
          loanDays: 14,
          maxLoans: 5,
          maxRenewals: 1,
          finePerDayVnd: 2000,
          annualFeeVnd: { STUDENT: 50000, STAFF: 0, PUBLIC: 100000 }
        });
      }
      return jsonResponse(404);
    }) as unknown as typeof fetch;

    const client = new StaffApiClient({ fetchImpl, now: () => 1000, getDeviceId: () => deviceId });
    await client.login('admin', 'admin-password-15');

    const [p1, p2] = await Promise.all([client.policy(), client.policy()]);
    expect(p1.loanDays).toBe(14);
    expect(p2.loanDays).toBe(14);
    expect(refreshCount).toBe(1);
    expect(policiesServed).toBe(2);
  });

  it('clears session and invokes onSessionExpired when refresh fails on 401', async () => {
    const onSessionExpired = vi.fn();
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input) === '/api/staff/login') {
        return jsonResponse(200, {
          accessToken: 'at-1',
          accessExpiresIn: 900,
          refreshToken: null,
          mustChangePassword: false
        });
      }
      if (String(input) === '/api/auth/refresh') {
        return problemResponse(401, 'TOKEN_REUSED');
      }
      return problemResponse(401, 'TOKEN_INVALID');
    }) as unknown as typeof fetch;

    const client = new StaffApiClient({
      fetchImpl,
      now: () => 1000,
      getDeviceId: () => deviceId,
      onSessionExpired
    });
    await client.login('lib1', 'secret-password-15');

    await expect(client.staffMe()).rejects.toMatchObject({ code: 'TOKEN_REUSED', status: 401 });
    expect(onSessionExpired).toHaveBeenCalledTimes(1);
    expect(client.hasSession()).toBe(false);
  });

  it('handles STEP_UP_REQUIRED via reauth and retries original request with fresh access token', async () => {
    let reauthCalls = 0;
    const fetchImpl = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const headers = (init?.headers ?? {}) as Record<string, string>;
      if (String(input) === '/api/staff/login') {
        return jsonResponse(200, {
          accessToken: 'at-stale-auth-time',
          accessExpiresIn: 900,
          refreshToken: null,
          mustChangePassword: false
        });
      }
      if (String(input) === '/api/staff/reauth') {
        reauthCalls++;
        const body = JSON.parse(String(init?.body));
        if (body.password !== 'correct-password') {
          return problemResponse(401, 'INVALID_CREDENTIALS');
        }
        return jsonResponse(200, { accessToken: 'at-fresh-auth-time', expiresIn: 900 });
      }
      if (String(input) === '/api/staff') {
        if (headers.Authorization !== 'Bearer at-fresh-auth-time') {
          return problemResponse(403, 'STEP_UP_REQUIRED');
        }
        return jsonResponse(201, {
          staffId: '22222222-2222-4222-8222-222222222222',
          username: 'newlib',
          role: 'LIBRARIAN',
          active: true,
          createdAt: '2026-12-15T10:00:00Z'
        });
      }
      return jsonResponse(404);
    }) as unknown as typeof fetch;

    const client = new StaffApiClient({
      fetchImpl,
      now: () => 1000,
      getDeviceId: () => deviceId,
      onStepUpRequired: async () => {
        await expect(client.reauth('wrong')).rejects.toMatchObject({ code: 'INVALID_CREDENTIALS' });
        await client.reauth('correct-password');
        return true;
      }
    });

    await client.login('admin', 'correct-password');
    const created = await client.createStaff('newlib', 'newlib@example.com', 'long-enough-password-15', 'LIBRARIAN');
    expect(created.username).toBe('newlib');
    expect(reauthCalls).toBe(2);
    expect(client.hasSession()).toBe(true);
  });

  it('throws STEP_UP_CANCELLED when user cancels step-up prompt', async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input) === '/api/staff/login') {
        return jsonResponse(200, {
          accessToken: 'at-1',
          accessExpiresIn: 900,
          refreshToken: null,
          mustChangePassword: false
        });
      }
      return problemResponse(403, 'STEP_UP_REQUIRED');
    }) as unknown as typeof fetch;

    const client = new StaffApiClient({
      fetchImpl,
      now: () => 1000,
      getDeviceId: () => deviceId,
      onStepUpRequired: async () => false
    });

    await client.login('lib1', 'secret-password-15');
    await expect(client.cashTopup('11111111-1111-4111-8111-111111111111', 50000)).rejects.toMatchObject({
      code: CLIENT_ERRORS.STEP_UP_CANCELLED
    });
  });

  it('triggers onPasswordChangeRequired and clears flag on changeOwnPassword', async () => {
    const onPasswordChangeRequired = vi.fn();
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input) === '/api/staff/login') {
        return jsonResponse(200, {
          accessToken: 'at-1',
          accessExpiresIn: 900,
          refreshToken: null,
          mustChangePassword: true
        });
      }
      if (String(input) === '/api/members?q=&page=0&size=20') {
        return problemResponse(403, 'PASSWORD_CHANGE_REQUIRED');
      }
      if (String(input) === '/api/staff/me/password') {
        return jsonResponse(204);
      }
      return jsonResponse(404);
    }) as unknown as typeof fetch;

    const client = new StaffApiClient({
      fetchImpl,
      now: () => 1000,
      getDeviceId: () => deviceId,
      onPasswordChangeRequired
    });

    const pair = await client.login('newstaff', 'temp-password-15');
    expect(pair.mustChangePassword).toBe(true);
    expect(client.needsPasswordChange()).toBe(true);

    await expect(client.searchMembers('')).rejects.toMatchObject({ code: 'PASSWORD_CHANGE_REQUIRED' });
    expect(onPasswordChangeRequired).toHaveBeenCalledTimes(1);

    await client.changeOwnPassword('temp-password-15', 'new-strong-password-15');
    expect(client.needsPasswordChange()).toBe(false);
  });

  it('maps problem+json error codes without surfacing server detail', async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input) === '/api/staff/login') {
        return jsonResponse(200, {
          accessToken: 'at-1',
          accessExpiresIn: 900,
          refreshToken: null,
          mustChangePassword: false
        });
      }
      return problemResponse(409, 'LOAN_LIMIT_REACHED', 'SECRET_SQL_OR_DETAIL');
    }) as unknown as typeof fetch;

    const client = new StaffApiClient({ fetchImpl, now: () => 1000, getDeviceId: () => deviceId });
    await client.login('lib1', 'secret-password-15');

    try {
      await client.createTicket('11111111-1111-4111-8111-111111111111', '22222222-2222-4222-8222-222222222222');
      expect.unreachable();
    } catch (err) {
      expect(err).toBeInstanceOf(ApiError);
      const apiErr = err as ApiError;
      expect(apiErr.code).toBe('LOAN_LIMIT_REACHED');
      expect(apiErr.message).toBe(messageForErrorCode('LOAN_LIMIT_REACHED'));
      expect(apiErr.message).not.toContain('SECRET_SQL_OR_DETAIL');
    }
  });

  it('sends the staff email and returns the emailSent outcome of staff and member creation', async () => {
    const calls: Array<{ url: string; body: unknown }> = [];
    const fetchImpl = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      calls.push({ url, body: init?.body ? JSON.parse(String(init.body)) : undefined });
      if (url === '/api/staff/login') {
        return jsonResponse(200, { accessToken: 'at-1', accessExpiresIn: 900, refreshToken: null, mustChangePassword: false });
      }
      if (url === '/api/staff') {
        return jsonResponse(201, {
          staffId: 's2', username: 'newlib', email: 'newlib@example.com', role: 'LIBRARIAN',
          active: true, createdAt: '2026-12-16T00:00:00Z', emailSent: false
        });
      }
      return jsonResponse(201, { memberId: '11111111-1111-4111-8111-111111111112', emailSent: true });
    }) as unknown as typeof fetch;
    const client = new StaffApiClient({ fetchImpl, now: () => 1000, getDeviceId: () => deviceId });

    await client.login('admin', 'correct-password');
    const staff = await client.createStaff(' newlib ', ' newlib@example.com ', 'pw-long-enough', 'LIBRARIAN');
    const member = await client.createMember({
      fullName: 'A', email: 'a@example.com', dateOfBirth: '2000-01-01', cccd: '012345678901',
      phone: '0912345678', discounts: ['STUDENT'], initialPassword: 'pw-long-enough'
    });

    expect(calls.find((c) => c.url === '/api/staff')?.body).toEqual({
      username: 'newlib', email: 'newlib@example.com', password: 'pw-long-enough', role: 'LIBRARIAN'
    });
    expect(staff.emailSent).toBe(false);
    expect(member.emailSent).toBe(true);
  });

  it('builds the ticket, check, bill and payment calls of the desk', async () => {
    const calls: Array<{ method: string; url: string; body: unknown }> = [];
    const fetchImpl = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      if (String(input) === '/api/staff/login') {
        return jsonResponse(200, { accessToken: 'at-1', accessExpiresIn: 900, refreshToken: null, mustChangePassword: false });
      }
      calls.push({ method: init?.method ?? 'GET', url: String(input), body: init?.body ? JSON.parse(String(init.body)) : undefined });
      return jsonResponse(200, {});
    }) as unknown as typeof fetch;
    const client = new StaffApiClient({ fetchImpl, now: () => 1000, getDeviceId: () => deviceId });
    await client.login('lib1', 'secret-password-15');
    const id = '11111111-1111-4111-8111-111111111111';

    await client.deskTickets({ q: ' pm123 ' });
    await client.deskTickets({ memberId: id, status: 'BORROWED', size: 99 });
    await client.checkTicket({ memberId: id });
    await client.createTicket(id, id);
    await client.handOverTicket(id, undefined, '2027-01-02');
    await client.returnTicket(id);
    await client.cancelTicket(id);
    await client.refundWallet(id, 5000);
    await client.memberBills(id);
    await client.memberPayments(id, 2, 10);
    await client.searchDeskTitles('BC 1');

    expect(calls.map((c) => `${c.method} ${c.url}`)).toEqual([
      'GET /api/desk/tickets?q=pm123&status=OPEN&page=0&size=20',
      `GET /api/desk/tickets?status=BORROWED&memberId=${id}&page=0&size=50`,
      'POST /api/desk/tickets/check',
      'POST /api/desk/tickets',
      `POST /api/desk/tickets/${id}/hand-over`,
      `POST /api/desk/tickets/${id}/return`,
      `POST /api/desk/tickets/${id}/cancel`,
      `POST /api/members/${id}/wallet/refund`,
      `GET /api/members/${id}/bills`,
      `GET /api/members/${id}/payments?page=2&size=10`,
      'GET /api/desk/titles?q=BC+1&page=0&size=20'
    ]);
    expect(calls[3]?.body).toEqual({ memberId: id, copyId: id });
    expect(calls[4]?.body).toEqual({ dueDate: '2027-01-02' });
  });
  it('accepts 14- and 16-hex book tagIds, rejects 15-hex, and keeps cardId 16-hex', async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url === '/api/staff/login') {
        return jsonResponse(200, { accessToken: 'at-1', accessExpiresIn: 900, refreshToken: null, mustChangePassword: false });
      }
      return jsonResponse(200, {});
    }) as unknown as typeof fetch;

    const client = new StaffApiClient({ fetchImpl, now: () => 1000, getDeviceId: () => deviceId });
    await client.login('lib1', 'secret-password-15');

    const id = '11111111-1111-4111-8111-111111111111';
    await client.createCopy(id, { barcode: 'N7-1', tagId: '1D0401501A2B3C', shelf: null });
    await client.updateCopy(id, { barcode: 'N7-1', tagId: '1D0401501A2B3C', shelf: null, status: 'LENDABLE' });

    await expect(async () => client.createCopy(id, { barcode: 'N7-2', tagId: '1D0401501A2B3CD', shelf: null })).rejects.toThrow(ApiError);
    expect(() => client.setCardStatus('1D0401501A2B3C', 'LOST')).toThrow(ApiError);
  });
});
