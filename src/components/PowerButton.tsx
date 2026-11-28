export type ConnState = "idle" | "connecting" | "connected" | "disconnecting";

interface Props {
  state: ConnState;
  progress: number;
  onClick: () => void;
}

export default function PowerButton({ state, progress, onClick }: Props) {
  const connected = state === "connected";
  const busy = state === "connecting" || state === "disconnecting";
  const color = connected ? "#39ff88" : busy ? "#ffd23f" : "#ff2bd6";
  const R = 118;
  const C = 2 * Math.PI * R;

  return (
    <div className="relative flex h-[300px] w-[300px] items-center justify-center sm:h-[340px] sm:w-[340px]">
      {/* pulse rings */}
      {(connected || busy) && (
        <>
          <span className="pulse-ring absolute h-56 w-56 rounded-full border-2" style={{ borderColor: color }} />
          <span
            className="pulse-ring absolute h-56 w-56 rounded-full border"
            style={{ borderColor: color, animationDelay: "1s" }}
          />
        </>
      )}

      {/* outer rotating HUD */}
      <svg className="animate-spin-slow absolute inset-0 h-full w-full" viewBox="0 0 300 300">
        <circle cx="150" cy="150" r="144" fill="none" stroke={color} strokeOpacity="0.35" strokeWidth="1" strokeDasharray="2 8" />
        {Array.from({ length: 4 }).map((_, i) => (
          <path
            key={i}
            d="M150 4 A146 146 0 0 1 230 28"
            fill="none"
            stroke={color}
            strokeWidth="3"
            strokeLinecap="round"
            transform={`rotate(${i * 90} 150 150)`}
            style={{ filter: `drop-shadow(0 0 6px ${color})` }}
          />
        ))}
      </svg>
      <svg className={`${busy ? "animate-spin-rev-fast" : "animate-spin-rev"} absolute inset-6 h-[calc(100%-3rem)] w-[calc(100%-3rem)]`} viewBox="0 0 300 300">
        <circle cx="150" cy="150" r="140" fill="none" stroke="#00fff0" strokeOpacity="0.5" strokeWidth="1.5" strokeDasharray="60 30 10 30" />
      </svg>

      {/* progress ring */}
      <svg className="absolute inset-0 h-full w-full -rotate-90" viewBox="0 0 300 300">
        <circle cx="150" cy="150" r={R} fill="none" stroke="rgba(255,255,255,0.06)" strokeWidth="6" />
        <circle
          cx="150"
          cy="150"
          r={R}
          fill="none"
          stroke={color}
          strokeWidth="6"
          strokeLinecap="round"
          strokeDasharray={C}
          strokeDashoffset={C - (C * (connected ? 100 : progress)) / 100}
          style={{ transition: "stroke-dashoffset 0.4s ease, stroke 0.5s", filter: `drop-shadow(0 0 8px ${color})` }}
        />
      </svg>

      {/* core button */}
      <button
        onClick={onClick}
        disabled={busy}
        aria-label={connected ? "قطع اتصال" : "اتصال"}
        className="group relative z-10 flex h-44 w-44 items-center justify-center rounded-full transition-transform duration-200 hover:scale-105 active:scale-95 disabled:cursor-wait"
        style={{
          background: `radial-gradient(circle at 50% 35%, ${color}33, #0b0820 70%)`,
          boxShadow: `0 0 40px ${color}66, inset 0 0 40px ${color}33, 0 0 0 2px ${color}88`,
        }}
      >
        <div className="flex flex-col items-center gap-2">
          <svg
            className={`h-16 w-16 transition-all ${busy ? "animate-pulse" : ""}`}
            viewBox="0 0 24 24"
            fill="none"
            stroke={color}
            strokeWidth={2.2}
            strokeLinecap="round"
            style={{ filter: `drop-shadow(0 0 10px ${color})` }}
          >
            <path d="M12 3v8" />
            <path d="M6.3 6.8a8 8 0 1 0 11.4 0" />
          </svg>
          <span className="font-game text-xs font-bold tracking-[0.25em]" style={{ color }}>
            {connected ? "ONLINE" : busy ? `${Math.round(progress)}%` : "CONNECT"}
          </span>
        </div>
      </button>
    </div>
  );
}
