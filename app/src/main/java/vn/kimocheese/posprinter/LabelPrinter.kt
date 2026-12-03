package vn.kimocheese.posprinter

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.ByteArrayOutputStream
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Vẽ tem thành ảnh, đổi sang lệnh TSPL, gửi qua USB tới Xprinter XP-350B. */
object LabelPrinter {

    data class Port(val device: UsbDevice, val iface: UsbInterface, val out: UsbEndpoint)
    data class Line(val text: String, val sizeRatio: Float, val bold: Boolean, val maxLines: Int = 1)

    fun money(v: Int): String {
        val f = DecimalFormat("#,###", DecimalFormatSymbols(Locale.US).apply { groupingSeparator = '.' })
        return f.format(v) + "đ"
    }

    fun linesForJob(j: Api.Job): List<Line> {
        val out = mutableListOf(
            Line("${j.shopName} · #${j.orderNo}", 0.10f, true),
            Line(j.title, 0.14f, true, 2)
        )
        if (j.detail.isNotBlank()) out.add(Line("+ ${j.detail}", 0.095f, false, 2))
        out.add(Line(money(j.total), 0.17f, true))
        out.add(Line(j.timeText, 0.08f, false))
        return out
    }

    fun findPrinter(usb: UsbManager): Port? {
        var fallback: Port? = null
        for (d in usb.deviceList.values) {
            for (i in 0 until d.interfaceCount) {
                val itf = d.getInterface(i)
                for (e in 0 until itf.endpointCount) {
                    val ep = itf.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_OUT) {
                        val p = Port(d, itf, ep)
                        if (itf.interfaceClass == UsbConstants.USB_CLASS_PRINTER) return p
                        if (fallback == null) fallback = p
                    }
                }
            }
        }
        return fallback
    }

    /** Trả về null nếu thành công, hoặc thông báo lỗi. */
    @Synchronized
    fun send(usb: UsbManager, p: Port, data: ByteArray): String? {
        if (!usb.hasPermission(p.device)) return "Chưa cấp quyền USB: mở app, bấm 'In tem thử' và chọn OK"
        val conn = usb.openDevice(p.device) ?: return "Không mở được máy in (app khác đang giữ? tắt FABi)"
        try {
            if (!conn.claimInterface(p.iface, true)) return "Không chiếm được cổng máy in"
            var offset = 0
            while (offset < data.size) {
                val len = minOf(4096, data.size - offset)
                val sent = conn.bulkTransfer(p.out, data, offset, len, 5000)
                if (sent < 0) return "Gửi lỗi tại byte $offset/${data.size} (máy in tắt/hết giấy?)"
                offset += sent
            }
            return null
        } catch (e: Exception) {
            return "${e.javaClass.simpleName}: ${e.message}"
        } finally {
            try { conn.releaseInterface(p.iface) } catch (ignored: Exception) {}
            conn.close()
        }
    }

    fun buildTspl(wMm: Int, hMm: Int, lines: List<Line>, invert: Boolean): ByteArray {
        val bmp = render(wMm, hMm, lines)
        val out = ByteArrayOutputStream()
        out.write(header(wMm, hMm).toByteArray(Charsets.US_ASCII))
        out.write("BITMAP 0,0,${(bmp.width + 7) / 8},${bmp.height},0,".toByteArray(Charsets.US_ASCII))
        out.write(toBits(bmp, invert))
        out.write("\r\nPRINT 1,1\r\n".toByteArray(Charsets.US_ASCII))
        bmp.recycle()
        return out.toByteArray()
    }

    fun header(wMm: Int, hMm: Int) =
        "SIZE $wMm mm,$hMm mm\r\nGAP 2 mm,0 mm\r\nDIRECTION 1\r\nREFERENCE 0,0\r\nDENSITY 8\r\nCLS\r\n"

    /** 203 dpi ≈ 8 chấm/mm. Chữ tự thu nhỏ; quá dài thì xuống dòng (tối đa maxLines). */
    fun render(wMm: Int, hMm: Int, lines: List<Line>): Bitmap {
        val w = wMm * 8
        val h = hMm * 8
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val margin = w * 0.04f
        val maxW = w - 2 * margin
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }

        var y = margin * 0.8f
        for (line in lines) {
            paint.typeface = if (line.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            val full = h * line.sizeRatio
            val minSize = full * 0.72f
            var size = full
            paint.textSize = size
            while (paint.measureText(line.text) > maxW && size > minSize) {
                size -= 1f
                paint.textSize = size
            }
            val rows = if (paint.measureText(line.text) <= maxW) listOf(line.text)
                       else wrap(line.text, paint, maxW, line.maxLines)
            for (r in rows) {
                val fm = paint.fontMetrics
                y += -fm.ascent
                c.drawText(r, margin, y, paint)
                y += fm.descent + h * 0.01f
            }
        }
        return bmp
    }

    private fun wrap(text: String, paint: Paint, maxW: Float, maxLines: Int): List<String> {
        val words = text.split(" ")
        val rows = mutableListOf<String>()
        var cur = ""
        for (word in words) {
            val next = if (cur.isEmpty()) word else "$cur $word"
            if (paint.measureText(next) <= maxW || cur.isEmpty()) cur = next
            else { rows.add(cur); cur = word }
        }
        if (cur.isNotEmpty()) rows.add(cur)
        if (rows.size <= maxLines) return rows
        val kept = rows.take(maxLines).toMutableList()
        var last = kept.last()
        while (last.isNotEmpty() && paint.measureText("$last…") > maxW) last = last.dropLast(1)
        kept[kept.size - 1] = "$last…"
        return kept
    }

    /** TSPL BITMAP: bit 0 = chấm đen (đã kiểm chứng trên XP-350B). */
    private fun toBits(bmp: Bitmap, invert: Boolean): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val bpr = (w + 7) / 8
        val out = ByteArray(bpr * h)
        val px = IntArray(w)
        for (y in 0 until h) {
            bmp.getPixels(px, 0, w, 0, y, w, 1)
            for (bx in 0 until bpr) {
                var b = if (invert) 0x00 else 0xFF
                for (bit in 0 until 8) {
                    val x = bx * 8 + bit
                    if (x >= w) continue
                    val p = px[x]
                    val lum = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
                    if (lum < 140) b = if (invert) b or (0x80 shr bit) else b and (0x80 shr bit).inv()
                }
                out[y * bpr + bx] = (b and 0xFF).toByte()
            }
        }
        return out
    }
}
