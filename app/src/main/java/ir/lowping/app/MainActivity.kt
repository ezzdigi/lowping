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
import android.webkit.RenderProcessGoneDetail
import android.os.Handler
import android.os.Looper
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
    @Volatile private var cachedServersJson: String = "{}"
    @Volatile private var cachedDnsJson: String = "{}"
    @Volatile private var gamingDataLoading = false
    private val prefs by lazy { getSharedPreferences("lp", MODE_PRIVATE) }
    private val listBases = listOf(
        "https://raw.githubusercontent.com/ezzdigi/lowping/main/",
        "https://cdn.jsdelivr.net/gh/ezzdigi/lowping@main/"
    )
    @Volatile private var premServers = "{}"
    @Volatile private var premDns = "{}"
    @Volatile private var premMessage = ""
    private val gamingRefreshHandler = Handler(Looper.getMainLooper())
    private val gamingRefreshRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed) refreshGamingDataAsync(true)
            if (!isFinishing && !isDestroyed) gamingRefreshHandler.postDelayed(this, 60_000L)
        }
    }

    private fun todayTehran(now: Long = System.currentTimeMillis()): java.time.LocalDate =
        java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.of("Asia/Tehran")).toLocalDate()

    /**
     * Stable installation identity shared by Debug and Release builds.
     * Stored in app preferences and included in Android Auto Backup so it can
     * survive reinstall/restore on the same device. Do not derive this from
     * ANDROID_ID: Android scopes that value to the app signing key.
     */
    private fun deviceId(): String {
        val existing = prefs.getString("stable_device_id", null)
        if (!existing.isNullOrBlank()) return existing
        val created = java.util.UUID.randomUUID().toString()
        prefs.edit().putString("stable_device_id", created).apply()
        return created
    }

    /** درخواست به API سرور؛ در خطای شبکه Exception می‌دهد */
    private fun api(path: String, body: JSONObject): Pair<Int, JSONObject?> {
        val r = Core.postJson(Core.API_BASE + path, body.toString())
        val j = try { JSONObject(r.second) } catch (_: Exception) { null }
        return r.first to j
    }

    private fun doLogin(user: String, pass: String): String {
        fun err(m: String) = JSONObject().put("ok", false).put("msg", m).toString()
        val u = user.trim()
        if (u.isEmpty() || pass.isEmpty()) return err("نام کاربری و رمز عبور را وارد کن")
        return try {
            val (code, j) = api("login.php", JSONObject().put("username", u).put("password", pass).put("device_id", deviceId()))
            if (j != null && j.optBoolean("ok") && j.optString("token").isNotEmpty()) {
                prefs.edit().putString("sub_token", j.getString("token")).putString("sub_exp", j.optString("expires")).putString("sub_user", u).apply()
                JSONObject().put("ok", true).put("days", j.optLong("days", -1)).put("expires", j.optString("expires")).toString()
            } else {
                val m = j?.optString("msg") ?: ""
                err(if (m.isNotEmpty()) m else "ورود ناموفق بود (کد $code)")
            }
        } catch (_: Exception) { err("ارتباط با سرور برقرار نشد؛ اینترنت را بررسی کن") }
    }

    /** وضعیت اشتراک ذخیره‌شده روی گوشی (با چک تاریخ) */
    private fun currentSession(): JSONObject {
        fun no() = JSONObject().put("ok", false)
        if (prefs.getString("sub_token", null).isNullOrEmpty()) return no()
        val exp = prefs.getString("sub_exp", "") ?: ""
        if (exp.isEmpty()) return JSONObject().put("ok", true).put("days", -1).put("expires", "").put("username", prefs.getString("sub_user", "") ?: "")
        val d = try { java.time.LocalDate.parse(exp) } catch (_: Exception) { return no() }
        val days = java.time.temporal.ChronoUnit.DAYS.between(todayTehran(), d)
        if (days < 0) return no()
        return JSONObject().put("ok", true).put("days", days).put("expires", exp).put("username", prefs.getString("sub_user", "") ?: "")
    }

    private fun isSubscribed(): Boolean = currentSession().optBoolean("ok")

    private fun clearSession() { prefs.edit().remove("sub_token").remove("sub_exp").remove("sub_user").apply() }

    private fun lockUi() { runOnUiThread { web.evaluateJavascript("window.__lpLock&&window.__lpLock()", null) } }

    /** هر بار اپ باز شد: اشتراک را با سرور چک می‌کند (حذف/غیرفعال/تمدید/دستگاه) */
    private fun revalidateAsync() {
        val t = prefs.getString("sub_token", null) ?: return
        Thread {
            try {
                val (code, j) = api("session.php", JSONObject().put("token", t))
                if (j != null && j.optBoolean("ok")) {
                    prefs.edit().putString("sub_exp", j.optString("expires")).apply()
                    val r = JSONObject().put("ok", true).put("days", j.optLong("days", -1)).put("expires", j.optString("expires")).put("username", prefs.getString("sub_user", "") ?: "")
                    runOnUiThread { web.evaluateJavascript("window.__lpApplySub&&window.__lpApplySub(" + r.toString() + ")", null) }
                } else if (code == 401 || code == 403) {
                    clearSession(); lockUi()
                }
            } catch (_: Exception) { /* خطای شبکه: اشتراک ذخیره‌شده می‌ماند */ }
        }.apply { isDaemon = true }.start()
    }

    /** لیست اختصاصی کاربر را از سرور می‌گیرد. خروجی: "" موفق، "locked" اشتراک نامعتبر، "net" مشکل شبکه */
    /** کانفیگ‌های اشتراکی از GitHub خوانده می‌شوند؛ API همچنان منبع DNS و اعتبار اشتراک است. */
    private fun loadPremiumGitHubServers(): String {
        var last: String? = null
        for (base in listBases) {
            try {
                val value = Core.fetch(base + "premium/servers.json")
                val parsed = JSONObject(value)
                if (parsed.has("servers") || parsed.has("configs")) return value
                last = value
            } catch (_: Exception) {}
        }
        return last ?: "{}"
    }

    private fun reloadPremium(): String {
        val t = prefs.getString("sub_token", null) ?: return "locked"
        var githubServers = "{}"
        try { githubServers = loadPremiumGitHubServers() } catch (_: Exception) {}
        return try {
            val (code, j) = api("data.php", JSONObject().put("token", t))
            if (j != null && j.optBoolean("ok")) {
                premMessage = listOf("message", "announcement", "notice", "banner", "admin_message")
                    .asSequence().map { j.optString(it).trim() }.firstOrNull { it.isNotEmpty() } ?: ""
                val apiServers = JSONObject()
                    .put("servers", j.optJSONArray("servers") ?: JSONArray())
                    .put("configs", j.optJSONArray("configs") ?: JSONArray())
                    .put("v2ray", j.optJSONArray("v2ray") ?: JSONArray())
                val github = try { JSONObject(githubServers) } catch (_: Exception) { JSONObject() }
                val merged = JSONArray()
                val seen = HashSet<String>()
                fun append(array: JSONArray?) {
                    if (array == null) return
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: continue
                        if (item.optBoolean("enabled", true).not()) continue
                        val key = item.optString("id").ifEmpty { item.optString("conf") }
                            .ifEmpty { item.optString("sourceUrl") }.ifEmpty { item.optString("name") }
                        if (key.isNotEmpty() && seen.add(key)) merged.put(item)
                    }
                }
                append(github.optJSONArray("configs"))
                append(github.optJSONArray("servers"))
                append(apiServers.optJSONArray("configs"))
                append(apiServers.optJSONArray("v2ray"))
                append(apiServers.optJSONArray("servers"))
                premServers = JSONObject().put("servers", merged).toString()
                premDns = JSONObject().put("providers", j.optJSONArray("dns") ?: JSONArray()).toString()
                prefs.edit().putString("sub_exp", j.optString("expires")).apply()
                ""
            } else if (code == 401 || code == 403) {
                clearSession(); lockUi(); "locked"
            } else if (githubServers.length > 2 || premServers.length > 2 || premDns.length > 2) {
                // داده GitHub فقط بعد از تأیید اشتراک نمایش داده می‌شود.
                val github = try { JSONObject(githubServers) } catch (_: Exception) { JSONObject() }
                val merged = JSONArray()
                val configs = github.optJSONArray("configs") ?: JSONArray()
                val servers = github.optJSONArray("servers") ?: JSONArray()
                for (arr in listOf(configs, servers)) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { merged.put(it) }
                premServers = JSONObject().put("servers", merged).toString()
                ""
            } else "net"
        } catch (_: Exception) {
            if (githubServers.length > 2) {
                val github = try { JSONObject(githubServers) } catch (_: Exception) { JSONObject() }
                val merged = JSONArray()
                for (arr in listOf(github.optJSONArray("configs") ?: JSONArray(), github.optJSONArray("servers") ?: JSONArray()))
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { merged.put(it) }
                premServers = JSONObject().put("servers", merged).toString()
                ""
            } else if (premServers.length > 2 || premDns.length > 2) "" else "net"
        }
    }

    /** اطلاع از آپدیت جدید: version.json در GitHub با نسخه‌ی نصب‌شده مقایسه می‌شود */
    private fun checkUpdateAsync() {
        Thread {
            try {
                var txt: String? = null
                for (u in listOf(Core.API_BASE + "version.php") + listBases.map { it + "version.json" }) { try { txt = Core.fetch(u); break } catch (_: Exception) {} }
                if (txt == null) return@Thread
                val o = JSONObject(txt)
                val remote = o.optLong("versionCode", 0)
                @Suppress("DEPRECATION")
                val pi = packageManager.getPackageInfo(packageName, 0)
                val cur = if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
                if (remote > cur) runOnUiThread { showUpdate(o) }
            } catch (_: Exception) {}
        }.apply { isDaemon = true }.start()
    }

    private fun showUpdate(o: JSONObject) {
        if (isFinishing) return
        val force = o.optBoolean("force", false)
        val notes = o.optString("notes").trim()
        val msg = "نسخه‌ی جدید " + o.optString("versionName") + " آماده است." + (if (notes.isNotEmpty()) "\n\n" + notes else "")
        val b = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("آپدیت جدید LOWPiNG")
            .setMessage(msg)
            .setCancelable(!force)
            .setPositiveButton("دانلود آپدیت") { _, _ ->
                val url = o.optString("url").ifEmpty { "https://t.me/ezzgametm" }
                try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) } catch (_: Exception) {}
            }
        if (!force) b.setNegativeButton("بعداً", null)
        b.show()
    }

    private fun readAsset(name: String): String =
        try { assets.open(name).bufferedReader().use { it.readText() } } catch (e: Exception) { "{}" }

    /** اول GitHub، بعد میرور jsDelivr، و اگر هر دو نشد نسخه‌ی داخل اپ (یا آخرین نسخه‌ی موفق) */
    private fun loadList(name: String, current: String): String {
        var sawNotFound = false
        for (b in listBases) {
            try {
                val t = Core.fetch(b + name)
                JSONObject(t)
                return t
            } catch (e: Exception) {
                if (e.message?.contains("404") == true) sawNotFound = true
            }
        }
        // If both GitHub mirrors confirm deletion, clear the old list instead of showing stale entries.
        if (sawNotFound) return "{}"
        return if (current.length > 2) current else readAsset(name)
    }

    private fun reloadGamingData() {
        cachedServersJson = loadList("servers.json", cachedServersJson)
        cachedDnsJson = loadList("dns.json", cachedDnsJson)
    }

    private fun refreshGamingDataAsync(force: Boolean = false) {
        if (!force && gamingDataLoading) return
        if (gamingDataLoading) return
        gamingDataLoading = true
        Thread {
            try { reloadGamingData() }
            finally {
                gamingDataLoading = false
                if (::web.isInitialized && !isFinishing && !isDestroyed) {
                    runOnUiThread {
                        if (::web.isInitialized && !isFinishing && !isDestroyed) {
                            web.evaluateJavascript("window.__lpRefreshServerList&&window.__lpRefreshServerList()", null)
                        }
                    }
                }
            }
        }.apply { isDaemon = true }.start()
    }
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
                web.postDelayed({ injectAccountPanel() }, 1200)
                web.postDelayed({ injectGamingPanel() }, 1600)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                try {
                    view.post {
                        try {
                            view.loadUrl("about:blank")
                            view.loadUrl("https://appassets.androidplatform.net/assets/index.html")
                        } catch (_: Throwable) {}
                    }
                } catch (_: Throwable) {}
                return true
            }
        }
        Core.onStatus = { s, m -> push(s, m) }
        cachedServersJson = readAsset("servers.json"); cachedDnsJson = readAsset("dns.json")
        refreshGamingDataAsync()
        revalidateAsync()
        checkUpdateAsync()
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    override fun onResume() {
        super.onResume()
        gamingRefreshHandler.removeCallbacks(gamingRefreshRunnable)
        refreshGamingDataAsync(true)
        gamingRefreshHandler.postDelayed(gamingRefreshRunnable, 60_000L)
    }

    override fun onPause() {
        gamingRefreshHandler.removeCallbacks(gamingRefreshRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        gamingRefreshHandler.removeCallbacksAndMessages(null)
        Core.onStatus = null
        super.onDestroy()
    }

    private fun push(s: String, m: String) {
        val safeMessage = m.replace(Regex("(?i)\\bVPN\\b"), "اتصال")
        runOnUiThread {
            if (!::web.isInitialized || isFinishing || isDestroyed) return@runOnUiThread
            web.evaluateJavascript(
                "window.__nlOnStatus&&window.__nlOnStatus(${JSONObject.quote(s)},${JSONObject.quote(safeMessage)});window.__lowpingAccountStatus&&window.__lowpingAccountStatus(${JSONObject.quote(s)},${JSONObject.quote(safeMessage)})", null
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
        // Keep different configs even when they share the same host and port:
        // credentials, transport, TLS and Reality parameters may be different.
        val parsed = links.asSequence()
            .distinct()
            .mapNotNull { raw -> try { XrayConfig.parse(raw) } catch (_: Throwable) { null } }
            .toList()
        if (parsed.isEmpty()) return null

        // A dedicated V2Ray entry usually contains one known config. Avoid the
        // TCP probe + outbound-delay preflight for a single endpoint: both add
        // startup latency and can falsely reject plain-TCP VLESS nodes. Resolve
        // its hostname and let the real Xray service perform the connection.
        if (parsed.size == 1) {
            val only = parsed.first()
            return if (try { XrayConfig.resolve(only) } catch (_: Throwable) { false }) only else null
        }

        // Scan in bounded batches. Never submit the entire subscription at once.
        val batchSize = 50
        val workers = 8
        for (offset in parsed.indices step batchSize) {
            val batch = parsed.subList(offset, minOf(offset + batchSize, parsed.size))
            val pool = Executors.newFixedThreadPool(workers)
            val completion = java.util.concurrent.ExecutorCompletionService<Pair<Proxy, Int>>(pool)
            try {
                batch.forEach { proxy ->
                    completion.submit(java.util.concurrent.Callable {
                        proxy to Core.tcpPing(proxy.host, proxy.port, 1100)
                    })
                }

                val alive = mutableListOf<Pair<Proxy, Int>>()
                // Collect results as soon as each probe completes; slow nodes do not
                // block faster results behind them.
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                var completed = 0
                while (completed < batch.size) {
                    val remaining = deadline - System.nanoTime()
                    if (remaining <= 0L) break
                    val future = try {
                        completion.poll(remaining, TimeUnit.NANOSECONDS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    } ?: break
                    completed++
                    try {
                        val result = future.get()
                        if (result.second > 0) alive.add(result)
                    } catch (_: Throwable) { }
                }

                // TCP is only a filter. Confirm candidate configs with the Xray core.
                // Try several candidates in this batch; if none works, continue to
                // the next 50 rather than failing the whole subscription.
                val orderedAlive = alive.sortedBy { it.second }
                val shortlist = orderedAlive.take(6)
                for ((proxy, _) in shortlist) {
                    val valid = try {
                        if (!XrayConfig.resolve(proxy)) false
                        else {
                            val config = XrayConfig.build(proxy.outbound, false)
                            val delay = Libv2ray.measureOutboundDelay(config, XrayConfig.TEST_URL)
                            delay > 0L
                        }
                    } catch (_: Throwable) { false }
                    if (valid) return proxy
                }

                // A failed preflight URL check must not discard a TCP-reachable
                // VLESS/Reality node: some Reality nodes reject the probe URL or
                // the embedded delay checker even though the proxy endpoint is up.
                // Fall back to the fastest reachable endpoint and let the real
                // VPN service report an actual Xray startup/handshake failure.
                for ((proxy, _) in orderedAlive) {
                    if (try { XrayConfig.resolve(proxy) } catch (_: Throwable) { false }) {
                        return proxy
                    }
                }
            } finally {
                pool.shutdownNow()
                try { pool.awaitTermination(250, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
        return null
    }

    // Automatically detect installed Android games; only these packages may enter the VPN.
    private fun detectInstalledGames(): List<String> {
        val known = setOf(
            "com.tencent.ig", "com.pubg.krmobile", "com.pubg.imobile", "com.vng.pubgmobile", "com.rekoo.pubgm",
            "com.activision.callofduty.shooter", "com.dts.freefireth", "com.dts.freefiremax",
            "com.mobile.legends", "com.supercell.brawlstars", "com.supercell.clashofclans",
            "com.miHoYo.GenshinImpact", "com.riotgames.league.wildrift", "com.epicgames.fortnite"
        )
        return packageManager.getInstalledApplications(0).asSequence()
            .filter { it.packageName != packageName }
            .filter { (it.flags and ApplicationInfo.FLAG_IS_GAME) != 0 || it.category == ApplicationInfo.CATEGORY_GAME || it.packageName in known }
            .map { it.packageName }.distinct().toList()
    }

    private fun doConnect(p: JSONObject) {
        fun fail(m: String) {
            busy = false
            val safe = m.replace(Regex("(?i)\\bVPN\\b"), "اتصال")
            Core.emit("error", safe)
        }
        try {
            if (!requestVpn()) return fail("مجوز اتصال داده نشد")
            stopAll()
            val games = detectInstalledGames()
            if (games.isEmpty()) return fail("هیچ بازی نصب‌شده‌ای شناسایی نشد؛ بازی را نصب یا به‌روزرسانی کن")
            var links: List<String> = emptyList(); var dns: List<String> = emptyList(); var wg: String? = null
            val selectedDns = p.optJSONArray("selectedDns")?.let { a -> List(a.length()) { a.getString(it) }.filter { it.isNotBlank() } } ?: emptyList()
            var title = p.optString("name", "LOWPiNG")

            when (p.optString("kind")) {
                "dns" -> { val d = p.getJSONObject("dns"); dns = Core.ips(d.toString()); title = "DNS " + d.optString("name") }
                "server" -> {
                    val source = p.optString("sourceUrl")
                    links = Core.links(if (source.isNotBlank()) Core.fetch(source) else p.optString("conf"))
                }
                "v2ray" -> {
                    val inline = p.optString("conf").ifEmpty { p.optString("config") }
                        .ifEmpty { p.optString("link") }.ifEmpty { p.optString("subscription") }
                    val source = p.optString("sourceUrl").ifEmpty { p.optString("url") }
                    val raw = if (inline.isNotBlank()) inline else if (source.isNotBlank()) Core.fetch(source) else ""
                    links = Core.links(raw)
                    if (links.isEmpty()) return fail("کانفیگ V2Ray معتبر پیدا نشد")
                }
                "wireguard" -> { wg = p.optString("conf").takeIf { it.isNotBlank() } ?: Core.fetch(p.getString("sourceUrl")); title = p.optString("name", "WireGuard") }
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

            if (selectedDns.isNotEmpty()) dns = selectedDns
            if (wg != null) {
                var config = wg!!
                if (dns.isNotEmpty()) {
                    val dnsLine = "DNS = " + dns.joinToString(", ")
                    val ifaceStart = config.indexOf("[Interface]", ignoreCase = true)
                    if (ifaceStart >= 0) {
                        val peerStart = config.indexOf("[Peer]", ifaceStart, ignoreCase = true).let { if (it < 0) config.length else it }
                        val iface = config.substring(ifaceStart, peerStart)
                        val updatedIface = if (iface.lines().any { it.trim().startsWith("DNS", true) && it.contains("=") }) {
                            iface.replace(Regex("(?im)^\\s*DNS\\s*=.*$"), dnsLine)
                        } else iface.trimEnd() + "\n" + dnsLine + "\n"
                        config = config.substring(0, ifaceStart) + updatedIface + config.substring(peerStart)
                    }
                }
                WgController.up(this, config, games)
                Core.emit("connected", title); Core.startPing("1.1.1.1", 443); busy = false; return
            }
            if (links.isEmpty()) {
                if (dns.isEmpty()) return fail("کانفیگ یا DNS معتبر پیدا نشد")
                startXray(null, dns, games, true, title); return
            }
            val best = pickBest(links) ?: return fail("هیچ کانفیگ سالمی پیدا نشد؛ لینک دیگری امتحان کن")
            Core.startPing(best.ip, best.port)
            startXray(best.outbound, listOf("1.1.1.1", "8.8.8.8"), games, false, if (title == "LOWPiNG") best.name else title)
        } catch (e: Throwable) {
            fail("${e.javaClass.simpleName}: ${e.message ?: e.cause?.message ?: "بدون جزئیات خطا"}")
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
                if (!requestVpn()) { Core.emit("error", "مجوز اتصال داده نشد"); return@Thread }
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
                if (!requestVpn()) { Core.emit("error", "مجوز اتصال داده نشد"); return@Thread }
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

    private fun connectAccountWireGuard(appsJson: String) {
        Thread {
            try {
                if (!requestVpn()) { Core.emit("error", "مجوز اتصال داده نشد"); return@Thread }
                stopAll()
                val apps = detectInstalledGames()
                if (apps.isEmpty()) { Core.emit("error", "هیچ بازی نصب‌شده‌ای شناسایی نشد؛ بازی را نصب یا به‌روزرسانی کن"); return@Thread }
                var config = Core.fetch("https://raw.githubusercontent.com/ezzdigi/lowping/main/account/wireguard.conf")
                val accountDns = Core.ips(Core.fetch("https://raw.githubusercontent.com/ezzdigi/lowping/main/dns.json"))
                if (accountDns.isNotEmpty() && !config.lines().any { it.trim().startsWith("DNS", true) && it.contains("=") }) {
                    config = config.replaceFirst("[Interface]", "[Interface]\nDNS = " + accountDns.joinToString(", "))
                }
                if (!config.contains("[Interface]", true) || !config.contains("[Peer]", true) || config.contains("REPLACE_")) {
                    Core.emit("error", "فایل account/wireguard.conf نمونه است؛ کانفیگ واقعی WireGuard را جایگزین کنید")
                    return@Thread
                }
                WgController.up(this, config, apps)
                Core.emit("connected", "LOWPiNG Account WireGuard")
                Core.startPing("1.1.1.1", 443)
            } catch (e: Throwable) { Core.emit("error", e.message ?: "اتصال WireGuard حساب ناموفق بود") }
        }.start()
    }

    private fun connectAccountDns(appsJson: String) {
        Thread {
            try {
                if (!requestVpn()) { Core.emit("error", "مجوز اتصال داده نشد"); return@Thread }
                stopAll()
                val apps = try { val a=JSONArray(appsJson); List(a.length()) { a.getString(it) } } catch (_:Exception) { emptyList() }
                val dns = Core.ips(Core.fetch("https://raw.githubusercontent.com/ezzdigi/lowping/main/account/dns.json"))
                if (dns.isEmpty()) { Core.emit("error", "DNS معتبر در account/dns.json پیدا نشد"); return@Thread }
                startXray(null, dns, apps, true, "LOWPiNG Account DNS")
            } catch (e: Throwable) { Core.emit("error", e.message ?: "اتصال DNS حساب ناموفق بود") }
        }.start()
    }


    private fun injectGamingPanel() {
        val js = """
          (function(){
            if(window.__lpHomeGamingInit)return;window.__lpHomeGamingInit=true;
            if(!document.getElementById('lp-tg-footer')){
              const tg=document.createElement('div');tg.id='lp-tg-footer';tg.style.cssText='display:flex;justify-content:center;padding:18px 0 28px';
              tg.innerHTML='<a href="https://t.me/ezzgametm" style="display:flex;align-items:center;gap:10px;padding:10px 18px;border:1px solid #229ED9;border-radius:14px;background:#0b1624;color:#fff;text-decoration:none;font:800 13px Vazirmatn,sans-serif"><svg width="28" height="28" viewBox="0 0 24 24"><circle cx="12" cy="12" r="12" fill="#229ED9"/><path fill="#fff" d="M5 11.8l13.2-5.1c.6-.2 1.1.1.9 1l-2.2 10.6c-.2.7-.6.9-1.2.6l-3.3-2.4-1.6 1.5c-.2.2-.3.3-.7.3l.2-3.4 6.2-5.6c.3-.2-.1-.4-.4-.2l-7.7 4.8-3.3-1c-.7-.2-.7-.7.2-1.1z"/></svg><span>پشتیبانی در تلگرام</span></a>';
              document.body.appendChild(tg);
            }
            let subState=null;
            try{const ss=JSON.parse(NLBridge.session());if(ss&&ss.ok)subState=ss;}catch(e){}
            function render(){
              const w=document.getElementById('lp-exclusive-home');if(!w)return;
              const info=document.getElementById('lp-sub-info');
              const bd=document.getElementById('lp-exclusive-dns'),bc=document.getElementById('lp-exclusive-config'),bv=document.getElementById('lp-exclusive-v2ray');
              if(subState){
                bd.style.opacity='1';bd.style.color='#fff';bd.textContent='DNS CODM';
                bc.style.opacity='1';bc.style.color='#fff';bc.textContent='کانفیگ گیمینگ اختصاصی';
                if(bv){bv.style.opacity='1';bv.textContent='سرور گیمینگ اختصاصی';}
                info.style.color='#67e8f9';
                info.textContent=subState.days<0?'اشتراک نامحدود':('اشتراک تا '+subState.expires+' · '+subState.days+' روز باقی‌مانده');
              }else{
                bd.style.opacity='.5';bd.style.color='#777';bd.textContent='DNS CODM · قفل';
                bc.style.opacity='.5';bc.style.color='#777';bc.textContent='کانفیگ گیمینگ اختصاصی · قفل';
                if(bv){bv.style.opacity='.5';bv.textContent='سرور گیمینگ اختصاصی · قفل';}
                info.style.color='#fbbf24';
                info.textContent='این بخش فقط برای کاربران دارای اشتراک است. برای ورود روی «حساب من» بزن.';
              }
            }
            window.__lpApplySub=function(r){subState=(r&&r.ok)?r:null;render();};
            window.__lpLock=function(){subState=null;render();};
            window.__lowpingEnableGaming=window.__lpApplySub;
            const observer=new MutationObserver(()=>setup());
            observer.observe(document.getElementById('root')||document.body,{childList:true,subtree:true});
            function setup(){
              const sections=[...document.querySelectorAll('#root section')];
              const picker=sections.find(s=>s.innerText.includes('انتخاب اتصال'));
              if(!picker||document.getElementById('lp-exclusive-card'))return;
              const card=document.createElement('div');card.id='lp-exclusive-card';card.style.cssText='margin:10px 0;padding:12px;border:1px solid #7c3aed;background:linear-gradient(145deg,#160b25,#080511);border-radius:16px;box-shadow:0 0 14px #7c3aed22;width:100%;box-sizing:border-box';
              card.innerHTML='<div style="font:900 16px Vazirmatn,sans-serif;color:#c4b5fd;text-align:center;margin:2px 0 6px">اختصاصی</div><div id="lp-sub-info" style="text-align:center;font:700 12px Vazirmatn,sans-serif;margin:0 0 10px"></div><div id="lp-admin-message" style="display:none;text-align:right;font:700 12px Vazirmatn,sans-serif;line-height:1.8;padding:10px;margin:8px 0;border:1px solid #f59e0b66;border-radius:10px;background:#78350f22;color:#fde68a"></div>';
              const wrap=document.createElement('div');wrap.id='lp-exclusive-home';wrap.style.cssText='display:grid;grid-template-columns:1fr;gap:8px;margin:8px 0;width:100%';
              wrap.innerHTML='<button id="lp-exclusive-dns" style="padding:12px 8px;border-radius:13px;border:1px solid #22d3ee;background:#141022;font:800 12px Vazirmatn,sans-serif"></button><button id="lp-exclusive-config" style="padding:12px 8px;border-radius:13px;border:1px solid #a855f7;background:#141022;font:800 12px Vazirmatn,sans-serif"></button><button id="lp-exclusive-v2ray" style="padding:12px 8px;border-radius:13px;border:1px solid #f59e0b;background:#141022;color:#fff;font:800 12px Vazirmatn,sans-serif">سرور گیمینگ اختصاصی</button>';
              const refresh=document.createElement('button');refresh.id='lp-refresh-lists';refresh.textContent='⟳ به‌روزرسانی سرورها و DNS';refresh.style.cssText='width:100%;margin:8px 0 0;padding:10px;background:#102334;color:#67e8f9;border:1px solid #0891b2;border-radius:10px;font:800 12px Vazirmatn,sans-serif';
              card.append(wrap,refresh);
              picker.parentNode.insertBefore(card,picker);
              const modal=document.createElement('div');modal.id='lp-exclusive-modal';modal.style.cssText='display:none;position:fixed;inset:0;z-index:99999;background:#05030fee;padding:16px;overflow:auto;color:white;font-family:Vazirmatn,sans-serif';
              modal.innerHTML='<div style="max-width:460px;margin:30px auto;background:#10091d;border:1px solid #22d3ee55;border-radius:20px;padding:16px"><div style="display:flex;justify-content:space-between;align-items:center"><b id="lp-exclusive-title" style="color:#67e8f9">اتصال اختصاصی</b><button id="lp-exclusive-close" style="background:#28143b;color:white;border:1px solid #a855f7;border-radius:10px;padding:8px">✕</button></div><div id="lp-exclusive-refresh-msg" style="margin:10px 0;color:#67e8f9">در حال دریافت...</div><label id="lp-exclusive-dns-label">DNS</label><select id="lp-exclusive-dns-select" style="width:100%;padding:12px;margin:6px 0;background:#090516;color:white;border:1px solid #0891b2;border-radius:10px"></select><label id="lp-exclusive-config-label">کانفیگ / سرور</label><select id="lp-exclusive-config-select" style="width:100%;padding:12px;margin:6px 0;background:#090516;color:white;border:1px solid #a855f7;border-radius:10px"></select><button id="lp-exclusive-connect" style="width:100%;padding:13px;margin:10px 0;background:linear-gradient(100deg,#6d28d9,#0891b2);color:white;border:0;border-radius:12px;font-weight:bold">اتصال</button><button id="lp-exclusive-disconnect" style="width:100%;padding:12px;background:#991b1b;color:white;border:0;border-radius:12px">قطع اتصال دستی</button></div>';
              document.body.append(modal);
              let mode='dns',dnsItems=[],cfgItems=[],allCfgItems=[],adminMessage='';
              const dsel=modal.querySelector('#lp-exclusive-dns-select'),csel=modal.querySelector('#lp-exclusive-config-select'),status=modal.querySelector('#lp-exclusive-refresh-msg');
              function wait(ms){return new Promise(resolve=>setTimeout(resolve,ms));}
              function needLogin(){const f=document.getElementById('lowping-account-fab');if(f)f.click();}
              function open(m){
                if(!subState){needLogin();return;}
                mode=m;modal.style.display='block';
                modal.querySelector('#lp-exclusive-title').textContent=m==='dns'?'DNS CODM':(m==='v2ray'?'سرور گیمینگ اختصاصی':'کانفیگ گیمینگ اختصاصی');
                modal.querySelector('#lp-exclusive-dns-label').style.display=m==='dns'?'block':'none';dsel.style.display=m==='dns'?'block':'none';
                modal.querySelector('#lp-exclusive-config-label').style.display=m==='dns'?'none':'block';csel.style.display=m==='dns'?'none':'block';
                load();
              }
              wrap.querySelector('#lp-exclusive-dns').onclick=()=>open('dns');
              wrap.querySelector('#lp-exclusive-config').onclick=()=>open('config');
              wrap.querySelector('#lp-exclusive-v2ray').onclick=()=>open('v2ray');
              modal.querySelector('#lp-exclusive-close').onclick=()=>modal.style.display='none';
              modal.querySelector('#lp-exclusive-disconnect').onclick=()=>NLBridge.disconnect();
              refresh.onclick=()=>{
                if(!subState){needLogin();return;}
                refresh.textContent='⟳ در حال به‌روزرسانی...';
                try{NLBridge.requestGamingDataRefresh();}catch(e){}
                load().finally(()=>{refresh.textContent='⟳ به‌روزرسانی سرورها و DNS';});
              };
              async function load(){
                status.textContent='در حال دریافت فهرست اختصاصی...';dsel.innerHTML='';csel.innerHTML='';
                await wait(60);
                try{
                  let raw={};
                  try{raw=JSON.parse(NLBridge.premiumData()||'{}')}catch(e){raw={}}
                  adminMessage=String(raw.message||'').trim();
                  const banner=document.getElementById('lp-admin-message');
                  if(banner){banner.textContent=adminMessage;banner.style.display=adminMessage?'block':'none';}
                  if(raw.error){status.textContent=raw.error==='net'?'دریافت از سرور ناموفق بود؛ اینترنت را بررسی کن':'این بخش فقط برای کاربران دارای اشتراک است';return;}
                  let dn={},sv={};
                  try{dn=JSON.parse(raw.dnsJson||'{}')}catch(e){}
                  try{sv=JSON.parse(raw.serversJson||'{}')}catch(e){}
                  dnsItems=(dn.providers||dn.dns||[]).filter(x=>x&&x.name&&(x.dns||x.ips));
                  const merged=[...(sv.configs||[]),...(sv.servers||[]),...(sv.v2ray||[])].filter(x=>x&&x.enabled!==false);
                  const seen=new Set();
                  allCfgItems=merged.filter(x=>{const key=x.conf||x.config||x.link||x.sourceUrl||x.url||x.id||x.name;if(!key||seen.has(key))return false;seen.add(key);return !!(x.conf||x.config||x.link||x.subscription||x.sourceUrl||x.url)});
                  cfgItems=mode==='v2ray'?allCfgItems.filter(x=>{const proto=String(x.protocol||x.type||x.kind||'').toLowerCase();const val=String(x.conf||x.config||x.link||x.subscription||'');const src=String(x.sourceUrl||x.url||'');return /vless|vmess|trojan|shadowsocks|(^|[^a-z])ss([^a-z]|$)|v2ray|xray/.test(proto)||/^(vless|vmess|trojan|ss):\/\//i.test(val)||(/https?:/i.test(src)&&!/\.conf(?:$|[?#])/i.test(src));}):allCfgItems.slice();
                  dnsItems.forEach(x=>{const o=document.createElement('option');o.value=JSON.stringify(x.dns||x.ips||[]);o.textContent=x.name||x.id||'DNS';dsel.append(o)});
                  cfgItems.forEach((x,i)=>{const o=document.createElement('option');o.value=String(i);o.textContent=x.displayName||x.name||('سرور '+(i+1));csel.append(o)});
                  status.textContent=dnsItems.length+' DNS و '+cfgItems.length+' سرور/کانفیگ اختصاصی';
                  if(!dnsItems.length&&!cfgItems.length)status.textContent='فهرست اختصاصی فعلاً خالی است یا دریافت نشد؛ دوباره تلاش کن.';
                }catch(e){status.textContent='دریافت ناموفق: '+String(e&&e.message||e);}
              }
              modal.querySelector('#lp-exclusive-connect').onclick=()=>{
                if(!subState){needLogin();return;}
                if(mode==='dns'){
                  const d=JSON.parse(dsel.value||'[]');
                  if(!d.length){status.textContent='DNS معتبر انتخاب نشده';return;}
                  NLBridge.connect(JSON.stringify({name:'DNS CODM',kind:'dns',premium:true,dns:{name:'DNS CODM',dns:d},selectedDns:d,games:[]}));
                  status.textContent='درخواست اتصال DNS ارسال شد';
                }else{
                  const x=cfgItems[Number(csel.value)];
                  if(!x){status.textContent='کانفیگ معتبر انتخاب نشده';return;}
                  const protocol=String(x.protocol||x.type||x.kind||'').toLowerCase();
                  const source=String(x.sourceUrl||x.url||'');
                  const payload=String(x.conf||x.config||x.link||x.subscription||'');
                  const isWireGuard=/^\s*\[Interface\]/i.test(payload)||protocol==='wg'||protocol.includes('wireguard')||(!payload&&/\.conf(?:$|[?#])/i.test(source));
                  const isV2ray=mode==='v2ray'||/vless|vmess|trojan|shadowsocks|v2ray|xray/.test(protocol)||/^(vless|vmess|trojan|ss):\/\//i.test(payload);
                  const kind=isWireGuard?'wireguard':(isV2ray?'v2ray':'server');
                  NLBridge.connect(JSON.stringify({name:x.displayName||x.name||(mode==='v2ray'?'سرور گیمینگ اختصاصی':'کانفیگ گیمینگ اختصاصی'),kind:kind,premium:true,conf:payload,sourceUrl:source,games:[]}));
                  status.textContent=mode==='v2ray'?'درخواست اتصال سرور گیمینگ ارسال شد':'درخواست اتصال کانفیگ ارسال شد';
                }
              };
              render();
              if(subState)load();
            }
            setup();
          })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    private fun injectAccountPanel() {
        val js = """
          (function(){
            if(document.getElementById('lowping-account-fab'))return;
            const fab=document.createElement('button');fab.id='lowping-account-fab';fab.textContent='حساب من';
            fab.style.cssText='position:fixed;z-index:99998;top:12px;left:50%;transform:translateX(-50%);border:1px solid #00fff0;background:linear-gradient(110deg,#160b25,#3b0764);color:#fff;padding:10px 20px;border-radius:14px;font:900 14px Vazirmatn,sans-serif;box-shadow:0 0 18px #00fff044;white-space:nowrap';
            const panel=document.createElement('div');panel.id='lowping-account-panel';panel.style.cssText='display:none;position:fixed;inset:0;z-index:99999;background:radial-gradient(ellipse at top,#1a0b3d 0%,#05030f 65%);color:#fff;padding:12px;overflow:auto;font-family:Vazirmatn,sans-serif';
            panel.innerHTML='<div style="max-width:460px;margin:30px auto;background:linear-gradient(180deg,#160b25,#080511);border:1px solid #00fff055;border-radius:22px;padding:18px"><div style="display:flex;justify-content:space-between;align-items:center"><h2 style="text-align:center;color:#00fff0;margin:4px">حساب من</h2><button id="lowping-close" style="background:#28143b;color:white;border:1px solid #a855f7;border-radius:10px;padding:8px">بستن</button></div><div id="lowping-account-view" style="display:none;text-align:center"><div id="lowping-account-user" style="color:#c4b5fd;margin:10px"></div><div id="lowping-account-exp" style="padding:16px;margin:10px 0;border:1px solid #22d3ee;border-radius:14px;color:#67e8f9"></div><button id="lowping-logout-btn" style="width:100%;padding:12px;background:#991b1b;color:white;border:0;border-radius:12px;font-weight:bold">خروج از حساب</button></div><div id="lowping-login-view"><p style="color:#c4b5fd;text-align:center">برای فعال‌کردن اتصال‌های اختصاصی وارد حساب شوید.</p><input id="lowping-user" autocomplete="username" placeholder="نام کاربری" style="box-sizing:border-box;width:100%;padding:12px;margin:7px 0;border-radius:10px;background:#090516;color:white;border:1px solid #6d28d9"><input id="lowping-pass" type="password" autocomplete="current-password" placeholder="رمز عبور" style="box-sizing:border-box;width:100%;padding:12px;margin:7px 0;border-radius:10px;background:#090516;color:white;border:1px solid #6d28d9"><button id="lowping-login-btn" style="width:100%;padding:13px;margin:8px 0;background:#6d28d9;color:white;border:0;border-radius:12px;font-weight:bold">ورود</button></div><div id="lowping-login-msg" style="color:#fb7185;text-align:center"></div></div>';
            document.body.append(fab,panel);
            const loginView=panel.querySelector('#lowping-login-view'), accountView=panel.querySelector('#lowping-account-view'), msg=panel.querySelector('#lowping-login-msg');
            function showSession(s){if(s&&s.ok){loginView.style.display='none';accountView.style.display='block';panel.querySelector('#lowping-account-user').textContent='نام کاربری: '+(s.username||'حساب فعال');panel.querySelector('#lowping-account-exp').textContent=s.expires?(s.days<0?'اشتراک نامحدود':'تاریخ پایان: '+s.expires+' · '+s.days+' روز باقی‌مانده'):'وضعیت اشتراک فعال';}else{loginView.style.display='block';accountView.style.display='none';}}
            function refreshSession(){try{const s=JSON.parse(NLBridge.session());showSession(s);if(s&&s.ok)window.__lpApplySub&&window.__lpApplySub(s);}catch(e){showSession(null);}}
            fab.onclick=()=>{panel.style.display='block';refreshSession();};panel.querySelector('#lowping-close').onclick=()=>panel.style.display='none';
            panel.querySelector('#lowping-logout-btn').onclick=()=>{NLBridge.logout();showSession(null);msg.style.color='#67e8f9';msg.textContent='از حساب خارج شدید';window.__lpLock&&window.__lpLock();};
            panel.querySelector('#lowping-login-btn').onclick=()=>{const u=panel.querySelector('#lowping-user').value.trim(),p=panel.querySelector('#lowping-pass').value;msg.style.color='#67e8f9';msg.textContent='در حال بررسی...';setTimeout(()=>{let r;try{r=JSON.parse(NLBridge.login(u,p))}catch(e){r={ok:false,msg:'خطا در بررسی حساب'}}if(r.ok){msg.textContent='';panel.querySelector('#lowping-pass').value='';showSession({...r,username:u});window.__lpApplySub&&window.__lpApplySub({...r,username:u});}else{msg.style.color='#fb7185';msg.textContent=r.msg||'نام کاربری یا رمز عبور اشتباه است.';}},50);};
            refreshSession();
          })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    inner class Bridge {
        @JavascriptInterface
        fun requestGamingDataRefresh() { refreshGamingDataAsync(true) }

        @JavascriptInterface
        fun refreshGamingDataNow(): String {
            this@MainActivity.reloadGamingData()
            return JSONObject().put("serversJson", cachedServersJson).put("dnsJson", cachedDnsJson).toString()
        }

        @JavascriptInterface
        fun fetchGamingDataFresh(): String {
            this@MainActivity.reloadGamingData()
            return JSONObject().put("serversJson", cachedServersJson).put("dnsJson", cachedDnsJson).toString()
        }

        @JavascriptInterface
        fun login(user: String, pass: String): String = this@MainActivity.doLogin(user, pass)

        @JavascriptInterface
        fun session(): String = this@MainActivity.currentSession().toString()
        @JavascriptInterface
        fun logout(): String { this@MainActivity.clearSession(); this@MainActivity.lockUi(); return "ok" }

        @JavascriptInterface
        fun premiumData(): String {
            if (!this@MainActivity.isSubscribed()) return JSONObject().put("error", "locked").toString()
            val e = this@MainActivity.reloadPremium()
            if (e.isNotEmpty()) return JSONObject().put("error", e).toString()
            return JSONObject().put("serversJson", premServers).put("dnsJson", premDns).put("message", premMessage).toString()
        }

        @JavascriptInterface
        fun gamingData(): String {
            return JSONObject().put("serversJson", cachedServersJson).put("dnsJson", cachedDnsJson).toString()
        }

        @JavascriptInterface
        fun connect(json: String) {
            if (busy) return
            val req = JSONObject(json)
            if (req.optBoolean("premium") && !this@MainActivity.isSubscribed()) {
                Core.emit("error", "این بخش فقط برای کاربران دارای اشتراک است"); return
            }
            busy = true
            Thread { doConnect(req) }.start()
        }

        @JavascriptInterface
        fun disconnect() { Thread { busy = false; stopAll(); Core.emit("disconnected") }.start() }

        @JavascriptInterface
        fun connectAccountWireGuard(apps: String) { if (!this@MainActivity.isSubscribed()) { Core.emit("error", "این بخش فقط برای کاربران دارای اشتراک است"); return }; this@MainActivity.connectAccountWireGuard(apps) }

        @JavascriptInterface
        fun connectAccountDns(apps: String) { if (!this@MainActivity.isSubscribed()) { Core.emit("error", "این بخش فقط برای کاربران دارای اشتراک است"); return }; this@MainActivity.connectAccountDns(apps) }

        @JavascriptInterface fun ping(): Int = Core.ping

        @JavascriptInterface
        fun traffic(): String {
            val d = (TrafficStats.getTotalRxBytes() - Core.rx0).coerceAtLeast(0) / 1048576.0
            val u = (TrafficStats.getTotalTxBytes() - Core.tx0).coerceAtLeast(0) / 1048576.0
            return "{\"down\":$d,\"up\":$u}"
        }

        @JavascriptInterface
        fun listGames(): String {
            val pm = packageManager
            val arr = JSONArray()
            for (pkg in detectInstalledGames()) {
                try {
                    val ai = pm.getApplicationInfo(pkg, 0)
                    arr.put(JSONObject().put("name", pm.getApplicationLabel(ai).toString()).put("packageName", pkg))
                } catch (_: Exception) {}
            }
            return JSONObject().put("games", arr).toString()
        }
    }
}
