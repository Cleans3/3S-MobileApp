import type { ReactNode } from 'react';
import type { StaffMe } from '../api/types';
import { staffRoleLabel } from '../lib/format';
import { navigateTo, routeHref, type StaffRoute } from '../lib/router';
import { BrandIcon } from './Icons';

interface ShellProps {
  me: StaffMe;
  route: StaffRoute;
  onLogout: () => void;
  children: ReactNode;
}

const BASE_NAV: Array<{ route: StaffRoute; label: string }> = [
  { route: 'members', label: 'Thành viên' },
  { route: 'circulation', label: 'Mượn / trả' },
  { route: 'catalog', label: 'Danh mục sách' },
  { route: 'fines', label: 'Tiền phạt' },
  { route: 'reports', label: 'Báo cáo' }
];

export function Shell({ me, route, onLogout, children }: ShellProps) {
  const navItems = me.role === 'ADMIN'
    ? [...BASE_NAV, { route: 'admin' as const, label: 'Quản trị' }, { route: 'log' as const, label: 'Nhật ký' }, { route: 'api' as const, label: 'API' }]
    : BASE_NAV;

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <BrandIcon />
          <span>ShelfTap</span>
        </div>

        <nav className="nav-links" aria-label="Điều hướng chính">
          {navItems.map((item) => (
            <a
              key={item.route}
              href={routeHref(item.route)}
              className="nav-link"
              aria-current={route === item.route ? 'page' : undefined}
              onClick={(e) => {
                e.preventDefault();
                navigateTo(item.route);
              }}
            >
              {item.label}
            </a>
          ))}
        </nav>

        <div className="topbar-meta">
          <span className="staff-pill">
            {me.username} · {staffRoleLabel(me.role)}
          </span>
          <a
            href={routeHref('password')}
            className="nav-link"
            aria-current={route === 'password' ? 'page' : undefined}
            onClick={(e) => {
              e.preventDefault();
              navigateTo('password');
            }}
          >
            Đổi mật khẩu
          </a>
          <button type="button" className="btn btn-topbar btn-sm" onClick={onLogout}>
            Đăng xuất
          </button>
        </div>
      </header>

      <main className="main-area" tabIndex={-1}>
        {children}
      </main>
    </div>
  );
}
