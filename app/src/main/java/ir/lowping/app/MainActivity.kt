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
    @Volatile private var cachedServersJson: String = "{}"
    @Volatile private var cachedDnsJson: String = "{}"
    @Volatile private var gamingDataLoading = false
    private fun readAsset(name: String): String =
        try { assets.open(name).bufferedReader().use { it.readText() } } catch (e: Exception) { "{}" }

    /** اول GitHub، بعد میرور jsDelivr، و اگر هر دو نشد نسخه‌ی داخل اپ (یا آخرین نسخه‌ی موفق) */
    private fun loadList(name: String, current: String): String {
        val bases = listOf(
            "https://raw.githubusercontent.com/ezzdigi/lowping/main/",
            "https://cdn.jsdelivr.net/gh/ezzdigi/lowping@main/"
        )
        for (b in bases) {
            try { val t = Core.fetch(b + name); JSONObject(t); return t } catch (_: Exception) {}
        }
        return if (current.length > 2) current else readAsset(name)
    }

    private fun reloadGamingData() {
        cachedServersJson = loadList("servers.json", cachedServersJson)
        cachedDnsJson = loadList("dns.json", cachedDnsJson)
    }

    private fun refreshGamingDataAsync(force: Boolean = false) {
        if (!force && gamingDataLoading) return
        gamingDataLoading = true
        Thread { try { reloadGamingData() } finally { gamingDataLoading = false } }.apply { isDaemon = true }.start()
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
        }
        Core.onStatus = { s, m -> push(s, m) }
        cachedServersJson = readAsset("servers.json"); cachedDnsJson = readAsset("dns.json")
        refreshGamingDataAsync()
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
            if(window.__lpHomeGamingInit)return;window.__lpHomeGamingInit=true;
            if(!document.getElementById('lp-tg-footer')){
              const tg=document.createElement('div');tg.id='lp-tg-footer';tg.style.cssText='display:flex;justify-content:center;padding:18px 0 28px';
              tg.innerHTML='<a href="https://t.me/ezzgametm" style="display:flex;align-items:center;gap:10px;padding:10px 18px;border:1px solid #229ED9;border-radius:14px;background:#0b1624;color:#fff;text-decoration:none;font:800 13px Vazirmatn,sans-serif"><svg width="28" height="28" viewBox="0 0 24 24"><circle cx="12" cy="12" r="12" fill="#229ED9"/><path fill="#fff" d="M5 11.8l13.2-5.1c.6-.2 1.1.1.9 1l-2.2 10.6c-.2.7-.6.9-1.2.6l-3.3-2.4-1.6 1.5c-.2.2-.3.3-.7.3l.2-3.4 6.2-5.6c.3-.2-.1-.4-.4-.2l-7.7 4.8-3.3-1c-.7-.2-.7-.7.2-1.1z"/></svg><span>پشتیبانی در تلگرام</span></a>';
              document.body.appendChild(tg);
            }
            const observer=new MutationObserver(()=>setup());
            observer.observe(document.getElementById('root')||document.body,{childList:true,subtree:true});
            function setup(){
              const sections=[...document.querySelectorAll('#root section')];
              const picker=sections.find(s=>s.innerText.includes('انتخاب اتصال'));
              if(!picker||document.getElementById('lp-exclusive-home'))return;
              const card=document.createElement('div');card.id='lp-exclusive-card';card.style.cssText='margin:10px 0;padding:12px;border:1px solid #7c3aed;background:linear-gradient(145deg,#160b25,#080511);border-radius:16px;box-shadow:0 0 14px #7c3aed22;width:100%;box-sizing:border-box';
              card.innerHTML='<div style="font:900 16px Vazirmatn,sans-serif;color:#c4b5fd;text-align:center;margin:2px 0 10px">اختصاصی</div>';
              const wrap=document.createElement('div');wrap.id='lp-exclusive-home';wrap.style.cssText='display:grid;grid-template-columns:1fr;gap:8px;margin:8px 0;width:100%';
              wrap.innerHTML='<button id="lp-exclusive-dns" disabled style="padding:12px 8px;border-radius:13px;border:1px solid #22d3ee;background:#141022;color:#777;font:800 12px Vazirmatn,sans-serif;opacity:.5">DNS گیمینگ اختصاصی · قفل</button><button id="lp-exclusive-config" disabled style="padding:12px 8px;border-radius:13px;border:1px solid #a855f7;background:#141022;color:#777;font:800 12px Vazirmatn,sans-serif;opacity:.5">کانفیگ گیمینگ اختصاصی · قفل</button>';
              const refresh=document.createElement('button');refresh.id='lp-refresh-lists';refresh.textContent='⟳ به‌روزرسانی سرورها و DNS';refresh.style.cssText='width:100%;margin:8px 0 0;padding:10px;background:#102334;color:#67e8f9;border:1px solid #0891b2;border-radius:10px;font:800 12px Vazirmatn,sans-serif';
              const preview=document.createElement('div');preview.id='lp-list-preview';preview.style.cssText='display:grid;grid-template-columns:1fr;gap:8px;margin-top:10px;font:12px Vazirmatn,sans-serif;color:#e9d5ff';
              preview.innerHTML='<div style="border:1px solid #22d3ee44;border-radius:12px;padding:10px;background:#090516"><b style="color:#67e8f9">DNS گیمینگ</b><div id="lp-dns-list" style="margin-top:6px;color:#ddd">در حال دریافت فهرست...</div></div><div style="border:1px solid #a855f744;border-radius:12px;padding:10px;background:#090516"><b style="color:#c4b5fd">سرورهای بازی</b><div id="lp-server-list" style="margin-top:6px;color:#ddd">در حال دریافت فهرست...</div></div>';
              card.append(wrap,refresh);
              picker.parentNode.insertBefore(card,picker);
              function safeList(items){return items.map(x=>'<div style="padding:5px 0;border-bottom:1px solid #ffffff12">'+String(x).replace(/[&<>]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;'}[c]))+'</div>').join('');}
              function renderPreview(){
                try{
                  const raw=JSON.parse((NLBridge.gamingData&&NLBridge.gamingData())||'{}');
                  const dn=JSON.parse(raw.dnsJson||'{}'),sv=JSON.parse(raw.serversJson||'{}');
                  const dns=(dn.providers||dn.dns||[]).filter(x=>x&&x.name&&(x.dns||x.ips)).map(x=>x.name);
                  const servers=[...(sv.configs||[]),...(sv.servers||[])].filter(x=>x&&x.enabled!==false&&(x.conf||x.sourceUrl)).map(x=>x.displayName||x.name||x.id||'سرور');
                  const d=document.getElementById('lp-dns-list'),s=document.getElementById('lp-server-list');
                  if(d)d.innerHTML=dns.length?safeList(dns):'فهرست DNS خالی است یا هنوز دریافت نشده';
                  if(s)s.innerHTML=servers.length?safeList(servers):'فهرست سرورها خالی است یا هنوز دریافت نشده';
                }catch(e){const d=document.getElementById('lp-dns-list'),s=document.getElementById('lp-server-list');if(d)d.textContent='خطا در خواندن DNS';if(s)s.textContent='خطا در خواندن سرورها';}
              }
              refreshGamingDataAsync(true);
              renderPreview();
                            const modal=document.createElement('div');modal.id='lp-exclusive-modal';modal.style.cssText='display:none;position:fixed;inset:0;z-index:99999;background:#05030fee;padding:16px;overflow:auto;color:white;font-family:Vazirmatn,sans-serif';
              modal.innerHTML='<div style="max-width:460px;margin:30px auto;background:#10091d;border:1px solid #22d3ee55;border-radius:20px;padding:16px"><div style="display:flex;justify-content:space-between;align-items:center"><b id="lp-exclusive-title" style="color:#67e8f9">اتصال اختصاصی</b><button id="lp-exclusive-close" style="background:#28143b;color:white;border:1px solid #a855f7;border-radius:10px;padding:8px">✕</button></div><div id="lp-exclusive-refresh-msg" style="margin:10px 0;color:#67e8f9">فهرست را تازه دریافت کنید.</div><label id="lp-exclusive-dns-label">DNS</label><select id="lp-exclusive-dns-select" style="width:100%;padding:12px;margin:6px 0;background:#090516;color:white;border:1px solid #0891b2;border-radius:10px"></select><label id="lp-exclusive-config-label">کانفیگ / سرور</label><select id="lp-exclusive-config-select" style="width:100%;padding:12px;margin:6px 0;background:#090516;color:white;border:1px solid #a855f7;border-radius:10px"></select><button id="lp-exclusive-connect" style="width:100%;padding:13px;margin:10px 0;background:linear-gradient(100deg,#6d28d9,#0891b2);color:white;border:0;border-radius:12px;font-weight:bold">اتصال</button><button id="lp-exclusive-disconnect" style="width:100%;padding:12px;background:#991b1b;color:white;border:0;border-radius:12px">قطع اتصال دستی</button></div>';
              document.body.append(modal);
              let loggedIn=false,mode='dns',dnsItems=[],cfgItems=[];
              const dsel=modal.querySelector('#lp-exclusive-dns-select'),csel=modal.querySelector('#lp-exclusive-config-select'),status=modal.querySelector('#lp-exclusive-refresh-msg');
              function unlock(){loggedIn=true;wrap.querySelectorAll('button').forEach(b=>{b.disabled=false;b.style.opacity='1';b.style.color='#fff';b.textContent=b.id==='lp-exclusive-dns'?'DNS گیمینگ اختصاصی':'کانفیگ گیمینگ اختصاصی';});}
              window.__lowpingEnableGaming=unlock;
              function open(m){if(!loggedIn)return;mode=m;modal.style.display='block';modal.querySelector('#lp-exclusive-title').textContent=m==='dns'?'DNS گیمینگ اختصاصی':'کانفیگ گیمینگ اختصاصی';modal.querySelector('#lp-exclusive-dns-label').style.display=m==='dns'?'block':'none';dsel.style.display=m==='dns'?'block':'none';modal.querySelector('#lp-exclusive-config-label').style.display=m==='config'?'block':'none';csel.style.display=m==='config'?'block':'none';load();}
              wrap.querySelector('#lp-exclusive-dns').onclick=()=>open('dns');wrap.querySelector('#lp-exclusive-config').onclick=()=>open('config');
              modal.querySelector('#lp-exclusive-close').onclick=()=>modal.style.display='none';
              modal.querySelector('#lp-exclusive-disconnect').onclick=()=>NLBridge.disconnect();
              refresh.onclick=()=>{refresh.textContent='⟳ در حال به‌روزرسانی...';refreshGamingDataAsync(true);renderPreview();load().finally(()=>{renderPreview();refresh.textContent='⟳ به‌روزرسانی سرورها و DNS';});};
              function wait(ms){return new Promise(resolve=>setTimeout(resolve,ms));}
              async function load(){
                status.textContent='در حال دریافت فهرست...';dsel.innerHTML='';csel.innerHTML='';
                try{
                  status.textContent='در حال دریافت مستقیم فهرست از GitHub...';
                  let rawData={};
                  try{rawData=JSON.parse((NLBridge.fetchGamingDataFresh&&NLBridge.fetchGamingDataFresh())||NLBridge.gamingData()||'{}')}catch(e){rawData={}}
                  let dn={},sv={};try{dn=JSON.parse(rawData.dnsJson||'{}')}catch(e){}try{sv=JSON.parse(rawData.serversJson||'{}')}catch(e){}
                  dnsItems=(dn.providers||dn.dns||[]).filter(x=>x&&x.name&&(x.dns||x.ips));
                  const merged=[...(sv.configs||[]),...(sv.servers||[])].filter(x=>x&&x.enabled!==false);
                  const seen=new Set();cfgItems=merged.filter(x=>{const key=x.conf||x.sourceUrl||x.id||x.name;if(!key||seen.has(key))return false;seen.add(key);return !!(x.conf||x.sourceUrl)});
                  dnsItems.forEach(x=>{const o=document.createElement('option');o.value=JSON.stringify(x.dns||x.ips||[]);o.textContent=x.name||x.id||'DNS';dsel.append(o)});
                  cfgItems.forEach((x,i)=>{const o=document.createElement('option');o.value=String(i);o.textContent=x.displayName||x.name||('سرور '+(i+1));csel.append(o)});
                  status.textContent='فهرست دریافت شد: '+dnsItems.length+' DNS و '+cfgItems.length+' سرور/کانفیگ';
                  if(!dnsItems.length||!cfgItems.length)status.textContent+=' (دریافت انجام شد اما داده معتبر خالی است)';
                }catch(e){status.textContent='دریافت ناموفق: '+String(e&&e.message||e);}
              }
                            modal.querySelector('#lp-exclusive-connect').onclick=()=>{
                if(mode==='dns'){const d=JSON.parse(dsel.value||'[]');if(!d.length){status.textContent='DNS معتبر انتخاب نشده';return;}NLBridge.connect(JSON.stringify({name:'DNS گیمینگ اختصاصی',kind:'dns',dns:{name:'DNS گیمینگ اختصاصی',dns:d},selectedDns:d,games:[]}));status.textContent='درخواست اتصال DNS ارسال شد';}
                else{const x=cfgItems[Number(csel.value)];if(!x){status.textContent='کانفیگ معتبر انتخاب نشده';return;}NLBridge.connect(JSON.stringify({name:x.displayName||x.name||'کانفیگ گیمینگ اختصاصی',kind:x.conf?'wireguard':'server',conf:x.conf||'',sourceUrl:x.sourceUrl||'',games:[]}));status.textContent='درخواست اتصال کانفیگ ارسال شد';}
              };
              load();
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
            panel.innerHTML='<div style="max-width:460px;margin:30px auto;background:linear-gradient(180deg,#160b25,#080511);border:1px solid #00fff055;border-radius:22px;padding:18px"><h2 style="text-align:center;color:#00fff0">حساب من</h2><p style="color:#c4b5fd;text-align:center">برای فعال‌کردن اتصال‌های اختصاصی وارد حساب شوید.</p><input id="lowping-user" autocomplete="username" placeholder="نام کاربری" style="box-sizing:border-box;width:100%;padding:12px;margin:7px 0;border-radius:10px;background:#090516;color:white;border:1px solid #6d28d9"><input id="lowping-pass" type="password" autocomplete="current-password" placeholder="رمز عبور" style="box-sizing:border-box;width:100%;padding:12px;margin:7px 0;border-radius:10px;background:#090516;color:white;border:1px solid #6d28d9"><button id="lowping-login-btn" style="width:100%;padding:13px;margin:8px 0;background:#6d28d9;color:white;border:0;border-radius:12px;font-weight:bold">ورود</button><div id="lowping-login-msg" style="color:#fb7185;text-align:center"></div></div>';
            document.body.append(fab,panel);fab.onclick=()=>panel.style.display='block';
            panel.querySelector('#lowping-login-btn').onclick=()=>{const u=panel.querySelector('#lowping-user').value.trim(),p=panel.querySelector('#lowping-pass').value;if(u==='koroush'&&p==='336690'){panel.style.display='none';window.__lowpingEnableGaming&&window.__lowpingEnableGaming();}else panel.querySelector('#lowping-login-msg').textContent='نام کاربری یا رمز عبور اشتباه است.';};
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
        fun gamingData(): String {
            return JSONObject().put("serversJson", cachedServersJson).put("dnsJson", cachedDnsJson).toString()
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
