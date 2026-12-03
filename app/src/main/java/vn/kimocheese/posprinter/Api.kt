package vn.kimocheese.posprinter

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Gọi Supabase bằng HttpURLConnection (không thư viện ngoài, chạy được trên Android 7). */
class Api(private val email: String, private val password: String) {

    private var accessToken: String? = null
    private var refreshToken: String? = null
    private var expiresAt = 0L

    class ApiException(val code: Int, msg: String) : Exception(msg)

    private fun request(path: String, method: String, body: String?, auth: Boolean): String {
        val conn = URL(Config.SUPABASE_URL + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 10000
        conn.readTimeout = 15000
        conn.setRequestProperty("apikey", Config.SUPABASE_KEY)
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Accept", "application/json")
        if (auth) conn.setRequestProperty("Authorization", "Bearer ${ensureToken()}")
        if (body != null) {
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) {
            if (code == 401) accessToken = null
            throw ApiException(code, "HTTP $code: ${text.take(200)}")
        }
        return text
    }

    @Synchronized
    fun ensureToken(): String {
        val now = System.currentTimeMillis()
        val t = accessToken
        if (t != null && now < expiresAt - 60_000) return t

        val rt = refreshToken
        val json = if (rt != null) {
            try {
                JSONObject(request("/auth/v1/token?grant_type=refresh_token", "POST",
                    JSONObject().put("refresh_token", rt).toString(), false))
            } catch (e: Exception) {
                refreshToken = null
                login()
            }
        } else login()

        accessToken = json.getString("access_token")
        refreshToken = json.optString("refresh_token", null)
        expiresAt = now + json.optLong("expires_in", 3600) * 1000
        return accessToken!!
    }

    private fun login(): JSONObject {
        if (password.isBlank()) throw ApiException(0, "Chưa nhập mật khẩu tài khoản quán")
        Logger.log("Đăng nhập $email…")
        val res = JSONObject(request("/auth/v1/token?grant_type=password", "POST",
            JSONObject().put("email", email).put("password", password).toString(), false))
        Logger.log("✅ Đăng nhập thành công")
        return res
    }

    private fun rpc(name: String, args: JSONObject): String =
        request("/rest/v1/rpc/$name", "POST", args.toString(), true)

    data class Job(
        val id: Long, val orderNo: Int, val title: String, val detail: String,
        val total: Int, val timeText: String, val shopName: String
    )

    fun pendingJobs(): List<Job> {
        val arr = JSONArray(rpc("pending_print_jobs", JSONObject()))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Job(
                o.getLong("id"), o.getInt("order_no"), o.optString("title"),
                if (o.isNull("detail")) "" else o.optString("detail"),
                o.getInt("total"), o.optString("time_text"), o.optString("shop_name", "KIMOCHEESE")
            )
        }
    }

    fun markPrinted(id: Long, ok: Boolean, error: String?) {
        rpc("mark_printed", JSONObject().put("p_id", id).put("p_ok", ok).put("p_error", error ?: JSONObject.NULL))
    }

    fun heartbeat(ok: Boolean, error: String?, version: String) {
        rpc("printer_heartbeat", JSONObject().put("p_ok", ok)
            .put("p_error", error ?: JSONObject.NULL).put("p_version", version))
    }
}
