import { describe, expect, it } from 'vitest';
import { allowedRoute, navItems, parseRoute } from './router';

describe('routes', () => {
  it('redirects the old pages', () => {
    expect(parseRoute('/staff/circulation')).toBe('tickets');
    expect(parseRoute('/staff/catalog')).toBe('books');
    expect(parseRoute('/staff/fines/')).toBe('members');
  });

  it('reads the current pages and falls back to members', () => {
    expect(parseRoute('/staff/books')).toBe('books');
    expect(parseRoute('/staff/tickets')).toBe('tickets');
    expect(parseRoute('/staff/')).toBe('members');
    expect(parseRoute('/staff/nope')).toBe('members');
    expect(parseRoute('/staff/constructor')).toBe('members');
  });

  it('shows a librarian three pages and keeps the admin pages for admins', () => {
    expect(navItems('LIBRARIAN')).toEqual(['members', 'books', 'tickets']);
    expect(navItems('ADMIN')).toEqual(['members', 'books', 'tickets', 'reports', 'admin', 'log', 'api']);
    expect(allowedRoute('reports', 'LIBRARIAN')).toBe('members');
    expect(allowedRoute('reports', 'ADMIN')).toBe('reports');
    expect(allowedRoute('password', 'LIBRARIAN')).toBe('password');
  });
});
