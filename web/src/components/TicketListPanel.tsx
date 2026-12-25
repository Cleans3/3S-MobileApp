import { api } from '../api/client';
import type { Ticket, TicketFilter } from '../api/types';
import { formatDate, formatDateTime, overdueNote } from '../lib/format';
import { navigateTo } from '../lib/router';
import { useLive } from '../lib/useLive';
import { DataTable, ListPanel } from './SplitView';

interface TicketListPanelProps {
  title: string;
  /** Whose tickets: a member's rows name the book, a title's rows name the member. */
  of: { memberId: string } | { titleId: string };
  statuses: TicketFilter[];
  highlightId: string | null;
  empty: string;
  /** The tickets page selects in place; other pages go there. */
  onOpen?: (ticketId: string) => void;
}

export function ticketDates(t: Ticket): string {
  switch (t.status) {
    case 'BORROWED':
      return `Hạn trả ${formatDate(t.dueAt)}`;
    case 'READY':
      return `Giữ đến ${formatDateTime(t.holdUntil)}`;
    case 'WAITING':
      return `Chờ từ ${formatDate(t.createdAt)}`;
    case 'RETURNED':
      return `Trả ngày ${formatDate(t.returnedAt)}`;
    default:
      return `Tạo ngày ${formatDate(t.createdAt)}`;
  }
}

const openOnTicketsPage = (ticketId: string) => navigateTo('tickets', { ticketId });

export function TicketListPanel({ title, of, statuses, highlightId, empty, onOpen = openOnTicketsPage }: TicketListPanelProps) {
  const ofMember = 'memberId' in of;
  const live = useLive(`tickets|${ofMember ? of.memberId : of.titleId}|${statuses.join()}`, () =>
    Promise.all(statuses.map((status) => api.deskTickets({ ...of, status, size: 50 })))
  );
  return (
    <ListPanel title={title} live={live}>
      {(pages) => {
        const tickets = pages.flatMap((p) => p.items);
        const hidden = pages.reduce((sum, p) => sum + p.total, 0) - tickets.length;
        return (
          <>
            <DataTable head={['Phiếu', ofMember ? 'Sách' : 'Thành viên', 'Mã vạch', 'Thời hạn']} empty={empty}>
              {tickets.map((t) => (
                <tr key={t.ticketId} className={t.ticketId === highlightId ? 'highlight' : undefined}>
                  <td>
                    <button type="button" className="btn-link mono" onClick={() => onOpen(t.ticketId)}>
                      {t.code}
                    </button>
                    {t.ticketId === highlightId ? <span className="sr-only"> (khớp tìm kiếm)</span> : null}
                  </td>
                  <td>{ofMember ? t.title : t.memberName}</td>
                  <td className="mono">{t.barcode ?? '—'}</td>
                  <td className="tabular">
                    {ticketDates(t)}
                    {overdueNote(t) ? <div className="overdue-note text-danger">{overdueNote(t)}</div> : null}
                  </td>
                </tr>
              ))}
            </DataTable>
            {hidden > 0 ? <p className="muted">Còn {hidden} phiếu nữa chưa hiện.</p> : null}
          </>
        );
      }}
    </ListPanel>
  );
}
