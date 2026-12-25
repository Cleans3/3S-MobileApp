import { api } from '../api/client';
import { navigateTo } from './router';
import { problemText } from './problems';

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
