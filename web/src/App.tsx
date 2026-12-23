import { lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react';
import { api } from './api/client';
import { toUserErrorMessage } from './api/errors';
import type { MemberSummary, StaffMe } from './api/types';
import { Shell } from './components/Shell';
import { StepUpModal } from './components/StepUpModal';
import { navigateTo, parseRoute, routeTitle, type StaffRoute } from './lib/router';

const LoginPage = lazy(() => import('./pages/LoginPage'));
const PasswordChangePage = lazy(() => import('./pages/PasswordChangePage'));
const MembersPage = lazy(() => import('./pages/MembersPage'));
const CirculationPage = lazy(() => import('./pages/CirculationPage'));
const CatalogPage = lazy(() => import('./pages/CatalogPage'));
const FinesPage = lazy(() => import('./pages/FinesPage'));
const ReportsPage = lazy(() => import('./pages/ReportsPage'));
const AdminPage = lazy(() => import('./pages/AdminPage'));
const ApiDocsPage = lazy(() => import('./pages/ApiDocsPage'));
const LogPage = lazy(() => import('./pages/LogPage'));

export function App() {
  const [booting, setBooting] = useState(true);
  const [me, setMe] = useState<StaffMe | null>(null);
  const [authNotice, setAuthNotice] = useState<string | null>(null);
  const [route, setRoute] = useState<StaffRoute>(() => parseRoute(window.location.pathname));
  const [selectedMember, setSelectedMember] = useState<MemberSummary | null>(null);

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
    setSelectedMember(null);
  }, []);

  useEffect(() => {
    api.setHandlers({
      onSessionExpired: () => {
        setMe(null);
        setSelectedMember(null);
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
      document.title = routeTitle(route);
      if ((route === 'admin' || route === 'log') && me.role !== 'ADMIN') {
        navigateTo('members');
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

  return (
    <>
      <Shell me={me} route={route} onLogout={() => void handleLogout()}>
        <Suspense fallback={<p className="muted">Đang tải…</p>}>
          {route === 'members' ? (
            <MembersPage selectedMember={selectedMember} onSelectMember={setSelectedMember} canDelete={me.role === 'ADMIN'} />
          ) : null}
          {route === 'circulation' ? (
            <CirculationPage selectedMember={selectedMember} onSelectMember={setSelectedMember} />
          ) : null}
          {route === 'catalog' ? <CatalogPage /> : null}
          {route === 'fines' ? <FinesPage /> : null}
          {route === 'reports' ? <ReportsPage /> : null}
          {route === 'log' && me.role === 'ADMIN' ? <LogPage /> : null}
          {route === 'admin' && me.role === 'ADMIN' ? (
            <AdminPage
              me={me}
              onOwnSessionEnded={async () => {
                await handleLogout();
                setAuthNotice('Đã đổi mật khẩu. Phiên đăng nhập đã kết thúc, vui lòng đăng nhập lại.');
              }}
            />
          ) : null}
          {route === 'api' ? (
            me.role === 'ADMIN' ? (
              <ApiDocsPage />
            ) : (
              <div className="banner banner-error" role="alert">
                Bạn không có quyền xem trang này.
              </div>
            )
          ) : null}
          {route === 'password' ? (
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
