# Ghi chú cho người làm backend: API tải danh mục (đã làm 2026-12-15)

Ngày ghi: 2026-11-28, cập nhật 2026-12-15. Nguồn: quyết định ở `optimization/ui-ux-plan-5d.md` §7.

**Đã làm.** Hợp đồng nằm ở `server/API.md` (mục "Catalog snapshot"), server ở `server/.../catalog/CatalogSnapshotController.java` và migration `V8__catalog_version.sql`, app ở `android/.../catalog/`. Cách làm và số đo: `optimization/offline-search.md`.

## Vì sao cần

Màn **Tìm khi không có mạng** và **Gợi ý** dùng danh mục sách trên máy. Trước đây app chỉ tìm được qua server (`GET /api/titles?q=...`, tối đa 50 cuốn mỗi trang), nên:
- không tìm được khi mất mạng;
- Gợi ý phải gọi `GET /api/titles/{id}` và tìm vài lần mới có ứng viên (server giới hạn 20 request mỗi phút), nên chậm và chỉ thấy vài chục cuốn.

Mục tiêu đã chốt cho phía app: tìm offline trong 100k sách dưới 50 ms (xem `CLAUDE.md`). Số bản còn lấy từ server khi có mạng.

## Những gì đã chốt

1. **Hình dạng API.** `GET /api/catalog?after=<titleId>&size=` trả từng khối xếp theo id, tối đa 5000 cuốn. `ETag` là phiên bản; server trả 304 khi `If-None-Match` khớp, và nén gzip khi client nhận. Bản sao gồm các trường của `TitleSummary` **trừ `copiesAvailable`**.
2. **Chưa có `since` và xóa mềm.** Hiện chưa có chỗ sửa danh mục, nên khi phiên bản đổi (thêm, sửa hoặc xóa một đầu sách) app tải lại toàn bộ. Thêm `since` khi chức năng sửa danh mục có.
3. **Ai được gọi.** Công khai, như `GET /api/titles`: cùng dữ liệu nhưng không có số bản còn. App gọi không kèm token, nên việc tải không gắn với người đang đăng nhập.
4. **Migration V8.** Thêm cột `updated_at` và trigger cập nhật nó, cộng một chỉ mục. Server chưa có `search_text` hay `pg_trgm`: tìm không dấu hiện chỉ có ở app.
5. **Quy tắc không dấu.** `Fold` ở app: bỏ dấu, `đ` thành `d`, chữ thường. Kiểm thử ở `FoldTest`, có `đ`/`Đ`, `ư`, `ơ` và dấu tổ hợp. Nếu sau này server cũng tìm không dấu, server phải dùng đúng quy tắc này và chạy cùng các ca kiểm thử.
6. **Dung lượng.** File DB trên máy là 26 MB cho 100k sách (đã đo). Dung lượng tải nén chưa đo.
