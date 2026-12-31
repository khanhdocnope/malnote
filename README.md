# MalNote

Ứng dụng ghi chú Android (Kotlin + Jetpack Compose) với lõi xử lý bằng **Rust**
(`rust/note_core`), kết nối qua **UniFFI** → binding Kotlin + JNA. Giao diện mô
phỏng Samsung Notes theo ảnh mẫu: nền AMOLED đen thuần, bề mặt `#1C1C1E`–`#262626`,
icon vector, tối ưu cho thiết bị yếu (RAM 2GB).

> **Rule làm việc:** đọc [`AGENTS.md`](AGENTS.md) trước. Tóm tắt: không tải
> dependency / không chạy cargo-gradle ở máy local — code trực tiếp rồi push,
> GitHub Actions (`.github/workflows/malnote.yml`) sẽ build và test.

## Kiến trúc

```
rust/note_core/            # Rust core: SQLite WAL + FTS5, CRUD, undo/redo, .mnote ZIP
  src/models.rs            # DTO dùng chung qua UniFFI (Note, Page, Attachment, Folder, Tag)
  src/lib.rs               # NoteCore FFI object + schema + export/import + tests
android/
  app/src/main/java/com/mnote/app/
    data/NoteRepository.kt # bọc NoteCore, chạy trên Dispatchers.IO
    ui/Theme.kt            # theme AMOLED + bảng màu + icon vector helper
    ui/ListScreen.kt       # màn "Thư mục": header, toolbar, sắp xếp, FAB, phân trang con trỏ
    ui/EditorScreen.kt     # màn soạn thảo đa trang, autosave debounce, nét vẽ, đính kèm
    ui/Menus.kt            # menu "..." và menu đính kèm đúng bố cục ảnh mẫu
doc/                       # tài liệu kiến trúc, phân tích lỗi UX, kiểm thử & giới hạn
scripts/                   # (CI tự build .so + sinh binding khi chạy workflow)
```

Tài liệu chi tiết: [`doc/01-kien-truc.md`](doc/01-kien-truc.md),
[`doc/02-sua-loi-ux.md`](doc/02-sua-loi-ux.md),
[`doc/03-kiem-thu-va-gioi-han.md`](doc/03-kiem-thu-va-gioi-han.md).

## Điểm chính về trải nghiệm

- **Phông chữ dễ đọc:** mặc định nét đều (Roboto hệ thống), chọn thêm Có chân /
  Đơn cách trong hộp thoại **Định dạng** (cùng cỡ chữ 13–24, in đậm). Cả ba
  phông đều là font hệ thống hỗ trợ tiếng Việt đầy đủ; đã bỏ hoàn toàn chữ viết
  tay cursive.
- **Bàn phím & cuộn:** edge-to-edge + `safeDrawing` insets + `adjustResize`;
  thanh công cụ dưới luôn nằm ngay trên bàn phím; con trỏ tự được cuộn vào vùng
  nhìn thấy khi gõ gần đáy trang.
- **Đa trang tự động:** trang logic 18 dòng; gõ Enter quá ngưỡng hoặc dán văn
  bản dài sẽ tự chuyển phần tràn sang trang 2, 3… (chỉ báo `2/2`), không còn kẹt
  ở trang 1. Các trang là những tờ giấy nền `#1C1C1E` bo góc xếp dọc, cách nhau
  khoảng đen + nhãn `Trang N`: vuốt lên/xuống để xem lại trang trước, chạm trang
  để soạn trang đó.
- **Đổi tên ghi chú:** chạm tiêu đề hoặc menu `...` → *Đổi tên ghi chú*; tên
  thủ công không bị dòng đầu trang 0 ghi đè.
- **Thùng rác:** xóa mềm có thể khôi phục hoặc xóa vĩnh viễn (có xác nhận).

- Media lưu file trong `filesDir/media/`, DB chỉ giữ tên file — không đưa dữ
  liệu lớn qua FFI, không nạp ảnh gốc vào heap khi xem danh sách.
- Thumbnail danh sách vẽ từ `preview_text` (240 ký tự đầu) — không tải bitmap.
- File `.mnote` là ZIP gồm `manifest.json` + `note.json` + `media/*`, ghi/giở
  dạng stream.
- Xuất file từ menu "Lưu dưới dạng file" (4 định dạng): `.mnote` (đầy đủ),
  `.pdf` (Android PdfDocument, vẽ từng trang), `.docx` (Word, Rust core sinh
  ZIP/XML), `.txt` (thuần văn bản). Nút chia sẻ gửi bản `.txt`.
- Đính kèm (ảnh, PDF, âm thanh) chạm để mở bằng ứng dụng ngoài qua FileProvider.
- Giới hạn đã biết (nét vẽ chưa render vào PDF/Word, định dạng chưa lưu theo
  ghi chú, thư mục/tag nâng cao) ghi rõ trong `doc/03-kiem-thu-va-gioi-han.md`.

## Quyền hệ thống

| Tính năng | Cách xin quyền |
|---|---|
| Chọn ảnh | Photo Picker — không cần quyền |
| Máy ảnh | `CAMERA` xin lúc dùng, chụp qua FileProvider |
| Ghi âm | `RECORD_AUDIO` xin lúc dùng, ghi thẳng xuống cache rồi đính kèm |
| PDF / file âm thanh | SAF OpenDocument — không cần quyền |
| Lưu dưới dạng file | SAF CreateDocument vào Download — không cần quyền bộ nhớ toàn cục |

## Build (toàn bộ trên GitHub Actions)

Push lên `main` sẽ chạy workflow `MalNote CI`:

1. `cargo test` cho Rust core.
2. Build `libnote_core.so` cho `aarch64-linux-android` bằng NDK clang.
3. `uniffi-bindgen generate --language kotlin` sinh binding.
4. Sinh Gradle wrapper (8.9) rồi `./gradlew :app:assembleDebug`.
5. Upload artifact: **APK debug** và **file zip nguồn** (`malnote-source.zip`,
   tải về từ trang Actions → chạy workflow → Artifacts) để đưa vào thư mục Download.

Muốn build thủ công trên máy dev có sẵn Rust + Android SDK/NDK thì chạy 3 bước
tương đương trong workflow `malnote.yml` (đặt linker NDK, copy `.so` vào
`jniLibs/arm64-v8a`, chạy `uniffi-bindgen`, rồi build Gradle).
