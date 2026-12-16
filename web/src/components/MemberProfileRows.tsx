import type { MemberDetail } from '../api/types';
import { formatDate, orDash } from '../lib/format';

/** Date of birth, CCCD and phone rows of the member detail; a self-registered member has none of them yet. */
export function MemberProfileRows({ detail }: { detail: Pick<MemberDetail, 'dateOfBirth' | 'cccd' | 'phone'> }) {
  return (
    <>
      <dt>Ngày sinh</dt>
      <dd className="tabular">{detail.dateOfBirth ? formatDate(detail.dateOfBirth) : '—'}</dd>
      <dt>CCCD</dt>
      <dd className="mono">{orDash(detail.cccd)}</dd>
      <dt>Số điện thoại</dt>
      <dd className="tabular">{orDash(detail.phone)}</dd>
    </>
  );
}

export function IdentityBadge({ verified }: { verified: boolean }) {
  return verified ? null : <span className="badge badge-warn">Chưa xác minh danh tính</span>;
}
