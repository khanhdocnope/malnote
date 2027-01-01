# MalNote

Ứng dụng ghi chú Android (Kotlin + Jetpack Compose) với lõi xử lý bằng **Rust**
(`rust/note_core`), kết nối qua **UniFFI** → binding Kotlin + JNA. Giao diện mô
phỏng Samsung Notes theo ảnh mẫu, có **chế độ sáng / tối / theo hệ thống** (lưu
lại giữa các lần mở), bảng màu cơ bản chỉ đen–trắng–xám (đỏ nhạt chỉ dùng báo
lỗi), icon vector, tối ưu cho thiết bị yếu (RAM 2GB).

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

- **Giao diện sáng/tối:** menu `...` → **Giao diện** (Sáng / Tối / Theo hệ
  thống), áp dụng ngay và ghi nhớ. Chỉ dùng màu cơ bản (đen/trắng/xám) + đỏ nhạt
  cho lỗi; bảng màu nằm gọn trong `ui/Theme.kt`.
- **Phông chữ dễ đọc:** mặc định nét đều (Roboto hệ thống), chọn thêm Có chân /
  Đơn cách trong hộp thoại **Định dạng** (cùng cỡ chữ 13–24, in đậm, căn lề).
  Cả ba phông đều là font hệ thống hỗ trợ tiếng Việt đầy đủ; đã bỏ hoàn toàn
  chữ viết tay cursive. Định dạng được **lưu theo ghi chú** (DB + `.mnote`) nên
  mở lại không mất.
- **Bàn phím & cuộn:** edge-to-edge + `safeDrawing` insets + `adjustResize`;
  thanh công cụ dưới luôn nằm ngay trên bàn phím; con trỏ tự được cuộn vào vùng
  nhìn thấy khi gõ gần đáy trang.
- **Đa trang tự động:** trang logic 18 dòng; gõ Enter quá ngưỡng hoặc dán văn
  bản dài sẽ tự chuyển phần tràn sang trang 2, 3… (chỉ báo `2/2`), không còn kẹt
  ở trang 1. Các trang là những tờ giấy bo góc xếp dọc, cách nhau khoảng nền +
  nhãn `Trang N`: vuốt lên/xuống để xem lại trang trước, chạm trang để soạn
  trang đó. Tách trang tự động được xếp hàng tuần tự nên gõ giữ phím/dán rất dài
  không sinh trang trùng hay mất chữ; phần tràn nối vào trang sau luôn có xuống
  dòng.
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
- Giới hạn đã biết (nét vẽ chưa render vào PDF/Word, PDF/Word chưa nhúng ảnh,
  thư mục chưa đổi tên/xóa, chưa lọc theo tag) ghi rõ trong
  `doc/03-kiem-thu-va-gioi-han.md`.

### Vì sao không "Rust 100%"

UI Android bắt buộc là Kotlin/Java (Jetpack Compose, Activity, quyền hệ thống,
SAF file picker, PdfDocument…). Phần lõi dữ liệu và logic — SQLite WAL + FTS5,
trang, undo/redo, tag, thùng rác, xuất `.mnote`/`.docx`/`.txt` — đã nằm 100%
trong Rust (`rust/note_core`). Kotlin chỉ là lớp glue mỏng cho UI và API nền
tảng của Android. Viết lại cả UI bằng Rust (ví dụ qua Slint) vẫn phải bọc lớp
Android bằng Kotlin/Java và sẽ nặng hơn nhiều cho máy 2GB, nên không làm.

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
2. Build `libnote_core.so` cho **arm64-v8a** và **armeabi-v7a** bằng NDK clang
   (link theo API 26 = minSdk, căn trang 16 KB cho Android 15+).
3. `uniffi-bindgen generate --language kotlin` sinh binding.
4. Dùng một keystore debug cố định (lưu trong release `signing-key`) để mọi bản
   APK sau cài đè được lên bản trước.
5. Sinh Gradle wrapper (8.9) rồi `./gradlew :app:assembleDebug`.
6. Upload artifact (`malnote-debug-apk`, `malnote-source-zip`) **và** đính APK
   trực tiếp vào release [`apk-latest`](https://github.com/khanhdocnope/malnote/releases/download/apk-latest/malnote-debug.apk).

### Cài APK lên máy

- Tải trực tiếp file `malnote-debug.apk` ở link release trên (không tải file
  `.zip` rồi thử cài zip). Có thể bấm vào **Artifacts** trong GitHub Actions
  cũng được, nhưng GitHub luôn đóng gói Artifacts thành `.zip`, phải giải nén
  lấy `app-debug.apk`.
- APK chứa cả `arm64-v8a` và `armeabi-v7a`, cài được trên Android 8.0 (API 26)
  trở lên, kể cả máy 32-bit và máy Android 15 dùng trang nhớ 16 KB.
- Bật "Cho phép cài đặt từ nguồn không xác định" cho trình duyệt/trình quản lý
  tệp. Nếu máy đang cài bản build cũ ký bằng khóa khác (bản trước 0.2.0), gỡ
  bản cũ rồi cài lại; từ 0.2.0 trở đi mọi bản dùng chung một khóa debug nên cài
  đè bình thường.

Muốn build thủ công trên máy dev có sẵn Rust + Android SDK/NDK thì chạy các bước
tương đương trong workflow `malnote.yml` (đặt linker NDK cho 2 target, copy `.so`
vào `jniLibs/<abi>`, chạy `uniffi-bindgen`, rồi build Gradle).
