import { api } from '../api/client';
import type { CopyItem } from '../api/types';
import { navigateTo } from './router';
import { noFreeCopyReasons, problemText } from './problems';

/**
 * "Tạo phiếu mượn" from a member or a book: checks the known side first. With problems the caller stays on its
 * page and shows them; otherwise the create form opens with that side filled.
 */
export async function openNewTicket(query: { memberId?: string; titleId?: string; copyId?: string }): Promise<string[] | null> {
  const { memberId, copyId } = query;
  if (memberId || copyId) {
    const check = await api.checkTicket(memberId ? { memberId } : { copyId });
    const problems = memberId ? check.member : check.copy;
    if (problems.length > 0) return problems.map(problemText);
  }
  navigateTo('tickets', { new: '1', ...query });
  return null;
}

/** The lines that say why none of a title's copies can be lent; asks for the loans' due dates when some are out. */
export async function whyNoFreeCopy(titleId: string, copies: CopyItem[]): Promise<string[]> {
  const loans = copies.some((c) => c.onLoan) ? await api.deskTickets({ titleId, status: 'BORROWED', size: 50 }) : null;
  return noFreeCopyReasons(copies, loans?.items.map((t) => t.dueAt) ?? []);
}
