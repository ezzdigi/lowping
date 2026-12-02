package ir.lowping.app

import android.net.TrafficStats
import android.util.Base64
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/** وضعیت مشترک بین Activity و سرویس‌ها + ابزارهای کمکی */
object Core {
    /** آدرس API سرور (پوشه‌ی api روی هاست) — حتماً با / تمام شود */
    const val API_BASE = "https://ezzgame.ir/project2/api/"

    @Volatile var status = "idle"
    @Volatile var ping = -1
    @Volatile var rx0 = 0L
    @Volatile var tx0 = 0L
    @Volatile var onStatus: ((String, String) -> Unit)? = null
    private var pingThread: Thread? = null

    fun emit(s: String, msg: String = "") {
        status = s
        if (s == "connected") {
            rx0 = TrafficStats.getTotalRxBytes(); tx0 = TrafficStats.getTotalTxBytes()
        } else {
            ping = -1; stopPing()
        }
        onStatus?.invoke(s, msg)
    }

    fun startPing(host: String, port: Int) {
        stopPing()
        pingThread = Thread {
            while (!Thread.currentThread().isInterrupted) {
                ping = tcpPing(host, port, 3000)
                try { Thread.sleep(2000) } catch (e: InterruptedException) { break }
            }
        }.also { it.isDaemon = true; it.start() }
    }

    fun stopPing() { pingThread?.interrupt(); pingThread = null }

    fun tcpPing(host: String, port: Int, timeout: Int = 2500): Int = try {
        val t = System.nanoTime()
        Socket().use { it.connect(InetSocketAddress(host, port), timeout) }
        ((System.nanoTime() - t) / 1_000_000).toInt().coerceAtLeast(1)
    } catch (e: Exception) { -1 }

    fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 8000; c.useCaches = false
        c.setRequestProperty("Cache-Control", "no-cache")
        c.setRequestProperty("Pragma", "no-cache")
        c.setRequestProperty("User-Agent", "LOWPiNG/1.1")
        try {
            if (c.responseCode !in 200..299) throw RuntimeException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }


    /** مثل fetch ولی تاریخ سرور (ms) را هم برمی‌گرداند؛ برای چک انقضای اشتراک */
    fun fetchWithDate(url: String): Pair<String, Long> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000; c.useCaches = false
        c.setRequestProperty("User-Agent", "LOWPiNG/1.0")
        try {
            if (c.responseCode !in 200..299) throw RuntimeException("HTTP ${c.responseCode}")
            val body = c.inputStream.bufferedReader().readText()
            return body to c.date
        } finally { c.disconnect() }
    }


    /** درخواست POST با بدنه‌ی JSON؛ کد HTTP و متن پاسخ را برمی‌گرداند (در خطای شبکه Exception می‌دهد) */
    fun postJson(url: String, json: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000; c.useCaches = false
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("User-Agent", "LOWPiNG/1.0")
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        try {
            c.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val st = if (code in 200..299) c.inputStream else c.errorStream
            return code to (st?.bufferedReader()?.use { it.readText() } ?: "")
        } finally { c.disconnect() }
    }

    private val linkRe = Regex("^(vless|vmess|trojan|ss)://", RegexOption.IGNORE_CASE)

    /** لینک‌های v2ray را از متن یا اشتراک (base64) بیرون می‌کشد */
    fun links(text: String): List<String> {
        var t = text.trim()
        if (!t.contains("://")) {
            t = try {
                var s = t.replace('-', '+').replace('_', '/').replace("\\s".toRegex(), "")
                while (s.length % 4 != 0) s += "="
                String(Base64.decode(s, Base64.DEFAULT), Charsets.UTF_8)
            } catch (e: Exception) { t }
        }
        return t.lines().map { it.trim() }.filter { linkRe.containsMatchIn(it) }.distinct()
    }

    private val ipRe = Regex("""\b(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)\b""")

    /** هر IPv4 داخل متن/JSON را برمی‌گرداند (برای فرمت‌های مختلف dns.json) */
    fun ips(text: String): List<String> = ipRe.findAll(text).map { it.value }.distinct().take(4).toList()
}
