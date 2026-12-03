package vn.kimocheese.posprinter

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Log dùng chung giữa dịch vụ in và màn hình. Giữ 300 dòng gần nhất. */
object Logger {
    private val lines = ArrayDeque<String>()
    @Volatile var listener: ((String) -> Unit)? = null

    @Synchronized
    fun log(msg: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "[$time] $msg"
        lines.addLast(line)
        while (lines.size > 300) lines.removeFirst()
        listener?.invoke(line)
    }

    @Synchronized
    fun all(): String = lines.joinToString("\n")

    @Synchronized
    fun clear() = lines.clear()
}
