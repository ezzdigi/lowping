# LOWPiNG Account configuration

The Android app reads these files from the repository root (raw GitHub):

- `account/wireguard.conf`: WireGuard tunnel config. Replace every `REPLACE_*` placeholder with real values.
- `account/dns.json`: DNS IPv4 addresses. The WireGuard connection uses these DNS values when the WG file does not already define DNS. The separate DNS button starts DNS-only mode.

## Game routing

When signed into **حساب من**, choose installed games in the list. The selected packages are passed to the VPN tunnel so only selected games are routed by the app's per-app VPN configuration.

**Security:** Do not commit private keys or real credentials to a public repository. The current requested login values are checked in the app client and are not secure authentication; anyone who can inspect the app can discover them. Use a server-side authentication service before using this for real accounts.
