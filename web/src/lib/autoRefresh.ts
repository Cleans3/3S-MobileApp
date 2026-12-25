export const REFRESH_MS = 20_000;
export const IDLE_MS = 5 * 60_000;

export interface Loader {
  /** A timed refresh: skipped while a call is running. */
  poll(): Promise<void>;
  /** After a change: the answer of a running call is stale, so it is dropped and the call made again. */
  reload(): Promise<void>;
  /** The user moved on: any answer still coming is ignored. */
  dispose(): void;
}

export function createLoader<T>(load: () => Promise<T>, onData: (data: T) => void, onError: (err: unknown) => void): Loader {
  let running: Promise<void> | null = null;
  let again = false;
  let disposed = false;

  async function run(): Promise<void> {
    do {
      again = false;
      try {
        const data = await load();
        if (!disposed && !again) onData(data);
      } catch (err) {
        if (!disposed && !again) onError(err);
      }
    } while (again && !disposed);
    running = null;
  }

  return {
    poll: () => running ?? (running = run()),
    reload: () => {
      if (!running) return (running = run());
      again = true;
      return running;
    },
    dispose: () => {
      disposed = true;
    }
  };
}

export interface GateOptions {
  now: () => number;
  hidden: () => boolean;
  refresh: () => void;
  idleMs?: number;
}

/** Decides when the timer may refresh: not while the tab is hidden or after 5 minutes without input; at once on return. */
export function createRefreshGate({ now, hidden, refresh, idleMs = IDLE_MS }: GateOptions) {
  let lastInput = now();
  const idle = () => now() - lastInput >= idleMs;
  return {
    tick(): void {
      if (!hidden() && !idle()) refresh();
    },
    input(): void {
      const wasIdle = idle();
      lastInput = now();
      if (wasIdle && !hidden()) refresh();
    },
    visibility(): void {
      if (hidden()) return;
      lastInput = now();
      refresh();
    }
  };
}
