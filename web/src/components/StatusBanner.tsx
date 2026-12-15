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
