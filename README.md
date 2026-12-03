# kimocheese-pos-printer

App Android chạy trên máy POS iPOS iAP200 (Android 7.1.2, 32-bit) của quán, in tem dán tô qua máy in Xprinter XP-350B (USB, lệnh TSPL).

## Bước 1 – APK thử (hiện tại)

Kiểm tra 3 việc trước khi làm bản thật:

1. **Kiểm tra mạng (HTTPS)**: máy POS gọi được Supabase mà không lỗi chứng chỉ.
2. **Tìm máy in USB**: thấy XP-350B, có cổng BULK-OUT.
3. **In tem thử tiếng Việt**: vẽ tem thành ảnh, gửi bằng `BITMAP`.

## Cài trên máy POS

1. Mở Chrome trên POS, vào:
   `https://github.com/datdang3007/kimocheese-pos-printer/releases/latest/download/kimocheese-printer.apk`
2. Lần đầu: Cài đặt → Bảo mật → bật **Nguồn không xác định**.
3. Mở file vừa tải → Cài đặt. Bản mới cài đè lên bản cũ được (cùng chữ ký).

## Build

Mỗi lần push lên `main`, GitHub Actions tự build và tạo Release mới (`.github/workflows/build-apk.yml`).

Keystore trong `keystore/` chỉ dùng cho app nội bộ này, để các bản cài đè lên nhau.
