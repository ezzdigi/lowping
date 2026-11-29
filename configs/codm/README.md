# CODM configs

- WireGuard: `wireguard/server-01.conf` (sample template; replace with your real config before connecting).
- DNS: `dns.json` (IPv4 addresses are read by the app).

The app's injected **حساب من** panel offers CODM WireGuard, CODM DNS, and manual disconnect. WireGuard is routed only to the CODM package `com.activision.callofduty.shooter`.

**Security:** do not commit a real client `PrivateKey` to this public repository. Use a private config host/backend for personal keys.
