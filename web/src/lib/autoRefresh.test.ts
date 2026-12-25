import { describe, expect, it, vi } from 'vitest';
import { createLoader, createRefreshGate, IDLE_MS } from './autoRefresh';

/** A load whose answers the test hands out one by one. */
function deferred() {
  const pending: Array<{ resolve: (v: string) => void; reject: (e: Error) => void }> = [];
  const load = vi.fn(() => new Promise<string>((resolve, reject) => pending.push({ resolve, reject })));
  return { load, pending };
}

const settle = () => new Promise((resolve) => setTimeout(resolve, 0));

describe('loader', () => {
  it('never overlaps timed refreshes', async () => {
    const { load, pending } = deferred();
    const onData = vi.fn();
    const loader = createLoader(load, onData, vi.fn());
    void loader.poll();
    void loader.poll();
    expect(load).toHaveBeenCalledTimes(1);
    pending[0]?.resolve('a');
    await settle();
    expect(onData).toHaveBeenCalledWith('a');
    void loader.poll();
    expect(load).toHaveBeenCalledTimes(2);
  });

  it('drops the stale answer of a call that was running when something changed, and calls again', async () => {
    const { load, pending } = deferred();
    const onData = vi.fn();
    const loader = createLoader(load, onData, vi.fn());
    void loader.poll();
    void loader.reload();
    void loader.reload();
    expect(load).toHaveBeenCalledTimes(1);
    pending[0]?.resolve('before the change');
    await settle();
    expect(load).toHaveBeenCalledTimes(2);
    pending[1]?.resolve('after the change');
    await settle();
    expect(onData.mock.calls).toEqual([['after the change']]);
  });

  it('ignores an answer that arrives after the user moved on', async () => {
    const { load, pending } = deferred();
    const onData = vi.fn();
    const onError = vi.fn();
    const first = createLoader(load, onData, onError);
    const second = createLoader(load, onData, onError);
    void first.poll();
    void second.poll();
    first.dispose();
    second.dispose();
    pending[0]?.resolve('late');
    pending[1]?.reject(new Error('late'));
    await settle();
    expect(onData).not.toHaveBeenCalled();
    expect(onError).not.toHaveBeenCalled();
  });

  it('reports a failure and can try again', async () => {
    const { load, pending } = deferred();
    const onError = vi.fn();
    const loader = createLoader(load, vi.fn(), onError);
    void loader.poll();
    pending[0]?.reject(new Error('down'));
    await settle();
    expect(onError).toHaveBeenCalledTimes(1);
    void loader.poll();
    expect(load).toHaveBeenCalledTimes(2);
  });
});

describe('refresh gate', () => {
  function gate() {
    const state = { now: 0, hidden: false };
    const refresh = vi.fn();
    return { state, refresh, gate: createRefreshGate({ now: () => state.now, hidden: () => state.hidden, refresh }) };
  }

  it('refreshes on the timer while the tab is shown and the user is active', () => {
    const g = gate();
    g.gate.tick();
    expect(g.refresh).toHaveBeenCalledTimes(1);
    g.state.hidden = true;
    g.gate.tick();
    g.gate.visibility();
    expect(g.refresh).toHaveBeenCalledTimes(1);
  });

  it('pauses after five minutes without input and refreshes at once on return', () => {
    const g = gate();
    g.state.now = IDLE_MS;
    g.gate.tick();
    expect(g.refresh).not.toHaveBeenCalled();
    g.gate.input();
    expect(g.refresh).toHaveBeenCalledTimes(1);
    g.gate.input();
    expect(g.refresh).toHaveBeenCalledTimes(1);
  });

  it('refreshes at once when the tab is shown again', () => {
    const g = gate();
    g.state.now = IDLE_MS * 2;
    g.gate.visibility();
    g.gate.tick();
    expect(g.refresh).toHaveBeenCalledTimes(2);
  });
});
