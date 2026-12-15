# Bằng chứng FLAG_SECURE (chưa có tài liệu đầy đủ)

Ngày tạo tệp gốc: 2026-11-28 17:22. Môn: security. Sao chép từ thư mục chưa commit của một worktree khác; không có nhánh hay nhật ký nào nhắc tới chúng, nên **không rõ chúng được chụp bằng lệnh nào, trên máy nào, bản dựng nào**. Chưa có số đo đi kèm.

| Tệp | Kích thước | Nhận xét |
|---|---|---|
| `images/flag-secure-control-no-flag.png` | 146.676 byte, PNG 720×1280 | Ảnh màn chào của app (không có dữ liệu cá nhân). Tên tệp gợi ý đây là ảnh đối chứng chụp khi **không** có cờ `FLAG_SECURE`. Đã xem bằng mắt: ảnh chụp được bình thường. |
| `images/flag-secure-screencap-release.png` | **0 byte** | Tệp rỗng, không phải ảnh. Đây là suy luận, **chưa xác nhận**: tên tệp gợi ý một lần chụp màn hình bản release khi `FLAG_SECURE` bật, và khi cửa sổ có cờ này thì lệnh chụp có thể không trả về dữ liệu ảnh nào. Cũng có thể lần chụp đó chỉ hỏng vì lý do khác. Muốn dùng làm bằng chứng thì phải chụp lại và ghi rõ lệnh, máy, bản dựng. |

Hai thư mục `logs/` và `video/` ở nơi gốc đều rỗng nên không được đưa vào (Git không lưu thư mục rỗng).

Tham khảo: `FLAG_SECURE` được đặt ở `MainActivity.onCreate`; `security/standards-check.md` §2.1 ghi biện pháp này **không có test tự động**.
