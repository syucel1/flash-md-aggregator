// Panel layout and preferences, remembered per browser. Storage can be missing or throw
// (private mode, disabled cookies), in which case we simply don't remember.

import { BAND_MODES, BandMode } from "./bands.js";
import { FilterProfile, PROFILES, isSpot } from "./protocol.js";

/** A depth ladder (spot or one forward tenor) or a pair's forwards grid. */
export type PanelKind = "ladder" | "forwards";

export interface PanelSettings {
  kind: PanelKind;
  pair: string;
  /** "SP" or a forward tenor; ladders only */
  tenor: string;
  profile: FilterProfile;
  depth: number;
  composition: boolean;
  throttleMs: number;
  /** size bands from the engine's views under the ladder; null = off */
  bands: BandMode | null;
}

/** What the tenor picker offers. The gateway takes any tenor; these are the ones people ask for. */
export const TENORS: readonly string[] = ["SP", "SN", "1W", "2W", "1M", "2M", "3M", "6M", "9M", "1Y"];

const TENOR_RE = /^(SP|SN|\d{1,2}[DWMY])$/;

export interface Settings {
  version: 1;
  panels: PanelSettings[];
  sweepSizes: number[];
  compact: boolean;
}

export interface StorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
}

const KEY = "turing-md.trader-view.v1";

export const DEFAULT_SETTINGS: Settings = {
  version: 1,
  panels: [
    ladder("EURUSD"),
    ladder("GBPUSD"),
    ladder("USDJPY"),
  ],
  sweepSizes: [1e6, 5e6, 10e6],
  compact: false,
};

export const MAX_PANELS = 8;

export function ladder(pair: string, tenor = "SP"): PanelSettings {
  return { kind: "ladder", pair, tenor, profile: "EFFECTIVE", depth: 10, composition: true, throttleMs: 100, bands: null };
}

export function forwardsGrid(pair: string): PanelSettings {
  return { kind: "forwards", pair, tenor: "SP", profile: "EFFECTIVE", depth: 10, composition: false, throttleMs: 500, bands: null };
}

/** Identity of a panel: no two panels show the same thing. */
export function panelKey(p: { kind: PanelKind; pair: string; tenor: string }): string {
  return p.kind === "forwards" ? `${p.pair}:fwd` : isSpot(p.tenor) ? p.pair : `${p.pair}.${p.tenor}`;
}

/**
 * What the "add" box understands: "EURUSD", "eur/usd 3m", "EURUSD fwd" (or "fwds", "grid").
 * null if it isn't one of those.
 */
export function parsePanelSpec(raw: string): { kind: PanelKind; pair: string; tenor: string } | null {
  const parts = raw.trim().split(/\s+/);
  const pair = (parts[0] ?? "").replace("/", "").toUpperCase();
  if (!/^[A-Z]{6}$/.test(pair) || parts.length > 2) {
    return null;
  }
  const second = (parts[1] ?? "").toUpperCase();
  if (second === "") {
    return { kind: "ladder", pair, tenor: "SP" };
  }
  if (second === "FWD" || second === "FWDS" || second === "GRID") {
    return { kind: "forwards", pair, tenor: "SP" };
  }
  const tenor = second === "SPOT" ? "SP" : second;
  return TENOR_RE.test(tenor) ? { kind: "ladder", pair, tenor } : null;
}

export function load(storage: StorageLike | null): Settings {
  if (!storage) {
    return clone(DEFAULT_SETTINGS);
  }
  let raw: string | null;
  try {
    raw = storage.getItem(KEY);
  } catch {
    return clone(DEFAULT_SETTINGS);
  }
  if (!raw) {
    return clone(DEFAULT_SETTINGS);
  }
  try {
    return sanitise(JSON.parse(raw));
  } catch {
    return clone(DEFAULT_SETTINGS);
  }
}

export function save(storage: StorageLike | null, s: Settings): boolean {
  if (!storage) {
    return false;
  }
  try {
    storage.setItem(KEY, JSON.stringify(s));
    return true;
  } catch {
    return false;
  }
}

/** Whatever was stored, made valid: unknown fields dropped, bad values replaced by defaults. */
export function sanitise(v: unknown): Settings {
  const out = clone(DEFAULT_SETTINGS);
  if (typeof v !== "object" || v === null) {
    return out;
  }
  const o = v as Record<string, unknown>;
  if (Array.isArray(o["panels"])) {
    const panels: PanelSettings[] = [];
    const seen = new Set<string>();
    for (const p of o["panels"]) {
      const ps = panel(p);
      if (ps && !seen.has(panelKey(ps)) && panels.length < MAX_PANELS) {
        seen.add(panelKey(ps));
        panels.push(ps);
      }
    }
    out.panels = panels;
  }
  if (Array.isArray(o["sweepSizes"])) {
    const sizes = o["sweepSizes"].filter((x): x is number => typeof x === "number" && Number.isFinite(x) && x > 0);
    if (sizes.length > 0) {
      out.sweepSizes = [...new Set(sizes)].sort((a, b) => a - b).slice(0, 5);
    }
  }
  if (typeof o["compact"] === "boolean") {
    out.compact = o["compact"];
  }
  return out;
}

function panel(v: unknown): PanelSettings | null {
  if (typeof v !== "object" || v === null) {
    return null;
  }
  const p = v as Record<string, unknown>;
  const pair = typeof p["pair"] === "string" ? p["pair"].replace("/", "").toUpperCase() : "";
  if (!/^[A-Z]{6}$/.test(pair)) {
    return null;
  }
  const profile = PROFILES.includes(p["profile"] as FilterProfile) ? (p["profile"] as FilterProfile) : "EFFECTIVE";
  // settings saved before forwards existed have neither kind nor tenor: spot ladders
  const kind: PanelKind = p["kind"] === "forwards" ? "forwards" : "ladder";
  const rawTenor = typeof p["tenor"] === "string" ? p["tenor"].toUpperCase() : "SP";
  const tenor = kind === "ladder" && TENOR_RE.test(rawTenor) ? rawTenor : "SP";
  const bands = BAND_MODES.includes(p["bands"] as BandMode) && kind === "ladder" ? (p["bands"] as BandMode) : null;
  return {
    kind,
    pair,
    tenor,
    profile,
    depth: clampInt(p["depth"], 1, 50, 10),
    composition: typeof p["composition"] === "boolean" ? p["composition"] : true,
    throttleMs: clampInt(p["throttleMs"], 20, 5_000, kind === "forwards" ? 500 : 100),
    bands,
  };
}

function clampInt(v: unknown, min: number, max: number, def: number): number {
  if (typeof v !== "number" || !Number.isFinite(v)) {
    return def;
  }
  return Math.max(min, Math.min(max, Math.round(v)));
}

function clone(s: Settings): Settings {
  return { ...s, panels: s.panels.map((p) => ({ ...p })), sweepSizes: [...s.sweepSizes] };
}

export function safeStorage(): StorageLike | null {
  try {
    const s = globalThis.localStorage;
    const probe = "__turing_md_probe__";
    s.setItem(probe, "1");
    s.removeItem(probe);
    return s;
  } catch {
    return null;
  }
}
