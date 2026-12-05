#!/usr/bin/env python3
"""Kimocheese – dịch vụ in tem trên Raspberry Pi.

Cứ 2 giây hỏi Supabase có tem chờ in không, vẽ tem tiếng Việt thành ảnh,
gửi lệnh TSPL ra máy Xprinter XP-350B qua /dev/usb/lp0, rồi báo đã in.
Mỗi 15 giây gửi "nhịp tim" để web hiện "Máy in sẵn sàng".

Chỉ dùng thư viện chuẩn của Python + Pillow.

  python3 kimo_printer.py              chạy dịch vụ (systemd gọi lệnh này)
  python3 kimo_printer.py --test       in 1 tem thử
  python3 kimo_printer.py --preview a.png   chỉ vẽ tem mẫu ra ảnh, không in
"""
import argparse
import glob
import json
import os
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone

from PIL import Image, ImageDraw, ImageFont

VERSION = "pi-1.0.0"
SUPABASE_URL = "https://pvlnjonjqpamjvsfcujf.supabase.co"
SUPABASE_KEY = "sb_publishable_mNDMVCiqiu-LGZaE-3yRKg_luhV10fW"  # khoá công khai, dữ liệu được RLS bảo vệ
CONF_PATH = os.environ.get("KIMO_CONF", "/etc/kimocheese/printer.json")
POLL_S, HEARTBEAT_S = 2, 15
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
FONT_B = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
VN = timezone(timedelta(hours=7))


def log(msg):
    print(f"{datetime.now(VN):%H:%M:%S} {msg}", flush=True)


def load_conf():
    conf = {"email": "mayin@kimocheese.vn", "password": "", "label_w": 50, "label_h": 30,
            "invert": False, "device": "", "density": 8}
    try:
        with open(CONF_PATH, encoding="utf-8") as f:
            conf.update(json.load(f))
    except FileNotFoundError:
        pass
    return conf


# ---------------- Supabase ----------------
class Api:
    def __init__(self, email, password):
        self.email, self.password = email, password
        self.access = self.refresh = None
        self.expires = 0.0

    def _req(self, path, body=None, auth=True):
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(SUPABASE_URL + path, data=data, method="POST" if data else "GET")
        req.add_header("apikey", SUPABASE_KEY)
        req.add_header("Content-Type", "application/json")
        if auth:
            req.add_header("Authorization", "Bearer " + self.token())
        try:
            with urllib.request.urlopen(req, timeout=15) as r:
                txt = r.read().decode()
        except urllib.error.HTTPError as e:
            if e.code == 401:
                self.access = None
            raise RuntimeError(f"HTTP {e.code}: {e.read().decode()[:200]}") from None
        return json.loads(txt) if txt else None

    def token(self):
        if self.access and time.time() < self.expires - 60:
            return self.access
        res = None
        if self.refresh:
            try:
                res = self._req("/auth/v1/token?grant_type=refresh_token", {"refresh_token": self.refresh}, auth=False)
            except Exception:
                self.refresh = None
        if res is None:
            if not self.password:
                raise RuntimeError("Chưa có mật khẩu tài khoản máy in trong " + CONF_PATH)
            log(f"Đăng nhập {self.email}…")
            res = self._req("/auth/v1/token?grant_type=password",
                            {"email": self.email, "password": self.password}, auth=False)
            log("✅ Đăng nhập thành công")
        self.access, self.refresh = res["access_token"], res.get("refresh_token")
        self.expires = time.time() + res.get("expires_in", 3600)
        return self.access

    def rpc(self, name, args=None):
        return self._req(f"/rest/v1/rpc/{name}", args or {})


# ---------------- Vẽ tem ----------------
def money(v):
    return f"{int(v):,}".replace(",", ".") + "đ"


def lines_for_job(j):
    out = [(f"{j.get('shop_name') or 'KIMOCHEESE'} · #{j['order_no']}", 0.10, True, 1),
           (j.get("title") or "", 0.14, True, 2)]
    if (j.get("detail") or "").strip():
        out.append(("+ " + j["detail"], 0.095, False, 2))
    out.append((money(j["total"]), 0.17, True, 1))
    out.append((j.get("time_text") or "", 0.08, False, 1))
    return out


def _wrap(text, font, max_w, max_lines, draw):
    rows, cur = [], ""
    for w in text.split(" "):
        nxt = w if not cur else cur + " " + w
        if draw.textlength(nxt, font=font) <= max_w or not cur:
            cur = nxt
        else:
            rows.append(cur)
            cur = w
    if cur:
        rows.append(cur)
    if len(rows) > max_lines:
        rows = rows[:max_lines]
        last = rows[-1]
        while last and draw.textlength(last + "…", font=font) > max_w:
            last = last[:-1]
        rows[-1] = last + "…"
    return rows


def render(w_mm, h_mm, lines):
    """203 dpi ≈ 8 chấm/mm. Chữ tự thu nhỏ tới 72%, quá dài thì xuống dòng."""
    w, h = w_mm * 8, h_mm * 8
    img = Image.new("L", (w, h), 255)
    d = ImageDraw.Draw(img)
    margin = w * 0.04
    max_w = w - 2 * margin
    y = margin * 0.8
    for text, ratio, bold, max_lines in lines:
        size = full = h * ratio
        path = FONT_B if bold else FONT
        font = ImageFont.truetype(path, int(size))
        while d.textlength(text, font=font) > max_w and size > full * 0.72:
            size -= 1
            font = ImageFont.truetype(path, int(size))
        rows = [text] if d.textlength(text, font=font) <= max_w else _wrap(text, font, max_w, max_lines, d)
        asc, desc = font.getmetrics()
        for r in rows:
            d.text((margin, y), r, font=font, fill=0)
            y += asc + desc + h * 0.01
    return img


def build_tspl(img, w_mm, h_mm, invert=False, density=8):
    """TSPL BITMAP: bit 0 = chấm đen (đã kiểm chứng trên XP-350B)."""
    bw = img.point(lambda p: 0 if p < 140 else 255, "1")  # 0 = đen
    bpr = (bw.width + 7) // 8
    raw = bw.tobytes()                                      # mode "1": bit 1 = trắng, 0 = đen, đúng chuẩn TSPL
    if invert:
        raw = bytes(b ^ 0xFF for b in raw)
    head = (f"SIZE {w_mm} mm,{h_mm} mm\r\nGAP 2 mm,0 mm\r\nDIRECTION 1\r\nREFERENCE 0,0\r\n"
            f"DENSITY {density}\r\nCLS\r\nBITMAP 0,0,{bpr},{bw.height},0,").encode()
    return head + raw + b"\r\nPRINT 1,1\r\n"


# ---------------- Máy in USB ----------------
def find_printer(conf):
    if conf.get("device"):
        return conf["device"] if os.path.exists(conf["device"]) else None
    devs = sorted(glob.glob("/dev/usb/lp*"))
    return devs[0] if devs else None


def send(dev, data):
    """Trả về None nếu in được, ngược lại là thông báo lỗi."""
    try:
        fd = os.open(dev, os.O_WRONLY)
        try:
            view = memoryview(data)
            while view:
                n = os.write(fd, view[:4096])
                view = view[n:]
        finally:
            os.close(fd)
        return None
    except PermissionError:
        return f"Không có quyền ghi {dev} (thêm user vào nhóm lp)"
    except OSError as e:
        return f"Gửi lỗi ({e.strerror}) – máy in tắt hoặc hết giấy?"


def job_bytes(conf, job):
    img = render(conf["label_w"], conf["label_h"], lines_for_job(job))
    return build_tspl(img, conf["label_w"], conf["label_h"], conf["invert"], conf["density"])


def sample_job():
    return {"order_no": 1, "title": "Trái cây tô", "detail": "Tem thử · Raspberry Pi",
            "total": 40000, "time_text": datetime.now(VN).strftime("%H:%M %d/%m/%Y"), "shop_name": "KIMOCHEESE"}


# ---------------- Vòng lặp chính ----------------
def run(conf):
    api = Api(conf["email"], conf["password"])
    last_beat, last_err, backoff = 0.0, None, POLL_S
    last_status = "?"
    log(f"▶ Dịch vụ in bắt đầu ({VERSION})")
    while True:
        try:
            dev = find_printer(conf)
            p_err = None if dev else "Không thấy máy in USB (cắm cáp / bật máy in)"
            if p_err != last_status:
                log("⚠️ " + p_err if p_err else f"🖨 Thấy máy in: {dev}")
                last_status = p_err
            if time.time() - last_beat > HEARTBEAT_S:
                api.rpc("printer_heartbeat", {"p_ok": p_err is None, "p_error": p_err or last_err, "p_version": VERSION})
                last_beat = time.time()
            if dev:
                for j in api.rpc("pending_print_jobs") or []:
                    err = send(dev, job_bytes(conf, j))
                    api.rpc("mark_printed", {"p_id": j["id"], "p_ok": err is None, "p_error": err})
                    if err:
                        log(f"❌ #{j['order_no']} in lỗi: {err}")
                        last_err = err
                        break
                    log(f"🖨 In #{j['order_no']}: {j['title']} – {money(j['total'])}")
                    last_err = None
                    time.sleep(0.3)
            backoff = POLL_S
        except KeyboardInterrupt:
            return
        except Exception as e:
            msg = str(e)
            if msg != last_err:
                log("⚠️ " + msg)
            last_err = msg
            backoff = min(backoff * 2, 30)
        time.sleep(backoff)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--test", action="store_true", help="in 1 tem thử rồi thoát")
    ap.add_argument("--preview", metavar="PNG", help="vẽ tem mẫu ra ảnh rồi thoát")
    a = ap.parse_args()
    conf = load_conf()
    if a.preview:
        render(conf["label_w"], conf["label_h"], lines_for_job(sample_job())).save(a.preview)
        print("Đã lưu", a.preview)
        return
    if a.test:
        dev = find_printer(conf)
        if not dev:
            sys.exit("Không thấy máy in USB. Kiểm tra cáp và bật máy in.")
        err = send(dev, job_bytes(conf, sample_job()))
        if err:
            sys.exit(err)
        print("✅ Đã gửi tem thử tới", dev)
        return
    run(conf)


if __name__ == "__main__":
    main()
