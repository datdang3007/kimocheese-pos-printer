#!/usr/bin/env bash
# Cài dịch vụ in tem Kimocheese lên Raspberry Pi (Raspberry Pi OS Lite).
# Chạy:  curl -fsSL https://raw.githubusercontent.com/datdang3007/kimocheese-pos-printer/main/pi/install.sh | sudo bash
# Chạy lại lệnh này bất cứ lúc nào để cập nhật bản mới (giữ nguyên mật khẩu đã nhập).
set -euo pipefail

RAW="https://raw.githubusercontent.com/datdang3007/kimocheese-pos-printer/main/pi"
APP=/opt/kimocheese
CONF_DIR=/etc/kimocheese
CONF=$CONF_DIR/printer.json
SVC=/etc/systemd/system/kimo-printer.service

say() { printf '\n\033[1;32m==> %s\033[0m\n' "$*"; }
ask() { local a; read -r -p "$1" a </dev/tty || true; printf '%s' "$a"; }

[ "$(id -u)" -eq 0 ] || { echo "Cần chạy bằng sudo"; exit 1; }

if grep -q 'boot=overlay' /proc/cmdline 2>/dev/null; then
  echo "Thẻ nhớ đang ở chế độ CHỈ ĐỌC. Tắt trước rồi chạy lại:"
  echo "  sudo raspi-config nonint do_overlayfs 1 && sudo reboot"
  exit 1
fi

say "Cài thư viện (Pillow, font tiếng Việt)"
apt-get update -qq
apt-get install -y -qq python3 python3-pil fonts-dejavu-core curl >/dev/null
timedatectl set-timezone Asia/Ho_Chi_Minh || true

say "Tải chương trình in"
mkdir -p "$APP" "$CONF_DIR"
SRC="$(dirname "$(readlink -f "${BASH_SOURCE[0]:-}")" 2>/dev/null || true)"
if [ -n "$SRC" ] && [ -f "$SRC/kimo_printer.py" ]; then
  cp "$SRC/kimo_printer.py" "$APP/"
else
  curl -fsSL "$RAW/kimo_printer.py" -o "$APP/kimo_printer.py"
fi
chmod 755 "$APP/kimo_printer.py"
ln -sf "$APP/kimo_printer.py" /usr/local/bin/kimo-printer

id kimo >/dev/null 2>&1 || useradd --system --no-create-home --shell /usr/sbin/nologin kimo
usermod -aG lp kimo

if [ ! -f "$CONF" ] || ! grep -q '"password": *"[^"]' "$CONF"; then
  say "Tài khoản máy in"
  EMAIL=$(ask "Email tài khoản máy in [mayin@kimocheese.vn]: "); EMAIL=${EMAIL:-mayin@kimocheese.vn}
  PASS=""
  while [ -z "$PASS" ]; do read -r -s -p "Mật khẩu tài khoản máy in: " PASS </dev/tty; echo; done
  python3 - "$CONF" "$EMAIL" "$PASS" <<'PY'
import json, sys
path, email, pw = sys.argv[1:]
json.dump({"email": email, "password": pw, "label_w": 50, "label_h": 30, "invert": False,
           "device": "", "density": 8}, open(path, "w"), indent=2)
PY
fi
chown root:kimo "$CONF"; chmod 640 "$CONF"

say "Tạo dịch vụ tự chạy khi bật máy"
cat > "$SVC" <<EOF
[Unit]
Description=Kimocheese in tem
Wants=network-online.target
After=network-online.target

[Service]
User=kimo
Group=kimo
SupplementaryGroups=lp
ExecStart=/usr/bin/python3 -u $APP/kimo_printer.py
Restart=always
RestartSec=5

[Install]
WantedBy=multi-user.target
EOF
systemctl daemon-reload
systemctl enable --now kimo-printer >/dev/null
systemctl restart kimo-printer
sleep 4
journalctl -u kimo-printer -n 8 --no-pager || true

if ! command -v tailscale >/dev/null; then
  if [ "$(ask 'Cài Tailscale để sửa lỗi từ xa? [y/N]: ')" = "y" ]; then
    curl -fsSL https://tailscale.com/install.sh | sh
    tailscale up --ssh || true
  fi
fi

say "XONG"
cat <<'TXT'
  Xem nhật ký:        journalctl -u kimo-printer -f
  In tem thử:         sudo -u kimo kimo-printer --test
  Khởi động lại:      sudo systemctl restart kimo-printer

Khi đã in ổn định, bật chế độ CHỈ ĐỌC để rút điện đột ngột không hỏng thẻ:
  sudo raspi-config nonint do_overlayfs 0 && sudo reboot
TXT
