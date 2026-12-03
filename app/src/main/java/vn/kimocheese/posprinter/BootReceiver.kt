package vn.kimocheese.posprinter

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Bật máy POS là tự chạy dịch vụ in (nếu đã bật trước đó). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Config.serviceEnabled(context) && Config.password(context).isNotBlank()) {
            PrintService.start(context)
        }
    }
}
