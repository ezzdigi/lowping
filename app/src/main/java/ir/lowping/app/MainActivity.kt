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
                if (Core.status == "connected") push("connected", "LOWPiNG")\n                injectAccountPanel()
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


    private fun connectCodmWireGuard() {
        Thread {
            try {
                if (!requestVpn()) { Core.emit("error", "مجوز VPN داده نشد"); return@Thread }
                stopAll()
                val url = "https://raw.githubusercontent.com/ezzdigi/lowping/main/configs/codm/wireguard/server-01.conf"
                val config = Core.fetch(url)
                if (!config.contains("[Interface]", true) || !config.contains("[Peer]", true) ||
                    config.contains("CLIENT_PRIVATE_KEY") || config.contains("SERVER_PUBLIC_KEY") ||
                    config.contains("SERVER_IP")) {
                    Core.emit("error", "کانفیگ CODM هنوز نمونه است؛ فایل server-01.conf را با کانفیگ واقعی WireGuard جایگزین کن")
                    return@Thread
                }
                WgController.up(this, config, listOf("com.activision.callofduty.shooter"))
                Core.emit("connected", "CODM WireGuard")
                Core.startPing("1.1.1.1", 443)
            } catch (e: Throwable) {
                Core.emit("error", e.message ?: "اتصال WireGuard کالاف ناموفق بود")
            }
        }.start()
    }

    private fun connectCodmDns() {
        Thread {
            try {
                if (!requestVpn()) { Core.emit("error", "مجوز VPN داده نشد"); return@Thread }
                stopAll()
                val url = "https://raw.githubusercontent.com/ezzdigi/lowping/main/configs/codm/dns.json"
                val dns = Core.ips(Core.fetch(url))
                if (dns.isEmpty()) { Core.emit("error", "DNS معتبر در configs/codm/dns.json پیدا نشد"); return@Thread }
                startXray(null, dns, listOf("com.activision.callofduty.shooter"), true, "CODM DNS")
            } catch (e: Throwable) {
                Core.emit("error", e.message ?: "اتصال DNS کالاف ناموفق بود")
            }
        }.start()
    }

    private fun injectAccountPanel() {
        val js = """
            (function(){
              if(document.getElementById('lowping-account-fab')) return;
              const fab=document.createElement('button'); fab.id='lowping-account-fab';
              fab.textContent='حساب من'; fab.style.cssText='position:fixed;z-index:99998;bottom:24px;left:18px;border:1px solid #a855f7;background:#190b2b;color:#fff;padding:12px 18px;border-radius:16px;font:700 14px Vazirmatn,sans-serif;box-shadow:0 0 18px #9333ea66';
              const panel=document.createElement('div');panel.id='lowping-account-panel';panel.style.cssText='display:none;position:fixed;inset:0;z-index:99999;background:#07030eeF;color:#fff;padding:22px;overflow:auto;font-family:Vazirmatn,sans-serif';
              panel.innerHTML='<div style="max-width:440px;margin:12vh auto;background:#160b25;border:1px solid #9333ea;border-radius:22px;padding:20px"><div style="display:flex;justify-content:space-between;align-items:center"><b style="font-size:20px">حساب من</b><button id="lowping-account-close" style="background:#29153b;color:#fff;border:0;border-radius:10px;padding:8px 12px">بستن ✕</button></div><p style="color:#c4b5fd">تنظیم اتصال اختصاصی کالاف دیوتی موبایل</p><button id="lowping-codm-wg" style="width:100%;padding:13px;margin:8px 0;background:#6d28d9;color:white;border:0;border-radius:12px;font-weight:bold">اتصال CODM با WireGuard</button><button id="lowping-codm-dns" style="width:100%;padding:13px;margin:8px 0;background:#312044;color:white;border:1px solid #a855f7;border-radius:12px;font-weight:bold">اتصال CODM با DNS</button><button id="lowping-codm-stop" style="width:100%;padding:13px;margin:8px 0;background:#991b1b;color:white;border:0;border-radius:12px;font-weight:bold">قطع اتصال (دستی)</button><p style="font-size:12px;color:#b6a4c8;line-height:1.8">کانفیگ WireGuard: configs/codm/wireguard/server-01.conf<br>DNS: configs/codm/dns.json<br>برای استفاده، کانفیگ سرور خودت را جایگزین فایل نمونه کن. کلید خصوصی را در مخزن عمومی قرار نده.</p></div>';
              document.body.append(fab,panel);fab.onclick=()=>panel.style.display='block';
              panel.querySelector('#lowping-account-close').onclick=()=>panel.style.display='none';
              panel.querySelector('#lowping-codm-wg').onclick=()=>window.NLBridge&&NLBridge.connectCodmWireGuard();
              panel.querySelector('#lowping-codm-dns').onclick=()=>window.NLBridge&&NLBridge.connectCodmDns();
              panel.querySelector('#lowping-codm-stop').onclick=()=>window.NLBridge&&NLBridge.disconnect();
            })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }
\n    inner class Bridge {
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
            val speedtestPackages = setOf("com.ookla.speedtest", "org.zwanoo.android.speedtest")
            for (ai in pm.getInstalledApplications(0)) {
                if (ai.packageName == packageName) continue
                val isSpeedtest = ai.packageName in speedtestPackages
                val isGame = (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0 ||
                    ai.category == ApplicationInfo.CATEGORY_GAME || ai.packageName in known
                if (!isGame && !isSpeedtest) continue
                arr.put(JSONObject().put("name", pm.getApplicationLabel(ai).toString()).put("packageName", ai.packageName))
            }
            return JSONObject().put("games", arr).toString()
        }
    }
}
