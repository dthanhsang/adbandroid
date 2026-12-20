# DTS Android (`com.dts.androidbox`)

Ứng dụng Android hỗ trợ kết nối, cấu hình, quản lý và ghi nhận lắp đặt Android Box qua mạng nội bộ bằng giao thức **Direct ADB** — đồng bộ dữ liệu thời gian thực với hệ thống Firebase dùng chung.

---

## Tính năng chính

Ứng dụng được tổ chức thành **6 tab** trực quan (hỗ trợ cả giao diện Sáng & Tối):

1. **Kết nối**
   - Kết nối trực tiếp tới Android Box qua địa chỉ IP nội bộ (ADB TCP/IP).
   - Tự động đọc thông tin thiết bị (model, địa chỉ MAC, trạng thái mạng...) và tự động lấy tọa độ GPS khi quét thiết bị lần đầu.
   - Hỗ trợ quét nhanh mã QR / Barcode và nhận diện ký tự OCR (CameraX + ML Kit) để lấy địa chỉ MAC.

2. **Lệnh**
   - Gửi lệnh ADB trực tiếp tới Android Box và xem kết quả trả về theo dạng thẻ.
   - Quản lý ứng dụng trên Box (liệt kê, mở, gỡ cài đặt, kiểm tra trạng thái).

3. **Tiện ích**
   - Tự động quét danh sách ứng dụng màn hình chính (`HOME`, `LEANBACK_LAUNCHER`, `LAUNCHER`).
   - Nút thao tác nhanh (ví dụ tắt tiếng YouTube qua ADB) kèm thanh tiến trình phần trăm (`%`).
   - **Tự động hoá AirDroid (`com.sand.airdroid`)**:
     - Nhận diện thông minh 2 luồng đăng nhập (`Sign in` ngay khi mở app hoặc vào mục `Me` → `Tap to sign in`).
     - Hỗ trợ tạm dừng khi cần xác minh email, tự đếm ngược 10 giây khi bật `Remote Control`, tự theo dõi và nhấn `Allow` trên hộp thoại quyền hệ thống / KingRoot.
     - Ghi log chi tiết theo thời gian thực `[HH:mm:ss] [xx%]` trong cửa sổ terminal cuộn được, hỗ trợ **Copy log** và **Xoá**.

4. **Lắp đặt**
   - Tạo và quản lý hồ sơ lắp đặt thiết bị theo giao diện mới gọn gàng.
   - Tự động lấy vị trí GPS độ chính xác cao, phân giải địa chỉ (Android Geocoder + Nominatim) và hiển thị trên bản đồ tương tác **OpenStreetMap (`osmdroid`)**.
   - Lưu ảnh chụp hiện trường vào bộ nhớ nội bộ ứng dụng và hỗ trợ xem ảnh toàn màn hình.

5. **Sao lưu**
   - Chia làm 2 tab con: **Báo cáo & Sao lưu** và **Bản đồ**.
   - Hiển thị 4 chỉ số tổng quan (KPI) và 6 bộ lọc theo khoảng thời gian.
   - Xuất dữ liệu báo cáo dạng **CSV** và file Excel **`.xlsx`** (4 sheet).
   - Bản đồ **OpenStreetMap (`osmdroid`)** hiển thị trực quan vị trí các thiết bị đã lắp đặt (không cần WebView hay API key).
   - Đồng bộ dữ liệu nhóm hai chiều qua **Firebase**.

6. **Giới thiệu**
   - Hiển thị biểu tượng, phiên bản hiện tại và tuỳ chỉnh **Tên hiển thị**.
   - **Tự động kiểm tra cập nhật** mỗi khi mở ứng dụng từ GitHub Releases (`dthanhsang/adbandroid`), tải APK ngay trong app kèm tiến trình `%` và mở trình cài đặt hệ thống.
   - Nút **Cập nhật** thủ công để kiểm tra lại bất kỳ lúc nào.

---

## Hướng dẫn cài đặt & cập nhật

### Yêu cầu
- Thiết bị Android **8.0 (API 26)** trở lên (Android 14 / API 34 được tối ưu đầy đủ).
- Cho phép **Cài đặt ứng dụng không rõ nguồn gốc** (khi cài trực tiếp từ file APK hoặc cập nhật trong app).

### Cài đặt mới
1. Vào mục [**Releases**](https://github.com/dthanhsang/adbandroid/releases) của kho mã nguồn.
2. Tải file `DTS-Android-debug-v2.0.x.apk` mới nhất.
3. Mở file APK trên điện thoại và chọn **Cài đặt**.

### Lưu ý khi gặp lỗi `Conflicting app signatures (-7)`
Từ bản sử dụng `app/dts-debug.keystore` cố định, mọi bản build trên Codemagic đều dùng **chung một chữ ký**, nên các lần cập nhật sau sẽ **cài đè trực tiếp** bình thường mà không lỗi.

Nếu điện thoại đang cài một bản cũ được build trước đó (bằng chữ ký ngẫu nhiên của máy build):
1. **Gỡ cài đặt** bản DTS cũ trên điện thoại **một lần duy nhất**.
2. **Cài đặt** bản APK mới nhất có chữ ký cố định.
3. Từ các phiên bản tiếp theo, bạn có thể cập nhật trực tiếp qua popup tự động trong app hoặc cài đè file APK mới mà không cần gỡ app nữa.

> **Thông tin chữ ký cố định (`app/dts-debug.keystore`):**
> - Alias: `androiddebugkey`
> - SHA-256: `E3:41:18:AE:5D:13:46:7E:81:17:42:41:46:6D:EB:FE:E0:AC:4F:E2:55:BB:2C:37:79:EC:51:19:43:26:D4:53`

---

## Build tự động với Codemagic

Dự án đã được cấu hình sẵn file `codemagic.yaml` để tự động:
1. Kiểm tra chữ ký cố định từ `app/dts-debug.keystore` (có thể ghi đè bằng các biến môi trường `DTS_KEYSTORE_PATH`, `DTS_KEYSTORE_PASSWORD`, `DTS_KEY_ALIAS`, `DTS_KEY_PASSWORD` nếu sau này muốn dùng Release Keystore riêng).
2. Chạy `./gradlew assembleDebug` với số phiên bản tự tăng `2.0.<PROJECT_BUILD_NUMBER>`.
3. Tự động tạo **GitHub Release** và tải file `DTS-Android-debug-v2.0.<build>.apk` lên kho mã nguồn khi đã khai báo nhóm biến môi trường `dts_github` trong Codemagic:
   - `GITHUB_TOKEN`: Personal Access Token có quyền `Contents: Read & Write` (hoặc `repo`).
   - `GITHUB_REPO`: `dthanhsang/adbandroid`.

---

## Công nghệ sử dụng

- **Ngôn ngữ & UI**: Kotlin, Jetpack Compose, Material 3
- **Bản đồ**: `osmdroid` (OpenStreetMap native)
- **Quét mã & OCR**: CameraX, Google ML Kit (Barcode Scanning & Text Recognition)
- **Đồng bộ**: Firebase Firestore / Auth REST API
- **Tự động hoá CI/CD**: Codemagic + GitHub Releases

---

## Bản quyền

© 2026 **DTS (`dthanhsang`)**. Bảo lưu mọi quyền.

Xem chi tiết trong file [LICENSE](LICENSE). Ứng dụng được phát triển phục vụ mục đích kỹ thuật nội bộ, quản lý thiết bị và hỗ trợ triển khai lắp đặt Android Box. Không được phép sao chép, phân phối lại hoặc sử dụng cho mục đích thương mại khi chưa có sự đồng ý bằng văn bản từ chủ sở hữu.
