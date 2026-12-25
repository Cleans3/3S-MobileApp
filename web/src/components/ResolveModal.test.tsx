import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import type { Ticket } from '../api/types';
import { chargeToSend, initialDraft, ResolveModal, shownAmount } from './ResolveModal';

const charges = { lostVnd: 150000, majorVnd: 150000, minorVnd: 45000 };

function borrowed(over: Partial<Ticket> = {}): Ticket {
  return {
    ticketId: '00000000-0000-4000-8000-000000000001',
    code: 'T-0001',
    status: 'BORROWED',
    source: 'DESK',
    createdAt: '2026-11-01T08:00:00Z',
    memberId: '00000000-0000-4000-8000-000000000002',
    memberName: 'Nguyễn Văn A',
    titleId: '00000000-0000-4000-8000-000000000003',
    title: 'Effective Java',
    coverUrl: null,
    copyId: '00000000-0000-4000-8000-000000000004',
    barcode: 'B0001',
    shelf: null,
    reservationId: null,
    loanId: '00000000-0000-4000-8000-000000000005',
    fromShelf: false,
    holdUntil: null,
    outAt: '2026-11-01T08:00:00Z',
    dueAt: '2026-11-15T08:00:00Z',
    returnedAt: null,
    renewals: 0,
    overdueDays: 0,
    fineDueVnd: 0,
    report: null,
    charges,
    ...over
  };
}

const lostReport = { kind: 'LOST' as const, source: 'MEMBER' as const, reportedAt: '2026-12-20T08:00:00Z' };

describe('resolve modal', () => {
  it('preselects the outcome from the report and prefills its suggested amount', () => {
    expect(initialDraft(borrowed({ report: lostReport })).outcome).toBe('LOST');
    expect(initialDraft(borrowed({ report: { ...lostReport, kind: 'DAMAGED' } })).outcome).toBe('DAMAGED_MINOR');
    expect(initialDraft(borrowed()).outcome).toBeNull();

    const html = renderToStaticMarkup(<ResolveModal ticket={borrowed({ report: lostReport })} onDone={() => {}} onClose={() => {}} />);
    expect(html).toMatch(/checked="" value="LOST"/);
    expect(html).toContain('value="150000"');
    expect(html).toContain('Không có vấn đề');
    expect(html).toContain('bản sao ghi là mất, thu 150.000');
  });

  it('offers no dismiss without a report and nothing to confirm until an outcome is picked', () => {
    const html = renderToStaticMarkup(<ResolveModal ticket={borrowed()} onDone={() => {}} onClose={() => {}} />);
    expect(html).not.toContain('Không có vấn đề');
    expect(html).not.toContain('checked');
    expect(html).toMatch(/<button type="submit"[^>]*disabled=""/);
  });

  it('keeps an edited amount when the 20 s refresh brings a new ticket, and follows the suggestion while untouched', () => {
    const untouched = initialDraft(borrowed({ report: lostReport }));
    const edited = { ...untouched, amount: '90000' };
    const refreshed = borrowed({ report: lostReport, charges: { lostVnd: 200000, majorVnd: 200000, minorVnd: 60000 } });

    expect(shownAmount(edited, refreshed)).toBe('90000');
    expect(chargeToSend(edited)).toBe(90000);
    expect(shownAmount(untouched, refreshed)).toBe('200000');
    expect(chargeToSend(untouched)).toBeUndefined();
  });

  it('sends 0 as no charge and refuses text that is no amount', () => {
    expect(chargeToSend({ outcome: 'DAMAGED_MAJOR', amount: '0' })).toBe(0);
    expect(chargeToSend({ outcome: 'DAMAGED_MAJOR', amount: '12a' })).toBeNull();
    expect(chargeToSend({ outcome: 'DAMAGED_MAJOR', amount: '10.000.001' })).toBeNull();
    expect(chargeToSend({ outcome: 'DISMISS', amount: '5000' })).toBeUndefined();
  });
});
