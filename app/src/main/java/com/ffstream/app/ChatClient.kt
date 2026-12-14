package com.ffstream.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object ChatClient {

    private const val SCOPE = "https://www.googleapis.com/auth/youtube"
    private const val API = "https://www.googleapis.com/youtube/v3"

    class Msg(val author: String, val text: String)

    class DeviceCode(
        val deviceCode: String,
        val userCode: String,
        val url: String,
        val interval: Int,
        val expiresIn: Int
    )

    class Page(val msgs: List<Msg>, val nextToken: String, val waitMs: Long)

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("ffchat", Context.MODE_PRIVATE)

    fun clientId(ctx: Context): String = prefs(ctx).getString("cid", "") ?: ""

    fun clientSecret(ctx: Context): String = prefs(ctx).getString("csec", "") ?: ""

    fun saveCredentials(ctx: Context, id: String, secret: String) {
        prefs(ctx).edit().putString("cid", id).putString("csec", secret).apply()
    }

    fun isConnected(ctx: Context): Boolean =
        (prefs(ctx).getString("refresh", "") ?: "").isNotEmpty()

    fun disconnect(ctx: Context) {
        prefs(ctx).edit().remove("refresh").remove("access").remove("expiry").apply()
    }

    // ---------- Small network helpers (call these from a background thread) ----------

    private fun form(vararg p: Pair<String, String>): String =
        p.joinToString("&") {
            URLEncoder.encode(it.first, "UTF-8") + "=" + URLEncoder.encode(it.second, "UTF-8")
        }

    private fun http(
        method: String,
        url: String,
        body: String?,
        contentType: String?,
        token: String?
    ): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("Accept", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                if (contentType != null) c.setRequestProperty("Content-Type", contentType)
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return Pair(code, text)
        } finally {
            c.disconnect()
        }
    }

    private fun apiError(text: String, code: Int): String {
        return try {
            val e = JSONObject(text).getJSONObject("error")
            val reason = e.optJSONArray("errors")?.optJSONObject(0)?.optString("reason", "") ?: ""
            when (reason) {
                "quotaExceeded", "dailyLimitExceeded" ->
                    "Google's free daily limit is over. Try again tomorrow"
                "liveChatEnded" -> "The live chat has ended"
                "liveChatDisabled" -> "Live chat is turned off for this stream"
                "rateLimitExceeded" -> "Too fast. Please wait a moment"
                else -> e.optString("message", "Error $code")
            }
        } catch (ex: Exception) {
            "Error $code"
        }
    }

    // ---------- Login (device code flow) ----------

    fun startDeviceAuth(ctx: Context): DeviceCode {
        val (code, text) = http(
            "POST", "https://oauth2.googleapis.com/device/code",
            form("client_id" to clientId(ctx), "scope" to SCOPE),
            "application/x-www-form-urlencoded", null
        )
        if (code != 200) {
            val msg = try {
                JSONObject(text).optString("error_description", "Login error $code")
            } catch (e: Exception) {
                "Login error $code"
            }
            throw Exception(msg)
        }
        val j = JSONObject(text)
        return DeviceCode(
            j.getString("device_code"),
            j.getString("user_code"),
            j.optString("verification_url", "https://www.google.com/device"),
            j.optInt("interval", 5),
            j.optInt("expires_in", 1800)
        )
    }

    // Returns 0 = connected, 1 = still waiting, 2 = slow down
    fun pollOnce(ctx: Context, deviceCode: String): Int {
        val (code, text) = http(
            "POST", "https://oauth2.googleapis.com/token",
            form(
                "client_id" to clientId(ctx),
                "client_secret" to clientSecret(ctx),
                "device_code" to deviceCode,
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"
            ),
            "application/x-www-form-urlencoded", null
        )
        val j = JSONObject(text)
        if (code == 200) {
            saveTokens(ctx, j.optString("refresh_token", ""), j.getString("access_token"), j.optInt("expires_in", 3600))
            return 0
        }
        return when (j.optString("error")) {
            "authorization_pending" -> 1
            "slow_down" -> 2
            else -> throw Exception(j.optString("error_description", j.optString("error", "Login failed")))
        }
    }

    private fun saveTokens(ctx: Context, refresh: String, access: String, expiresIn: Int) {
        val e = prefs(ctx).edit()
        if (refresh.isNotEmpty()) e.putString("refresh", refresh)
        e.putString("access", access)
        e.putLong("expiry", System.currentTimeMillis() + expiresIn * 1000L)
        e.apply()
    }

    private fun accessToken(ctx: Context): String {
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        val saved = p.getString("access", "") ?: ""
        if (saved.isNotEmpty() && now < p.getLong("expiry", 0L) - 60000L) return saved

        val refresh = p.getString("refresh", "") ?: ""
        if (refresh.isEmpty()) throw Exception("Please connect YouTube in the FF Stream app first")

        val (code, text) = http(
            "POST", "https://oauth2.googleapis.com/token",
            form(
                "client_id" to clientId(ctx),
                "client_secret" to clientSecret(ctx),
                "refresh_token" to refresh,
                "grant_type" to "refresh_token"
            ),
            "application/x-www-form-urlencoded", null
        )
        val j = JSONObject(text)
        if (code != 200) {
            if (j.optString("error") == "invalid_grant") {
                disconnect(ctx)
                throw Exception("Login expired. Please connect YouTube again")
            }
            throw Exception(j.optString("error_description", "Login error $code"))
        }
        val at = j.getString("access_token")
        saveTokens(ctx, "", at, j.optInt("expires_in", 3600))
        return at
    }

    // ---------- Live chat ----------

    fun findLiveChatId(ctx: Context): String {
        val token = accessToken(ctx)
        val (code, text) = http(
            "GET",
            "$API/liveBroadcasts?part=snippet&broadcastStatus=active&broadcastType=all&maxResults=5",
            null, null, token
        )
        if (code != 200) throw Exception(apiError(text, code))
        val items = JSONObject(text).optJSONArray("items")
        if (items == null || items.length() == 0) {
            throw Exception("No live stream found. Press Go Live in YouTube Studio first")
        }
        val id = items.getJSONObject(0).getJSONObject("snippet").optString("liveChatId", "")
        if (id.isEmpty()) throw Exception("Live chat is not available for this stream")
        return id
    }

    fun fetchMessages(ctx: Context, chatId: String, pageToken: String?): Page {
        val token = accessToken(ctx)
        var url = "$API/liveChat/messages?liveChatId=" + URLEncoder.encode(chatId, "UTF-8") +
            "&part=snippet,authorDetails&maxResults=200"
        if (!pageToken.isNullOrEmpty()) {
            url += "&pageToken=" + URLEncoder.encode(pageToken, "UTF-8")
        }
        val (code, text) = http("GET", url, null, null, token)
        if (code != 200) throw Exception(apiError(text, code))

        val j = JSONObject(text)
        val list = ArrayList<Msg>()
        val items = j.optJSONArray("items")
        if (items != null) {
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val sn = item.optJSONObject("snippet") ?: continue
                val author = item.optJSONObject("authorDetails")?.optString("displayName", "") ?: ""
                when (sn.optString("type")) {
                    "textMessageEvent" -> list.add(Msg(author, sn.optString("displayMessage", "")))
                    "superChatEvent" -> {
                        val d = sn.optJSONObject("superChatDetails")
                        val amount = d?.optString("amountDisplayString", "") ?: ""
                        val comment = d?.optString("userComment", "") ?: ""
                        list.add(Msg(author, "[Super Chat $amount] $comment"))
                    }
                }
            }
        }
        val wait = maxOf(j.optLong("pollingIntervalMillis", 5000L), 4000L)
        return Page(list, j.optString("nextPageToken", ""), wait)
    }

    fun sendMessage(ctx: Context, chatId: String, message: String) {
        val token = accessToken(ctx)
        val body = JSONObject()
            .put(
                "snippet", JSONObject()
                    .put("liveChatId", chatId)
                    .put("type", "textMessageEvent")
                    .put("textMessageDetails", JSONObject().put("messageText", message))
            )
            .toString()
        val (code, text) = http(
            "POST", "$API/liveChat/messages?part=snippet",
            body, "application/json; charset=UTF-8", token
        )
        if (code !in 200..299) throw Exception(apiError(text, code))
    }
}
