import { useEffect, useState } from "react";
import { registerPlugin } from "@capacitor/core";

type NativeGame = { packageName: string; name: string };
type GameScanPlugin = { listGames(): Promise<{ games: NativeGame[] }> };
const InstalledGames = registerPlugin<GameScanPlugin>("InstalledGames");

export default function InstalledGamePicker() {
  const [games, setGames] = useState<NativeGame[]>([]);
  const [selected, setSelected] = useState<string[]>([]);
  const [state, setState] = useState<"loading" | "ready" | "unsupported" | "error">("loading");

  useEffect(() => {
    InstalledGames.listGames().then((items) => {
      setGames(items);
      setState("ready");
    }).catch(() => setState("unsupported"));
  }, []);

  return (
    <section className="panel panel-corner mt-5 w-full p-4 sm:p-5">
      <div className="flex items-center justify-between gap-2">
        <div>
          <h2 className="text-base font-black text-white">بازی‌های نصب‌شده</h2>
          <p className="mt-1 text-xs text-indigo-200/60">انتخاب بازی‌هایی که باید از مسیر گیم استفاده کنند</p>
        </div>
        <span className="rounded border border-fuchsia-400/30 px-2 py-1 text-[10px] text-fuchsia-300" dir="ltr">APP SCAN</span>
      </div>
      {state === "loading" && <p className="mt-3 text-xs text-indigo-200/60">در حال اسکن بازی‌ها…</p>}
      {state === "unsupported" && <p className="mt-3 text-xs text-amber-200/70">اسکن بازی‌ها فقط در نسخه Android قابل دسترس است. اپ را یک‌بار ببند و باز کن.</p>}
      {state === "error" && <p className="mt-3 text-xs text-rose-300">اسکن بازی‌ها ناموفق بود.</p>}
      {state === "ready" && (games.length ? (
        <>
          <div className="mt-3 max-h-64 space-y-1 overflow-y-auto">
            {games.map((game) => {
              const checked = selected.includes(game.packageName);
              return <button key={game.packageName} onClick={() => setSelected((prev) => checked ? prev.filter((p) => p !== game.packageName) : [...prev, game.packageName])} className="flex w-full items-center justify-between rounded border p-2.5 text-right" style={{ borderColor: checked ? "#00fff0" : "rgba(255,255,255,.08)", background: checked ? "#00fff012" : "rgba(0,0,0,.2)" }}>
                <span className="truncate text-sm text-white">{game.name}<span className="ml-2 text-[10px] text-indigo-200/35" dir="ltr">{game.packageName}</span></span>
                <span className="ml-2 flex h-5 w-5 shrink-0 items-center justify-center rounded border text-xs" style={{ borderColor: checked ? "#00fff0" : "#636684", color: checked ? "#00fff0" : "transparent" }}>✓</span>
              </button>;
            })}
          </div>
          <p className="mt-2 text-xs text-cyan-300">انتخاب‌شده: {selected.length} بازی</p>
          <p className="mt-1 text-[10px] text-amber-200/60">این انتخاب در حال حاضر فقط فهرست را مدیریت می‌کند؛ هنوز به مسیریابی VPN واقعی متصل نشده است.</p>
        </>
      ) : <p className="mt-3 text-xs text-indigo-200/50">بازی قابل شناسایی پیدا نشد. ممکن است بعضی بازی‌ها در اندروید به‌عنوان Game ثبت نشده باشند.</p>)}
    </section>
  );
}
