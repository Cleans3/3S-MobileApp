import { describe, expect, it, vi } from 'vitest';
import { StaffApiClient } from './client';
import { ApiError } from './errors';

const login = () =>
  new Response(JSON.stringify({ accessToken: 'at', accessExpiresIn: 900, refreshToken: null, mustChangePassword: false }), { status: 200 });

async function loggedIn(answer: () => Response) {
  const calls: Array<{ url: string; method?: string; auth?: string; headers: Record<string, string>; body?: string }> = [];
  const fetchImpl = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    if (url === '/api/staff/login') return login();
    const headers = (init?.headers ?? {}) as Record<string, string>;
    calls.push({ url, method: init?.method, auth: headers.Authorization, headers, body: init?.body as string });
    return answer();
  }) as unknown as typeof fetch;
  const client = new StaffApiClient({ fetchImpl, getDeviceId: () => '11111111-1111-4111-8111-111111111111' });
  await client.login('admin', 'a-long-enough-password');
  return { client, calls };
}

describe('StaffApiClient.explore (API page Try it)', () => {
  it('sends the bearer and returns status and text', async () => {
    const { client, calls } = await loggedIn(() => new Response('{"a":1}', { status: 200 }));
    expect(await client.explore('POST', '/api/titles', { x: 1 })).toEqual({ status: 200, text: '{"a":1}' });
    expect(calls[0]).toMatchObject({ url: '/api/titles', method: 'POST', auth: 'Bearer at', body: '{"x":1}' });
  });

  it('sends the extra headers but never lets them replace the bearer or the cookie', async () => {
    const { client, calls } = await loggedIn(() => new Response('{}', { status: 200 }));
    await client.explore('POST', '/api/desk/loans', { a: 1 }, {
      'Idempotency-Key': 'k-1',
      authorization: 'Bearer evil',
      Authorization: 'Bearer evil',
      Cookie: 'x=y',
      'bad name': 'v'
    });
    expect(calls[0]?.headers['Idempotency-Key']).toBe('k-1');
    expect(calls[0]?.auth).toBe('Bearer at');
    expect(Object.keys(calls[0]!.headers).map((h) => h.toLowerCase()).filter((h) => h === 'authorization')).toHaveLength(1);
    expect(Object.keys(calls[0]!.headers).map((h) => h.toLowerCase())).not.toContain('cookie');
    expect(Object.keys(calls[0]!.headers)).not.toContain('bad name');
  });

  it('returns an error answer instead of throwing, body intact', async () => {
    const forbidden = { status: 403, code: 'FORBIDDEN', detail: 'not allowed for this account' };
    const { client } = await loggedIn(() => new Response(JSON.stringify(forbidden), { status: 403 }));
    const res = await client.explore('GET', '/api/staff');
    expect(res.status).toBe(403);
    expect(JSON.parse(res.text)).toEqual(forbidden);

    const failing = await loggedIn(() => new Response('{"code":"NOT_FOUND"}', { status: 404 }));
    expect((await failing.client.explore('GET', '/api/x')).status).toBe(404);
  });

  it('refuses a path outside /api/ without sending anything', async () => {
    const { client, calls } = await loggedIn(() => new Response('{}', { status: 200 }));
    await expect(client.explore('GET', 'https://evil.example/api/x')).rejects.toBeInstanceOf(ApiError);
    await expect(client.explore('GET', '//evil.example/api/')).rejects.toBeInstanceOf(ApiError);
    expect(calls).toHaveLength(0);
  });
});
