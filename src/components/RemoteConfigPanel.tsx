import { useEffect, useState } from "react";

type PublicProxy = { protocol: string; endpoint: string; name: string };
const PROXY_SUB_URL = "https://raw.githubusercontent.com/barry-far/V2ray-config/main/All_Configs_Sub.txt";
const PROXY_SUB_BASE64_URL = "https://raw.githubusercontent.com/barry-far/V2ray-config/main/All_Configs_base64_Sub.txt";

function parseProxySubscription(raw: string): PublicProxy[] {
  let text = raw.trim();
  if (text && !/^(vless|vmess|trojan|ss|ssr|hy2|hysteria|tuic|wireguard):\/\//im.test(text)) {
    try {
      const decoded = atob(text.replace(/\s/g, ""));
      if (/^(vless|vmess|trojan|ss|ssr|hy2|hysteria|tuic|wireguard):\/\//im.test(decoded.trim())) text = decoded;
    } catch { /* leave as plain text */ }
  }
  return text.split(/\r?\n/).map((line) => line.trim()).filter((line) => /^(vless|vmess|trojan|ss|ssr|hy2|hysteria|tuic|wireguard):\/\//i.test(line)).map((line) => {
    const protocol = line.split("://", 1)[0].toLowerCase();
    let endpoint = "endpoint unavailable";
    let name = protocol.toUpperCase();
    try {
      const url = new URL(line);
      endpoint = url.hostname + (url.port ? ":" + url.port : "");
      if (url.hash) name = decodeURIComponent(url.hash.slice(1)).slice(0, 80) || name;
    } catch { /* Some formats need protocol-specific parsers */ }
    return { protocol, endpoint, name };
  });
}

type DNSProvider = {
  id: string;
  name: string;
  primary: string;
  secondary: string;
  encrypted?: { doh?: string; dot?: string };
};
type ServerManifest = { servers?: Array<{ id?: string; name?: string; region?: string; enabled?: boolean }> };
type DNSManifest = { providers?: DNSProvider[]; defaultProvider?: string };

const SERVER_URL = "https://raw.githubusercontent.com/ezzdigi/lowping/main/configs/servers.json";
const DNS_URL = "https://raw.githubusercontent.com/ezzdigi/lowping/main/configs/dns.json";

export default function RemoteConfigPanel() {
  const [providers, setProviders] = useState<DNSProvider[]>([]);
  const [servers, setServers] = useState<ServerManifest["servers"]>([]);
  const [selected, setSelected] = useState("cloudflare");
  const [status, setStatus] = useState<"loading" | "ok" | "error">("loading");
  const [publicConfigs, setPublicConfigs] = useState<PublicProxy[]>([]);
  const [proxyStatus, setProxyStatus] = useState<"loading" | "ok" | "error">("loading");
  const [refreshing, setRefreshing] = useState(false);

  async function loadPublicConfigs() {
    setRefreshing(true);
    setProxyStatus("loading");
    try {
      let response = await fetch(PROXY_SUB_URL, { cache: "no-store" });
      if (!response.ok) response = await fetch(PROXY_SUB_BASE64_URL, { cache: "no-store" });
      if (!response.ok) throw new Error("Subscription fetch failed");
      const raw = await response.text();
      const parsed = parseProxySubscription(raw);
      if (!parsed.length) throw new Error("No recognized proxy entries");
      setPublicConfigs(parsed);
      setProxyStatus("ok");
    } catch {
      setProxyStatus("error");
    } finally {
      setRefreshing(false);
    }
  }

  useEffect(() => {
    loadPublicConfigs();
    let cancelled = false;
    Promise.all([
      fetch(DNS_URL, { cache: "no-store" }).then((r) => {
        if (!r.ok) throw new Error("DNS config fetch failed");
        return r.json() as Promise<DNSManifest>;
      }),
      fetch(SERVER_URL, { cache: "no-store" }).then((r) => {
        if (!r.ok) throw new Error("Server config fetch failed");
        return r.json() as Promise<ServerManifest>;
      }),
    ]).then(([dns, serverManifest]) => {
      if (cancelled) return;
      const list = dns.providers ?? [];
      setProviders(list);
      setSelected(dns.defaultProvider && list.some((p) => p.id === dns.defaultProvider) ? dns.defaultProvider : list[0]?.id ?? "");
      setServers(serverManifest.servers ?? []);
      setStatus("ok");
    }).catch(() => {
      if (!cancelled) setStatus("error");
    });
    return () => { cancelled = true; };
  }, []);

  const active = providers.find((p) => p.id === selected);
  return (
    <section className="panel panel-corner mt-5 w-full p-4 sm:p-5">
      <div className="flex items-center justify-between gap-3">
        <div>
          <h2 className="text-base font-black text-white">تنظیمات آنلاین</h2>
          <p className="mt-1 text-xs text-indigo-200/60">دریافت DNS و لیست سرورها از GitHub، بدون آپدیت اپ</p>
        </div>
        <span className="rounded border border-cyan-400/30 px-2 py-1 text-[10px] text-cyan-300" dir="ltr">REMOTE CONFIG</span>
      </div>
      {status === "loading" && <p className="mt-3 text-xs text-indigo-200/60">در حال دریافت تنظیمات…</p>}
      {status === "error" && <p className="mt-3 text-xs text-rose-300">دریافت تنظیمات ناموفق بود؛ اتصال اینترنت یا فایل‌های GitHub را بررسی کنید.</p>}
      {status === "ok" && (
        <>
          <div className="mt-4">
            <label className="mb-1.5 block text-xs font-bold text-indigo-100">DNS پیشنهادی</label>
            <select value={selected} onChange={(e) => setSelected(e.target.value)} className="w-full rounded border border-cyan-400/30 bg-slate-950 px-3 py-2 text-sm text-white">
              {providers.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
            </select>
            {active && <div className="mt-2 grid grid-cols-2 gap-2 text-xs">
              <div className="rounded border border-white/10 bg-black/20 p-2"><span className="text-indigo-200/60">Primary</span><p className="mt-1 font-mono text-cyan-300" dir="ltr">{active.primary}</p></div>
              <div className="rounded border border-white/10 bg-black/20 p-2"><span className="text-indigo-200/60">Secondary</span><p className="mt-1 font-mono text-cyan-300" dir="ltr">{active.secondary}</p></div>
            </div>}
          </div>
          <div className="mt-4 border-t border-white/10 pt-3">
            <h3 className="text-xs font-bold text-indigo-100">سرورهای آنلاین</h3>
            {servers?.length ? <ul className="mt-2 space-y-1 text-xs text-indigo-200/70">{servers.map((s, i) => <li key={s.id ?? i}>{s.name ?? s.id ?? "Server"} {s.region ? `· ${s.region}` : ""} {s.enabled === false ? "(غیرفعال)" : ""}</li>)}</ul> : <p className="mt-1 text-xs text-indigo-200/50">هنوز سرور واقعی در فایل مرکزی ثبت نشده است.</p>}
          </div>
          <div className="mt-4 border-t border-white/10 pt-3">
            <div className="flex items-center justify-between gap-2">
              <h3 className="text-xs font-bold text-indigo-100">کانفیگ‌های عمومی V2Ray</h3>
              <button onClick={loadPublicConfigs} disabled={refreshing} className="rounded border border-cyan-400/30 px-2 py-1 text-[10px] text-cyan-300 disabled:opacity-50">{refreshing ? "در حال دریافت…" : "بروزرسانی"}</button>
            </div>
            <p className="mt-1 text-[10px] text-indigo-200/50">منبع: Barry-Far · دریافت مستقیم اشتراک عمومی</p>
            {proxyStatus === "loading" && <p className="mt-2 text-xs text-indigo-200/60">در حال دریافت کانفیگ‌ها…</p>}
            {proxyStatus === "error" && <p className="mt-2 text-xs text-rose-300">دریافت ناموفق بود. ممکن است منبع در دسترس یا فرمت قابل‌خواندن نباشد.</p>}
            {proxyStatus === "ok" && <>
              <p className="mt-2 text-xs text-cyan-300">{publicConfigs.length} کانفیگ استخراج شد (فقط شناسایی؛ اتصال در این نسخه فعال نیست).</p>
              <div className="mt-2 max-h-56 overflow-y-auto rounded border border-white/10 bg-black/20">
                <ul className="divide-y divide-white/5">
                  {publicConfigs.slice(0, 25).map((cfg, i) => <li key={i} className="flex items-center justify-between gap-2 p-2 text-[10px]">
                    <span className="min-w-0 truncate text-indigo-100">{cfg.name}</span>
                    <span className="shrink-0 font-mono text-cyan-300" dir="ltr">{cfg.protocol} · {cfg.endpoint}</span>
                  </li>)}
                </ul>
                {publicConfigs.length > 25 && <p className="p-2 text-[10px] text-indigo-200/50">فقط 25 مورد اول نمایش داده شده‌اند.</p>}
              </div>
            </>}
            <a href="https://github.com/barry-far/V2ray-Config" target="_blank" rel="noreferrer" className="mt-2 inline-block text-[10px] text-cyan-300 underline">بازکردن منبع GitHub</a>
          </div>
          <p className="mt-3 text-[10px] text-amber-200/70">DNS فعلاً فقط نمایش داده می‌شود. کانفیگ‌های عمومی ناشناس و ناپایدارند؛ اطلاعات حساس از طریق آن‌ها ارسال نکنید. این نسخه تونل واقعی برقرار نمی‌کند.</p>
        </>
      )}
    </section>
  );
}
