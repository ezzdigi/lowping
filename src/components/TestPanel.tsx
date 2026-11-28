import { useState } from "react";
import { gradeConnection, runDownloadTest, runPingTest, type PingStats } from "../lib/network";
import PingGraph from "./PingGraph";
import StatTile from "./StatTile";

type Phase = "idle" | "ping" | "download" | "done";
const SAMPLES = 16;

export default function TestPanel() {
  const [phase, setPhase] = useState<Phase>("idle");
  const [samples, setSamples] = useState<(number | null)[]>([]);
  const [stats, setStats] = useState<PingStats | null>(null);
  const [speed, setSpeed] = useState<number | null>(null);
  const [liveSpeed, setLiveSpeed] = useState(0);
  const [dlPct, setDlPct] = useState(0);

  const running = phase === "ping" || phase === "download";

  async function start() {
    setPhase("ping");
    setSamples([]);
    setStats(null);
    setSpeed(null);
    setLiveSpeed(0);
    setDlPct(0);
    const s = await runPingTest(SAMPLES, (v) => setSamples((prev) => [...prev, v]));
    setStats(s);
    setPhase("download");
    const sp = await runDownloadTest((mbps, pct) => {
      setLiveSpeed(mbps);
      setDlPct(pct);
    });
    setSpeed(sp);
    setPhase("done");
  }

  const grade = stats ? gradeConnection(stats.avg, stats.jitter, stats.loss) : null;
  const pingProgress = (samples.length / SAMPLES) * 100;
  const overall = phase === "ping" ? pingProgress * 0.6 : phase === "download" ? 60 + dlPct * 0.4 : phase === "done" ? 100 : 0;
  const lastPing = [...samples].reverse().find((v) => v !== null);

  return (
    <section className="panel panel-corner scanlines flex h-full flex-col gap-4 p-5">
      <header className="flex items-center justify-between">
        <div>
          <h2 className="text-lg font-black text-white">تست اتصال</h2>
          <p className="text-xs text-indigo-200/60">پینگ، جیتر، پکت‌لاس و سرعت دانلود</p>
        </div>
        <span className="font-game rounded border border-cyan-400/40 px-2 py-0.5 text-[10px] tracking-widest text-cyan-300">
          DIAG
        </span>
      </header>

      {/* graph */}
      <div className="relative h-28 overflow-hidden rounded-md border border-white/5 bg-black/30">
        {samples.length === 0 && !running ? (
          <div className="flex h-full items-center justify-center text-xs text-indigo-200/40">
            برای شروع روی «شروع تست» بزن
          </div>
        ) : (
          <PingGraph data={samples.length ? samples : [0]} color={grade?.color ?? "#00fff0"} height={112} />
        )}
        {running && (
          <div className="absolute left-2 top-2 flex items-center gap-1.5 rounded bg-black/60 px-2 py-0.5 text-[10px] text-cyan-300">
            <span className="h-1.5 w-1.5 animate-pulse rounded-full bg-cyan-300" />
            {phase === "ping" ? "در حال سنجش پینگ…" : "در حال سنجش سرعت…"}
          </div>
        )}
      </div>

      {/* progress */}
      <div className="relative h-2 overflow-hidden rounded-full bg-white/5">
        <div
          className="h-full rounded-full bg-gradient-to-l from-cyan-400 via-fuchsia-500 to-pink-500 transition-all duration-300"
          style={{ width: `${overall}%` }}
        />
        {running && <div className="bar-shine absolute inset-0 bg-gradient-to-l from-transparent via-white/40 to-transparent" />}
      </div>

      {/* stats */}
      <div className="grid grid-cols-2 gap-2.5">
        <StatTile label="پینگ" value={stats ? stats.avg : lastPing ?? "--"} unit="ms" color="#00fff0" icon="◉" />
        <StatTile label="جیتر" value={stats ? stats.jitter : "--"} unit="ms" color="#ff2bd6" icon="≋" />
        <StatTile
          label="پکت‌لاس"
          value={stats ? stats.loss : "--"}
          unit="%"
          color={stats && stats.loss > 0 ? "#ff3b6b" : "#39ff88"}
          icon="▲"
        />
        <StatTile
          label="دانلود"
          value={phase === "download" ? liveSpeed.toFixed(1) : speed !== null ? speed : phase === "done" ? "N/A" : "--"}
          unit="Mbps"
          color="#ffd23f"
          icon="↓"
        />
      </div>

      {/* grade */}
      {grade && phase === "done" && (
        <div className="fade-in-up flex items-center gap-4 rounded-md border border-white/10 bg-black/30 p-3">
          <div className="relative h-16 w-16 shrink-0">
            <svg viewBox="0 0 36 36" className="h-full w-full -rotate-90">
              <circle cx="18" cy="18" r="15.5" fill="none" stroke="rgba(255,255,255,0.08)" strokeWidth="3" />
              <circle
                cx="18"
                cy="18"
                r="15.5"
                fill="none"
                stroke={grade.color}
                strokeWidth="3"
                strokeLinecap="round"
                strokeDasharray={`${(grade.score / 100) * 97.4} 97.4`}
                style={{ filter: `drop-shadow(0 0 4px ${grade.color})` }}
              />
            </svg>
            <span className="font-game absolute inset-0 flex items-center justify-center text-sm font-bold" style={{ color: grade.color }}>
              {grade.score}
            </span>
          </div>
          <div>
            <div className="text-xs text-indigo-200/60">کیفیت اتصال برای بازی</div>
            <div className="text-lg font-black" style={{ color: grade.color }}>
              {grade.label}
            </div>
            <div className="text-[11px] text-indigo-200/50" dir="ltr">
              min {stats!.min}ms · max {stats!.max}ms
            </div>
          </div>
        </div>
      )}

      <button
        onClick={start}
        disabled={running}
        className="btn-clip font-game mt-auto w-full bg-gradient-to-l from-cyan-500 to-fuchsia-600 py-3 text-sm font-bold tracking-widest text-white shadow-[0_0_25px_rgba(0,255,240,0.35)] transition hover:brightness-125 active:scale-[0.98] disabled:cursor-wait disabled:opacity-60"
      >
        <span className="font-sans">{running ? "در حال تست…" : phase === "done" ? "تست دوباره" : "شروع تست"}</span>
      </button>
    </section>
  );
}
