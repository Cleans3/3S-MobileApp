import type { StatusMessage } from '../components/StatusBanner';

let current: StatusMessage | null = null;
const listeners = new Set<() => void>();

/** Shows one message over the page, so that it neither takes room nor moves anything. null removes it. */
export function notify(message: StatusMessage | null): void {
  current = message;
  listeners.forEach((listener) => listener());
}

export function subscribeToast(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export const currentToast = () => current;
