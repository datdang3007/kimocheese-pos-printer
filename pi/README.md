# Máy in tem bằng Raspberry Pi

Pi 3 Model B / 3B+ cắm USB vào Xprinter XP-350B. Pi tự lấy tem chờ in từ Supabase (tài khoản `mayin@kimocheese.vn`) và in, không cần màn hình hay bàn phím.

## Cần chuẩn bị
- Bộ Pi (nguồn 5V 2.5A Micro USB, thẻ nhớ 16–32GB, vỏ có tản nhiệt).
- Đầu đọc thẻ nhớ USB để ghi thẻ trên laptop.
- Tên và mật khẩu WiFi ở quán (sóng 2.4GHz), hoặc dây LAN.
- Mật khẩu tài khoản `mayin@kimocheese.vn`.

## Bước 1 – Ghi thẻ nhớ (trên laptop, khoảng 10 phút)
1. Cài **Raspberry Pi Imager** từ raspberrypi.com/software.
2. Chọn thiết bị **Raspberry Pi 3**, hệ điều hành **Raspberry Pi OS (other) → Raspberry Pi OS Lite (64-bit)**, rồi chọn thẻ nhớ.
3. Khi được hỏi tùy chỉnh, bấm **Edit settings**:
   - Hostname: `kimo-printer`
   - Username / password: `kimo-admin` và một mật khẩu tự đặt
   - WiFi: tên và mật khẩu WiFi của quán, quốc gia `VN`
   - Timezone: `Asia/Ho_Chi_Minh`
   - Tab Services: bật **SSH** (dùng mật khẩu)
4. Ghi xong, cắm thẻ vào Pi, cắm cáp USB máy in, rồi cắm điện. Đợi khoảng 2 phút.

## Bước 2 – Cài chương trình (một lệnh)
Laptop và Pi cùng mạng WiFi. Mở Terminal (hoặc PowerShell trên Windows):
```
ssh kimo-admin@kimo-printer.local
curl -fsSL https://raw.githubusercontent.com/datdang3007/kimocheese-pos-printer/main/pi/install.sh | sudo bash
```
Nhập mật khẩu tài khoản máy in khi được hỏi. Cuối cùng có 3 dòng cần thấy:
- `Đăng nhập thành công`
- `Thấy máy in: /dev/usb/lp0`
- Trên web, chấm "Máy in sẵn sàng" chuyển xanh.

In tem thử: `sudo -u kimo kimo-printer --test`

## Bước 3 – Khóa thẻ nhớ (khi đã in ổn định)
```
sudo raspi-config nonint do_overlayfs 0 && sudo reboot
```
Sau bước này, rút điện đột ngột không làm hỏng thẻ. Muốn cập nhật hoặc đổi cài đặt thì mở khóa trước:
`sudo raspi-config nonint do_overlayfs 1 && sudo reboot`, rồi chạy lại lệnh cài ở Bước 2.

## Chỉnh tem
Sửa `/etc/kimocheese/printer.json` (cần mở khóa thẻ trước), rồi chạy `sudo systemctl restart kimo-printer`.
- `label_w` / `label_h`: khổ tem tính bằng mm (mặc định 50 × 30)
- `density`: độ đậm, từ 1 đến 15 (mặc định 8)
- `invert`: đổi `true` nếu tem in ra bị ngược màu đen/trắng

## Khi có lỗi
| Hiện tượng | Cách xử lý |
|---|---|
| Web báo máy in mất kết nối | Kiểm tra điện và WiFi của Pi, rút điện Pi ra cắm lại |
| Nhật ký báo "Không thấy máy in USB" | Bật máy in, cắm lại cáp USB |
| Tem trắng trơn hoặc đen kín | Đổi `invert` |
| Tem in lệch hoặc nhảy 2 tem | Cho máy in dò lại khổ giấy bằng nút FEED (cách bấm xem trong hướng dẫn đi kèm máy in) |

Xem nhật ký: `journalctl -u kimo-printer -f`
