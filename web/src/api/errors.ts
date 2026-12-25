export const CLIENT_ERRORS = {
  NETWORK_ERROR: 'NETWORK_ERROR',
  TIMEOUT: 'TIMEOUT',
  NOT_LOGGED_IN: 'NOT_LOGGED_IN',
  SERVER_ERROR: 'SERVER_ERROR',
  UNEXPECTED_RESPONSE: 'UNEXPECTED_RESPONSE',
  STEP_UP_CANCELLED: 'STEP_UP_CANCELLED'
} as const;

const MESSAGES: Record<string, string> = {
  VALIDATION_FAILED: 'Dữ liệu không hợp lệ hoặc đã được đăng ký. Vui lòng kiểm tra lại.',
  INVALID_CREDENTIALS: 'Tên đăng nhập hoặc mật khẩu không đúng.',
  ACCOUNT_LOCKED: 'Đăng nhập sai quá nhiều lần. Vui lòng thử lại sau ít phút.',
  TOKEN_INVALID: 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.',
  TOKEN_REUSED: 'Phiên đăng nhập đã bị thu hồi vì lý do an toàn. Vui lòng đăng nhập lại.',
  PASSWORD_CHANGE_REQUIRED: 'Tài khoản phải đổi mật khẩu trước khi tiếp tục.',
  STEP_UP_REQUIRED: 'Thao tác này cần xác thực lại mật khẩu.',
  STEP_UP_CANCELLED: 'Đã hủy xác thực lại mật khẩu.',
  KEY_ALREADY_REGISTERED: 'Thẻ này đã được đăng ký một khóa công khai khác.',
  FORBIDDEN: 'Bạn không có quyền thực hiện thao tác này.',
  NOT_FOUND: 'Không tìm thấy dữ liệu yêu cầu.',
  CARD_NOT_ACTIVE: 'Thẻ không còn hiệu lực (đã khóa, báo mất hoặc thu hồi).',
  CARD_AUTH_FAILED: 'Xác thực thẻ thất bại.',
  CHALLENGE_EXPIRED: 'Phiên xác thực thẻ đã hết hạn. Vui lòng thử lại.',
  COPY_NOT_AVAILABLE: 'Bản sách này không sẵn sàng để mượn.',
  ALREADY_BORROWED_BY_YOU: 'Thành viên đã mượn bản sách này rồi.',
  LOAN_LIMIT_REACHED: 'Thành viên đã mượn đủ số sách tối đa.',
  UNPAID_FINE: 'Thành viên còn tiền phạt chưa trả, vui lòng thanh toán tại quầy.',
  OVERDUE_LOAN: 'Thành viên đang giữ sách quá hạn: trả sách đó trước rồi mới mượn tiếp.',
  RENEWAL_NOT_ALLOWED: 'Không thể gia hạn lượt mượn này.',
  RESERVED_BY_OTHER: 'Bản sách đang được giữ cho người đặt trước khác.',
  ALREADY_RESERVED: 'Thành viên đã đặt trước hoặc đang mượn đầu sách này.',
  COPY_TAKEN: 'Vừa có người đặt trước cuốn sách này.',
  HOLD_LIMIT_REACHED: 'Thành viên đã giữ đủ số sách cho phép (tối đa 5 cuốn).',
  ACCOUNT_HAS_OPEN_ITEMS: 'Tài khoản còn sách đang mượn, tiền phạt hoặc số dư ví.',
  IDENTITY_NOT_VERIFIED: 'Chưa xác minh danh tính: đối chiếu CCCD rồi lưu lại hồ sơ.',
  MEMBERSHIP_FEE_DUE: 'Phí thường niên đã đến hạn, vui lòng nạp tiền để tiếp tục mượn sách.',
  INSUFFICIENT_BALANCE: 'Số dư ví không đủ.',
  CONFLICT: 'Thao tác trùng hoặc xung đột với dữ liệu hiện có (đã tồn tại, đã xử lý trước đó hoặc đang được dùng).',
  PASSWORD_TOO_WEAK: 'Mật khẩu quá yếu hoặc quá phổ biến. Vui lòng chọn mật khẩu khác.',
  RATE_LIMITED: 'Quá nhiều yêu cầu. Vui lòng đợi một lát rồi thử lại.',
  NETWORK_ERROR: 'Không kết nối được tới máy chủ. Vui lòng kiểm tra mạng và thử lại.',
  TIMEOUT: 'Máy chủ không phản hồi kịp. Vui lòng thử lại.',
  NOT_LOGGED_IN: 'Bạn chưa đăng nhập. Vui lòng đăng nhập.',
  SERVER_ERROR: 'Máy chủ đang gặp sự cố. Vui lòng thử lại sau.',
  UNEXPECTED_RESPONSE: 'Máy chủ trả về dữ liệu không hợp lệ.'
};

const GENERIC_MESSAGE = 'Đã có lỗi xảy ra. Vui lòng thử lại.';
const CODE_PATTERN = /^[A-Z0-9_]{1,40}$/;

export function messageForErrorCode(code: string | null | undefined): string {
  if (!code) return GENERIC_MESSAGE;
  return MESSAGES[code] ?? GENERIC_MESSAGE;
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string) {
    super(messageForErrorCode(code));
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
  }
}

export function fallbackCodeForStatus(status: number): string {
  if (status >= 500) return CLIENT_ERRORS.SERVER_ERROR;
  switch (status) {
    case 400:
      return 'VALIDATION_FAILED';
    case 401:
      return 'TOKEN_INVALID';
    case 403:
      return 'FORBIDDEN';
    case 404:
      return 'NOT_FOUND';
    case 409:
      return 'CONFLICT';
    case 423:
      return 'ACCOUNT_LOCKED';
    case 429:
      return 'RATE_LIMITED';
    default:
      return CLIENT_ERRORS.UNEXPECTED_RESPONSE;
  }
}

export async function parseApiError(response: Response): Promise<ApiError> {
  if (response.status >= 500) {
    return new ApiError(response.status, CLIENT_ERRORS.SERVER_ERROR);
  }
  let code: string | null = null;
  try {
    const raw = await response.text();
    if (raw) {
      const parsed: unknown = JSON.parse(raw);
      if (parsed && typeof parsed === 'object' && 'code' in parsed) {
        const candidate = (parsed as { code?: unknown }).code;
        if (typeof candidate === 'string' && CODE_PATTERN.test(candidate)) {
          code = candidate;
        }
      }
    }
  } catch {
    // non-JSON body falls back to HTTP status mapping
  }
  return new ApiError(response.status, code ?? fallbackCodeForStatus(response.status));
}

export function toUserErrorMessage(err: unknown): string {
  if (err instanceof ApiError) return err.message;
  if (err instanceof Error && err.message) return err.message;
  return GENERIC_MESSAGE;
}
