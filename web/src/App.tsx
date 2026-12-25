import { lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react';
import { api } from './api/client';
import { toUserErrorMessage } from './api/errors';
import type { StaffMe } from './api/types';
import { Shell } from './components/Shell';
import { StepUpModal } from './components/StepUpModal';
import { allowedRoute, parseRoute, routeHref, routeTitle, type StaffRoute } from './lib/router';

const LoginPage = lazy(() => import('./pages/LoginPage'));
const PasswordChangePage = lazy(() => import('./pages/PasswordChangePage'));
const MembersPage = lazy(() => import('./pages/MembersPage'));
const BooksPage = lazy(() => import('./pages/BooksPage'));
const TicketsPage = lazy(() => import('./pages/TicketsPage'));
const ReportsPage = lazy(() => import('./pages/ReportsPage'));
const AdminPage = lazy(() => import('./pages/AdminPage'));
const ApiDocsPage = lazy(() => import('./pages/ApiDocsPage'));
const LogPage = lazy(() => import('./pages/LogPage'));

export function App() {
  const [booting, setBooting] = useState(true);
  const [me, setMe] = useState<StaffMe | null>(null);
  const [authNotice, setAuthNotice] = useState<string | null>(null);
  const [route, setRoute] = useState<StaffRoute>(() => parseRoute(window.location.pathname));

  const [stepUpOpen, setStepUpOpen] = useState(false);
  const stepUpResolveRef = useRef<((ok: boolean) => void) | null>(null);

  const loadMe = useCallback(async () => {
    const profile = await api.staffMe();
    setMe(profile);
    setAuthNotice(null);
  }, []);

  const handleLogout = useCallback(async () => {
    await api.logout();
    setMe(null);
  }, []);

  useEffect(() => {
    api.setHandlers({
      onSessionExpired: () => {
        setMe(null);
        setAuthNotice('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.');
      },
      onPasswordChangeRequired: () => {
        setMe((prev) => (prev ? { ...prev, mustChangePassword: true } : prev));
      },
      onStepUpRequired: () =>
        new Promise<boolean>((resolve) => {
          stepUpResolveRef.current = resolve;
          setStepUpOpen(true);
        })
    });
  }, []);

  useEffect(() => {
    let active = true;
    (async () => {
      try {
        const restored = await api.tryRestoreSession();
        if (restored && active) {
          await loadMe();
        }
      } catch (err) {
        if (active) {
          setAuthNotice(toUserErrorMessage(err));
        }
      } finally {
        if (active) setBooting(false);
      }
    })();
    return () => {
      active = false;
    };
  }, [loadMe]);

  useEffect(() => {
    const onPopState = () => setRoute(parseRoute(window.location.pathname));
    window.addEventListener('popstate', onPopState);
    return () => window.removeEventListener('popstate', onPopState);
  }, []);

  useEffect(() => {
    if (me && !me.mustChangePassword) {
      const page = allowedRoute(route, me.role);
      document.title = routeTitle(page);
      // Old and forbidden addresses are rewritten to the page shown.
      if (window.location.pathname !== routeHref(page)) {
        window.history.replaceState(null, '', routeHref(page) + window.location.search);
      }
    } else if (me?.mustChangePassword) {
      document.title = 'Đổi mật khẩu — ShelfTap';
    } else {
      document.title = 'Đăng nhập — ShelfTap';
    }
  }, [me, route]);

  if (booting) {
    return (
      <div className="auth-center">
        <p className="muted">Đang kiểm tra phiên đăng nhập…</p>
      </div>
    );
  }

  if (!me) {
    return (
      <Suspense fallback={<div className="auth-center muted">Đang tải…</div>}>
        <LoginPage
          initialMessage={authNotice}
          onSuccess={async () => {
            await loadMe();
          }}
        />
      </Suspense>
    );
  }

  if (me.mustChangePassword) {
    return (
      <Suspense fallback={<div className="auth-center muted">Đang tải…</div>}>
        <PasswordChangePage
          forced
          username={me.username}
          onCompleted={async () => {
            await loadMe();
          }}
          onLogout={() => void handleLogout()}
        />
      </Suspense>
    );
  }

  const page = allowedRoute(route, me.role);

  return (
    <>
      <Shell me={me} route={page} onLogout={() => void handleLogout()}>
        <Suspense fallback={<p className="muted">Đang tải…</p>}>
          {page === 'members' ? <MembersPage canDelete={me.role === 'ADMIN'} /> : null}
          {page === 'books' ? <BooksPage /> : null}
          {page === 'tickets' ? <TicketsPage /> : null}
          {page === 'reports' ? <ReportsPage /> : null}
          {page === 'log' ? <LogPage /> : null}
          {page === 'admin' ? (
            <AdminPage
              me={me}
              onOwnSessionEnded={async () => {
                await handleLogout();
                setAuthNotice('Đã đổi mật khẩu. Phiên đăng nhập đã kết thúc, vui lòng đăng nhập lại.');
              }}
            />
          ) : null}
          {page === 'api' ? <ApiDocsPage /> : null}
          {page === 'password' ? (
            <PasswordChangePage
              forced={false}
              username={me.username}
              onCompleted={async () => {
                await loadMe();
              }}
            />
          ) : null}
        </Suspense>
      </Shell>

      <StepUpModal
        open={stepUpOpen}
        username={me.username}
        onSuccess={() => {
          setStepUpOpen(false);
          stepUpResolveRef.current?.(true);
          stepUpResolveRef.current = null;
        }}
        onCancel={() => {
          setStepUpOpen(false);
          stepUpResolveRef.current?.(false);
          stepUpResolveRef.current = null;
        }}
      />
    </>
  );
}
