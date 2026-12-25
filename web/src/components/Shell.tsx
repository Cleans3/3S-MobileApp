import { type ReactNode, useEffect, useRef } from 'react';
import type { StaffMe } from '../api/types';
import { staffRoleLabel } from '../lib/format';
import { navigateTo, navItems, routeHref, routeLabel, type StaffRoute } from '../lib/router';
import { notify } from '../lib/toast';
import { BrandIcon } from './Icons';
import { Toast } from './StatusBanner';

interface ShellProps {
  me: StaffMe;
  route: StaffRoute;
  onLogout: () => void;
  children: ReactNode;
}

export function Shell({ me, route, onLogout, children }: ShellProps) {
  const header = useRef<HTMLElement>(null);

  // The sticky info panel sits under the top bar, which wraps to two lines on a narrow window.
  useEffect(() => {
    const bar = header.current;
    if (!bar) return;
    const observer = new ResizeObserver(() =>
      document.documentElement.style.setProperty('--topbar-h', `${bar.offsetHeight}px`)
    );
    observer.observe(bar);
    return () => observer.disconnect();
  }, []);

  // A message belongs to the page it was raised on.
  useEffect(() => notify(null), [route]);

  return (
    <div className="app-shell">
      <header className="topbar" ref={header}>
        <div className="brand">
          <BrandIcon />
          <span>ShelfTap</span>
        </div>

        <nav className="nav-links" aria-label="Điều hướng chính">
          {navItems(me.role).map((item) => (
            <a
              key={item}
              href={routeHref(item)}
              className="nav-link"
              aria-current={route === item ? 'page' : undefined}
              onClick={(e) => {
                e.preventDefault();
                navigateTo(item);
              }}
            >
              {routeLabel(item)}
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
      <Toast />
    </div>
  );
}
