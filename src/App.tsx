import { useEffect, useRef, useState } from "react";
import Background from "./components/Background";
import PowerButton, { type ConnState } from "./components/PowerButton";
import PingGraph from "./components/PingGraph";
import StatTile from "./components/StatTile";
import TestPanel from "./components/TestPanel";
import RemoteConfigPanel from "./components/RemoteConfigPanel";
import { GAMES, REGIONS, quickPing, type Region } from "./lib/network";

const STEPS = [
  "بررسی وضعیت شبکه",
  "جستجوی سرورهای گیمینگ",
  "انتخاب کم‌پینگ‌ترین مسیر",
  "برقراری تونل امن",
  "فعال‌سازی Game Boost",
];

function fmtTime(s: number) {
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const sec = s % 60;
  return [h, m, sec].map((v) => String(v).padStart(2, "0")).join(":");
}

function fmtBytes(mb: number) {
  return mb >= 1024 ? `${(mb / 1024).toFixed(2)} GB` : `${mb.toFixed(1)} MB`;
}

export default function App() {
  const [state, setState] = useState<ConnState>("idle");
  const [progress, setProgress] = useState(0);
  const [step, setStep] = useState(0);
  const [regionId, setRegionId] = useState("auto");
  const [gameId, setGameId] = useState("pubg");
  const [boost, setBoost] = useState(true);
  const [server, setServer] = useState<Region | null>(null);
  const [seconds, setSeconds] = useState(0);
  const [pings, setPings] = useState<(number | null)[]>([]);
  const [down, setDown] = useState(0);
  const [up, setUp] = useState(0);
  const timers = useRef<number[]>([]);

  const connected = state === "connected";
  const busy = state === "connecting" || state === "disconnecting";
  const game = GAMES.find((g) => g.id === gameId)!;

  const clearTimers = () => {
    timers.current.forEach((t) => clearTimeout(t));
    timers.current = [];
  };

  async function connect() {
    setState("connecting");
    setProgress(0);
    setStep(0);
    setPings([]);
    setSeconds(0);
    setDown(0);
    setUp(0);

    // real network probe during first step
    const base = await quickPing();
    setProgress(15);

    STEPS.forEach((_, i) => {
      timers.current.push(
        window.setTimeout(() => {
          setStep(i);
          setProgress(15 + ((i + 1) / STEPS.length) * 85);
        }, 500 + i * 650)
      );
    });

    timers.current.push(
      window.setTimeout(() => {
        const pool = REGIONS.filter((r) => r.id !== "auto");
        const chosen =
          regionId === "auto"
            ? pool.reduce((best, r) => (r.baseLatency + Math.random() * 20 < best.baseLatency ? r : best), pool[0])
            : REGIONS.find((r) => r.id === regionId)!;
        setServer(chosen);
        if (base !== null) setPings([base]);
        setState("connected");
      }, 500 + STEPS.length * 650 + 300)
    );
  }

  function disconnect() {
    clearTimers();
    setState("disconnecting");
    setProgress(100);
    timers.current.push(
      window.setTimeout(() => {
        setState("idle");
        setProgress(0);
        setServer(null);
      }, 900)
    );
  }

  // session timer + live real ping + traffic counters
  useEffect(() => {
    if (!connected) return;
    const tick = window.setInterval(() => {
      setSeconds((s) => s + 1);
      setDown((d) => d + 0.05 + Math.random() * (boost ? 0.45 : 0.25));
      setUp((u) => u + 0.01 + Math.random() * 0.08);
    }, 1000);
    let alive = true;
    const probe = async () => {
      const p = await quickPing();
      if (alive) setPings((prev) => [...prev.slice(-29), p]);
    };
    probe();
    const pinger = window.setInterval(probe, 2000);
    return () => {
      alive = false;
      clearInterval(tick);
      clearInterval(pinger);
    };
  }, [connected, boost]);

  useEffect(() => clearTimers, []);

  const okPings = pings.filter((p): p is number => p !== null);
  const curPing = okPings.length ? okPings[okPings.length - 1] : null;
  const avgPing = okPings.length ? Math.round(okPings.reduce((a, b) => a + b, 0) / okPings.length) : null;
  const pingColor = curPing === null ? "#8b8fb8" : curPing < 80 ? "#39ff88" : curPing < 150 ? "#ffd23f" : "#ff3b6b";

  return (
    <div className="relative min-h-screen overflow-x-hidden">
      <Background active={connected} />

      {/* header */}
      <header className="mx-auto flex max-w-6xl items-center justify-between px-4 py-5 sm:px-6">
        <div className="flex items-center gap-3">
          <div className="relative flex h-11 w-11 items-center justify-center">
            <div className="absolute inset-0 rotate-45 rounded-md border-2 border-cyan-400 shadow-[0_0_15px_#00fff0]" />
            <span className="font-game text-lg font-black text-fuchsia-400">N</span>
          </div>
          <div>
            <h1 className="glitch font-game text-xl font-black tracking-wider text-white" dir="ltr">
              NEON<span className="text-cyan-300">LINK</span>
            </h1>
            <p className="text-[11px] text-indigo-200/50">اتصال مخصوص گیمرها</p>
          </div>
        </div>

        <div
          className="btn-clip flex items-center gap-2 border px-3 py-1.5 text-xs font-bold"
          style={{
            borderColor: connected ? "#39ff8866" : "#ff2bd666",
            background: connected ? "#39ff8812" : "#ff2bd612",
            color: connected ? "#39ff88" : busy ? "#ffd23f" : "#ff2bd6",
          }}
        >
          <span className={`h-2 w-2 rounded-full ${busy || connected ? "animate-pulse" : ""}`} style={{ background: "currentColor", boxShadow: "0 0 8px currentColor" }} />
          {connected ? "متصل" : state === "connecting" ? "در حال اتصال" : state === "disconnecting" ? "در حال قطع" : "قطع"}
        </div>
      </header>

      <main className="mx-auto grid max-w-6xl gap-5 px-4 pb-10 sm:px-6 lg:grid-cols-[1.35fr_1fr]">
        {/* CONNECT */}
        <section className="panel panel-corner scanlines flex flex-col items-center gap-4 p-5 sm:p-6">
          <div className="flex w-full items-center justify-between">
            <div>
              <h2 className="text-lg font-black text-white">اتصال</h2>
              <p className="text-xs text-indigo-200/60">یک کلیک؛ بهترین سرور خودکار انتخاب می‌شه</p>
            </div>
            <span className="font-game rounded border border-fuchsia-400/40 px-2 py-0.5 text-[10px] tracking-widest text-fuchsia-300">
              {boost ? "BOOST ON" : "STANDARD"}
            </span>
          </div>

          <PowerButton state={state} progress={progress} onClick={connected ? disconnect : connect} />

          {/* status line */}
          <div className="-mt-2 h-14 text-center">
            {state === "idle" && (
              <p className="text-sm text-indigo-200/70">
                برای اتصال روی دکمه بزن <span className="neon-text-pink">●</span>
              </p>
            )}
            {state === "connecting" && (
              <div className="fade-in-up" key={step}>
                <p className="neon-text-cyan text-sm font-bold">{STEPS[step]}…</p>
                <div className="mt-2 flex justify-center gap-1.5">
                  {STEPS.map((_, i) => (
                    <span
                      key={i}
                      className="h-1.5 w-6 rounded-full transition-all"
                      style={{ background: i <= step ? "#00fff0" : "rgba(255,255,255,0.1)", boxShadow: i <= step ? "0 0 6px #00fff0" : "none" }}
                    />
                  ))}
                </div>
              </div>
            )}
            {state === "disconnecting" && <p className="text-sm text-yellow-300">در حال قطع اتصال…</p>}
            {connected && server && (
              <div className="fade-in-up">
                <p className="neon-text-green text-base font-black">اتصال برقرار شد</p>
                <p className="mt-1 text-xs text-indigo-200/70">
                  {server.flag} سرور {server.name} · بهینه برای <span style={{ color: game.color }}>{game.name}</span>
                </p>
              </div>
            )}
          </div>

          {/* live stats */}
          <div className="grid w-full grid-cols-2 gap-2.5 sm:grid-cols-4">
            <StatTile label="پینگ زنده" value={connected ? curPing ?? "--" : "--"} unit="ms" color={pingColor} icon="◉" />
            <StatTile label="زمان اتصال" value={fmtTime(seconds)} color="#00fff0" icon="⏱" />
            <StatTile label="دانلود" value={fmtBytes(down)} color="#ffd23f" icon="↓" />
            <StatTile label="آپلود" value={fmtBytes(up)} color="#ff2bd6" icon="↑" />
          </div>

          {connected && (
            <div className="fade-in-up w-full">
              <div className="mb-1.5 flex items-center justify-between text-[11px] text-indigo-200/60">
                <span>نمودار پینگ لحظه‌ای</span>
                <span dir="ltr" className="font-game">AVG {avgPing ?? "--"}ms</span>
              </div>
              <div className="h-20 overflow-hidden rounded-md border border-white/5 bg-black/30">
                <PingGraph data={pings.length ? pings : [0]} color={pingColor} height={80} />
              </div>
            </div>
          )}

          {/* game select */}
          <div className="w-full">
            <div className="mb-2 flex items-center justify-between">
              <span className="text-xs font-bold text-indigo-100">بازی شما</span>
              <button
                onClick={() => setBoost((b) => !b)}
                className="flex items-center gap-2 text-[11px] text-indigo-200/70"
              >
                Game Boost
                <span
                  className="relative h-5 w-9 rounded-full transition-colors"
                  style={{ background: boost ? "#39ff88" : "rgba(255,255,255,0.15)", boxShadow: boost ? "0 0 10px #39ff88" : "none" }}
                >
                  <span
                    className="absolute top-0.5 h-4 w-4 rounded-full bg-white transition-all"
                    style={{ right: boost ? "2px" : "18px" }}
                  />
                </span>
              </button>
            </div>
            <div className="grid grid-cols-3 gap-2 sm:grid-cols-6">
              {GAMES.map((g) => {
                const active = g.id === gameId;
                return (
                  <button
                    key={g.id}
                    onClick={() => setGameId(g.id)}
                    className="btn-clip flex flex-col items-center gap-1 border px-1 py-2.5 transition hover:-translate-y-0.5"
                    style={{
                      borderColor: active ? g.color : "rgba(255,255,255,0.08)",
                      background: active ? `${g.color}1f` : "rgba(0,0,0,0.25)",
                      boxShadow: active ? `0 0 18px ${g.color}44, inset 0 0 12px ${g.color}22` : "none",
                    }}
                  >
                    <img src={g.icon} alt={g.name} className="h-8 w-8 rounded-md object-cover shadow-sm" loading="lazy" />
                    <span className="text-[10px] font-bold" style={{ color: active ? g.color : "#a5a8d0" }} dir="ltr">
                      {g.name}
                    </span>
                  </button>
                );
              })}
            </div>
          </div>

          {/* region select */}
          <div className="w-full">
            <span className="mb-2 block text-xs font-bold text-indigo-100">موقعیت سرور</span>
            <div className="flex flex-wrap gap-2">
              {REGIONS.map((r) => {
                const active = r.id === regionId;
                return (
                  <button
                    key={r.id}
                    disabled={busy || connected}
                    onClick={() => setRegionId(r.id)}
                    className="btn-clip flex items-center gap-1.5 border px-3 py-1.5 text-xs transition disabled:cursor-not-allowed disabled:opacity-50"
                    style={{
                      borderColor: active ? "#00fff0" : "rgba(255,255,255,0.08)",
                      background: active ? "#00fff01a" : "rgba(0,0,0,0.25)",
                      color: active ? "#00fff0" : "#c4c7ee",
                    }}
                  >
                    <span>{r.flag}</span>
                    {r.name}
                  </button>
                );
              })}
            </div>
            {connected && <p className="mt-2 text-[10px] text-indigo-200/40">برای تغییر موقعیت، اول اتصال رو قطع کن.</p>}
          </div>
        </section>

        {/* TEST */}
        <TestPanel />
      </main>

      <div className="mx-auto max-w-6xl px-4 pb-8 sm:px-6">
        <RemoteConfigPanel />
      </div>

      <footer className="pb-6 text-center text-[11px] text-indigo-200/30">
        <span className="font-game tracking-widest" dir="ltr">NEONLINK · LOW PING · NO LAG</span>
      </footer>
    </div>
  );
}
