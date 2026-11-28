interface Props {
  data: (number | null)[];
  color?: string;
  height?: number;
  max?: number;
}

export default function PingGraph({ data, color = "#00fff0", height = 90, max }: Props) {
  const W = 300;
  const H = height;
  const vals = data.map((d) => d ?? 0);
  const top = max ?? Math.max(100, ...vals) * 1.15;
  const n = Math.max(data.length, 2);
  const pts = vals.map((v, i) => [(i / (n - 1)) * W, H - (v / top) * (H - 8) - 4] as const);
  const line = pts.map((p, i) => `${i ? "L" : "M"}${p[0].toFixed(1)},${p[1].toFixed(1)}`).join(" ");
  const area = pts.length ? `${line} L${pts[pts.length - 1][0]},${H} L0,${H} Z` : "";
  const gid = `g-${color.replace("#", "")}`;

  return (
    <svg viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" className="h-full w-full">
      <defs>
        <linearGradient id={gid} x1="0" x2="0" y1="0" y2="1">
          <stop offset="0%" stopColor={color} stopOpacity="0.45" />
          <stop offset="100%" stopColor={color} stopOpacity="0" />
        </linearGradient>
      </defs>
      {[0.25, 0.5, 0.75].map((f) => (
        <line key={f} x1="0" x2={W} y1={H * f} y2={H * f} stroke="rgba(255,255,255,0.06)" strokeDasharray="3 5" />
      ))}
      {pts.length > 1 && (
        <>
          <path d={area} fill={`url(#${gid})`} />
          <path d={line} fill="none" stroke={color} strokeWidth="2" style={{ filter: `drop-shadow(0 0 4px ${color})` }} />
          <circle cx={pts[pts.length - 1][0]} cy={pts[pts.length - 1][1]} r="3.5" fill={color} />
        </>
      )}
      {data.map((d, i) =>
        d === null ? (
          <line key={i} x1={(i / (n - 1)) * W} x2={(i / (n - 1)) * W} y1={0} y2={H} stroke="#ff3b6b" strokeOpacity="0.6" />
        ) : null
      )}
    </svg>
  );
}
