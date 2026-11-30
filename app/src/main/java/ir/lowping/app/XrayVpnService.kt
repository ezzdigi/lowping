package ir.lowping.app

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray

class XrayVpnService : VpnService() {
    companion object {
        @Volatile var instance: XrayVpnService? = null
        // XUDP BaseKey: URL-safe Base64 encoding of exactly 32 bytes.
        private const val XUDP_BASE_KEY = "qdSp6pc5KTASHgpf7qc1ltKWoNbS45gQrZdnl6ExOWA"
    }

    private var pfd: ParcelFileDescriptor? = null
    private var controller: CoreController? = null

    override fun onCreate() { super.onCreate(); instance = this }
    override fun onDestroy() { instance = null; cleanup(); super.onDestroy() }
    override fun onRevoke() { stopVpn() }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i == null || i.getBooleanExtra("stop", false)) { stopVpn(); return START_NOT_STICKY }
        val cfg = i.getStringExtra("config") ?: return START_NOT_STICKY
        val dns = i.getStringArrayListExtra("dns") ?: arrayListOf("1.1.1.1")
        val apps = i.getStringArrayListExtra("apps") ?: arrayListOf()
        val dnsOnly = i.getBooleanExtra("dnsOnly", false)
        val name = i.getStringExtra("name") ?: "LOWPiNG"
        Thread { startVpn(cfg, dns, apps, dnsOnly, name) }.start()
        return START_NOT_STICKY
    }

    private fun startVpn(cfg: String, dns: List<String>, apps: List<String>, dnsOnly: Boolean, name: String) {
        try {
            // Fail closed: never create a full-device VPN when no games were selected.
            val selectedGames = apps.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (selectedGames.isEmpty()) throw IllegalStateException("هیچ بازی نصب‌شده‌ای شناسایی نشد؛ بازی را نصب یا به‌روزرسانی کن")

            val b = Builder().setSession("LOWPiNG").setMtu(1500).addAddress("10.88.0.2", 30)
            dns.forEach { try { b.addDnsServer(it) } catch (_: Exception) {} }
            if (dnsOnly) dns.filter { !it.contains(':') }.forEach { b.addRoute(it, 32) }
            else b.addRoute("0.0.0.0", 0)

            // Allow-list mode: only explicitly selected game packages enter this VPN.
            var added = 0
            selectedGames.forEach { app ->
                b.addAllowedApplication(app)
                added++
            }
            check(added == selectedGames.size) { "اعمال محدودیت تونل برای بازی‌ها کامل نشد" }

            val fd = b.establish() ?: throw IllegalStateException("ساخت تونل VPN ناموفق بود")
            pfd = fd

            Libv2ray.initCoreEnv(filesDir.absolutePath, XUDP_BASE_KEY)
            val c = Libv2ray.newCoreController(object : CoreCallbackHandler {
                override fun startup(): Long = 0
                override fun shutdown(): Long = 0
                override fun onEmitStatus(l: Long, s: String?): Long = 0
            })
            c.startLoop(cfg, fd.fd)
            controller = c
            Core.emit("connected", name)
        } catch (e: Throwable) {
            cleanup()
            Core.emit("error", e.message ?: "خطا در راه‌اندازی هسته")
            stopSelf()
        }
    }

    fun stopVpn() {
        cleanup()
        Core.emit("disconnected")
        stopSelf()
    }

    private fun cleanup() {
        try { controller?.stopLoop() } catch (_: Throwable) {}
        controller = null
        try { pfd?.close() } catch (_: Throwable) {}
        pfd = null
    }
}
