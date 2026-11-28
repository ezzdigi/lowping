# LowPing local server files

Put your own server files in this repository's `servers/` directory. Run `npm run prepare:servers` (also runs automatically before `npm run build`) to copy supported files to `public/servers/` and create `public/servers/manifest.json`.


## WireGuard
- Put standard `.conf` files in `servers/wireguard/` (nested folders supported).
- The inventory checks for `PrivateKey`, `Address`, and a `[Peer]` section with `PublicKey`, `Endpoint`, and `AllowedIPs`. This is a structure check only, not a connection test.
- Keep private keys confidential; do not commit personal VPN configs to a public repository.


## V2Ray family
- Put one URI per line in text files under `servers/v2ray/`: `vless://`, `vmess://`, `trojan://`, `ss://`, or `ssr://`.
- Files and URI counts/protocols are listed in the manifest. VMess JSON payloads receive a basic format check. Nested folders supported.
- The manifest/inventory is not a tunnel engine. Native VPN engine integration is still required for actual traffic routing.
