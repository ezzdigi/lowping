import { useEffect, useState } from "react";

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

  useEffect(() => {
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
          <p className="mt-3 text-[10px] text-amber-200/70">DNS در این نسخه فقط نمایش داده می‌شود و تنظیم DNS سیستم یا تونل VPN را تغییر نمی‌دهد.</p>
        </>
      )}
    </section>
  );
}
