import { describe, expect, it } from 'vitest';
import { NO_FILTERS, toLogQuery } from './requestLog';

describe('request log query', () => {
  it('sends only the filled filters, with instants and an upper-case error code', () => {
    const result = toLogQuery({ ...NO_FILTERS, route: ' /api/loans ', errorCode: 'copy_taken', from: '2026-12-24T08:00', to: '2026-12-24T09:30' });
    if (!('query' in result)) throw new Error(result.error);
    expect([...result.query.keys()]).toEqual(['route', 'errorCode', 'from', 'to']);
    expect(result.query.get('route')).toBe('/api/loans');
    expect(result.query.get('errorCode')).toBe('COPY_TAKEN');
    expect(result.query.get('from')).toBe(new Date(2026, 11, 24, 8, 0).toISOString());
    expect(result.query.get('to')).toBe(new Date(2026, 11, 24, 9, 30, 59, 999).toISOString());
  });

  it('refuses a member id that is not a UUID and a status that is not a number', () => {
    expect(toLogQuery({ ...NO_FILTERS, memberId: 'an' })).toHaveProperty('error');
    expect(toLogQuery({ ...NO_FILTERS, status: 'x' })).toHaveProperty('error');
  });
});
