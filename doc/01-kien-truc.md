# 01 — Kiến trúc MalNote

## Tổng quan

```
┌──────────────────────────── Android (Kotlin + Compose) ───────────────────────────┐
│  MainActivity (edge-to-edge, safeDrawing insets)                                   │
│    ├── ListScreen     danh sách ghi chú, tìm kiếm, sắp xếp, thư mục, thùng rác      │
│    └── EditorScreen   soạn thảo đa trang, phông chữ, đính kèm, vẽ tay, xuất file   │
│            │                                                                        │
│            ▼  (mọi lời gọi qua Dispatchers.IO, chỉ DTO nhỏ qua FFI)                 │
│  NoteRepository  ── xuất PDF bằng Android PdfDocument, copy file qua SAF           │
└──────────────────────────────────┬──────────────────────────────────────────────────┘
                     │ UniFFI + JNA (libnote_core.so, arm64-v8a + armeabi-v7a)
┌──────────────────────────────────▼──────────────────────────────────────────────────┐
│  rust/note_core (NoteCore)                                                          │
│    ├── SQLite WAL + FTS5: notes, pages, attachments, folders, tags, note_tags      │
│    ├── Undo/Redo theo note (tối đa 50 bước, lưu trong RAM)                          │
│    ├── Xuất/nhập .mnote (ZIP: manifest.json + note.json + media/…)                  │
│    └── Xuất .docx (ZIP/XML) và .txt                                                 │
└─────────────────────────────────────────────────────────────────────────────────────┘
```

## Lưu trữ

- DB: `filesDir/malnote.db` (WAL, `synchronous=NORMAL`, `cache_size=-2000` ≈ 2 MB,
  `temp_store=MEMORY`, `foreign_keys=ON`).
- Media: file thật trong `filesDir/media/`, DB chỉ giữ `rel_path` (tên file).
  Không có byte ảnh/âm thanh nào đi qua FFI.
- Thumbnail danh sách: vẽ bằng chữ từ `preview_text` (240 ký tự đầu của trang 0),
  không giải mã bitmap khi cuộn danh sách.
- Cột `notes.title_manual`: `0` = tiêu đề tự lấy từ dòng đầu trang 0 (như trước),
  `1` = người dùng đã đặt tên → không bị ghi đè khi sửa nội dung.
  DB cũ được tự động migrate bằng `ALTER TABLE` khi mở.

## Đa trang (paging)

Trang là một "tờ giấy" logic cao cố định `PAGE_LINES = 18` dòng (dòng cao
`1.5 × cỡ chữ`), nền bề mặt bo góc 14dp (đổi theo giao diện sáng/tối). **Tất cả các trang
được xếp dọc trong một `LazyColumn`** (`itemsIndexed` theo `page.id`), giữa hai
trang là khoảng đen + nhãn `Trang N` nên luôn thấy rõ ranh giới. Vuốt dọc để
xem trang trên/dưới; chạm vào trang khác để biến nó thành trang đang soạn
(`switchPage`, `FocusRequester` đưa con trỏ vào). Trang đang soạn render
`BasicTextField`, các trang khác render `Text` cùng `TextStyle` cho đến khi
được chạm. Khi bàn phím mở, viewport co lại, thanh công cụ luôn nằm trên bàn
phím.

Paging dùng `TextMeasurer` (cùng `TextStyle`, cùng bề rộng nội dung với
`BasicTextField`) để đếm số dòng thực tế:

1. Nếu `lineCount <= 18`: chỉ cập nhật `field`.
2. Nếu vượt 18 dòng: cắt tại `layout.getLineStart(18)` → phần đầu ở lại trang
   hiện tại, phần tràn (`overflow`) được chuyển sang đầu trang kế tiếp (nếu chưa
   có trang thì `add_page` tạo trang mới). Cursor di chuyển theo phần tràn.
   Thuật toán lặp để dán văn bản rất dài có thể tạo nhiều trang liên tiếp.
3. Các trang bị thay đổi được lưu qua `save_page_text`, sau đó `get_note` để
   đồng bộ lại ID trang thật. Việc lưu được **xếp hàng tuần tự** (`pendingSplitJob`
   + `splitVersion`): lần tách sau chờ lần trước xong và chỉ trạng thái mới nhất
   mới ghi DB, nên gõ giữ phím/dán dài không tạo trang trùng hay mất chữ.
   Đổi định dạng (cỡ/phông/đậm/căn lề) cũng chạy lại kiểm tra tràn trang.

Nhờ vậy: gõ Enter quá 18 dòng sẽ tự sinh trang 2 (chỉ báo `2/2`), không còn
"mãi ở trang 1"; "+ Trang" vẫn dùng để thêm trang thủ công.

## Giao diện sáng / tối

- `ThemeMode` = `SYSTEM | LIGHT | DARK`, lưu trong SharedPreferences
  (`malnote_settings/theme_mode`), chọn trong menu `...` → **Giao diện** ở cả
  danh sách và soạn thảo.
- `MalColors` giữ palette hiện tại bằng Compose state; đổi giao diện cập nhật
  ngay mọi màn hình/dialog đang mở. Chỉ dùng đen–trắng–xám, đỏ nhạt cho lỗi.
- `MalNoteTheme` đặt màu icon thanh trạng thái/thanh điều hướng theo nền sáng/tối.
- Định dạng ghi chú (`font_size`, `font_family`, `text_align`, `is_bold`) lưu
  trong bảng `notes` (tự migrate cột mới) và đi kèm `note.json` khi xuất `.mnote`.

## Bàn phím / IME / insets

- `enableEdgeToEdge()` + icon thanh hệ thống sáng/tối tự đổi theo giao diện
  (`WindowCompat.getInsetsController`).
- `android:windowSoftInputMode="adjustResize"` trong Manifest.
- Root mỗi màn hình dùng `Modifier.windowInsetsPadding(WindowInsets.safeDrawing)`
  — `safeDrawing` gồm status bar + navigation bar + bàn phím (IME). Khi bàn phím
  mở, Column co lại: thanh công cụ dưới luôn nằm ngay trên bàn phím.
- Editor tự cuộn: `onTextLayout` cho `TextLayoutResult`, `LaunchedEffect` theo
  dõi cursor + chiều cao viewport, lấy offset của trang đang soạn trong
  `LazyListState.layoutInfo`, tính `getLineTop/getLineBottom` của dòng chứa
  cursor và `animateScrollBy` khi cursor vượt ngưỡng (lề 20dp). Khi trang đang
  soạn đổi (tự sang trang, chạm trang khác, `+ Trang`, hoàn tác) mà đang ngoài
  màn hình thì `animateScrollToItem(pageIndex)` đưa trang đó vào view.

## Phông chữ

- Bỏ hoàn toàn `FontFamily.Cursive` (chữ viết tay khó đọc, dấu tiếng Việt kém).
- Mặc định `FontFamily.SansSerif` (Roboto hệ thống), có chọn thêm
  `Serif` và `Monospace` — cả ba dùng font hệ thống nên hỗ trợ tiếng Việt đầy đủ,
  không cần đóng gói file font (APK nhẹ).
- Hộp thoại định dạng: phông chữ, cỡ chữ (13/15/17/20/24), in đậm.

## Xuất / nhập file

| Định dạng | Nơi tạo | Nội dung |
|---|---|---|
| `.mnote` | Rust `export_mnote` | Đầy đủ trang, nét vẽ JSON, đính kèm, tag |
| `.docx` | Rust `export_docx` | Tiêu đề + từng trang (ngắt trang Word) + danh sách đính kèm |
| `.txt` | Rust `export_text` | Văn bản thuần (cũng dùng cho nút Chia sẻ) |
| `.pdf` | Android `PdfDocument` | Vẽ từng trang A4, font hệ thống hỗ trợ tiếng Việt |

Nhập: `.mnote` (menu `...` → Nhập file .mnote) và PDF (tạo ghi chú mới có tiêu
đề theo tên file + đính kèm PDF).

## Quyền

- `CAMERA`, `RECORD_AUDIO`: xin lúc dùng; ảnh dùng Photo Picker (không cần quyền),
  PDF/âm thanh và lưu file dùng SAF (không cần quyền bộ nhớ).
