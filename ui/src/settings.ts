// Panel layout and preferences, remembered per browser. Storage can be missing or throw
// (private mode, disabled cookies), in which case we simply don't remember.

import { FilterProfile, PROFILES } from "./protocol.js";

export interface PanelSettings {
  pair: string;
  profile: FilterProfile;
  depth: number;
  composition: boolean;
  throttleMs: number;
}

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
    { pair: "EURUSD", profile: "EFFECTIVE", depth: 10, composition: true, throttleMs: 100 },
    { pair: "GBPUSD", profile: "EFFECTIVE", depth: 10, composition: true, throttleMs: 100 },
    { pair: "USDJPY", profile: "EFFECTIVE", depth: 10, composition: true, throttleMs: 100 },
  ],
  sweepSizes: [1e6, 5e6, 10e6],
  compact: false,
};

export const MAX_PANELS = 8;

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
      if (ps && !seen.has(ps.pair) && panels.length < MAX_PANELS) {
        seen.add(ps.pair);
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
  return {
    pair,
    profile,
    depth: clampInt(p["depth"], 1, 50, 10),
    composition: typeof p["composition"] === "boolean" ? p["composition"] : true,
    throttleMs: clampInt(p["throttleMs"], 20, 5_000, 100),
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
