# Đoạn code của từng kịch bản demo (A và B)

Ngày 28/11/2026 · Dùng kèm `README.md` khi trình bày slide 16 và khi bị hỏi "tối ưu ở dòng nào".

Mỗi kịch bản chạy cùng một ứng dụng thí nghiệm `android/optlab`. `MainActivity.kt` chọn màn hình theo `--es factor P09c --es variant A|B`. **A** là code lấy nguyên từ bản nháp đầu do trợ lý AI viết (thư mục `corpus/`), **B** là bản đã tối ưu của cùng màn hình. Dưới đây chỉ dẫn đúng dòng khác nhau giữa A và B. Đường dẫn tính từ `android/optlab/src/main/kotlin/shelftap/optlab/`.

Màn hình nào dùng A hay B được chọn ở `ui/CorpusScreens.kt` (P08, P06, P01, P09, P03+P04) và `ui/SearchScreen.kt:50` (P13).

## p09: danh sách dài dựng toàn bộ → LazyColumn

| | Tệp | Dòng |
|---|---|---|
| A | `corpus/p09/BookDetailSheet.kt` | 51–57: `Column(... .verticalScroll(rememberScrollState()))`; 277: `pastLoans.forEach { ... }` dựng đủ 2.000 lượt mượn ngay khi mở |
| B | `corpus/p09/BookDetailSheetLazy.kt` | 55: `LazyColumn(...)`; 285: `items(pastLoans, key = { it.id }) { ... }` chỉ dựng phần đang hiện |
| Chọn | `ui/CorpusScreens.kt:158` | `if (variantA) BookDetailSheet(...) else BookDetailSheetLazy(...)` |

```kotlin
// A: mọi mục được dựng và đo, dù chỉ khoảng 30 mục hiện trên màn hình
Column(Modifier.verticalScroll(rememberScrollState())) {
    pastLoans.forEach { pastLoan -> /* 2.000 lần */ }
}
// B: chỉ dựng mục đang hiện, có key để giữ trạng thái khi cuộn
LazyColumn {
    items(pastLoans, key = { it.id }) { pastLoan -> /* ... */ }
}
```

## p08: hiệu ứng trang trí trên thẻ sách → khối bìa phẳng

| | Tệp | Dòng |
|---|---|---|
| A | `corpus/p08/BookCover.kt` | 55–57: `.shadow(elevation = 5.dp hoặc 10.dp, ...)`; 74 và 148–149: bìa vẽ bằng `Canvas` (`ProceduralCoverCanvas`); 214–215: `drawRect(brush = Brush.horizontalGradient(...))` cho bóng gáy sách. Thẻ bọc ngoài ở `corpus/p08/BookCard.kt:43–49` |
| B | `corpus/p08/BookCardFlat.kt` | 51–56: một `Box(... .background(màu bìa))`, không bóng, không gradient, không Canvas |
| Chọn | `ui/CorpusScreens.kt:80` | `if (variantA) BookCard(b, ...) else BookCardFlat(b, ...)` |

```kotlin
// A: mỗi ô trong lưới có bóng 5 dp, vẽ Canvas và một lớp gradient
Box(Modifier.shadow(elevation = 5.dp, shape).clip(shape)) { ProceduralCoverCanvas(...) }
drawRect(brush = Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.45f), ...)))
// B: một khối màu phẳng
Box(Modifier.fillMaxWidth().aspectRatio(0.68f).background(palette.first))
```

## p06: ảnh bìa giải mã nguyên kích thước → giải mã vừa ô

| | Tệp | Dòng |
|---|---|---|
| A | `corpus/p06/CoverBitmap.kt` | 40: `BitmapFactory.decodeStream(URL(url).openStream())`, giải mã nguyên 1500×2250 điểm ảnh, không `inSampleSize` |
| B | `ui/CorpusScreens.kt` | 116–129: `CoverCoil`, dùng Coil `AsyncImage` trong ô `CorpusCoverSlot = Modifier.size(150.dp, 210.dp)` (dòng 91). Coil đọc kích thước ô và giải mã ảnh vừa ô |
| Chọn | `ui/CorpusScreens.kt:103` | `if (variantA) CoverBitmap(...) else CoverCoil(path)` |

```kotlin
// A: mỗi ảnh tốn khoảng 1500 × 2250 × 4 byte ≈ 13,5 MB trong bộ nhớ
BitmapFactory.decodeStream(URL(url).openStream())
// B: Coil giải mã theo kích thước ô 150×210 dp
AsyncImage(request, contentDescription = null, modifier = Modifier.size(150.dp, 210.dp), contentScale = ContentScale.Crop)
```

## p13: tìm kiếm LIKE trên 100.000 đầu sách → chỉ mục FTS4

| | Tệp | Dòng |
|---|---|---|
| A | `corpus/p13/TitleSearch.kt` | 27–29: `SELECT * FROM titles WHERE searchText LIKE '%' \|\| ? \|\| '%' ...`; quét cả bảng ở mỗi phím |
| B | `data/BookDb.kt` | 80: `CREATE VIRTUAL TABLE book_fts USING fts4(content="book", title, author, tokenize=unicode61, prefix="2,3")`; 12–17: `search()` dùng `WHERE book_fts MATCH ?` với tiền tố `từ*` |
| Chọn | `ui/SearchScreen.kt:50` | `if (variantA) SearchC() else SearchB(corpusPair = true)` |

```sql
-- A: LIKE '%...%' không dùng được chỉ mục, nên đọc lại 100.000 dòng ở mỗi phím
SELECT * FROM titles WHERE searchText LIKE '%' || ? || '%' ESCAPE '!' ORDER BY title COLLATE NOCASE, id
-- B: chỉ mục toàn văn, tìm theo tiền tố của từng từ
CREATE VIRTUAL TABLE book_fts USING fts4(content="book", title, author, tokenize=unicode61, prefix="2,3");
SELECT ... FROM book_fts f JOIN book b ON b.id = f.docid WHERE book_fts MATCH 'silent* river*' LIMIT ?
```

## p10: bản build không bật R8 → bật R8

| | Tệp | Dòng |
|---|---|---|
| A | `android/optlab/build.gradle.kts` | 28–32: build type `noR8`: `isMinifyEnabled = false`, `isShrinkResources = false`, gói `shelftap.optlab.nor8` |
| B | `android/optlab/build.gradle.kts` | 21–23: `release { isMinifyEnabled = true; isShrinkResources = true }` |

Cùng một mã nguồn, chỉ khác cấu hình build. Kịch bản này chỉ có số (dung lượng APK, thời gian khởi động), không có gì để xem trên màn hình.

## p01: mục danh sách không có key (kết quả: không đo được chi phí)

| | Tệp | Dòng |
|---|---|---|
| A | `corpus/p01/HistoryList.kt` | 32: `items(items) { ... }` |
| B | `corpus/p01/HistoryList.kt` | 46: `items(items, key = { it.titleId }, contentType = { "history" }) { ... }` |

Dùng để nói: không phải điều gì sách vở bảo sai cũng tốn chi phí đo được.

## p0304: tham số không ổn định và tính toán trong composition (kết quả: không đo được chi phí)

| | Tệp | Dòng |
|---|---|---|
| A | `corpus/p09/BookDetailSheet.kt` | 47–49: `DateTimeFormatter.ofPattern(...)` và hai lần `filter` chạy lại ở mỗi lần recompose; tham số là `List<Loan>` (không ổn định) |
| B | `corpus/p09/BookDetailSheetStable.kt` | 48–50: cùng ba dòng nhưng bọc `remember`; tham số `LoanList` có `@Immutable` (`corpus/p09/Shims.kt:64–66`) nên danh sách bằng nội dung thì bỏ qua recompose |
| Chọn | `ui/CorpusScreens.kt:167–179` | trạng thái cha tăng 10 lần mỗi giây và đưa một danh sách mới cùng nội dung |

```kotlin
// A
val dateFormatter = DateTimeFormatter.ofPattern("MMM dd, yyyy")
val pastLoans = loansForBook.filter { it.isReturned }
// B
val dateFormatter = remember { DateTimeFormatter.ofPattern("MMM dd, yyyy") }
val pastLoans = remember(loansForBook) { loansForBook.items.filter { it.isReturned } }
```

## Chạy thử trên máy này (28/11/2026, một máy ảo, `--single`)

Số trực tiếp, chỉ để minh họa; cột cuối là số của nghiên cứu.

| Kịch bản | Chỉ số | A chưa tối ưu | B đã tối ưu | Nghiên cứu A → B |
|---|---|---|---|---|
| p09 | số mục đã dựng | 2.000 | 56 | 2000 → 31 |
| p09 | tỷ lệ khung hình trễ | 100,0% | 1,4% | 90% → 1,3% |
| p09 | mức dùng RAM (RSS anon) | 222 MB | 44 MB | 243 → 43 MB |
| p13 | truy vấn chậm nhất | 329 ms (lần 1), 84 ms (lần 2) | 21 ms, 12 ms | 96,63 → 37 ms |
| p06 | dung lượng ảnh đã giải mã | 338 MB | 10 MB | 203 → 6,2 MB |
| p06 | mức dùng RAM (RSS anon) | 168 MB | 61 MB | 180 → 60 MB |
| p10 | dung lượng APK | 24,7 MB | 2,4 MB | 24,7 → 2,4 MB |
| p10 | thời gian khởi động (TTID) | 652 ms | 551 ms | 505,6 → 461,6 ms |
| p08 | tỷ lệ khung hình trễ | 15,5% | 1,4% | 70,52% → 48,65% |
| p08 | thời gian xử lý khung hình (p90) | 20 ms | 8 ms | 62,87 → 49,07 ms |
| p01 | số mục đã dựng | 48 | 48 | 28 → 28 |
| p0304 | thời gian xử lý khung hình (p90) | 16 ms | 17 ms | 11,56 → 9,80 ms |

- **p13:** lần chạy đầu A chậm hơn hẳn (329 ms) rồi về 84 ms ở lần sau. Trước giờ trình bày nên chạy `run p13` một lần cho nóng.
- **p08:** trên máy này B đã dưới 16,7 ms, khác với câu trong `README.md` ("B vẫn chưa đạt 60 khung hình mỗi giây trên máy ảo này"). Khi trình bày trên máy này, đọc số của nghiên cứu thay cho câu đó.

## Ghi chú khi trình bày

- Số của nghiên cứu (`e2-bench/REPORT.md`) là số tham chiếu. Số chạy trực tiếp chỉ để minh họa, như `README.md` đã ghi.
- Không sửa code trong `android/optlab`: số của nghiên cứu được đo trên đúng code này (`AGENT-BRIEF.md`, mục "What not to change").
- Số dòng ở trên lấy từ `main` ngày 28/11/2026. Nếu ai đó sửa các tệp này, số dòng có thể lệch.
