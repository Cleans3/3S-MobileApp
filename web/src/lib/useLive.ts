import { useCallback, useEffect, useRef, useState } from 'react';
import { toUserErrorMessage } from '../api/errors';
import { createLoader, createRefreshGate, REFRESH_MS, type Loader } from './autoRefresh';

const subscribers = new Set<(afterChange: boolean) => void>();
let stop: (() => void) | null = null;

function start(): () => void {
  const gate = createRefreshGate({
    now: () => Date.now(),
    hidden: () => document.visibilityState === 'hidden',
    refresh: () => subscribers.forEach((run) => run(false))
  });
  const timer = window.setInterval(gate.tick, REFRESH_MS);
  const inputs = ['pointerdown', 'pointermove', 'keydown', 'wheel', 'touchstart'] as const;
  inputs.forEach((name) => window.addEventListener(name, gate.input, { capture: true, passive: true }));
  document.addEventListener('visibilitychange', gate.visibility);
  return () => {
    window.clearInterval(timer);
    inputs.forEach((name) => window.removeEventListener(name, gate.input, { capture: true }));
    document.removeEventListener('visibilitychange', gate.visibility);
  };
}

/** Reloads everything on screen; call after a change. */
export function refreshAll(): void {
  subscribers.forEach((run) => run(true));
}

export interface Live<T> {
  /** The last answer for this key; kept while a refresh runs or fails. */
  data: T | null;
  error: string | null;
  reload: () => void;
}

/**
 * Loads once per `key` and refreshes it while it is on screen. `key` must name everything `load` reads;
 * null loads nothing.
 */
export function useLive<T>(key: string | null, load: () => Promise<T>): Live<T> {
  const [state, setState] = useState<{ key: string | null; data: T | null; error: string | null }>({
    key: null,
    data: null,
    error: null
  });
  const loaderRef = useRef<Loader | null>(null);

  useEffect(() => {
    if (key === null) return;
    const loader = createLoader(
      load,
      (data) => setState({ key, data, error: null }),
      (err) => setState((prev) => ({ key, data: prev.key === key ? prev.data : null, error: toUserErrorMessage(err) }))
    );
    loaderRef.current = loader;
    const run = (afterChange: boolean) => void (afterChange ? loader.reload() : loader.poll());
    subscribers.add(run);
    stop ??= start();
    run(false);
    return () => {
      loader.dispose();
      subscribers.delete(run);
      if (subscribers.size === 0) {
        stop?.();
        stop = null;
      }
    };
    // `load` is read once per key on purpose.
  }, [key]);

  const reload = useCallback(() => void loaderRef.current?.reload(), []);
  const current = key !== null && state.key === key ? state : null;
  return { data: current?.data ?? null, error: current?.error ?? null, reload };
}
