# 03 — Kiểm thử, quy trình build và giới hạn đã biết

## Kiểm thử tự động (GitHub Actions)

Mỗi push lên `main` chạy workflow `MalNote CI`:

1. **Rust core tests** — `cargo test --manifest-path rust/note_core/Cargo.toml`
   - CRUD ghi chú, FTS5 tiếng Việt, undo/redo, thêm/xóa/sắp xếp trang.
   - Xuất/nhập `.mnote` roundtrip.
   - Xuất `.docx` (kiểm tra `word/document.xml` có nội dung).
   - `set_title`: đặt tên thủ công không bị ghi đè khi sửa trang 0; xóa tên về
     rỗng thì tự lấy lại dòng đầu.
   - Thùng rác: `list_trash` → `restore_note` → ghi chú trở lại danh sách;
     `purge_note` xóa hẳn khỏi DB và xóa file media.
2. **Android build** — build `libnote_core.so` arm64-v8a, sinh binding UniFFI
   Kotlin, `./gradlew :app:assembleDebug`.
3. Artifact: `malnote-debug-apk` và `malnote-source-zip`.

> Không chạy cargo/gradle trên máy local (xem `AGENTS.md`).

## Checklist kiểm thử tay trên máy thật

### Phông chữ
- [ ] Mở ghi chú: chữ hiển thị phông nét đều, đọc rõ tiếng Việt có dấu.
- [ ] Bấm nút cỡ chữ (ví dụ `17 ▾`) → hộp thoại Định dạng: đổi Sans / Serif /
      Mono, cỡ 13–24, in đậm; nội dung đổi ngay và không mất chữ.
- [ ] Danh sách ghi chú: tiêu đề, "N ghi chú", trạng thái trống đều là phông nét đều.

### Bàn phím & cuộn
- [ ] Chạm vào vùng soạn thảo: bàn phím mở, **thanh công cụ dưới vẫn hiển thị
      ngay phía trên bàn phím**.
- [ ] Gõ nhiều dòng đến khi con trỏ gần đáy vùng nhìn thấy: trang tự cuộn để
      dòng đang gõ luôn nằm trên bàn phím; khi xóa lên trên, con trỏ vẫn được
      cuộn theo.
- [ ] Đóng bàn phím: trang trở lại kích thước đầy đủ, không nhảy loạn.

### Đa trang
- [ ] Ghi chú mới: gõ Enter liên tục quá 18 dòng → tự chuyển sang trang 2, chỉ
      báo `2/2`, chữ tiếp tục vào trang 2.
- [ ] Dán một đoạn văn rất dài → tự chia thành nhiều trang, không mất chữ.
- [ ] `+ Trang` vẫn tạo trang mới thủ công; xem trước trang kế bên trái hàng
      chỉ báo chạm được để chuyển trang.
- [ ] Thấy rõ 2 tờ giấy cách nhau: nền `#1C1C1E` bo góc, khoảng đen và nhãn
      `Trang 1` / `Trang 2`.
- [ ] Ở trang 2 **vuốt xuống** thấy lại trang 1, **vuốt lên** về trang 2; chạm
      trang 1 để soạn tiếp (bàn phím mở, con trỏ vào trang 1).
- [ ] Chỉ báo `1/2` không đè lên chữ.
- [ ] Menu `...` → Sắp xếp trang: đổi thứ tự và xóa trang (trang cuối cùng
      không xóa được, báo lỗi rõ ràng).
- [ ] Ghi chú cũ có trang dài hơn 18 dòng: mở lại tự tách sang trang sau,
      không mất chữ.

### Đổi tên
- [ ] Chạm tiêu đề trên thanh trên → hộp thoại Đổi tên → nhập tên → Lưu; tiêu
      đề đổi ngay, quay lại danh sách thấy tên mới.
- [ ] Sau khi đổi tên, sửa nội dung trang 0 → tiêu đề đã đặt **không** bị ghi đè.
- [ ] Menu `...` cũng có mục "Đổi tên ghi chú".

### Checklist / Hộp văn bản
- [ ] Bấm Checklist nhiều lần: mỗi lần chỉ tạo một dòng `- [ ] ` mới, không sinh
      `- [ ] - [ ] - [ ]`.
- [ ] Bấm Checklist trên dòng trống: điền `- [ ] ` vào dòng đó, con trỏ sau dấu.
- [ ] Bấm Hộp văn bản: chèn một dòng mới, không thêm 2 dòng trống.

### Khác
- [ ] Gõ chữ rồi bấm Back ngay: quay lại danh sách, mở lại vẫn còn chữ vừa gõ.
- [ ] Xóa ghi chú → menu `...` danh sách → Thùng rác → Khôi phục được; Xóa
      vĩnh viễn hỏi xác nhận.
- [ ] Đính kèm ảnh/PDF/âm thanh: chạm vào mở được bằng ứng dụng ngoài.
- [ ] Xuất `.mnote`, `.pdf`, `.docx`, `.txt` đều mở/đọc được; PDF/Word có tiếng
      Việt đúng dấu.
- [ ] Vẽ tay 2 nét trở lên, chuyển trang qua lại: cả 2 nét còn nguyên.

## Giới hạn đã biết (trung thực)

- **Nét vẽ tay** lưu đầy đủ trong DB và `.mnote` (JSON), chưa render vào PDF /
  Word / TXT vì không có bộ raster hoá nét vẽ trong core; `.mnote` là định dạng
  giữ trọn vẹn.
- **Định dạng trình bày** (phông, cỡ, đậm, căn lề) hiện là trạng thái của màn
  soạn thảo, chưa lưu theo từng ghi chú/đoạn vào DB; mở lại ghi chú dùng mặc
  định (Sans 17sp). Nội dung chữ không mất.
- **PDF xuất** dùng font hệ thống của Android, vẽ từng trang nên chữ tiếng Việt
  đúng dấu; không nhúng đính kèm dạng ảnh (chỉ liệt kê).
- **Word xuất** là `.docx` tối giản (ZIP/XML) gồm tiêu đề, từng trang và danh
  sách đính kèm.
- **Thư mục**: tạo và lọc được; chưa có đổi tên/xóa thư mục.
- **Tag**: gán/xóa tag cho ghi chú được; danh sách chưa lọc theo tag.
- **Nhiều dấu vẽ / PDF import**: PDF nhập vào chỉ là đính kèm, chưa trích xuất
  chữ từ PDF.
