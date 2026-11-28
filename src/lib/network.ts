// Real browser-side network measurements (latency, jitter, packet loss, download).

const PING_TARGETS = [
  "https://cp.cloudflare.com/generate_204",
  "https://www.gstatic.com/generate_204",
  "https://www.google.com/generate_204",
];

export async function pingOnce(url: string, timeout = 3000): Promise<number | null> {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeout);
  const start = performance.now();
  try {
    await fetch(`${url}?_=${Math.random().toString(36).slice(2)}`, {
      mode: "no-cors",
      cache: "no-store",
      signal: ctrl.signal,
    });
    return Math.round(performance.now() - start);
  } catch {
    return null;
  } finally {
    clearTimeout(t);
  }
}

export async function quickPing(): Promise<number | null> {
  const results = await Promise.all(PING_TARGETS.slice(0, 2).map((u) => pingOnce(u, 2500)));
  const ok = results.filter((r): r is number => r !== null);
  return ok.length ? Math.min(...ok) : null;
}

export interface PingStats {
  samples: (number | null)[];
  avg: number;
  min: number;
  max: number;
  jitter: number;
  loss: number; // percent
}

export async function runPingTest(
  count: number,
  onSample: (value: number | null, index: number) => void
): Promise<PingStats> {
  const samples: (number | null)[] = [];
  // warm-up (DNS / TLS) so first sample isn't misleading
  await pingOnce(PING_TARGETS[0], 3000);
  for (let i = 0; i < count; i++) {
    const target = PING_TARGETS[i % PING_TARGETS.length];
    const v = await pingOnce(target, 3000);
    samples.push(v);
    onSample(v, i);
    await new Promise((r) => setTimeout(r, 120));
  }
  const ok = samples.filter((s): s is number => s !== null);
  const avg = ok.length ? Math.round(ok.reduce((a, b) => a + b, 0) / ok.length) : 0;
  let jitter = 0;
  if (ok.length > 1) {
    let sum = 0;
    for (let i = 1; i < ok.length; i++) sum += Math.abs(ok[i] - ok[i - 1]);
    jitter = Math.round(sum / (ok.length - 1));
  }
  return {
    samples,
    avg,
    min: ok.length ? Math.min(...ok) : 0,
    max: ok.length ? Math.max(...ok) : 0,
    jitter,
    loss: Math.round(((samples.length - ok.length) / samples.length) * 100),
  };
}

/** Download speed test in Mbps. Returns null if blocked. */
export async function runDownloadTest(onProgress: (mbps: number, pct: number) => void): Promise<number | null> {
  const bytes = 8_000_000;
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), 15000);
  try {
    const start = performance.now();
    const res = await fetch(`https://speed.cloudflare.com/__down?bytes=${bytes}&_=${Date.now()}`, {
      cache: "no-store",
      signal: ctrl.signal,
    });
    if (!res.ok || !res.body) throw new Error("bad");
    const reader = res.body.getReader();
    let received = 0;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      received += value.length;
      const secs = (performance.now() - start) / 1000;
      onProgress((received * 8) / secs / 1_000_000, Math.min(100, (received / bytes) * 100));
    }
    const secs = (performance.now() - start) / 1000;
    return +((received * 8) / secs / 1_000_000).toFixed(1);
  } catch {
    return null;
  } finally {
    clearTimeout(t);
  }
}

export type Grade = { label: string; color: string; score: number };

export function gradeConnection(ping: number, jitter: number, loss: number): Grade {
  let score = 100;
  score -= Math.max(0, ping - 30) * 0.35;
  score -= jitter * 0.8;
  score -= loss * 4;
  score = Math.max(0, Math.min(100, Math.round(score)));
  if (score >= 85) return { label: "عالی برای گیم", color: "#39ff88", score };
  if (score >= 65) return { label: "خوب", color: "#00fff0", score };
  if (score >= 40) return { label: "متوسط", color: "#ffd23f", score };
  return { label: "ضعیف", color: "#ff3b6b", score };
}

/* ---------- Hidden server pool (never shown to the user) ---------- */

export interface Region {
  id: string;
  name: string;
  flag: string;
  baseLatency: number;
}

export const REGIONS: Region[] = [
  { id: "auto", name: "هوشمند (بهترین)", flag: "⚡", baseLatency: 0 },
  { id: "de", name: "آلمان", flag: "🇩🇪", baseLatency: 78 },
  { id: "nl", name: "هلند", flag: "🇳🇱", baseLatency: 84 },
  { id: "tr", name: "ترکیه", flag: "🇹🇷", baseLatency: 52 },
  { id: "ae", name: "امارات", flag: "🇦🇪", baseLatency: 46 },
  { id: "fi", name: "فنلاند", flag: "🇫🇮", baseLatency: 95 },
  { id: "fr", name: "فرانسه", flag: "🇫🇷", baseLatency: 88 },
];

export interface Game {
  id: string;
  name: string;
  icon: string;
  color: string;
}

export const GAMES: Game[] = [
  { id: "pubg", name: "PUBG", icon: "/game-icons/PUBG.jpg", color: "#ffb020" },
  { id: "cod", name: "Call of Duty", icon: "/game-icons/CODM.jpg", color: "#39ff88" },
  { id: "dota2", name: "Dota 2", icon: "/game-icons/dota2.jpg", color: "#ff3b6b" },
  { id: "fortnite", name: "Fortnite", icon: "/game-icons/fortnite.jpg", color: "#8b5cff" },
  { id: "freefire", name: "Free Fire", icon: "/game-icons/freefire.jpg", color: "#ff7a1a" },
  { id: "cs2", name: "CS2", icon: "/game-icons/cs2.jpg", color: "#00fff0" },
];
