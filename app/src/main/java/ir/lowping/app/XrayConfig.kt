package ir.lowping.app

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress

class Proxy(val name: String, val host: String, val port: Int, val outbound: JSONObject) {
    var ip: String = host
}

/** تبدیل لینک‌های vmess / vless / trojan / ss به outbound مخصوص Xray */
object XrayConfig {
    const val TEST_URL = "https://www.gstatic.com/generate_204"

    private fun b64(s: String): String {
        var t = s.trim().replace('-', '+').replace('_', '/')
        while (t.length % 4 != 0) t += "="
        return String(Base64.decode(t, Base64.DEFAULT), Charsets.UTF_8)
    }

    fun parse(link: String): Proxy? = try {
        val l = link.trim()
        when {
            l.startsWith("vmess://", true) -> vmess(l)
            l.startsWith("vless://", true) -> vless(l)
            l.startsWith("trojan://", true) -> trojan(l)
            l.startsWith("ss://", true) -> ss(l)
            else -> null
        }
    } catch (e: Exception) { null }

    /** قبل از بالا آمدن VPN، دامنه سرور را به IP تبدیل می‌کنیم */
    fun resolve(p: Proxy): Boolean = try {
        val ip = InetAddress.getByName(p.host).hostAddress ?: p.host
        p.ip = ip
        val s = p.outbound.getJSONObject("settings")
        val arr = s.optJSONArray("vnext") ?: s.getJSONArray("servers")
        arr.getJSONObject(0).put("address", ip)
        true
    } catch (e: Exception) { false }

    private fun stream(
        net0: String, sec0: String, host: String, path: String, sni: String, fp: String,
        alpn: String, q: (String) -> String, server: String
    ): JSONObject {
        val net = when (net0.lowercase()) { "", "raw" -> "tcp"; "h2", "http" -> "http"; "mkcp" -> "kcp"; "splithttp" -> "xhttp"; else -> net0.lowercase() }
        val h = host.ifEmpty { server }
        val p = path.ifEmpty { "/" }
        val s = JSONObject().put("network", net)
        when (net) {
            "ws" -> s.put("wsSettings", JSONObject().put("path", p).put("headers", JSONObject().put("Host", h)))
            "grpc" -> s.put("grpcSettings", JSONObject().put("serviceName", q("serviceName").ifEmpty { path }).put("multiMode", q("mode") == "multi"))
            "httpupgrade" -> s.put("httpupgradeSettings", JSONObject().put("path", p).put("host", h))
            "xhttp" -> s.put("xhttpSettings", JSONObject().put("path", p).put("host", h).put("mode", q("mode").ifEmpty { "auto" }))
            "http" -> s.put("httpSettings", JSONObject().put("path", p).put("host", JSONArray().put(h)))
            "kcp" -> {
                val k = JSONObject().put("header", JSONObject().put("type", q("headerType").ifEmpty { "none" }))
                if (path.isNotEmpty()) k.put("seed", path)
                s.put("kcpSettings", k)
            }
        }
        when (sec0.lowercase()) {
            "tls" -> {
                s.put("security", "tls")
                val t = JSONObject().put("serverName", sni.ifEmpty { h })
                if (fp.isNotEmpty()) t.put("fingerprint", fp)
                if (alpn.isNotEmpty()) t.put("alpn", JSONArray(alpn.split(",")))
                if (q("allowInsecure") == "1" || q("insecure") == "1") t.put("allowInsecure", true)
                s.put("tlsSettings", t)
            }
            "reality" -> {
                s.put("security", "reality")
                s.put("realitySettings", JSONObject()
                    .put("serverName", sni).put("fingerprint", fp.ifEmpty { "chrome" })
                    .put("publicKey", q("pbk")).put("shortId", q("sid")).put("spiderX", q("spx")))
            }
        }
        return s
    }

    private fun vless(l: String): Proxy {
        val u = Uri.parse(l)
        val q = { k: String -> u.getQueryParameter(k) ?: "" }
        val host = u.host ?: throw IllegalArgumentException("VLESS server host is missing")
        val port = u.port
        if (port !in 1..65535) throw IllegalArgumentException("VLESS server port is invalid")

        // Some admin panels serialize TLS/Reality into separate legacy fields.
        // Prefer the canonical VLESS "security" parameter, then safely infer
        // Reality only when its public key is actually present.
        val realityKey = q("pbk").ifEmpty { q("publicKey") }.ifEmpty { q("public_key") }
        val tlsFlag = q("tls").lowercase()
        val security = q("security").lowercase().let { configured ->
            when {
                configured == "reality" || configured == "tls" -> configured
                realityKey.isNotEmpty() -> "reality"
                tlsFlag in setOf("1", "true", "yes", "tls", "on") -> "tls"
                else -> configured
            }
        }
        val sni = q("sni").ifEmpty { q("serverName") }.ifEmpty { q("servername") }
            .ifEmpty { q("peer") }
        val fp = q("fp").ifEmpty { q("fingerprint") }
        val user = JSONObject().put("id", u.userInfo ?: throw IllegalArgumentException("VLESS UUID is missing"))
            .put("encryption", q("encryption").ifEmpty { "none" })
        if (q("flow").isNotEmpty()) user.put("flow", q("flow"))

        val stream = stream(
            q("type").ifEmpty { q("network") },
            security,
            q("host").ifEmpty { q("hostHeader") },
            q("path"),
            sni,
            fp,
            q("alpn"),
            q,
            host
        )
        // Never invent encryption for a public VLESS endpoint. A Reality key
        // is sufficient to infer Reality; otherwise the panel must supply TLS.
        if (security != "tls" && security != "reality" &&
            !isPrivateAddress(host)) {
            throw IllegalArgumentException("VLESS public server is missing TLS/REALITY settings")
        }
        if (security == "reality" && realityKey.isEmpty()) {
            throw IllegalArgumentException("VLESS REALITY public key (pbk) is missing")
        }
        if (security == "reality") {
            val reality = stream.optJSONObject("realitySettings") ?: JSONObject()
            reality.put("publicKey", realityKey)
            if (sni.isNotEmpty()) reality.put("serverName", sni)
            stream.put("realitySettings", reality)
        }
        return Proxy(u.fragment ?: host, host, port,
            JSONObject().put("protocol", "vless")
                .put("settings", JSONObject().put("vnext", JSONArray().put(
                    JSONObject().put("address", host).put("port", port)
                        .put("users", JSONArray().put(user)))))
                .put("streamSettings", stream))
    }

    private fun isPrivateAddress(host: String): Boolean {
        val h = host.lowercase()
        return h == "localhost" || h.endsWith(".localhost") ||
            h.startsWith("10.") || h.startsWith("192.168.") ||
            h.startsWith("172.16.") || h.startsWith("172.17.") ||
            h.startsWith("172.18.") || h.startsWith("172.19.") ||
            h.startsWith("172.2") && h.substringAfter("172.").substringBefore(".").toIntOrNull() in 20..29 ||
            h.startsWith("172.30.") || h.startsWith("172.31.") ||
            h.startsWith("127.") || h.startsWith("::1") || h.startsWith("fc") || h.startsWith("fd")
    }

    private fun vmess(l: String): Proxy {
        val j = JSONObject(b64(l.substring(8).substringBefore('#')))
        val host = j.getString("add"); val port = j.get("port").toString().toInt()
        val net = j.optString("net"); val type = j.optString("type")
        val q = { k: String ->
            when (k) { "headerType" -> type; "serviceName" -> j.optString("path"); "mode" -> type; else -> j.optString(k) }
        }
        val user = JSONObject().put("id", j.getString("id")).put("alterId", j.optString("aid", "0").toIntOrNull() ?: 0)
            .put("security", j.optString("scy").ifEmpty { "auto" })
        val out = JSONObject().put("protocol", "vmess")
            .put("settings", JSONObject().put("vnext", JSONArray().put(JSONObject().put("address", host).put("port", port).put("users", JSONArray().put(user)))))
            .put("streamSettings", stream(net, j.optString("tls"), j.optString("host"), j.optString("path"), j.optString("sni"), j.optString("fp"), j.optString("alpn"), q, host))
        return Proxy(j.optString("ps", host), host, port, out)
    }

    private fun trojan(l: String): Proxy {
        val u = Uri.parse(l); val q = { k: String -> u.getQueryParameter(k) ?: "" }
        val host = u.host!!; val port = u.port
        val out = JSONObject().put("protocol", "trojan")
            .put("settings", JSONObject().put("servers", JSONArray().put(JSONObject().put("address", host).put("port", port).put("password", u.userInfo))))
            .put("streamSettings", stream(q("type"), q("security").ifEmpty { "tls" }, q("host"), q("path"), q("sni").ifEmpty { q("peer") }, q("fp"), q("alpn"), q, host))
        return Proxy(u.fragment ?: host, host, port, out)
    }

    private fun ss(l: String): Proxy {
        var s = l.substring(5)
        val name = if ('#' in s) Uri.decode(s.substringAfter('#')) else ""
        s = s.substringBefore('#').substringBefore('?')
        val (info, hp) = if ('@' in s) s.substringBeforeLast('@') to s.substringAfterLast('@')
        else b64(s).let { it.substringBeforeLast('@') to it.substringAfterLast('@') }
        val cred = if (':' in info) Uri.decode(info) else b64(info)
        val host = hp.substringBeforeLast(':').trim('[', ']'); val port = hp.substringAfterLast(':').toInt()
        val out = JSONObject().put("protocol", "shadowsocks")
            .put("settings", JSONObject().put("servers", JSONArray().put(JSONObject()
                .put("address", host).put("port", port).put("method", cred.substringBefore(':')).put("password", cred.substringAfter(':')))))
            .put("streamSettings", JSONObject().put("network", "tcp"))
        return Proxy(name.ifEmpty { host }, host, port, out)
    }

    /** کانفیگ کامل Xray. tun=true یعنی ورودی TUN (اتصال واقعی)؛ out=null یعنی فقط مستقیم (حالت DNS) */
    fun build(out: JSONObject?, tun: Boolean): String {
        val outs = JSONArray()
        if (out != null) outs.put(JSONObject(out.toString()).put("tag", "proxy"))
        outs.put(JSONObject().put("protocol", "freedom").put("tag", "direct"))
        outs.put(JSONObject().put("protocol", "blackhole").put("tag", "block"))
        val inb = JSONArray()
        if (tun) inb.put(JSONObject().put("tag", "tun").put("protocol", "tun")
            .put("settings", JSONObject().put("name", "xray0").put("MTU", 1500).put("userLevel", 0))
            .put("sniffing", JSONObject().put("enabled", true).put("destOverride", JSONArray().put("http").put("tls"))))
        return JSONObject().put("log", JSONObject().put("loglevel", "warning"))
            .put("inbounds", inb).put("outbounds", outs)
            .put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", JSONArray()))
            .toString()
    }
}
