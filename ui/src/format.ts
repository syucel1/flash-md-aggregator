// Display formatting. Sizes: 1m, 2.5m, 500k, 1.25bn. Times: relative ages.

export function qty(v: number): string {
  const a = Math.abs(v);
  const sign = v < 0 ? "-" : "";
  if (a >= 1e9) {
    return sign + trim(a / 1e9, 2) + "bn";
  }
  if (a >= 1e6) {
    return sign + trim(a / 1e6, 2) + "m";
  }
  if (a >= 1e3) {
    return sign + trim(a / 1e3, 1) + "k";
  }
  return sign + String(a);
}

function trim(n: number, decimals: number): string {
  return n.toFixed(decimals).replace(/\.?0+$/, "");
}

/** "now", "3s", "4m", "2h" since the given epoch millis. */
export function age(epochMillis: number, nowMillis: number): string {
  const s = Math.max(0, Math.floor((nowMillis - epochMillis) / 1000));
  if (s < 2) {
    return "now";
  }
  if (s < 60) {
    return `${s}s`;
  }
  if (s < 3600) {
    return `${Math.floor(s / 60)}m`;
  }
  return `${Math.floor(s / 3600)}h`;
}

/** Round trip time, "12 ms" / "1.2 s". */
export function rtt(ms: number): string {
  if (ms < 1000) {
    return `${Math.round(ms)} ms`;
  }
  return `${(ms / 1000).toFixed(1)} s`;
}

/** "EURUSD" -> "EUR/USD" */
export function pairLabel(pair: string): string {
  const p = pair.replace("/", "").toUpperCase();
  return p.length === 6 ? `${p.slice(0, 3)}/${p.slice(3)}` : p;
}

/** Parses "1m", "500k", "2.5m", "1000000" into units; null when it isn't a size. */
export function parseQty(s: string): number | null {
  const m = /^\s*(\d+(?:\.\d+)?)\s*([kmb]|bn)?\s*$/i.exec(s);
  if (!m || m[1] === undefined) {
    return null;
  }
  const n = Number(m[1]);
  const unit = (m[2] ?? "").toLowerCase();
  const mult = unit === "k" ? 1e3 : unit === "m" ? 1e6 : unit === "b" || unit === "bn" ? 1e9 : 1;
  const v = Math.round(n * mult);
  return v > 0 ? v : null;
}
