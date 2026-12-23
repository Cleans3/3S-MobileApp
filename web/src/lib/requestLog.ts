/** The filter form of the request log page, as typed. */
export interface LogFilters {
  memberId: string;
  staffId: string;
  deviceId: string;
  route: string;
  errorCode: string;
  status: string;
  from: string;
  to: string;
}

export const NO_FILTERS: LogFilters = {
  memberId: '',
  staffId: '',
  deviceId: '',
  route: '',
  errorCode: '',
  status: '',
  from: '',
  to: ''
};

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** The query of `GET /api/admin/request-log` for the form, or what is wrong with it. Times are typed in local time. */
export function toLogQuery(filters: LogFilters): { query: URLSearchParams } | { error: string } {
  const query = new URLSearchParams();
  for (const [name, typed] of Object.entries(filters)) {
    const value = typed.trim();
    if (!value) continue;
    if ((name === 'memberId' || name === 'staffId') && !UUID_RE.test(value)) {
      return { error: 'Mã thành viên / nhân viên phải là UUID (bấm vào tên trong bảng để lọc).' };
    }
    if (name === 'status' && !/^\d{3}$/.test(value)) {
      return { error: 'Trạng thái HTTP gồm 3 chữ số, ví dụ 409.' };
    }
    if (name === 'from' || name === 'to') {
      const time = new Date(value);
      if (Number.isNaN(time.getTime())) return { error: 'Thời gian không hợp lệ.' };
      if (name === 'to') time.setSeconds(59, 999); // the whole minute that was picked
      query.set(name, time.toISOString());
    } else {
      query.set(name, name === 'errorCode' ? value.toUpperCase() : value);
    }
  }
  return { query };
}
