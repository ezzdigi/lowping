import { useEffect, useState } from "react";

type DNSProvider = { id: string; name: string; description?: string; primary?: string; secondary?: string; encrypted?: { doh?: string; dot?: string } };
type DNSManifest = { providers?: DNSProvider[]; defaultProvider?: string };
type Server = { id?: string; name?: string; region?: string; enabled?: boolean; description?: string; flag?: string; };
type ServerManifest = { servers?: Server[] };

const SERVER_URL = "https://raw.githubusercontent.com/ezzdigi/lowping/main/configs/servers.json";
const DNS_URL = "https://raw.githubusercontent.com/ezzdigi/lowping/main/configs/dns.json";

type Tab = "dns" | "servers";

export default function RemoteConfigPanel({ onConnect }: { onConnect?: () => void }) {
  const [tab, setTab] = useState<Tab>("dns");
  const [providers, setProviders] = useState<DNSProvider[]>([]);
  const [servers, setServers] = useState<Server[]>([]);
  const [dnsSelected, setDnsSelected] = useState("");
  const [serverSelected, setServerSelected] = useState("");
  const [status, setStatus] = useState<"loading" | "ok" | "error">("loading");

  useEffect(() => {
    let cancelled = false;
    Promise.all([
      fetch(DNS_URL, { cache: "no-store" }).then((r) => { if (!r.ok) throw new Error("DNS"); return r.json() as Promise<DNSManifest>; }),
      fetch(SERVER_URL, { cache: "no-store" }).then((r) => { if (!r.ok) throw new Error("servers"); return r.json() as Promise<ServerManifest>; }),
    ]).then(([dns, serverManifest]) => {
      if (cancelled) return;
      const dnsList = (dns.providers ?? []).filter((p) => p.id && p.name);
      const serverList = (serverManifest.servers ?? []).filter((s) => s.enabled !== false && s.id && s.name);
      setProviders(dnsList);
      setServers(serverList);
      setDnsSelected(dns.defaultProvider && dnsList.some((p) => p.id === dns.defaultProvider) ? dns.defaultProvider : dnsList[0]?.id ?? "");
      setServerSelected(serverList[0]?.id ?? "");
      setStatus("ok");
    }).catch(() => { if (!cancelled) setStatus("error"); });
    return () => { cancelled = true; };
  }, []);

  const selectedDns = providers.find((p) => p.id === dnsSelected);
  const selectedServer = servers.find((s) => s.id === serverSelected);

  return (
    <section className="panel panel-corner mt-5 w-full p-4 sm:p-5">
      <div className="flex items-center justify-between gap-3">
        <div>
          <h2 className="text-base font-black text-white">انتخاب اتصال</h2>
          <p className="mt-1 text-xs text-indigo-200/60">تنظیمات به‌روز از سرور مرکزی</p>
        </div>
        <span className="rounded border border-cyan-400/30 px-2 py-1 text-[10px] text-cyan-300" dir="ltr">LOWPING</span>
      </div>
      <div className="mt-4 grid grid-cols-2 gap-2">
        <button onClick={() => setTab("dns")} className="btn-clip border px-3 py-2 text-sm font-bold transition" style={{ borderColor: tab === "dns" ? "#00fff0" : "rgba(255,255,255,.1)", background: tab === "dns" ? "#00fff018" : "rgba(0,0,0,.2)", color: tab === "dns" ? "#00fff0" : "#c4c7ee" }}>DNS</button>
        <button onClick={() => setTab("servers")} className="btn-clip border px-3 py-2 text-sm font-bold transition" style={{ borderColor: tab === "servers" ? "#ff2bd6" : "rgba(255,255,255,.1)", background: tab === "servers" ? "#ff2bd618" : "rgba(0,0,0,.2)", color: tab === "servers" ? "#ff2bd6" : "#c4c7ee" }}>Game Servers</button>
      </div>
      {status === "loading" && <p className="mt-4 text-xs text-indigo-200/60">در حال دریافت لیست…</p>}
      {status === "error" && <p className="mt-4 text-xs text-rose-300">دریافت لیست‌ها از GitHub ناموفق بود. اتصال اینترنت و فایل‌های تنظیمات را بررسی کنید.</p>}
      {status === "ok" && tab === "dns" && (
        <div className="mt-4">
          <p className="mb-2 text-xs text-indigo-100">DNS موردنظر را انتخاب کن</p>
          {providers.length ? <div className="space-y-2">{providers.map((p) => {
            const active = p.id === dnsSelected;
            return <button key={p.id} onClick={() => setDnsSelected(p.id)} className="flex w-full items-center justify-between rounded border p-3 text-right transition" style={{ borderColor: active ? "#00fff0" : "rgba(255,255,255,.08)", background: active ? "#00fff012" : "rgba(0,0,0,.2)" }}>
              <span className="text-sm font-bold text-white">{p.name}</span>
              <span className="flex h-5 w-5 items-center justify-center rounded-full border text-xs" style={{ borderColor: active ? "#00fff0" : "#636684", color: active ? "#00fff0" : "transparent" }}>✓</span>
            </button>;
          })}</div> : <p className="text-xs text-indigo-200/50">DNS فعلاً در دسترس نیست.</p>}
          {selectedDns && <button onClick={onConnect} disabled={!onConnect} className="btn-clip mt-4 w-full border border-cyan-400/40 bg-cyan-400/10 px-4 py-3 text-sm font-black text-cyan-300 disabled:opacity-40">اتصال با DNS انتخاب‌شده</button>}
          <p className="mt-2 text-[10px] text-indigo-200/40">فقط نام DNS نمایش داده می‌شود؛ جزئیات فنی مخفی هستند.</p>
        </div>
      )}
      {status === "ok" && tab === "servers" && (
        <div className="mt-4">
          <p className="mb-2 text-xs text-indigo-100">سرور بازی را انتخاب کن</p>
          {servers.length ? <div className="space-y-2">{servers.map((s) => {
            const active = s.id === serverSelected;
            return <button key={s.id} onClick={() => setServerSelected(s.id!)} className="flex w-full items-center justify-between rounded border p-3 text-right transition" style={{ borderColor: active ? "#ff2bd6" : "rgba(255,255,255,.08)", background: active ? "#ff2bd610" : "rgba(0,0,0,.2)" }}>
              <span><span className="block text-sm font-bold text-white">{s.name}</span>{s.region && <span className="mt-1 block text-[10px] text-indigo-200/50">{s.region}</span>}</span>
              <span className="flex h-5 w-5 items-center justify-center rounded-full border text-xs" style={{ borderColor: active ? "#ff2bd6" : "#636684", color: active ? "#ff2bd6" : "transparent" }}>✓</span>
            </button>;
          })}</div> : <p className="rounded border border-white/10 bg-black/20 p-3 text-xs text-indigo-200/50">سرور فعالی در لیست GitHub نیست. سرورها توسط مدیر در مخزن اضافه می‌شوند.</p>}
          {selectedServer && <button onClick={onConnect} disabled={!onConnect} className="btn-clip mt-4 w-full border border-fuchsia-400/40 bg-fuchsia-400/10 px-4 py-3 text-sm font-black text-fuchsia-300 disabled:opacity-40">اتصال به سرور انتخاب‌شده</button>}
          <p className="mt-2 text-[10px] text-indigo-200/40">کانفیگ و آدرس اتصال برای کاربران نمایش داده نمی‌شود.</p>
        </div>
      )}
    </section>
  );
}
