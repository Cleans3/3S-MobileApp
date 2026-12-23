export type StaffRoute =
  | 'members'
  | 'circulation'
  | 'catalog'
  | 'fines'
  | 'reports'
  | 'admin'
  | 'log'
  | 'api'
  | 'password';

const BASE = '/staff';

const ROUTE_TITLES: Record<StaffRoute, string> = {
  members: 'Thành viên',
  circulation: 'Mượn / trả',
  catalog: 'Danh mục sách',
  fines: 'Tiền phạt',
  reports: 'Báo cáo',
  admin: 'Quản trị',
  log: 'Nhật ký',
  api: 'API',
  password: 'Đổi mật khẩu'
};

export function routeTitle(route: StaffRoute): string {
  return `${ROUTE_TITLES[route]} — ShelfTap`;
}

export function routeHref(route: StaffRoute): string {
  return `${BASE}/${route}`;
}

export function parseRoute(pathname: string): StaffRoute {
  let path = pathname;
  if (path.startsWith(BASE)) {
    path = path.slice(BASE.length);
  }
  const segment = path.replace(/^\/+|\/+$/g, '').split('/')[0] ?? '';
  switch (segment) {
    case '':
    case 'members':
      return 'members';
    case 'circulation':
      return 'circulation';
    case 'catalog':
      return 'catalog';
    case 'fines':
      return 'fines';
    case 'reports':
      return 'reports';
    case 'admin':
      return 'admin';
    case 'log':
      return 'log';
    case 'api':
      return 'api';
    case 'password':
      return 'password';
    default:
      return 'members';
  }
}

export function navigateTo(route: StaffRoute): void {
  const target = routeHref(route);
  if (window.location.pathname !== target) {
    window.history.pushState(null, '', target);
    window.dispatchEvent(new PopStateEvent('popstate'));
  }
}
