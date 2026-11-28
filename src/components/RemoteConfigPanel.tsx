import { useEffect, useState } from "react";

type DNSProvider = {
  id: string;
  name: string;
  description?: string;
  primary?: string;
  secondary?: string;
  encrypted?: { doh?: string; dot?: string };
};
type DNSManifest = { providers?: DNSProvider[]; defaultProvider?: string };
type Server = {
  id?: string;
  name?: string;
  region?: string;
  enabled?: boolean;
  description?: string;
  flag?: string;
  sourceUrl?: string;
  sourceUrls?: string[];
};
type ServerManifest = { servers?: Server[] };
type Tab = "dns" | "servers" | "free-pubg";
type LoadState = "loading" | "ok" | "error";

const DNS_URLS = [
  "https://raw.githubusercontent.com/ezzdigi/lowping/main/configs/dns.json",
  "https://cdn.jsdelivr.net/gh/ezzdigi/lowping@main/configs/dns.json",
];
const SERVER_URLS = [
  "https://raw.githubusercontent.com/ezzdigi/lowping/main/configs/servers.json",
  "https://cdn.jsdelivr.net/gh/ezzdigi/lowping@main/configs/servers.json",
];
const FREE_PUBG_FEEDS = [
  "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Sub1.txt",
  "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Sub13.txt",
];

function decodeSubscription(raw: string): string {
  const value = raw.trim();
  if (/(?:vless|vmess|trojan|ss|ssr):\/\//i.test(value)) return value;
  try {
    const binary = atob(value.replace(/\s+/g, ""));
    const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
    return new TextDecoder().decode(bytes);
  } catch {
    return value;
  }
}

function extractSubscriptionConfigs(raw: string): string[] {
  const decoded = decodeSubscription(raw);
  const configs = decoded
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((line) => /^(vless|vmess|trojan|ss|ssr):\/\//i.test(line));
  const unique = new Map<string, string>();
  for (const config of configs) {
    try {
      const parsed = new URL(config);
      parsed.hash = "";
      const key = parsed.toString();
      if (!unique.has(key)) unique.set(key, config);
    } catch {
      // Ignore malformed subscription entries.
    }
  }
  return [...unique.values()];
}

async function fetchJson<T>(urls: string[]): Promise<T> {
  let lastError: unknown;
  for (const url of urls) {
    for (let attempt = 0; attempt < 2; attempt++) {
      const controller = new AbortController();
      const timeout = window.setTimeout(() => controller.abort(), 8000);
      try {
        const response = await fetch(url, {
          cache: "no-store",
          signal: controller.signal,
        });
        if (!response.ok) throw new Error(`HTTP ${response.status}`);
        return (await response.json()) as T;
      } catch (error) {
        lastError = error;
      } finally {
        window.clearTimeout(timeout);
      }
    }
  }
  throw lastError ?? new Error("Remote config unavailable");
}

export default function RemoteConfigPanel({
  onConnect,
}: {
  onConnect?: () => void;
}) {
  const [tab, setTab] = useState<Tab>("dns");
  const [providers, setProviders] = useState<DNSProvider[]>([]);
  const [servers, setServers] = useState<Server[]>([]);
  const [dnsSelected, setDnsSelected] = useState("");
  const [serverSelected, setServerSelected] = useState("");
  const [dnsStatus, setDnsStatus] = useState<LoadState>("loading");
  const [serverStatus, setServerStatus] = useState<LoadState>("loading");
  const [feedStatus, setFeedStatus] = useState<LoadState>("loading");
  const [configCount, setConfigCount] = useState<number | null>(null);
  const [freePubgStatus, setFreePubgStatus] = useState<LoadState>("loading");
  const [freePubgCount, setFreePubgCount] = useState<number | null>(null);

  const selectedDns = providers.find((provider) => provider.id === dnsSelected);
  const selectedServer = servers.find((server) => server.id === serverSelected);
  const activeStatus = tab === "dns" ? dnsStatus : tab === "servers" ? serverStatus : freePubgStatus;

  async function loadConfigs() {
    setDnsStatus("loading");
    setServerStatus("loading");

    const [dnsResult, serverResult] = await Promise.allSettled([
      fetchJson<DNSManifest>(DNS_URLS),
      fetchJson<ServerManifest>(SERVER_URLS),
    ]);

    if (dnsResult.status === "fulfilled") {
      const dns = dnsResult.value;
      const list = (dns.providers ?? []).filter(
        (provider) => Boolean(provider?.id && provider?.name),
      );
      setProviders(list);
      setDnsSelected(
        dns.defaultProvider &&
          list.some((provider) => provider.id === dns.defaultProvider)
          ? dns.defaultProvider
          : (list[0]?.id ?? ""),
      );
      setDnsStatus("ok");
    } else {
      setProviders([]);
      setDnsSelected("");
      setDnsStatus("error");
    }

    if (serverResult.status === "fulfilled") {
      const manifest = serverResult.value;
      const list = (manifest.servers ?? []).filter(
        (server) =>
          server?.enabled !== false && Boolean(server?.id && server?.name),
      );
      setServers(list);
      setServerSelected(list[0]?.id ?? "");
      setServerStatus("ok");
    } else {
      setServers([]);
      setServerSelected("");
      setServerStatus("error");
    }
  }

  useEffect(() => {
    void loadConfigs();
    // Load the remote manifests once when the panel mounts.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    let cancelled = false;
    const controller = new AbortController();
    const timeout = window.setTimeout(() => controller.abort(), 20000);
    setFreePubgStatus("loading");

    async function loadFreePubgFeeds() {
      try {
        const results = await Promise.allSettled(
          FREE_PUBG_FEEDS.map(async (url) => {
            const response = await fetch(url, {
              cache: "no-store",
              signal: controller.signal,
            });
            if (!response.ok) throw new Error("Subscription HTTP error");
            return extractSubscriptionConfigs(await response.text());
          }),
        );
        const configs = results.flatMap((result) =>
          result.status === "fulfilled" ? result.value : [],
        );
        if (configs.length === 0) throw new Error("No valid configs found");
        if (!cancelled) {
          setFreePubgCount(configs.length);
          setFreePubgStatus("ok");
        }
      } catch {
        if (!cancelled) {
          setFreePubgCount(null);
          setFreePubgStatus("error");
        }
      } finally {
        window.clearTimeout(timeout);
      }
    }

    void loadFreePubgFeeds();
    return () => {
      cancelled = true;
      controller.abort();
      window.clearTimeout(timeout);
    };
  }, []);

  useEffect(() => {
    if (!selectedServer?.sourceUrl) {
      setConfigCount(null);
      setFeedStatus("error");
      return;
    }

    let cancelled = false;
    const controller = new AbortController();
    const timeout = window.setTimeout(() => controller.abort(), 15000);
    setFeedStatus("loading");
    setConfigCount(null);

    async function checkFeed() {
      try {
        const response = await fetch(selectedServer.sourceUrl!, {
          cache: "no-store",
          signal: controller.signal,
        });
        if (!response.ok) throw new Error(`HTTP ${response.status}`);

        let body = await response.text();
        const trimmed = body.trim();
        if (!trimmed.includes("://") && trimmed) {
          try {
            body = atob(trimmed);
          } catch {
            // Keep the original text; validation below will reject invalid data.
          }
        }

        const count = body
          .split(/\r?\n/)
          .filter((line) =>
            /^(vless|vmess|trojan|ss|ssr):\/\//i.test(line.trim()),
          ).length;
        if (count === 0) throw new Error("No supported configs found");

        if (!cancelled) {
          setConfigCount(count);
          setFeedStatus("ok");
        }
      } catch {
        if (!cancelled) {
          setConfigCount(null);
          setFeedStatus("error");
        }
      } finally {
        window.clearTimeout(timeout);
      }
    }

    void checkFeed();
    return () => {
      cancelled = true;
      controller.abort();
      window.clearTimeout(timeout);
    };
  }, [selectedServer]);

  return (
    <section className="panel panel-corner mt-5 w-full p-4 sm:p-5">
      <div className="flex items-center justify-between gap-3">
        <div>
          <h2 className="text-base font-black text-white">انتخاب اتصال</h2>
          <p className="mt-1 text-xs text-indigo-200/60">
            تنظیمات به‌روز از سرور مرکزی
          </p>
        </div>
        <span
          className="rounded border border-cyan-400/30 px-2 py-1 text-[10px] text-cyan-300"
          dir="ltr"
        >
          LOWPING
        </span>
      </div>

      <div className="mt-4 grid grid-cols-3 gap-2">
        <button
          onClick={() => setTab("dns")}
          className="btn-clip border px-3 py-2 text-sm font-bold transition"
          style={{
            borderColor: tab === "dns" ? "#00fff0" : "rgba(255,255,255,.1)",
            background: tab === "dns" ? "#00fff018" : "rgba(0,0,0,.2)",
            color: tab === "dns" ? "#00fff0" : "#c4c7ee",
          }}
        >
          DNS
        </button>
        <button
          onClick={() => setTab("servers")}
          className="btn-clip border px-3 py-2 text-sm font-bold transition"
          style={{
            borderColor: tab === "servers" ? "#ff2bd6" : "rgba(255,255,255,.1)",
            background: tab === "servers" ? "#ff2bd618" : "rgba(0,0,0,.2)",
            color: tab === "servers" ? "#ff2bd6" : "#c4c7ee",
          }}
        >
          سرورهای بازی
        </button>
        <button
          onClick={() => setTab("free-pubg")}
          className="btn-clip border px-2 py-2 text-xs font-bold transition"
          style={{
            borderColor: tab === "free-pubg" ? "#39ff88" : "rgba(255,255,255,.1)",
            background: tab === "free-pubg" ? "#39ff8818" : "rgba(0,0,0,.2)",
            color: tab === "free-pubg" ? "#39ff88" : "#c4c7ee",
          }}
        >
          سرور گیمینگ رایگان پابجی
        </button>
      </div>

      {activeStatus === "loading" && (
        <p className="mt-4 text-xs text-indigo-200/60">
          در حال دریافت لیست (با تلاش مجدد)…
        </p>
      )}

      {activeStatus === "error" && (
        <div className="mt-4">
          <p className="text-xs text-rose-300">
            دریافت لیست این بخش ناموفق شد؛ ممکن است GitHub یا CDN در دسترس
            نباشد.
          </p>
          <button
            onClick={() => void loadConfigs()}
            className="mt-2 border border-rose-300/30 px-3 py-2 text-xs text-rose-200"
          >
            تلاش مجدد
          </button>
        </div>
      )}

      {tab === "free-pubg" && activeStatus === "ok" && (
        <div className="mt-4 rounded border border-emerald-400/20 bg-black/20 p-3 text-xs text-indigo-100">
          <p className="font-bold text-emerald-300">اشتراک‌های رایگان پابجی دریافت و استخراج شدند.</p>
          <p className="mt-2 text-indigo-200/70">
            {freePubgCount} کانفیگ معتبر پس از حذف موارد تکراری شناسایی شد. فهرست کانفیگ‌ها برای کاربر نمایش داده نمی‌شود.
          </p>
          <p className="mt-2 text-[10px] text-indigo-200/50">
            اجرای واقعی کانفیگ به هسته VPN سازگار با V2Ray نیاز دارد؛ این هسته در نسخه فعلی پروژه وجود ندارد.
          </p>
        </div>
      )}

      {activeStatus === "ok" && tab === "dns" && (
        <div className="mt-4">
          <p className="mb-2 text-xs text-indigo-100">
            DNS موردنظر را انتخاب کن
          </p>
          {providers.length ? (
            <div className="space-y-2">
              {providers.map((provider) => {
                const active = provider.id === dnsSelected;
                return (
                  <button
                    key={provider.id}
                    onClick={() => setDnsSelected(provider.id)}
                    className="flex w-full items-center justify-between rounded border p-3 text-right transition"
                    style={{
                      borderColor: active ? "#00fff0" : "rgba(255,255,255,.08)",
                      background: active ? "#00fff012" : "rgba(0,0,0,.2)",
                    }}
                  >
                    <span className="text-sm font-bold text-white">
                      {provider.name}
                    </span>
                    <span
                      className="flex h-5 w-5 items-center justify-center rounded-full border text-xs"
                      style={{
                        borderColor: active ? "#00fff0" : "#636684",
                        color: active ? "#00fff0" : "transparent",
                      }}
                    >
                      ✓
                    </span>
                  </button>
                );
              })}
            </div>
          ) : (
            <p className="text-xs text-indigo-200/50">
              فایل تنظیمات DNS دریافت شد اما فهرست خالی است.
            </p>
          )}
          {selectedDns && (
            <button
              onClick={onConnect}
              disabled={!onConnect}
              className="btn-clip mt-4 w-full border border-cyan-400/40 bg-cyan-400/10 px-4 py-3 text-sm font-black text-cyan-300 disabled:opacity-40"
            >
              اتصال با DNS انتخاب‌شده
            </button>
          )}
          <p className="mt-2 text-[10px] text-indigo-200/40">
            DNS فقط انتخاب می‌شود؛ تا زمانی که هسته VPN پیاده‌سازی نشده، این
            گزینه اتصال را تغییر نمی‌دهد.
          </p>
        </div>
      )}

      {activeStatus === "ok" && tab === "servers" && (
        <div className="mt-4">
          <p className="mb-2 text-xs text-indigo-100">سرور بازی را انتخاب کن</p>
          {servers.length ? (
            <div className="space-y-2">
              {servers.map((server) => {
                const active = server.id === serverSelected;
                return (
                  <button
                    key={server.id}
                    onClick={() => setServerSelected(server.id!)}
                    className="flex w-full items-center justify-between rounded border p-3 text-right transition"
                    style={{
                      borderColor: active ? "#ff2bd6" : "rgba(255,255,255,.08)",
                      background: active ? "#ff2bd610" : "rgba(0,0,0,.2)",
                    }}
                  >
                    <span>
                      <span className="block text-sm font-bold text-white">
                        {server.name}
                      </span>
                      {server.region && (
                        <span className="mt-1 block text-[10px] text-indigo-200/50">
                          {server.region}
                        </span>
                      )}
                    </span>
                    <span
                      className="flex h-5 w-5 items-center justify-center rounded-full border text-xs"
                      style={{
                        borderColor: active ? "#ff2bd6" : "#636684",
                        color: active ? "#ff2bd6" : "transparent",
                      }}
                    >
                      ✓
                    </span>
                  </button>
                );
              })}
            </div>
          ) : (
            <p className="rounded border border-white/10 bg-black/20 p-3 text-xs text-indigo-200/50">
              فایل سرورها دریافت شد؛ اما هنوز سرور فعالی در
              configs/servers.json تعریف نشده است.
            </p>
          )}

          {selectedServer && (
            <div className="mt-3 rounded border border-fuchsia-400/20 bg-black/20 p-3 text-xs text-indigo-100">
              <p>
                {feedStatus === "loading"
                  ? "در حال بررسی اشتراک کانفیگ‌ها…"
                  : feedStatus === "ok"
                    ? `اشتراک دریافت شد · ${configCount} کانفیگ قابل‌شناسایی`
                    : "دریافت یا بررسی اشتراک ناموفق بود؛ لینک منبع را دوباره بررسی کن."}
              </p>
              {selectedServer.sourceUrl && (
                <a
                  className="mt-2 block break-all text-[10px] text-cyan-300 underline"
                  href={selectedServer.sourceUrl}
                  target="_blank"
                  rel="noreferrer"
                >
                  مشاهده منبع اشتراک
                </a>
              )}
            </div>
          )}

          {selectedServer && (
            <button
              onClick={onConnect}
              disabled={!onConnect}
              className="btn-clip mt-4 w-full border border-fuchsia-400/40 bg-fuchsia-400/10 px-4 py-3 text-sm font-black text-fuchsia-300 disabled:opacity-40"
            >
              اتصال به سرور انتخاب‌شده
            </button>
          )}
          <p className="mt-2 text-[10px] text-indigo-200/40">
            تا زمان اضافه‌شدن کانفیگ سرور و هسته VPN، این انتخاب اتصال واقعی
            برقرار نمی‌کند.
          </p>
        </div>
      )}
    </section>
  );
}
