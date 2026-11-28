import { useMemo } from "react";

export default function Background({ active }: { active: boolean }) {
  const particles = useMemo(
    () =>
      Array.from({ length: 28 }, (_, i) => ({
        id: i,
        left: Math.random() * 100,
        size: 1 + Math.random() * 3,
        duration: 8 + Math.random() * 14,
        delay: -Math.random() * 20,
        pink: Math.random() > 0.5,
      })),
    []
  );

  return (
    <div className="pointer-events-none fixed inset-0 -z-10 overflow-hidden">
      <div className="absolute inset-0 bg-[radial-gradient(ellipse_at_top,#1a0b3d_0%,#05030f_60%)]" />
      <div
        className={`absolute -top-40 left-1/2 h-[600px] w-[600px] -translate-x-1/2 rounded-full blur-[140px] transition-colors duration-1000 ${
          active ? "bg-emerald-500/25" : "bg-fuchsia-600/20"
        }`}
      />
      <div className="absolute -bottom-40 -right-20 h-[400px] w-[400px] rounded-full bg-cyan-500/15 blur-[120px]" />
      <div className="cyber-grid absolute inset-0" />
      <div className="absolute inset-x-0 bottom-0 h-[38vh] overflow-hidden opacity-40">
        <div className="perspective-grid absolute -inset-x-1/2 bottom-0 h-[200%]" />
      </div>
      {particles.map((p) => (
        <span
          key={p.id}
          className="particle absolute bottom-0 rounded-full"
          style={{
            left: `${p.left}%`,
            width: p.size,
            height: p.size,
            background: p.pink ? "#ff2bd6" : "#00fff0",
            boxShadow: `0 0 8px ${p.pink ? "#ff2bd6" : "#00fff0"}`,
            animationDuration: `${p.duration}s`,
            animationDelay: `${p.delay}s`,
          }}
        />
      ))}
    </div>
  );
}
