import { useSyncExternalStore } from 'react';
import { currentToast, notify, subscribeToast } from '../lib/toast';

export interface StatusMessage {
  kind: 'ok' | 'error' | 'info';
  text: string;
}

export function StatusBanner({ status }: { status: StatusMessage | null }) {
  return (
    <div className="status-box" role="status" aria-live="polite">
      {status ? (
        <div className={`banner banner-${status.kind}`}>{status.text}</div>
      ) : null}
    </div>
  );
}

/** Where `notify` messages appear; mounted once, so screen readers hear every change. */
export function Toast() {
  const message = useSyncExternalStore(subscribeToast, currentToast);
  return (
    <div className="toast" role="status" aria-live="polite">
      {message ? (
        <div className={`banner banner-${message.kind} row-between`}>
          <span className="grow">{message.text}</span>
          <button type="button" className="btn btn-sm" aria-label="Đóng thông báo" onClick={() => notify(null)}>
            ×
          </button>
        </div>
      ) : null}
    </div>
  );
}
