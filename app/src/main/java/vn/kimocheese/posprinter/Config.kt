package vn.kimocheese.posprinter

import android.content.Context

object Config {
    // Khoá publishable được phép công khai; dữ liệu được bảo vệ bằng RLS + tài khoản quán.
    const val SUPABASE_URL = "https://pvlnjonjqpamjvsfcujf.supabase.co"
    const val SUPABASE_KEY = "sb_publishable_mNDMVCiqiu-LGZaE-3yRKg_luhV10fW"

    const val POLL_MS = 2000L
    const val HEARTBEAT_MS = 15000L

    private const val PREFS = "kimocheese"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun email(c: Context): String = prefs(c).getString("email", "quan@kimocheese.vn") ?: ""
    fun password(c: Context): String = prefs(c).getString("password", "") ?: ""
    fun labelW(c: Context): Int = prefs(c).getInt("labelW", 50)
    fun labelH(c: Context): Int = prefs(c).getInt("labelH", 30)
    fun invert(c: Context): Boolean = prefs(c).getBoolean("invert", false)
    fun serviceEnabled(c: Context): Boolean = prefs(c).getBoolean("service", false)

    fun saveAccount(c: Context, email: String, password: String) =
        prefs(c).edit().putString("email", email).putString("password", password).apply()

    fun saveLabel(c: Context, w: Int, h: Int, invert: Boolean) =
        prefs(c).edit().putInt("labelW", w).putInt("labelH", h).putBoolean("invert", invert).apply()

    fun setServiceEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("service", on).apply()
}
