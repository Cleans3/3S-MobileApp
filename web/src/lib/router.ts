export type StaffRoute = 'members' | 'books' | 'tickets' | 'reports' | 'admin' | 'log' | 'api' | 'password';

const BASE = '/staff';

const ROUTE_TITLES: Record<StaffRoute, string> = {
  members: 'Thành viên',
  books: 'Sách',
  tickets: 'Phiếu mượn',
  reports: 'Báo cáo',
  admin: 'Quản trị',
  log: 'Nhật ký',
  api: 'API',
  password: 'Đổi mật khẩu'
};

/** Pages of the old portal, so bookmarks still land somewhere. */
const OLD_ROUTES: Record<string, StaffRoute> = { circulation: 'tickets', catalog: 'books', fines: 'members' };

const ADMIN_ONLY: StaffRoute[] = ['reports', 'admin', 'log', 'api'];

export function routeTitle(route: StaffRoute): string {
  return `${ROUTE_TITLES[route]} — ShelfTap`;
}

export function routeLabel(route: StaffRoute): string {
  return ROUTE_TITLES[route];
}

export function routeHref(route: StaffRoute): string {
  return `${BASE}/${route}`;
}

export function parseRoute(pathname: string): StaffRoute {
  const path = pathname.startsWith(BASE) ? pathname.slice(BASE.length) : pathname;
  const segment = path.replace(/^\/+|\/+$/g, '').split('/')[0] ?? '';
  if (Object.hasOwn(ROUTE_TITLES, segment)) return segment as StaffRoute;
  return Object.hasOwn(OLD_ROUTES, segment) ? (OLD_ROUTES[segment] as StaffRoute) : 'members';
}

export function navItems(role: 'LIBRARIAN' | 'ADMIN'): StaffRoute[] {
  const pages: StaffRoute[] = ['members', 'books', 'tickets'];
  return role === 'ADMIN' ? [...pages, ...ADMIN_ONLY] : pages;
}

/** The page this role gets for a route: the admin pages fall back to members. */
export function allowedRoute(route: StaffRoute, role: 'LIBRARIAN' | 'ADMIN'): StaffRoute {
  return role !== 'ADMIN' && ADMIN_ONLY.includes(route) ? 'members' : route;
}

/** `query` carries ids only, never names. */
export function navigateTo(route: StaffRoute, query?: Record<string, string>): void {
  const search = query ? `?${new URLSearchParams(query).toString()}` : '';
  const target = routeHref(route) + search;
  if (window.location.pathname + window.location.search !== target) {
    window.history.pushState(null, '', target);
    window.dispatchEvent(new PopStateEvent('popstate'));
  }
}
