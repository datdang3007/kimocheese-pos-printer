package vn.kimocheese.posprinter

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Màn hình cài đặt + theo dõi dịch vụ in trên máy POS. */
class MainActivity : Activity() {

    private val actionUsbPermission = "vn.kimocheese.posprinter.USB_PERMISSION"
    private lateinit var usb: UsbManager
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var statusView: TextView
    private lateinit var emailInput: EditText
    private lateinit var passInput: EditText
    private lateinit var sizeSpinner: Spinner
    private lateinit var invertBox: CheckBox
    private val ui = Handler(Looper.getMainLooper())
    private val sizes = listOf(50 to 30, 40 to 30, 60 to 40, 70 to 50, 40 to 25)

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != actionUsbPermission) return
            if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                Logger.log("✅ Đã cấp quyền USB")
                printTest()
            } else Logger.log("❌ Bị từ chối quyền USB")
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            refreshStatus()
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usb = getSystemService(Context.USB_SERVICE) as UsbManager

        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(16, 16, 16, 16) }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(left) }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))

        left.addView(TextView(this).apply {
            text = "KIMOCHEESE IN TEM (v${version()})"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
        })
        statusView = TextView(this).apply { textSize = 16f; setPadding(0, 8, 0, 8) }
        left.addView(statusView)

        emailInput = EditText(this).apply {
            hint = "Email tài khoản quán"
            setText(Config.email(this@MainActivity))
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setSingleLine()
        }
        passInput = EditText(this).apply {
            hint = "Mật khẩu"
            setText(Config.password(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        left.addView(emailInput)
        left.addView(passInput)
        left.addView(button("▶ Lưu & BẬT dịch vụ in") { startPrintService() })
        left.addView(button("⏹ Tắt dịch vụ in") {
            Config.setServiceEnabled(this, false)
            PrintService.stop(this)
        })

        left.addView(TextView(this).apply { text = "Khổ tem:"; setPadding(0, 16, 0, 0) })
        sizeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                sizes.map { "${it.first} x ${it.second} mm" })
            val cur = sizes.indexOf(Config.labelW(this@MainActivity) to Config.labelH(this@MainActivity))
            setSelection(if (cur >= 0) cur else 0)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { saveLabel() }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        left.addView(sizeSpinner)
        invertBox = CheckBox(this).apply {
            text = "Đảo màu"
            isChecked = Config.invert(this@MainActivity)
            setOnCheckedChangeListener { _, _ -> saveLabel() }
        }
        left.addView(invertBox)
        left.addView(button("In tem thử") { printTestWithPermission() })
        left.addView(button("Đẩy giấy 1 tem") {
            val p = LabelPrinter.findPrinter(usb)
            if (p == null) Logger.log("❌ Không thấy máy in")
            else Thread {
                val err = LabelPrinter.send(usb, p, "FORMFEED\r\n".toByteArray())
                if (err != null) Logger.log("❌ $err")
            }.start()
        })
        left.addView(button("Xoá log") { Logger.clear(); logView.text = "" })

        logView = TextView(this).apply { textSize = 13f; typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        logScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F2F2F2")); setPadding(12, 12, 12, 12); addView(logView)
        }
        root.addView(logScroll, LinearLayout.LayoutParams(0, MATCH_PARENT, 1.4f).apply { leftMargin = 16 })
        setContentView(root)

        val filter = IntentFilter(actionUsbPermission)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(usbReceiver, filter)

        logView.text = Logger.all()
        Logger.listener = { line ->
            runOnUiThread {
                logView.append(if (logView.text.isEmpty()) line else "\n$line")
                logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
            }
        }

        // Đã bật trước đó thì mở app là tự chạy lại dịch vụ
        if (Config.serviceEnabled(this) && Config.password(this).isNotBlank() && !PrintService.running) {
            PrintService.start(this)
        }
    }

    override fun onResume() { super.onResume(); ui.post(tick) }
    override fun onPause() { ui.removeCallbacks(tick); super.onPause() }

    override fun onDestroy() {
        Logger.listener = null
        try { unregisterReceiver(usbReceiver) } catch (ignored: Exception) {}
        super.onDestroy()
    }

    private fun refreshStatus() {
        val printer = LabelPrinter.findPrinter(usb)
        val p = when {
            printer == null -> "❌ không thấy máy in"
            !usb.hasPermission(printer.device) -> "⚠️ chưa cấp quyền USB (bấm In tem thử)"
            else -> "✅ máy in sẵn sàng"
        }
        val s = if (PrintService.running) "🟢 Dịch vụ: ${PrintService.lastStatus}" else "⚪ Dịch vụ đang TẮT"
        statusView.text = "$s\n$p"
    }

    private fun startPrintService() {
        val email = emailInput.text.toString().trim()
        val pass = passInput.text.toString()
        if (email.isEmpty() || pass.isEmpty()) { Logger.log("❌ Nhập email và mật khẩu trước"); return }
        val changed = email != Config.email(this) || pass != Config.password(this)
        Config.saveAccount(this, email, pass)
        Config.setServiceEnabled(this, true)
        if (changed && PrintService.running) PrintService.stop(this)
        ui.postDelayed({ PrintService.start(this) }, if (changed) 800L else 0L)
    }

    private fun saveLabel() {
        val (w, h) = sizes[sizeSpinner.selectedItemPosition.coerceAtLeast(0)]
        Config.saveLabel(this, w, h, invertBox.isChecked)
    }

    private fun printTestWithPermission() {
        val p = LabelPrinter.findPrinter(usb)
        if (p == null) { Logger.log("❌ Không thấy máy in USB"); return }
        if (usb.hasPermission(p.device)) { printTest(); return }
        Logger.log("Đang xin quyền USB… chọn OK và tick 'Dùng theo mặc định'")
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        usb.requestPermission(p.device,
            PendingIntent.getBroadcast(this, 0, Intent(actionUsbPermission).setPackage(packageName), flags))
    }

    private fun printTest() {
        val p = LabelPrinter.findPrinter(usb) ?: return
        val now = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date())
        val job = Api.Job(0, 0, "Tô trái cây · Mix Xoài + Chanh leo", "Trân châu, Dừa khô, Thêm hoa quả",
            60000, now, "KIMOCHEESE")
        val data = LabelPrinter.buildTspl(Config.labelW(this), Config.labelH(this),
            LabelPrinter.linesForJob(job), Config.invert(this))
        Thread {
            val err = LabelPrinter.send(usb, p, data)
            Logger.log(if (err == null) "✅ Đã in tem thử" else "❌ $err")
        }.start()
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 15f
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = 8 }
    }

    private fun version(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) { "?" }
}
