package ir.lowping.app

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.net.TrafficStats
import android.net.VpnService
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.WebViewAssetLoader
import libv2ray.Libv2ray
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private var vpnLatch: CountDownLatch? = null
    @Volatile private var vpnGranted = false
    @Volatile private var busy = false

    private val vpnLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vpnGranted = it.resultCode == RESULT_OK
        vpnLatch?.countDown()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#05030f"))
        setContentView(web)

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "NLBridge")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(r.url)

            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (r.url.host == "appassets.androidplatform.net") return false
                startActivity(Intent(Intent.ACTION_VIEW, r.url)); return true
            }

            override fun onPageFinished(v: WebView, url: String) {
                if (Core.status == "connected") push("connected", "LOWPiNG")
            }
        }
        Core.onStatus = { s, m -> push(s, m) }
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    override fun onDestroy() { Core.onStatus = null; super.onDestroy() }

    private fun push(s: String, m: String) {
        runOnUiThread {
            web.evaluateJavascript(
                "window.__nlOnStatus&&window.__nlOnStatus(${JSONObject.quote(s)},${JSONObject.quote(m)})", null
            )
        }
    }

    private fun requestVpn(): Boolean {
        val i = VpnService.prepare(this) ?: return true
        vpnGranted = false; vpnLatch = CountDownLatch(1)
        runOnUiThread { vpnLauncher.launch(i) }
        vpnLatch!!.await(90, TimeUnit.SECONDS)
        return vpnGranted
    }

    private fun stopAll() {
        WgController.down()
        XrayVpnService.instance?.stopVpn()
    }

    /** از بین لینک‌ها کم‌پینگ‌ترین کانفیگ «واقعاً کارکن» را پیدا می‌کند */
    private fun pickBest(links: List<String>): Proxy? {
        val parsed = links.distinct().mapNotNull { XrayConfig.parse(it) }.shuffled().take(120)
        if (parsed.isEmpty()) return null
        val pool = Executors.newFixedThreadPool(32)
        val alive = try {
            parsed.map { p -> pool.submit(java.util.concurrent.Callable { p to Core.tcpPing(p.host, p.port) }) }
                .map { it.get() }.filter { it.second > 0 }.sortedBy { it.second }
        } finally { pool.shutdownNow() }
        for ((p, _) in alive.take(12)) {
            if (!XrayConfig.resolve(p)) continue
            val d = try { Libv2ray.measureOutboundDelay(XrayConfig.build(p.outbound, false), XrayConfig.TEST_URL) } catch (e: Throwable) { -1L }
            if (d > 0) return p
        }
        return null
    }

    private fun doConnect(p: JSONObject) {
        fun fail(m: String) { busy = false; Core.emit("error", m) }
        try {
            if (!requestVpn()) return fail("مجوز VPN داده نشد")
            stopAll()
            val games = p.optJSONArray("games")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()
            var links: List<String> = emptyList(); var dns: List<String> = emptyList(); var wg: String? = null
            var title = p.optString("name", "LOWPiNG")

            when (p.optString("kind")) {
                "dns" -> { val d = p.getJSONObject("dns"); dns = Core.ips(d.toString()); title = "DNS " + d.optString("name") }
                "server" -> { links = Core.links(Core.fetch(p.getString("sourceUrl"))) }
                "sub" -> {
                    val u = p.getJSONArray("urls")
                    links = List(u.length()) { u.getString(it) }.flatMap { try { Core.links(Core.fetch(it)) } catch (e: Exception) { emptyList() } }
                }
                "custom" -> {
                    val it = p.getJSONObject("item"); val v = it.getString("value").trim()
                    title = it.optString("name", title)
                    when (it.getString("type")) {
                        "dns" -> dns = Core.ips(v)
                        "wg" -> wg = v
                        else -> links = if (v.startsWith("http", true)) Core.links(Core.fetch(v)) else Core.links(v)
                    }
                }
            }

            if (wg != null) {
                WgController.up(this, wg, games)
                Core.emit("connected", title); Core.startPing("1.1.1.1", 443); busy = false; return
            }
            if (links.isEmpty()) {
                if (dns.isEmpty()) return fail("کانفیگ یا DNS معتبری پیدا نشد")
                startXray(null, dns, games, true, title); return
            }
            val best = pickBest(links) ?: return fail("هیچ کانفیگ سالمی پیدا نشد؛ لینک دیگری امتحان کن")
            Core.startPing(best.ip, best.port)
            startXray(best.outbound, listOf("1.1.1.1", "8.8.8.8"), games, false, if (title == "LOWPiNG") best.name else title)
        } catch (e: Throwable) {
            fail(e.message ?: "خطای ناشناخته")
        }
    }

    private fun startXray(out: org.json.JSONObject?, dns: List<String>, apps: List<String>, dnsOnly: Boolean, name: String) {
        val i = Intent(this, XrayVpnService::class.java)
            .putExtra("config", XrayConfig.build(out, true))
            .putStringArrayListExtra("dns", ArrayList(dns))
            .putStringArrayListExtra("apps", ArrayList(apps))
            .putExtra("dnsOnly", dnsOnly).putExtra("name", name)
        startService(i)
        busy = false
    }

    inner class Bridge {
        @JavascriptInterface
        fun connect(json: String) {
            if (busy) return
            busy = true
            Thread { doConnect(JSONObject(json)) }.start()
        }

        @JavascriptInterface
        fun disconnect() { Thread { busy = false; stopAll(); Core.emit("disconnected") }.start() }

        @JavascriptInterface fun ping(): Int = Core.ping

        @JavascriptInterface
        fun traffic(): String {
            val d = (TrafficStats.getTotalRxBytes() - Core.rx0).coerceAtLeast(0) / 1048576.0
            val u = (TrafficStats.getTotalTxBytes() - Core.tx0).coerceAtLeast(0) / 1048576.0
            return "{\"down\":$d,\"up\":$u}"
        }

        @JavascriptInterface
        fun listGames(): String {
            val known = setOf(
                "com.tencent.ig", "com.pubg.krmobile", "com.pubg.imobile", "com.vng.pubgmobile", "com.rekoo.pubgm",
                "com.activision.callofduty.shooter", "com.dts.freefireth", "com.dts.freefiremax",
                "com.mobile.legends", "com.supercell.brawlstars", "com.supercell.clashofclans",
                "com.miHoYo.GenshinImpact", "com.riotgames.league.wildrift", "com.epicgames.fortnite"
            )
            val pm = packageManager
            val arr = JSONArray()
            for (ai in pm.getInstalledApplications(0)) {
                if (ai.packageName == packageName) continue
                val isGame = (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0 ||
                    ai.category == ApplicationInfo.CATEGORY_GAME || ai.packageName in known
                if (!isGame) continue
                arr.put(JSONObject().put("name", pm.getApplicationLabel(ai).toString()).put("packageName", ai.packageName))
            }
            return JSONObject().put("games", arr).toString()
        }
    }
}
