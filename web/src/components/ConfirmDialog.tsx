import { useEffect, useRef } from 'react';

export interface ConfirmState {
  title: string;
  body: string;
  confirmLabel: string;
  danger?: boolean;
  onConfirm: () => void | Promise<void>;
}

interface ConfirmDialogProps {
  request: ConfirmState | null;
  busy?: boolean;
  onClose: () => void;
}

export function ConfirmDialog({ request, busy = false, onClose }: ConfirmDialogProps) {
  const ref = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (request && !dialog.open) {
      dialog.showModal();
    } else if (!request && dialog.open) {
      dialog.close();
    }
  }, [request]);

  return (
    <dialog
      ref={ref}
      className="dialog"
      onCancel={(e) => {
        e.preventDefault();
        if (!busy) onClose();
      }}
    >
      {request ? (
        <div className="dialog-body">
          <h2 className="dialog-title">{request.title}</h2>
          <p>{request.body}</p>
          <div className="dialog-actions">
            <button type="button" className="btn" disabled={busy} onClick={onClose}>
              Hủy
            </button>
            <button
              type="button"
              className={`btn ${request.danger ? 'btn-danger' : 'btn-primary'}`}
              disabled={busy}
              onClick={async () => {
                await request.onConfirm();
                onClose();
              }}
            >
              {request.confirmLabel}
            </button>
          </div>
        </div>
      ) : null}
    </dialog>
  );
}
