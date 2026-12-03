// Exact arithmetic on the gateway's decimal price strings. A price never goes through a double
// on its way to the screen; spreads and pip counts are integer maths on scaled values.

export interface Scaled {
  /** value * 10^scale */
  units: bigint;
  scale: number;
}

const DECIMAL = /^(-)?(\d+)(?:\.(\d+))?$/;

export function parseDecimal(s: string): Scaled {
  const m = DECIMAL.exec(s.trim());
  if (!m) {
    throw new Error(`not a decimal: '${s}'`);
  }
  const frac = m[3] ?? "";
  const units = BigInt((m[2] ?? "0") + frac);
  return { units: m[1] ? -units : units, scale: frac.length };
}

export function rescale(v: Scaled, scale: number): Scaled {
  if (scale === v.scale) {
    return v;
  }
  if (scale > v.scale) {
    return { units: v.units * 10n ** BigInt(scale - v.scale), scale };
  }
  const div = 10n ** BigInt(v.scale - scale);
  if (v.units % div !== 0n) {
    throw new Error(`rescale would lose digits: ${format(v)} to ${scale}`);
  }
  return { units: v.units / div, scale };
}

export function subtract(a: Scaled, b: Scaled): Scaled {
  const s = Math.max(a.scale, b.scale);
  return { units: rescale(a, s).units - rescale(b, s).units, scale: s };
}

export function compare(a: Scaled, b: Scaled): number {
  const d = subtract(a, b).units;
  return d < 0n ? -1 : d > 0n ? 1 : 0;
}

export function format(v: Scaled): string {
  const neg = v.units < 0n;
  let digits = (neg ? -v.units : v.units).toString();
  if (v.scale === 0) {
    return (neg ? "-" : "") + digits;
  }
  while (digits.length <= v.scale) {
    digits = "0" + digits;
  }
  const int = digits.slice(0, digits.length - v.scale);
  const frac = digits.slice(digits.length - v.scale);
  return `${neg ? "-" : ""}${int}.${frac}`;
}

/** Decimal places of one pip: 2 for JPY quoted pairs (and HUF/KRW style), 4 otherwise. */
export function pipDecimals(pair: string): number {
  const quote = pair.replace("/", "").slice(3, 6).toUpperCase();
  return quote === "JPY" || quote === "HUF" || quote === "KRW" ? 2 : 4;
}

/** ask - bid in pips, as a string with one decimal (pipettes), e.g. "0.5". null if either side missing. */
export function spreadPips(bid: string | null, ask: string | null, pair: string): string | null {
  if (bid === null || ask === null) {
    return null;
  }
  const d = subtract(parseDecimal(ask), parseDecimal(bid));
  // pips with one decimal = value * 10^(pipDecimals+1) / 10
  const target = pipDecimals(pair) + 1;
  let tenths: bigint;
  if (d.scale >= target) {
    const div = 10n ** BigInt(d.scale - target);
    tenths = roundHalfAway(d.units, div);
  } else {
    tenths = d.units * 10n ** BigInt(target - d.scale);
  }
  return format({ units: tenths, scale: 1 });
}

function roundHalfAway(n: bigint, div: bigint): bigint {
  const q = n / div;
  const r = n % div;
  const twice = (r < 0n ? -r : r) * 2n;
  if (twice >= div) {
    return n < 0n ? q - 1n : q + 1n;
  }
  return q;
}

/**
 * Classic FX price split for ladders: "1.08495" on EURUSD -> big figure "1.08", pips "49",
 * pipette "5". The pips are what a trader reads; the rest is context.
 */
export interface PriceParts {
  big: string;
  pips: string;
  pipette: string;
}

export function splitPrice(px: string, pair: string): PriceParts {
  const dot = px.indexOf(".");
  const pd = pipDecimals(pair);
  if (dot < 0) {
    return { big: px, pips: "", pipette: "" };
  }
  const pipEnd = dot + 1 + pd;
  const pipStart = pipEnd - 2;
  if (pipEnd > px.length) {
    return { big: px.slice(0, Math.max(0, pipStart)), pips: px.slice(Math.max(0, pipStart)), pipette: "" };
  }
  const big = px.slice(0, pipStart);
  const pips = px.slice(pipStart, pipEnd).replace(".", "");
  const pipette = px.slice(pipEnd, pipEnd + 1);
  return { big, pips, pipette };
}

/** Price string trimmed to pipette precision for display ("1.084950" -> "1.08495"). */
export function displayPrice(px: string, pair: string): string {
  const dot = px.indexOf(".");
  if (dot < 0) {
    return px;
  }
  const keep = dot + 1 + pipDecimals(pair) + 1;
  return px.length > keep ? px.slice(0, keep) : px;
}
