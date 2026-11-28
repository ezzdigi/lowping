import type { ReactNode } from "react";

interface Props {
  label: string;
  value: ReactNode;
  unit?: string;
  color?: string;
  icon?: ReactNode;
}

export default function StatTile({ label, value, unit, color = "#00fff0", icon }: Props) {
  return (
    <div className="panel btn-clip flex flex-col gap-1 px-3 py-3">
      <div className="flex items-center gap-1.5 text-[11px] text-indigo-200/60">
        {icon && <span style={{ color }}>{icon}</span>}
        {label}
      </div>
      <div className="flex items-baseline gap-1" dir="ltr">
        <span className="font-game text-xl font-bold sm:text-2xl" style={{ color, textShadow: `0 0 12px ${color}88` }}>
          {value}
        </span>
        {unit && <span className="text-[10px] font-medium text-indigo-200/50">{unit}</span>}
      </div>
    </div>
  );
}
