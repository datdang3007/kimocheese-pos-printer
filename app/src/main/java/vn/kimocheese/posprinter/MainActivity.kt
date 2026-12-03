package vn.kimocheese.posprinter

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

/**
 * APK THỬ – bước 1.
 * Mục tiêu: chứng minh máy POS (Android 7.1.2) làm được 3 việc:
 *  1. Gọi HTTPS (Supabase) không lỗi chứng chỉ.
 *  2. Thấy máy in tem Xprinter XP-350B qua USB.
 *  3. In tem tiếng Việt có dấu (vẽ thành ảnh, gửi lệnh TSPL BITMAP).
 */
class MainActivity : Activity() {

    private val actionUsbPermission = "vn.kimocheese.posprinter.USB_PERMISSION"

    private lateinit var usbManager: UsbManager
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var sizeSpinner: Spinner
    private lateinit var invertBox: CheckBox
    private lateinit var supabaseInput: EditText

    private var pendingAfterPermission: (() -> Unit)? = null

    private val labelSizes = listOf(50 to 30, 40 to 30, 60 to 40, 70 to 50, 40 to 25)

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != actionUsbPermission) return
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            if (granted) {
                log("✅ Đã được cấp quyền USB")
                val next = pendingAfterPermission
                pendingAfterPermission = null
                next?.invoke()
            } else {
                log("❌ Bị từ chối quyền USB. Bấm lại và chọn OK.")
                pendingAfterPermission = null
            }
        }
    }

    // ---------------------------------------------------------------- UI

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 16, 16, 16)
        }

        // Cột trái: các nút
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val leftScroll = ScrollView(this).apply { addView(left) }
        root.addView(leftScroll, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))

        left.addView(TextView(this).apply {
            text = "KIMOCHEESE – APK THỬ (v${appVersion()})"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
        })

        supabaseInput = EditText(this).apply {
            hint = "URL Supabase (không bắt buộc), vd https://abc.supabase.co"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            textSize = 13f
            setSingleLine()
        }
        left.addView(supabaseInput)
        left.addView(button("1. Kiểm tra mạng (HTTPS)") { testHttps() })

        left.addView(button("2. Tìm máy in USB") { listUsbDevices() })

        left.addView(TextView(this).apply { text = "Khổ tem:"; textSize = 14f })
        sizeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                labelSizes.map { "${it.first} x ${it.second} mm" }
            )
        }
        left.addView(sizeSpinner)
        invertBox = CheckBox(this).apply { text = "Đảo màu (nếu tem in ra bị đen/ngược màu)" }
        left.addView(invertBox)

        left.addView(button("3. In tem thử TIẾNG VIỆT (ảnh)") { withPrinter { d, i, e -> printBitmapTest(d, i, e) } })
        left.addView(button("4. In tem chữ không dấu (dự phòng)") { withPrinter { d, i, e -> printTextTest(d, i, e) } })
        left.addView(button("5. Đẩy giấy 1 tem") { withPrinter { d, i, e -> send(d, i, e, "FORMFEED\r\n".toByteArray()) } })
        left.addView(button("Xoá log") { logView.text = "" })

        // Cột phải: log
        logView = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        logScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F2F2F2"))
            setPadding(12, 12, 12, 12)
            addView(logView)
        }
        root.addView(logScroll, LinearLayout.LayoutParams(0, MATCH_PARENT, 1.4f).apply { leftMargin = 16 })

        setContentView(root)

        val filter = IntentFilter(actionUsbPermission)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(usbReceiver, filter)
        }

        log("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), " +
            "máy ${Build.MANUFACTURER} ${Build.MODEL}, ABI ${Build.SUPPORTED_ABIS.joinToString()}")
        log("Làm lần lượt nút 1 → 2 → 3, rồi chụp màn hình gửi lại.")
    }

    override fun onDestroy() {
        try { unregisterReceiver(usbReceiver) } catch (ignored: Exception) {}
        super.onDestroy()
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = 8 }
    }

    private fun appVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (ignored: Exception) { "?" }

    private fun log(msg: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        runOnUiThread {
            logView.append("[$time] $msg\n")
            logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    // ---------------------------------------------------------- 1. HTTPS

    private fun testHttps() {
        val urls = mutableListOf(
            "https://supabase.com",
            "https://github.com",
            "https://valid-isrgrootx1.letsencrypt.org/"
        )
        val custom = supabaseInput.text.toString().trim().trimEnd('/')
        if (custom.startsWith("https://")) urls.add(0, "$custom/rest/v1/")

        log("--- Kiểm tra HTTPS ---")
        Thread {
            for (u in urls) {
                try {
                    val conn = URL(u).openConnection() as HttpsURLConnection
                    conn.connectTimeout = 10000
                    conn.readTimeout = 10000
                    conn.instanceFollowRedirects = false
                    val code = conn.responseCode
                    conn.disconnect()
                    // 401/404 vẫn là OK: nghĩa là kết nối bảo mật đã thành công
                    log("✅ $u → HTTP $code (SSL OK)")
                } catch (e: javax.net.ssl.SSLException) {
                    log("❌ $u → LỖI SSL: ${e.javaClass.simpleName}: ${e.message}")
                } catch (e: Exception) {
                    log("⚠️ $u → ${e.javaClass.simpleName}: ${e.message}")
                }
            }
            log("--- Xong kiểm tra HTTPS ---")
        }.start()
    }

    // ------------------------------------------------------------ 2. USB

    private data class PrinterPort(val device: UsbDevice, val iface: UsbInterface, val out: UsbEndpoint)

    private fun listUsbDevices() {
        val devices = usbManager.deviceList.values
        log("--- Thiết bị USB: ${devices.size} ---")
        if (devices.isEmpty()) {
            log("Không thấy thiết bị USB nào. Kiểm tra dây và bật máy in.")
            return
        }
        for (d in devices) {
            val name = try { "${d.manufacturerName ?: ""} ${d.productName ?: ""}".trim() } catch (ignored: Exception) { "" }
            log("• ${d.deviceName}  VID=${hex(d.vendorId)} PID=${hex(d.productId)}  $name")
            for (i in 0 until d.interfaceCount) {
                val itf = d.getInterface(i)
                val eps = (0 until itf.endpointCount).joinToString { idx ->
                    val ep = itf.getEndpoint(idx)
                    val dir = if (ep.direction == UsbConstants.USB_DIR_OUT) "OUT" else "IN"
                    val type = when (ep.type) {
                        UsbConstants.USB_ENDPOINT_XFER_BULK -> "BULK"
                        UsbConstants.USB_ENDPOINT_XFER_INT -> "INT"
                        else -> "T${ep.type}"
                    }
                    "$type-$dir"
                }
                log("    interface $i: class=${itf.interfaceClass} ($eps)")
            }
            log("    quyền USB: ${if (usbManager.hasPermission(d)) "CÓ" else "chưa"}")
        }
        val p = findPrinter()
        if (p != null) log("👉 Chọn máy in: VID=${hex(p.device.vendorId)} PID=${hex(p.device.productId)}")
        else log("❌ Không tìm thấy cổng in (BULK-OUT).")
    }

    private fun findPrinter(): PrinterPort? {
        var fallback: PrinterPort? = null
        for (d in usbManager.deviceList.values) {
            for (i in 0 until d.interfaceCount) {
                val itf = d.getInterface(i)
                for (e in 0 until itf.endpointCount) {
                    val ep = itf.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_OUT) {
                        val port = PrinterPort(d, itf, ep)
                        if (itf.interfaceClass == UsbConstants.USB_CLASS_PRINTER) return port
                        if (fallback == null) fallback = port
                    }
                }
            }
        }
        return fallback
    }

    /** Tìm máy in, xin quyền nếu cần, rồi chạy action trên luồng nền. */
    private fun withPrinter(action: (UsbDevice, UsbInterface, UsbEndpoint) -> Unit) {
        val p = findPrinter()
        if (p == null) {
            log("❌ Không thấy máy in USB. Bấm nút 2 để xem chi tiết.")
            return
        }
        val run = { Thread { action(p.device, p.iface, p.out) }.start() }
        if (usbManager.hasPermission(p.device)) {
            run()
        } else {
            log("Đang xin quyền USB… chọn OK (và tick 'Dùng theo mặc định' nếu có).")
            pendingAfterPermission = run
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(
                this, 0, Intent(actionUsbPermission).setPackage(packageName), flags
            )
            usbManager.requestPermission(p.device, pi)
        }
    }

    private fun send(device: UsbDevice, iface: UsbInterface, out: UsbEndpoint, data: ByteArray): Boolean {
        val conn = usbManager.openDevice(device)
        if (conn == null) {
            log("❌ Không mở được máy in (openDevice null). Có app khác đang giữ máy in? Thử tắt FABi.")
            return false
        }
        try {
            if (!conn.claimInterface(iface, true)) {
                log("❌ claimInterface thất bại. Có app khác đang dùng máy in?")
                return false
            }
            var offset = 0
            val chunk = 4096
            while (offset < data.size) {
                val len = minOf(chunk, data.size - offset)
                val sent = conn.bulkTransfer(out, data, offset, len, 5000)
                if (sent < 0) {
                    log("❌ Gửi lỗi tại byte $offset/${data.size}")
                    return false
                }
                offset += sent
            }
            log("✅ Đã gửi ${data.size} byte tới máy in")
            return true
        } catch (e: Exception) {
            log("❌ Lỗi gửi: ${e.javaClass.simpleName}: ${e.message}")
            return false
        } finally {
            try { conn.releaseInterface(iface) } catch (ignored: Exception) {}
            conn.close()
        }
    }

    // ------------------------------------------------------- 3. In tem

    private fun selectedSize(): Pair<Int, Int> = labelSizes[sizeSpinner.selectedItemPosition.coerceAtLeast(0)]

    private fun tsplHeader(wMm: Int, hMm: Int) =
        "SIZE $wMm mm,$hMm mm\r\n" +
        "GAP 2 mm,0 mm\r\n" +
        "DIRECTION 1\r\n" +
        "REFERENCE 0,0\r\n" +
        "DENSITY 8\r\n" +
        "CLS\r\n"

    private fun printTextTest(d: UsbDevice, i: UsbInterface, e: UsbEndpoint) {
        val (w, h) = selectedSize()
        log("In tem chữ $w x $h mm…")
        val cmd = tsplHeader(w, h) +
            "TEXT 16,16,\"3\",0,1,1,\"KIMOCHEESE TEST\"\r\n" +
            "TEXT 16,70,\"2\",0,1,1,\"To trai cay dac biet\"\r\n" +
            "TEXT 16,110,\"3\",0,1,1,\"45.000d\"\r\n" +
            "PRINT 1,1\r\n"
        send(d, i, e, cmd.toByteArray(Charsets.US_ASCII))
    }

    private fun printBitmapTest(d: UsbDevice, i: UsbInterface, e: UsbEndpoint) {
        val (wMm, hMm) = selectedSize()
        val now = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date())
        val bmp = renderLabel(
            wMm, hMm,
            listOf(
                Line("MANG VỀ · #0001 · THỬ", 0.09f, false),
                Line("Tô trái cây Đặc biệt (L)", 0.15f, true),
                Line("+ Sữa chua, thêm xoài, bớt đá", 0.10f, false),
                Line("45.000đ", 0.19f, true),
                Line(now, 0.08f, false)
            )
        )
        val data = toTsplBitmap(bmp, invertBox.isChecked)
        log("In tem ảnh $wMm x $hMm mm (${bmp.width}x${bmp.height} chấm, đảo màu=${invertBox.isChecked})…")
        val out = ByteArrayOutputStream()
        out.write(tsplHeader(wMm, hMm).toByteArray(Charsets.US_ASCII))
        out.write("BITMAP 0,0,${(bmp.width + 7) / 8},${bmp.height},0,".toByteArray(Charsets.US_ASCII))
        out.write(data)
        out.write("\r\nPRINT 1,1\r\n".toByteArray(Charsets.US_ASCII))
        send(d, i, e, out.toByteArray())
    }

    private data class Line(val text: String, val sizeRatio: Float, val bold: Boolean)

    /** Vẽ tem thành ảnh trắng đen. 203 dpi ≈ 8 chấm/mm. */
    private fun renderLabel(wMm: Int, hMm: Int, lines: List<Line>): Bitmap {
        val w = wMm * 8
        val h = hMm * 8
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val margin = (w * 0.04f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }

        var y = margin
        for (line in lines) {
            paint.typeface = if (line.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            var size = h * line.sizeRatio
            paint.textSize = size
            while (paint.measureText(line.text) > w - 2 * margin && size > 10f) {
                size -= 1f
                paint.textSize = size
            }
            val fm = paint.fontMetrics
            y += -fm.ascent
            c.drawText(line.text, margin, y, paint)
            y += fm.descent + h * 0.015f
        }
        return bmp
    }

    /**
     * TSPL BITMAP: mỗi bit 1 chấm, MSB trước. Mặc định bit 0 = chấm đen (chuẩn TSC/Xprinter).
     * Nếu in ra ngược màu thì tick "Đảo màu".
     */
    private fun toTsplBitmap(bmp: Bitmap, invert: Boolean): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val bytesPerRow = (w + 7) / 8
        val out = ByteArray(bytesPerRow * h)
        val pixels = IntArray(w)
        for (y in 0 until h) {
            bmp.getPixels(pixels, 0, w, 0, y, w, 1)
            for (bx in 0 until bytesPerRow) {
                var b = if (invert) 0x00 else 0xFF
                for (bit in 0 until 8) {
                    val x = bx * 8 + bit
                    if (x >= w) continue
                    val p = pixels[x]
                    val lum = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
                    val black = lum < 140
                    if (black) {
                        b = if (invert) b or (0x80 shr bit) else b and (0x80 shr bit).inv()
                    }
                }
                out[y * bytesPerRow + bx] = (b and 0xFF).toByte()
            }
        }
        return out
    }

    private fun hex(v: Int) = "0x" + v.toString(16).padStart(4, '0').uppercase()
}
