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
                web.postDelayed({ injectAccountPanel() }, 1200)
                web.postDelayed({ injectGamingPanel() }, 1600)
            }
        }
        Core.onStatus = { s, m -> push(s, m) }
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    override fun onDestroy() { Core.onStatus = null; super.onDestroy() }

    private fun push(s: String, m: String) {
        runOnUiThread {
            web.evaluateJavascript(
                "window.__nlOnStatus&&window.__nlOnStatus(${JSONObject.quote(s)},${JSONObject.quote(m)});window.__lowpingAccountStatus&&window.__lowpingAccountStatus(${JSONObject.quote(s)},${JSONObject.quote(m)})", null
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
            val selectedDns = p.optJSONArray("selectedDns")?.let { a -> List(a.length()) { a.getString(it) }.filter { it.isNotBlank() } } ?: emptyList()
            var title = p.optString("name", "LOWPiNG")

            when (p.optString("kind")) {
                "dns" -> { val d = p.getJSONObject("dns"); dns = Core.ips(d.toString()); title = "DNS " + d.optString("name") }
                "server" -> { links = Core.links(Core.fetch(p.getString("sourceUrl"))) }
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

    private fun connectAccountWireGuard(appsJson: String) {
        Thread {
            try {
                if (!requestVpn()) { Core.emit("error", "مجوز VPN داده نشد"); return@Thread }
                stopAll()
                val apps = try { val a=JSONArray(appsJson); List(a.length()) { a.getString(it) } } catch (_:Exception) { emptyList() }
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
                if (!requestVpn()) { Core.emit("error", "مجوز VPN داده نشد"); return@Thread }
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
            if(document.getElementById('lowping-gaming-button'))return;
            const button=document.createElement('button');button.id='lowping-gaming-button';button.textContent='DNS گیمینگ  |  کانفیگ گیمینگ';
            button.style.cssText='position:fixed;z-index:99997;bottom:16px;left:50%;transform:translateX(-50%);background:linear-gradient(100deg,#6d28d9,#0891b2);color:white;border:1px solid #22d3ee;border-radius:14px;padding:12px 18px;font:900 13px Vazirmatn,sans-serif;box-shadow:0 0 20px #6d28d966;white-space:nowrap';
            const cards=document.createElement('div');cards.id='lp-exclusive-home';cards.style.cssText='position:fixed;z-index:99996;bottom:72px;left:10px;right:10px;display:grid;grid-template-columns:1fr 1fr;gap:8px';
            cards.innerHTML='<button id="lp-exclusive-dns" disabled style="padding:12px 6px;border-radius:13px;border:1px solid #22d3ee;background:#141022;color:#777;font:800 12px Vazirmatn,sans-serif">DNS گیمینگ اختصاصی · خاموش</button><button id="lp-exclusive-config" disabled style="padding:12px 6px;border-radius:13px;border:1px solid #a855f7;background:#141022;color:#777;font:800 12px Vazirmatn,sans-serif">کانفیگ گیمینگ اختصاصی · خاموش</button>';
            const panel=document.createElement('div');panel.id='lowping-gaming-panel';panel.style.cssText='display:none;position:fixed;inset:0;z-index:99999;background:radial-gradient(ellipse at top,#1a0b3d 0%,#05030f 70%);color:white;padding:16px;overflow:auto;font-family:Vazirmatn,sans-serif';
            panel.innerHTML='<div style="max-width:480px;margin:auto;background:#10091d;border:1px solid #22d3ee55;border-radius:20px;padding:16px"><div style="display:flex;justify-content:space-between;align-items:center"><b style="font-size:20px;color:#22d3ee">DNS گیمینگ و کانفیگ گیمینگ</b><button id="lp-game-close" style="background:#28143b;color:white;border:1px solid #a855f7;border-radius:10px;padding:8px">✕</button></div><button id="lp-refresh" style="width:100%;margin-top:12px;padding:10px;background:#102334;color:#67e8f9;border:1px solid #0891b2;border-radius:10px">به‌روزرسانی سرورها و DNS</button><label style="display:block;margin:14px 0 6px;color:#67e8f9">DNS گیمینگ</label><select id="lp-dns" style="width:100%;padding:12px;background:#090516;color:white;border:1px solid #0891b2;border-radius:10px"></select><label style="display:block;margin:14px 0 6px;color:#c084fc">کانفیگ گیمینگ / سرور</label><select id="lp-config" style="width:100%;padding:12px;background:#090516;color:white;border:1px solid #a855f7;border-radius:10px"></select><label style="display:block;margin:14px 0 6px;color:#c4b5fd">بازی‌ها (فقط موارد انتخابی از تونل)</label><div id="lp-games" style="max-height:160px;overflow:auto;border:1px solid #54327a;border-radius:10px;padding:8px"></div><button id="lp-connect" style="width:100%;padding:14px;margin:14px 0;background:linear-gradient(100deg,#6d28d9,#0891b2);color:white;border:0;border-radius:12px;font-weight:bold">اتصال DNS + سرور انتخاب‌شده</button><button id="lp-disconnect" style="width:100%;padding:12px;background:#991b1b;color:white;border:0;border-radius:12px">قطع اتصال دستی</button><div id="lp-message" style="text-align:center;color:#67e8f9;margin-top:12px">برای دریافت لیست دکمه به‌روزرسانی را بزنید.</div></div>';
            document.body.append(cards,button,panel);
            let exclusiveEnabled=false,mode='both',configs=[];
            const dnsSel=panel.querySelector('#lp-dns'),configSel=panel.querySelector('#lp-config'),msg=panel.querySelector('#lp-message');
            window.__lowpingEnableGaming=()=>{exclusiveEnabled=true;for(const b of cards.querySelectorAll('button')){b.disabled=false;b.style.color='#fff';b.style.background='linear-gradient(100deg,#6d28d9,#0891b2)';b.style.boxShadow='0 0 12px #6d28d955';b.textContent=b.id==='lp-exclusive-dns'?'DNS گیمینگ اختصاصی':'کانفیگ گیمینگ اختصاصی';}};
            function openPanel(m){if(!exclusiveEnabled){msg.textContent='برای فعال‌سازی، ابتدا وارد حساب من شوید.';panel.style.display='block';return;}mode=m;panel.style.display='block';loadLists();}
            cards.querySelector('#lp-exclusive-dns').onclick=()=>openPanel('dns');
            cards.querySelector('#lp-exclusive-config').onclick=()=>openPanel('config');
            button.onclick=()=>openPanel('both');
            panel.querySelector('#lp-game-close').onclick=()=>panel.style.display='none';
            panel.querySelector('#lp-disconnect').onclick=()=>NLBridge.disconnect();
            panel.querySelector('#lp-refresh').onclick=loadLists;
            function loadLists(){
              const oldDns=dnsSel.value,oldConfig=configSel.value;
              msg.textContent='در حال دریافت فهرست تازه از GitHub...';
              try{
                const raw=JSON.parse(NLBridge.gamingData()),servers=JSON.parse(raw.serversJson||'{}'),dnsData=JSON.parse(raw.dnsJson||'{}');
                const dnsItems=dnsData.providers||dnsData.dns||[];
                configs=[...(servers.configs||[]).map(x=>({name:x.displayName||x.name,conf:x.conf,sourceUrl:x.sourceUrl})),...(servers.servers||[]).filter(x=>x.enabled!==false).map(x=>({name:x.name,conf:x.conf,sourceUrl:x.sourceUrl}))].filter(x=>x.conf||x.sourceUrl);
                dnsSel.innerHTML='';configSel.innerHTML='';
                dnsItems.forEach(d=>{const o=document.createElement('option');o.value=JSON.stringify(d.dns||d.ips||[]);o.textContent=d.name||d.id||'DNS';dnsSel.append(o)});
                configs.forEach((x,i)=>{const o=document.createElement('option');o.value=String(i);o.textContent=x.name||('Config '+(i+1));configSel.append(o)});
                if(oldDns&&[...dnsSel.options].some(o=>o.value===oldDns))dnsSel.value=oldDns;
                if(oldConfig&&configs[Number(oldConfig)])configSel.value=oldConfig;
                if(!dnsItems.length)dnsSel.innerHTML='<option value="">DNS در دسترس نیست</option>';
                if(!configs.length)configSel.innerHTML='<option value="">کانفیگ در دسترس نیست</option>';
                msg.textContent='دریافت موفق: '+dnsItems.length+' DNS و '+configs.length+' کانفیگ/سرور';
              }catch(e){msg.textContent='دریافت فهرست ناموفق: '+String(e);}
            }
            let gameData={games:[]};try{gameData=JSON.parse(NLBridge.listGames())}catch(e){}
            const gamesDiv=panel.querySelector('#lp-games');(gameData.games||[]).forEach(g=>{const l=document.createElement('label');l.style.cssText='display:flex;gap:8px;padding:6px;border-bottom:1px solid #27163a';const cb=document.createElement('input');cb.type='checkbox';cb.value=g.packageName;cb.checked=true;cb.className='lp-game-check';const t=document.createElement('span');t.textContent=g.name;l.append(cb,t);gamesDiv.append(l)});
            panel.querySelector('#lp-connect').onclick=()=>{
              if(!exclusiveEnabled){msg.textContent='برای اتصال، ابتدا وارد حساب من شوید.';return;}
              const d=JSON.parse(dnsSel.value||'[]'),idx=Number(configSel.value),cfg=configs[idx];
              if(mode==='dns'&&!dnsSel.value){msg.textContent='DNS را انتخاب کنید';return;}
              if(mode==='config'&&!cfg){msg.textContent='کانفیگ را انتخاب کنید';return;}
              if(mode==='dns'){const payload={name:'DNS گیمینگ اختصاصی',kind:'dns',dns:{name:'DNS گیمینگ اختصاصی',dns:d},selectedDns:d,games:[...panel.querySelectorAll('.lp-game-check:checked')].map(x=>x.value)};msg.textContent='درخواست اتصال DNS...';NLBridge.connect(JSON.stringify(payload));return;}
              if(mode==='config'){const payload={name:cfg.name||'کانفیگ گیمینگ اختصاصی',kind:cfg.conf?'wireguard':'server',conf:cfg.conf||'',sourceUrl:cfg.sourceUrl||'',games:[...panel.querySelectorAll('.lp-game-check:checked')].map(x=>x.value)};msg.textContent='درخواست اتصال کانفیگ...';NLBridge.connect(JSON.stringify(payload));return;}
              if(!cfg){msg.textContent='کانفیگ معتبر در فهرست نیست';return}
              const payload={name:cfg.name||'Gaming Config',kind:cfg.conf?'wireguard':'server',conf:cfg.conf||'',sourceUrl:cfg.sourceUrl||'',selectedDns:d,games:[...panel.querySelectorAll('.lp-game-check:checked')].map(x=>x.value)};
              msg.textContent='درخواست اتصال ارسال شد...';NLBridge.connect(JSON.stringify(payload));
            };
            loadLists();
          })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    private fun injectAccountPanel() {
        val js = """
            (function(){
              if(document.getElementById('lowping-account-fab')) return;
              const fab=document.createElement('button'); fab.id='lowping-account-fab';
              fab.textContent='حساب من';
              fab.style.cssText='position:fixed;z-index:99998;top:12px;left:50%;transform:translateX(-50%);border:1px solid #00fff0;background:linear-gradient(110deg,#160b25,#3b0764);color:#fff;padding:10px 20px;border-radius:14px;font:900 14px Vazirmatn,sans-serif;box-shadow:0 0 18px #00fff044;margin:0;white-space:nowrap';
              const panel=document.createElement('div');panel.id='lowping-account-panel';panel.style.cssText='display:none;position:fixed;inset:0;z-index:99999;background:radial-gradient(ellipse at top,#1a0b3d 0%,#05030f 65%);color:#fff;padding:12px;overflow:auto;font-family:Vazirmatn,sans-serif';
              panel.innerHTML='<div style="max-width:460px;width:100%;margin:0 auto;background:linear-gradient(180deg,#160b25,#080511);border:1px solid #00fff055;border-radius:22px;padding:14px;box-shadow:0 0 26px #9333ea33"><div style="position:sticky;top:0;z-index:5;display:grid;grid-template-columns:1fr auto 1fr;align-items:center;background:linear-gradient(110deg,#160b25,#250c3a);border-bottom:1px solid #00fff044;margin:-14px -14px 12px;padding:12px 14px;border-radius:20px 20px 0 0"><span></span><b style="font-size:20px;text-align:center;color:#00fff0;text-shadow:0 0 12px #00fff055">حساب من</b><button id="lowping-account-close" style="justify-self:end;background:#29153b;color:#fff;border:1px solid #a855f7;border-radius:10px;padding:8px 12px">بستن ✕</button></div><div id="lowping-login"><p style="color:#c4b5fd">برای ورود به حساب LOWPiNG نام کاربری و رمز را وارد کنید.</p><input id="lowping-user" autocomplete="username" placeholder="نام کاربری" style="box-sizing:border-box;width:100%;padding:12px;margin:7px 0;border-radius:10px;background:#090516;color:white;border:1px solid #6d28d9"><input id="lowping-pass" type="password" autocomplete="current-password" placeholder="رمز عبور" style="box-sizing:border-box;width:100%;padding:12px;margin:7px 0;border-radius:10px;background:#090516;color:white;border:1px solid #6d28d9"><button id="lowping-login-btn" style="width:100%;padding:13px;margin:8px 0;background:#6d28d9;color:white;border:0;border-radius:12px;font-weight:bold">ورود</button><div id="lowping-login-msg" style="color:#fb7185;font-size:13px"></div></div><div id="lowping-account-tools" style="display:none"><p style="color:#c4b5fd">کانفیگ WireGuard و DNS از پوشه account در ریشه پروژه خوانده می‌شوند. بازی‌های نصب‌شده را انتخاب کنید.</p><div id="lowping-games" style="max-height:180px;overflow:auto;border:1px solid #54327a;border-radius:12px;padding:8px;margin:8px 0"></div><div style="display:grid;grid-template-columns:1fr 1fr;gap:8px;margin:8px 0"><button id="lowping-account-wg-tab" disabled style="padding:11px;background:#20132e;color:#777;border:1px solid #6d28d9;border-radius:12px;font-weight:bold">کانفیگ اختصاصی</button><button id="lowping-account-dns-tab" disabled style="padding:11px;background:#20132e;color:#777;border:1px solid #6d28d9;border-radius:12px;font-weight:bold">DNS اختصاصی</button></div><button id="lowping-account-connect" style="width:100%;padding:13px;margin:8px 0;background:#6d28d9;color:white;border:0;border-radius:12px;font-weight:bold">اتصال</button><button id="lowping-account-stop" style="width:100%;padding:13px;margin:8px 0;background:#991b1b;color:white;border:0;border-radius:12px;font-weight:bold">قطع اتصال دستی</button><div id="lowping-account-status" style="margin-top:10px;color:#67e8f9;text-align:center">آماده اتصال</div><button id="lowping-account-test" style="width:100%;padding:10px;margin:7px 0;background:#0b2534;color:#67e8f9;border:1px solid #0891b2;border-radius:10px">تست اتصال / نمایش پینگ</button><button id="lowping-account-logout" style="width:100%;padding:10px;margin-top:10px;background:#211631;color:#ddd;border:1px solid #6d28d9;border-radius:10px">خروج از حساب</button></div></div>';
              document.body.append(fab,panel);
fab.onclick=()=>panel.style.display='block';
              panel.querySelector('#lowping-account-close').onclick=()=>panel.style.display='none';
              const login=panel.querySelector('#lowping-login'),tools=panel.querySelector('#lowping-account-tools');
              panel.querySelector('#lowping-login-btn').onclick=()=>{
                const u=panel.querySelector('#lowping-user').value.trim(),p=panel.querySelector('#lowping-pass').value;
                if(u==='koroush'&&p==='336690'){login.style.display='none';tools.style.display='block';window.__lowpingEnableGaming&&window.__lowpingEnableGaming();const wt=panel.querySelector('#lowping-account-wg-tab'),dt=panel.querySelector('#lowping-account-dns-tab'),go=panel.querySelector('#lowping-account-connect');let mode='wg';function paint(){wt.disabled=false;dt.disabled=false;wt.style.background=mode==='wg'?'#6d28d9':'#20132e';dt.style.background=mode==='dns'?'#6d28d9':'#20132e';wt.style.color=dt.style.color='#fff';go.textContent=mode==='wg'?'اتصال کانفیگ اختصاصی':'اتصال DNS اختصاصی';}wt.onclick=()=>{mode='wg';paint()};dt.onclick=()=>{mode='dns';paint()};go.onclick=()=>{const apps=JSON.stringify(selectedApps());if(mode==='wg')NLBridge.connectAccountWireGuard(apps);else NLBridge.connectAccountDns(apps)};paint();loadGames();}
                else panel.querySelector('#lowping-login-msg').textContent='نام کاربری یا رمز عبور اشتباه است.';
              };
              function loadGames(){
                let data={games:[]};try{data=JSON.parse(NLBridge.listGames())}catch(e){}
                const list=panel.querySelector('#lowping-games');list.innerHTML='';
                (data.games||[]).forEach(g=>{const row=document.createElement('label');row.style.cssText='display:flex;align-items:center;gap:8px;padding:7px;border-bottom:1px solid #28193b';
                  const cb=document.createElement('input');cb.type='checkbox';cb.checked=true;cb.value=g.packageName;cb.className='lowping-game-cb';
                  const name=document.createElement('span');name.textContent=g.name;row.append(cb,name);list.append(row);});
                if(!(data.games||[]).length)list.textContent='لیست بازی‌های نصب‌شده در دسترس نیست.';
              }
              function selectedApps(){return [...panel.querySelectorAll('.lowping-game-cb:checked')].map(x=>x.value)}
              
              panel.querySelector('#lowping-account-stop').onclick=()=>NLBridge.disconnect();
              panel.querySelector('#lowping-account-test').onclick=()=>{const p=NLBridge.ping();panel.querySelector('#lowping-account-status').textContent=p>0?'پینگ: '+p+' ms':'اتصال یا تست پینگ در دسترس نیست';};
              panel.querySelector('#lowping-account-logout').onclick=()=>{tools.style.display='none';login.style.display='block';panel.querySelector('#lowping-pass').value='';};
              window.__lowpingAccountStatus=(s,m)=>{panel.querySelector('#lowping-account-status').textContent=(s==='connected'?'متصل: ':s==='error'?'خطا: ':'وضعیت: ')+m;};
            })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    inner class Bridge {
        @JavascriptInterface
        fun gamingData(): String {
            val servers = try { Core.fetch("https://raw.githubusercontent.com/ezzdigi/lowping/main/servers.json") } catch (_: Exception) { "{}" }
            val dns = try { Core.fetch("https://raw.githubusercontent.com/ezzdigi/lowping/main/dns.json") } catch (_: Exception) { "{}" }
            return JSONObject().put("serversJson", servers).put("dnsJson", dns).toString()
        }

        @JavascriptInterface
        fun connect(json: String) {
            if (busy) return
            busy = true
            Thread { doConnect(JSONObject(json)) }.start()
        }

        @JavascriptInterface
        fun disconnect() { Thread { busy = false; stopAll(); Core.emit("disconnected") }.start() }

        @JavascriptInterface
        fun connectAccountWireGuard(apps: String) { this@MainActivity.connectAccountWireGuard(apps) }

        @JavascriptInterface
        fun connectAccountDns(apps: String) { this@MainActivity.connectAccountDns(apps) }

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
