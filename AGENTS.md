# AGENTS.md — Rule bắt buộc cho dự án MalNote (đọc trước khi làm việc)

## Rule chính (user yêu cầu, tránh quên)
1. **KHÔNG tải dependency về máy này, KHÔNG chạy `cargo` / `rustc` / `gradle` / `java` tại môi trường local này** (Termux/Android sandbox, RAM khoảng 2GB). Các tool này hiện cũng không có sẵn trên máy.
2. Viết code trực tiếp (write/edit file), rồi **push thẳng lên GitHub: https://github.com/khanhdocnope/malnote**
3. Mọi việc build/test để **GitHub Actions** chạy (xem `.github/workflows/malnote.yml` trong repo):
   - `cargo test` cho Rust core `rust/note_core`
   - Build `.so` cho Android (`aarch64-linux-android`), sinh binding UniFFI Kotlin
   - Sinh Gradle wrapper rồi `./gradlew :app:assembleDebug`, upload APK + file zip nguồn làm artifact
4. Không commit các thứ do máy build sinh ra: `target/`, `*.so`, thư mục build của Gradle, binding UniFFI đã sinh (CI tự sinh lại mỗi lần chạy).

## Bối cảnh dự án (đã chốt với user)
- App ghi chú di động, ưu tiên Android, mô phỏng Samsung Notes theo ảnh mẫu, tối ưu máy yếu RAM 2GB.
- UI: Kotlin + Jetpack Compose (theme tối AMOLED `#000000`, bề mặt `#1C1C1E`–`#262626`), icon vector, không dùng emoji làm icon.
- Lõi xử lý: Rust (`rust/note_core`) qua UniFFI sang Kotlin — SQLite WAL + FTS5, DTO/ID qua FFI, media lưu file trên đĩa, xuất `.mnote` (ZIP).
- Chỉ build `arm64-v8a`. Màn hình: danh sách "Thư mục", soạn thảo đa trang, menu `...`, menu đính kèm.
- Khi cần gửi user bản nguồn: đóng gói `.zip` (loại trừ `.git`, `target/`, build output) — GitHub Actions đã upload artifact zip + APK mỗi push.

## Lưu ý khi sửa code trong môi trường này
- Chỉ dùng các công cụ ghi file và `git`. Không cố cài Docker/SDK/toolchain tại đây.
- Nếu push lỗi xác thực GitHub: báo user rõ để đăng nhập lại (`gh auth login`), tuyệt đối không tự ý lưu/nhập token của user.
- Kiểm tra tính đúng đắn bằng cách đọc lại code cẩn thận và dựa vào kết quả GitHub Actions sau push.
