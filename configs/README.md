# LowPing remote config

Public JSON files used as the app's remote configuration source:

- [servers.json](https://raw.githubusercontent.com/ezzdigi/lowping/main/configs/servers.json): server metadata. Keep this empty until real, tested server endpoints/configs are available.
- [dns.json](https://raw.githubusercontent.com/ezzdigi/lowping/main/configs/dns.json): DNS provider presets.

Do not commit WireGuard private keys, complete client tunnel configs, or other credentials to this public repository. Use a private backend or authenticated secret delivery for those.

The current LowPing web UI measures browser HTTP latency only. It does not create a WireGuard tunnel or change Android DNS yet; a VPN/tunnel implementation is needed before server profiles can actually connect.
