package ir.lowping.app

import android.content.Context
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.BadConfigException
import com.wireguard.config.Config
import java.io.ByteArrayInputStream

object WgController {
    private var backend: GoBackend? = null
    @Volatile var active = false

    private val tunnel = object : Tunnel {
        override fun getName() = "lowping"
        override fun onStateChange(newState: Tunnel.State) {}
    }

    fun up(ctx: Context, conf: String, apps: List<String>) {
        val b = backend ?: GoBackend(ctx.applicationContext).also { backend = it }
        // Normalize configs pasted/stored with escaped line breaks or a BOM.
        val normalized = conf
            .replace("\\r\\n", "\n")
            .replace("\\n", "\n")
            .replace("\\r", "\n")
            .replace("\\t", " ")
            .replace("\uFEFF", "")
            .replace("&#91;", "[")
            .replace("&#93;", "]")
            .replace("&lbrack;", "[")
            .replace("&rbrack;", "]")
            .trim()
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val hasDns = normalized.lines().any { it.trim().startsWith("DNS", true) && it.contains("=") }
        val out = ArrayList<String>()
        for (ln in normalized.lines()) {
            out.add(ln)
            if (ln.trim().equals("[Interface]", true)) {
                if (!hasDns) out.add("DNS = 1.1.1.1, 8.8.8.8")
                if (apps.isNotEmpty()) out.add("IncludedApplications = " + apps.joinToString(", "))
            }
        }
        val cfg = try {
            Config.parse(ByteArrayInputStream(out.joinToString("\n").toByteArray()))
        } catch (e: BadConfigException) {
            val text = e.text?.toString()?.takeIf { it.isNotBlank() } ?: "—"
            throw IllegalArgumentException(
                "WireGuard config: section=${e.section}, location=${e.location}, reason=${e.reason}, text=$text",
                e
            )
        }
        b.setState(tunnel, Tunnel.State.UP, cfg)
        active = true
    }

    fun down() {
        if (!active) return
        try { backend?.setState(tunnel, Tunnel.State.DOWN, null) } catch (_: Exception) {}
        active = false
    }
}
