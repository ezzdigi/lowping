// src/vpn.ts — اتصال واقعی LowPing (پل بین UI و VpnService / sing-box)
import { registerPlugin } from '@capacitor/core';

/* ───────────── پلاگین نیتیو ───────────── */
export type VpnState = 'idle' | 'connecting' | 'connected' | 'disconnecting' | 'error';
export interface VpnStatus { state: VpnState; error?: string }

interface LowPingVpnPlugin {
  prepare(): Promise<{ granted: boolean }>;
  start(opts: { config: string }): Promise<VpnStatus>;
  stop(): Promise<VpnStatus>;
  status(): Promise<VpnStatus>;
  addListener(
    event: 'vpnState',
    cb: (s: VpnStatus) => void,
  ): Promise<{ remove: () => Promise<void> }>;
}
export const LowPingVpn = registerPlugin<LowPingVpnPlugin>('LowPingVpn');

/* ───────────── انتخاب‌های کاربر (به‌جای state محلی کامپوننت‌ها) ───────────── */
export const vpnStore = {
  packages: [] as string[],            // بازی‌های انتخاب‌شده (packageName)
  dnsServers: [] as string[],          // DNS انتخاب‌شده
  sourceUrl: '' as string,             // لینک اشتراک سرور انتخاب‌شده
};

/* ───────────── ابزارهای parse ───────────── */
function b64decode(input: string): string {
  let s = input.trim().replace(/-/g, '+').replace(/_/g, '/').replace(/\s+/g, '');
  while (s.length % 4) s += '=';
  const bin = atob(s);
  return new TextDecoder().decode(Uint8Array.from(bin, (c) => c.charCodeAt(0)));
}

const SCHEME_RE = /^(vless|vmess|trojan|ss):\/\//i;

export function parseSubscription(text: string): string[] {
  let body = text.trim();
  if (!body.includes('://')) {
    try { body = b64decode(body); } catch { /* همان متن */ }
  }
  const seen = new Set<string>();
  const out: string[] = [];
  for (const line of body.split(/\r?\n/)) {
    const l = line.trim();
    if (!SCHEME_RE.test(l)) continue;
    const key = l.split('#')[0];
    if (seen.has(key)) continue;
    seen.add(key);
    out.push(l);
  }
  return out;
}

type Obj = Record<string, unknown>;

function tlsBlock(p: URLSearchParams, server: string, defaultOn: boolean): Obj | undefined {
  const sec = (p.get('security') ?? (defaultOn ? 'tls' : 'none')).toLowerCase();
  if (sec === 'none' || sec === '') return undefined;
  const tls: Obj = {
    enabled: true,
    server_name: p.get('sni') || p.get('peer') || p.get('host') || server,
  };
  if (p.get('allowInsecure') === '1' || p.get('insecure') === '1') tls.insecure = true;
  const alpn = p.get('alpn');
  if (alpn) tls.alpn = alpn.split(',').map((x) => x.trim()).filter(Boolean);
  const fp = p.get('fp');
  if (sec === 'reality') {
    tls.reality = { enabled: true, public_key: p.get('pbk') ?? '', short_id: p.get('sid') ?? '' };
    tls.utls = { enabled: true, fingerprint: fp || 'chrome' };
  } else if (fp) {
    tls.utls = { enabled: true, fingerprint: fp };
  }
  return tls;
}

function transportBlock(
  net: string, host: string | null, path: string | null, service: string | null,
): Obj | undefined | null {
  switch ((net || 'tcp').toLowerCase()) {
    case 'tcp': case '': return undefined;
    case 'ws': {
      const t: Obj = { type: 'ws', path: path || '/' };
      if (host) t.headers = { Host: host };
      return t;
    }
    case 'grpc': return { type: 'grpc', service_name: service ?? path ?? '' };
    case 'h2': case 'http': {
      const t: Obj = { type: 'http', path: path || '/' };
      if (host) t.host = host.split(',').map((x) => x.trim());
      return t;
    }
    case 'httpupgrade': {
      const t: Obj = { type: 'httpupgrade', path: path || '/' };
      if (host) t.host = host;
      return t;
    }
    default: return null; // kcp / quic / xhttp … پشتیبانی نمی‌شود
  }
}

function hostOf(u: URL): string { return u.hostname.replace(/^\[|\]$/g, ''); }

export function uriToOutbound(uri: string, tag: string): Obj | null {
  try {
    const scheme = uri.slice(0, uri.indexOf('://')).toLowerCase();

    if (scheme === 'vmess') {
      const j = JSON.parse(b64decode(uri.slice(8)));
      const server = String(j.add);
      const tr = transportBlock(String(j.net || 'tcp'), j.host || null, j.path || null, j.path || null);
      if (tr === null) return null;
      const p = new URLSearchParams();
      if (j.tls === 'tls') p.set('security', 'tls');
      if (j.sni) p.set('sni', j.sni);
      if (j.alpn) p.set('alpn', j.alpn);
      if (j.fp) p.set('fp', j.fp);
      if (!p.get('sni') && j.host) p.set('host', j.host);
      const o: Obj = {
        type: 'vmess', tag, server, server_port: Number(j.port),
        uuid: j.id, security: j.scy || 'auto', alter_id: Number(j.aid || 0),
      };
      const tls = tlsBlock(p, server, false);
      if (tls) o.tls = tls;
      if (tr) o.transport = tr;
      return o;
    }

    if (scheme === 'vless' || scheme === 'trojan') {
      const u = new URL(uri);
      const p = u.searchParams;
      const server = hostOf(u);
      const port = Number(u.port || 443);
      const net = p.get('type') || 'tcp';
      const tr = transportBlock(net, p.get('host'), p.get('path') ? decodeURIComponent(p.get('path')!) : null, p.get('serviceName'));
      if (tr === null) return null;
      const o: Obj = { type: scheme, tag, server, server_port: port };
      if (scheme === 'vless') {
        o.uuid = decodeURIComponent(u.username);
        const flow = p.get('flow');
        if (flow) o.flow = flow;
        o.packet_encoding = 'xudp';
      } else {
        o.password = decodeURIComponent(u.username);
      }
      const tls = tlsBlock(p, server, scheme === 'trojan');
      if (tls) o.tls = tls;
      if (tr) o.transport = tr;
      return o;
    }

    if (scheme === 'ss') {
      let rest = uri.slice(5).split('#')[0];
      let query = '';
      const qi = rest.indexOf('?');
      if (qi >= 0) { query = rest.slice(qi + 1); rest = rest.slice(0, qi); }
      if (new URLSearchParams(query).get('plugin')) return null; // plugin پشتیبانی نمی‌شود
      rest = rest.replace(/\/$/, '');
      let method: string, password: string, hostport: string;
      const at = rest.lastIndexOf('@');
      if (at >= 0) {
        let ui = rest.slice(0, at);
        hostport = rest.slice(at + 1);
        if (!ui.includes(':')) ui = b64decode(decodeURIComponent(ui));
        else ui = decodeURIComponent(ui);
        const c = ui.indexOf(':');
        method = ui.slice(0, c); password = ui.slice(c + 1);
      } else {
        const dec = b64decode(rest);
        const a2 = dec.lastIndexOf('@');
        const ui = dec.slice(0, a2);
        hostport = dec.slice(a2 + 1);
        const c = ui.indexOf(':');
        method = ui.slice(0, c); password = ui.slice(c + 1);
      }
      const m = hostport.match(/^\[?([^\]]+?)\]?:(\d+)$/);
      if (!m) return null;
      return { type: 'shadowsocks', tag, server: m[1], server_port: Number(m[2]), method, password };
    }
  } catch { /* کانفیگ خراب */ }
  return null;
}

/* ───────────── DNS ───────────── */
export function dnsServerEntry(addr: string, tag: string, detour?: string): Obj | null {
  const a = addr.trim();
  if (!a) return null;
  const e: Obj = { tag };
  if (detour) e.detour = detour;
  const m = a.match(/^(https|tls|quic|h3):\/\/([^/:]+)(?::(\d+))?(\/.*)?$/i);
  if (m) {
    const kind = m[1].toLowerCase();
    e.type = kind === 'https' ? 'https' : kind === 'tls' ? 'tls' : kind === 'quic' ? 'quic' : 'h3';
    e.server = m[2];
    if (m[3]) e.server_port = Number(m[3]);
    if (m[4] && (kind === 'https' || kind === 'h3')) e.path = m[4];
    if (!/^[\d.:]+$/.test(m[2])) e.domain_resolver = 'dns-bootstrap';
    return e;
  }
  const hp = a.match(/^([\d.]+|\[[0-9a-fA-F:]+\])(?::(\d+))?$/) ?? a.match(/^([0-9a-fA-F:]+)$/);
  if (!hp) return null;
  e.type = 'udp';
  e.server = hp[1].replace(/^\[|\]$/g, '');
  if (hp[2]) e.server_port = Number(hp[2]);
  return e;
}

/** شکل فایل dns.json را نمی‌دانم؛ چند نام رایج را قبول می‌کند. */
export function dnsServersOf(p: Record<string, unknown> | undefined): string[] {
  if (!p) return [];
  const out: string[] = [];
  for (const k of ['servers', 'addresses', 'dns', 'ips']) {
    const v = p[k];
    if (Array.isArray(v)) out.push(...v.map(String));
  }
  for (const k of ['primary', 'secondary', 'address', 'ip', 'server', 'dns1', 'dns2']) {
    const v = p[k];
    if (typeof v === 'string') out.push(v);
  }
  return out;
}

/* ───────────── ساخت کانفیگ sing-box ───────────── */
export interface BuildInput {
  links: string[];          // لینک‌های vless/vmess/trojan/ss
  packages: string[];       // فقط همین بازی‌ها از تونل رد می‌شوند
  dnsServers?: string[];    // DNS انتخابی (داخل تونل)
  maxNodes?: number;
}

export function buildSingBoxConfig(inp: BuildInput): string {
  if (inp.packages.length === 0) throw new Error('اول حداقل یک بازی انتخاب کن.');
  const max = inp.maxNodes ?? 12;
  const nodes: Obj[] = [];
  for (const l of inp.links) {
    if (nodes.length >= max) break;
    const o = uriToOutbound(l, `node-${nodes.length + 1}`);
    if (o) nodes.push(o);
  }
  if (nodes.length === 0) throw new Error('هیچ کانفیگ قابل‌استفاده‌ای در این سرور پیدا نشد.');

  const dnsRemote = (inp.dnsServers ?? []).map((a) => dnsServerEntry(a, 'dns-remote', 'proxy')).find(Boolean)
    ?? dnsServerEntry('1.1.1.1', 'dns-remote', 'proxy')!;

  const cfg = {
    log: { level: 'warn', timestamp: true },
    dns: {
      servers: [dnsRemote, { type: 'udp', tag: 'dns-bootstrap', server: '1.1.1.1' }],
      final: 'dns-remote',
      strategy: 'ipv4_only',
    },
    inbounds: [{
      type: 'tun', tag: 'tun-in',
      address: ['172.19.0.1/30'],
      mtu: 1400, auto_route: true, strict_route: false, stack: 'mixed',
      include_package: inp.packages,
    }],
    outbounds: [
      ...nodes,
      {
        type: 'urltest', tag: 'proxy',
        outbounds: nodes.map((n) => n.tag),
        url: 'https://www.gstatic.com/generate_204',
        interval: '3m', tolerance: 50,
      },
      { type: 'direct', tag: 'direct' },
    ],
    route: {
      rules: [
        { action: 'sniff' },
        { protocol: 'dns', action: 'hijack-dns' },
        { port: 53, action: 'hijack-dns' },
        { ip_is_private: true, action: 'route', outbound: 'direct' },
      ],
      final: 'proxy',
      auto_detect_interface: true,
      default_domain_resolver: 'dns-bootstrap',
    },
  };
  return JSON.stringify(cfg);
}

/* ───────────── API برای UI ───────────── */
async function fetchText(url: string, ms = 15000): Promise<string> {
  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), ms);
  try {
    const r = await fetch(url, { cache: 'no-store', signal: ctl.signal });
    if (!r.ok) throw new Error(`HTTP ${r.status}`);
    return await r.text();
  } finally { clearTimeout(t); }
}

/** اتصال واقعی: انتخاب‌های vpnStore را می‌خواند و تونل را بالا می‌آورد. */
export async function connectVpn(): Promise<void> {
  if (vpnStore.packages.length === 0) throw new Error('اول در بخش «بازی‌های نصب‌شده» حداقل یک بازی انتخاب کن.');
  if (!vpnStore.sourceUrl) throw new Error('اول یک سرور بازی انتخاب کن.');
  const links = parseSubscription(await fetchText(vpnStore.sourceUrl));
  const config = buildSingBoxConfig({
    links, packages: vpnStore.packages, dnsServers: vpnStore.dnsServers,
  });
  const perm = await LowPingVpn.prepare();
  if (!perm.granted) throw new Error('مجوز VPN داده نشد.');
  await LowPingVpn.start({ config });
}

export async function disconnectVpn(): Promise<void> { await LowPingVpn.stop(); }
