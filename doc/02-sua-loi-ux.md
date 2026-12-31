# 02 — Phân tích lỗi UX và cách sửa

Tài liệu này ghi lại nguyên nhân gốc của từng lỗi người dùng báo (31/12/2026) và
thay đổi tương ứng trong mã.

## 1. Phông chữ khó đọc

**Nguyên nhân:** `Theme.kt` đặt `Handwritten = FontFamily.Cursive` và
`EditorScreen`/`ListScreen` dùng `FontFamily.Cursive` cho mọi nội dung. Font
cursive của Android không có glyph tiếng Việt tốt, nét nghiêng khó đọc trên nền
đen, cỡ nhỏ (tiêu đề danh sách, preview trang kế, thumbnail).

**Sửa:**
- `Theme.kt`: bỏ `Handwritten`; toàn bộ typography dùng `FontFamily.SansSerif`
  với `FontWeight` rõ ràng.
- `EditorScreen.kt`: thêm danh sách phông cơ bản
  `SansSerif` (mặc định) / `Serif` / `Monospace`, mặc định 17sp, nút cỡ chữ mở
  hộp thoại **Định dạng** (phông chữ, cỡ chữ, in đậm). Nút `T` vẫn bật/tắt đậm
  nhanh.
- `ListScreen.kt`: bỏ mọi `FontFamily.Cursive` (tiêu đề, đếm ghi chú, trạng thái
  trống).
- Editor preview trang kế tiếp dùng phông mặc định.

## 2. Thanh công cụ dưới biến mất khi mở bàn phím

**Nguyên nhân:** Ứng dụng targetSdk 35 → Android 15 áp dụng edge-to-edge bắt
buộc; `MainActivity` không gọi `enableEdgeToEdge()` nhưng nội dung vẫn được vẽ
tràn ra sau thanh hệ thống/bàn phím, và Manifest không có `adjustResize`. Column
cao `fillMaxSize()` không trừ IME nên thanh công cụ bị bàn phím che (hoặc bị đẩy
ra ngoài màn hình).

**Sửa:**
- `MainActivity`: gọi `enableEdgeToEdge(SystemBarStyle.dark, SystemBarStyle.dark)`.
- `AndroidManifest.xml`: thêm `android:windowSoftInputMode="adjustResize"`.
- Root `EditorScreen` và `ListScreen`:
  `Modifier.windowInsetsPadding(WindowInsets.safeDrawing)` — `safeDrawing` gồm
  status bar, navigation bar, display cutout và IME. Khi bàn phím mở, chiều cao
  khả dụng giảm, `Column` tự co, thanh công cụ luôn nằm ngay phía trên bàn phím.

## 3. Ô nhập liệu bị che / không tự cuộn

**Nguyên nhân:** `BasicTextField` được đặt trong `Column` với `weight(1f)` và
`Modifier.fillMaxWidth()` không có `verticalScroll`, không có xử lý con trỏ. Khi
nội dung dài hơn vùng nhìn thấy (nhất là lúc bàn phím mở), con trỏ trôi xuống
dưới và bị che; ứng dụng không cuộn.

**Sửa:** Trang logic cao cố định `18 dòng`; tất cả các trang là các "tờ giấy"
xếp dọc trong `LazyColumn` (vuốt để xem trang trên/dưới, chạm trang để soạn).
`onTextLayout` lưu `TextLayoutResult`;
`LaunchedEffect(field.selection, layoutResult, viewportHeightPx, pageIndex, focusPending, loadedPageId)`:
- nếu trang đang soạn đổi và đang ngoài màn hình → `animateScrollToItem(pageIndex)`;
- lấy dòng của con trỏ: `layout.getLineForOffset(cursor)`;
- `top = info.offset + padding + getLineTop(line)`;
  `bottom = info.offset + padding + getLineBottom(line)` (offset của trang trong
  `LazyListState.layoutInfo.visibleItemsInfo`);
- nếu `bottom + lề 20dp > đáy viewport` → `animateScrollBy(bottom + lề - đáy)`;
- nếu `top - lề < đỉnh viewport` → `animateScrollBy(top - lề - đỉnh)`;
- nếu `focusPending` và trang đang soạn có ID thật → `focusRequester.requestFocus()`
  để bàn phím không đóng khi tự sang trang / chạm trang khác.

Vì `safeDrawing` trừ bàn phím, viewport thay đổi khi bàn phím mở → hiệu ứng chạy
lại và cuộn con trỏ lên trên bàn phím.

## 4. Gõ Enter mãi không sang trang 2

**Nguyên nhân:** Trang chỉ được tạo thủ công bằng nút `+ Trang`; nội dung dài
hơn trang vẫn nằm ở trang 1 và bị cắt (BasicTextField không giới hạn dòng theo
trang).

**Sửa:** Cơ chế paging tự động bằng `TextMeasurer` (xem `01-kien-truc.md`):
- Đo với đúng `TextStyle` và bề rộng nội dung của `BasicTextField`.
- Khi `lineCount > 18`: cắt tại `getLineStart(18)`, phần tràn chuyển sang đầu
  trang kế tiếp (tự `addPage` nếu chưa có), cursor chuyển theo, lưu các trang đổi
  bằng `savePageText`, đồng bộ `detail`, cập nhật chỉ báo `2/2`.
- Dán văn bản dài: vòng lặp cắt liên tiếp, tạo đủ số trang cần thiết.
- Trang đã có nội dung ở kế tiếp: phần tràn được **chèn lên đầu** trang đó.

## 5. Chưa đặt tên được ghi chú

**Nguyên nhân:** Không có API đổi tiêu đề; tiêu đề luôn bị `apply_text` tự động
ghi đè bằng dòng đầu của trang 0 mỗi lần sửa.

**Sửa:**
- Rust: thêm cột `notes.title_manual`, hàm `set_title(note_id, title)`.
  `apply_text` chỉ tự đặt tiêu đề khi `title_manual = 0`. `create_note` với tiêu
  đề khác rỗng đặt `title_manual = 1` (ví dụ ghi chú tạo từ PDF).
- Repository: `setTitle`.
- UI: chạm vào tiêu đề trên thanh trên cùng hoặc menu `...` → **Đổi tên ghi
  chú** mở hộp thoại nhập tên; lưu qua `setTitle`, làm mới `detail`.

## 6. Nút Checklist / Hộp văn bản chèn văn bản rối

**Nguyên nhân:** `insertAtCursor(field, "- [ ] ")` luôn chèn đúng chuỗi đó tại
vị trí con trỏ. Bấm liên tiếp hoặc bấm giữa dòng tạo ra
`- [ ] - [ ] - [ ] ...` lồng nhau (đúng như ảnh chụp). Hộp văn bản chỉ chèn
`"\n\n"`.

**Sửa:**
- `insertChecklist(value)`:
  - Dòng hiện tại trống → thay dòng bằng `- [ ] ` và đặt con trỏ sau dấu.
  - Dòng đã có chữ → chèn `\n- [ ] ` tại con trỏ (hoặc thay vùng chọn), tạo
    dòng checklist mới; không bao giờ chèn marker chồng lên marker cũ.
- `insertNewLine(value)`: chèn một dòng mới hợp lý (không thêm dòng trống thừa
  khi đang đứng ở dòng trống).

## 7. Chỉ báo trang đè lên chữ

**Nguyên nhân:** `Row` chứa `1/1` + `+ Trang` đặt `align(BottomEnd)` phủ trực
tiếp lên vùng soạn thảo; phần xem trước trang kế chiếm 56dp.

**Sửa:** Tách một hàng riêng cao 36dp ngay dưới vùng trang: bên trái là xem
trước trang kế (chạm để chuyển trang), bên phải là `1/2` và nút `+ Trang`. Không
còn chồng chữ. Mỗi trang là một tờ nền `#1C1C1E` bo góc, cách nhau khoảng đen +
nhãn `Trang N`, nên chỗ ngăn cách trang 1 / trang 2 luôn nhìn thấy được.

**Bổ sung (lỗi không vuốt được giữa các trang):** Bản trước chỉ render đúng một
trang đang soạn nên sang trang 2 là mất trang 1 khỏi màn hình, không có gì để
vuốt. Nay mọi trang nằm trong một `LazyColumn` cuộn dọc; vuốt lên/xuống giữa
các trang, chạm trang nào để soạn trang đó.

## 8. Các lỗi "slop" khác đã sửa kèm

| Lỗi | Sửa |
|---|---|
| Mất chữ vừa gõ khi bấm Back trong 600ms debounce | `finishAndBack()` lưu trang hiện tại trước khi đóng; đăng ký `BackHandler` trong EditorScreen; autosave khóa theo `(loadedPageId, field.text)` và lưu đúng snapshot văn bản, tránh ghi đè chéo trang |
| Xóa ghi chú là mất vĩnh viễn | Thêm **Thùng rác** (Rust `list_trash`, `restore_note`, `purge_note`) và hộp thoại trong danh sách để khôi phục hoặc xóa vĩnh viễn (có xác nhận) |
| Nét vẽ nhiều nét bị nhập thành một nét | `strokesFromJson` dùng `org.json.JSONArray` đọc đúng mảng lồng nhau |
| Đính kèm không mở được | Chạm vào ảnh/dòng đính kèm mở bằng `ACTION_VIEW` qua FileProvider (báo lỗi nếu thiếu file) |
| Thông báo lỗi cũ treo mãi | Tự xóa thông báo sau 3s (lỗi sau 5s) |
| Tiêu đề rỗng hiển thị khó hiểu | Vẫn `(Chưa có tiêu đề)` nhưng chạm để đặt tên ngay |
| Toolbar 8 nút có thể tràn màn hình hẹp | Toolbar cuộn ngang, nút gọn |
| Lưu file xuất PDF/DOCX/TXT lỗi rỗng | `launchExport` kiểm tra lỗi, xóa file tạm trong `finally` |
| Ghi chú cũ có trang dài hơn 18 dòng bị cắt khi mở lại | `normalizeOverflowPages()` tự tách phần tràn sang trang sau lần đầu mở ghi chú |
| Sang trang 2 không vuốt lại được trang 1, không thấy ranh giới trang | Tất cả trang xếp dọc trong `LazyColumn` (vuốt qua lại được), tờ giấy nền `#1C1C1E` bo góc + nhãn `Trang N` giữa các trang; chạm trang để soạn |
| Bấm Back khi menu `...`/đính kèm đang mở làm thoát luôn khỏi ghi chú | `BackHandler` đóng lớp phủ/menu/toàn màn hình trước, chỉ thoát khi không còn gì mở |
| API `delete_page` của core chưa được UI dùng | Thêm nút **Xóa** từng trang trong hộp thoại *Sắp xếp trang* (không xóa được trang cuối) |
| Chữ vừa gõ bằng nút Checklist/Hộp văn bản không tự sang trang | Mọi thay đổi văn bản (bàn phím hay thanh công cụ) đều đi qua `applyTextChange` |
