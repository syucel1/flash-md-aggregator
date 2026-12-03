// The forwards grid of one pair: a row per tenor with outright bid / ask, points and how many
// sources make the price. Interpolated rows (nobody streams that date) are greyed out and say so.

import { Connection } from "./connection.js";
import { FrameScheduler, clear, el, select } from "./dom.js";
import { displayPrice } from "./decimal.js";
import { pairLabel } from "./format.js";
import { ForwardGridModel, GridLine, GridState } from "./fwdGrid.js";
import { FilterProfile, FwdGridMsg, PROFILES } from "./protocol.js";
import { PanelSettings, panelKey } from "./settings.js";

export class ForwardsPanel {
  readonly root: HTMLElement;
  private readonly model = new ForwardGridModel();
  private readonly frame: FrameScheduler;
  private readonly body: HTMLTableSectionElement;
  private readonly meta: HTMLElement;
  private readonly spotEl: HTMLElement;
  private latest: FwdGridMsg | null = null;
  private grids = 0;
  private readonly unsubscribers: (() => void)[] = [];

  constructor(
    private settings: PanelSettings,
    private readonly conn: Connection,
    private readonly onChange: (s: PanelSettings) => void,
    onRemove: () => void,
  ) {
    this.frame = new FrameScheduler(() => this.draw());
    this.meta = el("span", { class: "meta" });
    this.spotEl = el("div", { class: "grid-spot" });
    this.body = el("tbody");
    const profile = select<FilterProfile>(PROFILES, settings.profile, (p) => this.update({ profile: p }),
      (p) => p.replace("_", " ").toLowerCase());
    const close = el("button", { class: "icon", title: "remove panel", text: "×" });
    close.addEventListener("click", onRemove);
    this.root = el(
      "section",
      { class: "panel forwards" },
      el("header", {}, el("h2", { text: `${pairLabel(settings.pair)} forwards` }), this.meta,
        el("div", { class: "controls" }, profile, close)),
      this.spotEl,
      el(
        "table",
        { class: "fwd-grid" },
        el("thead", {}, el("tr", {},
          el("th", { text: "Tenor" }), el("th", { text: "Value date" }),
          el("th", { class: "num", text: "Bid pts" }), el("th", { class: "num", text: "Ask pts" }),
          el("th", { class: "num", text: "Mid" }),
          el("th", { class: "num", text: "Bid" }), el("th", { class: "num", text: "Ask" }),
          el("th", { class: "num", text: "Src" }))),
        this.body,
      ),
    );
    this.empty("waiting for the grid…");
    this.unsubscribers.push(conn.on("fwdgrid", (g) => {
      if (g.pair === this.settings.pair) {
        this.latest = g;
        this.grids++;
        this.frame.request();
      }
    }));
    this.watch();
  }

  get pair(): string {
    return this.settings.pair;
  }

  get key(): string {
    return panelKey(this.settings);
  }

  private update(patch: Partial<PanelSettings>): void {
    this.settings = { ...this.settings, ...patch };
    this.model.reset();
    this.latest = null;
    this.empty("updating…");
    this.watch();
    this.onChange(this.settings);
  }

  private watch(): void {
    this.conn.watchForwards({ pair: this.settings.pair, profile: this.settings.profile, throttleMs: this.settings.throttleMs });
  }

  showError(message: string): void {
    this.empty(message);
  }

  private empty(message: string): void {
    clear(this.body);
    this.body.appendChild(el("tr", { class: "empty" }, el("td", { colspan: 8, text: message })));
  }

  private draw(): void {
    const g = this.latest;
    if (!g) {
      return;
    }
    const state = this.model.apply(g);
    this.render(state);
  }

  private render(s: GridState): void {
    const pair = s.pair;
    this.spotEl.textContent = `spot ${s.spotDate}  ${s.spotBid ? displayPrice(s.spotBid, pair) : "–"} / ${
      s.spotAsk ? displayPrice(s.spotAsk, pair) : "–"}`;
    this.meta.textContent = `${this.settings.profile.toLowerCase()} · td ${s.tradeDate} · ${s.liveRows}/${s.lines.length} live`;
    clear(this.body);
    if (s.lines.length === 0) {
      this.empty("no forward tenors configured");
      return;
    }
    for (const l of s.lines) {
      this.body.appendChild(row(l, pair));
    }
  }

  stats(): { grids: number } {
    return { grids: this.grids };
  }

  dispose(): void {
    for (const u of this.unsubscribers) {
      u();
    }
    this.conn.unwatchForwards(this.settings.pair);
    this.root.remove();
  }
}

function row(l: GridLine, pair: string): HTMLTableRowElement {
  const cls = [l.interp ? "interp" : "", l.change === "up" || l.change === "down" ? `tick-${l.change}` : ""]
    .filter(Boolean).join(" ");
  const tr = el("tr", { class: cls || undefined, title: l.interp ? "interpolated: nobody streams this date" : undefined },
    el("td", { class: "tenor", text: l.tenor }),
    el("td", { class: "date", text: l.valueDate }),
    el("td", { class: "num bid", text: l.bidPts ?? "–" }),
    el("td", { class: "num ask", text: l.askPts ?? "–" }),
    el("td", { class: "num mid", text: l.midPts ?? "–" }),
    el("td", { class: "num", text: l.bid ? displayPrice(l.bid, pair) : "–" }),
    el("td", { class: "num", text: l.ask ? displayPrice(l.ask, pair) : "–" }),
    el("td", { class: "num src", text: l.interp ? "int" : String(l.sources) }),
  );
  return tr;
}
