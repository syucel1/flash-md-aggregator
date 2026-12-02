// Draws one LadderState. Asks on top (highest first), spread row, bids below: the layout FX
// traders expect. Clicking a level expands its composition; the source table under the ladder
// shows who is making the market.

import { LadderState, Row, SweepResult } from "./ladder.js";
import { clear, el } from "./dom.js";
import { pipDecimals } from "./decimal.js";
import { qty } from "./format.js";
import { flagsOf } from "./protocol.js";

export class LadderView {
  readonly root: HTMLElement;
  private readonly body: HTMLTableSectionElement;
  private readonly sweepsEl: HTMLElement;
  private readonly sourcesEl: HTMLElement;
  private readonly bannerEl: HTMLElement;
  /** price levels the user expanded, "B:1.08495" / "A:1.08500" */
  private readonly expanded = new Set<string>();
  private last: LadderState | null = null;
  private showComposition = true;

  constructor() {
    this.bannerEl = el("div", { class: "banner hidden" });
    this.body = el("tbody");
    const table = el(
      "table",
      { class: "ladder" },
      el("thead", {}, el("tr", {}, el("th", { class: "num", text: "Cum" }), el("th", { class: "num", text: "Size" }),
        el("th", { class: "px", text: "Price" }), el("th", { class: "src", text: "Sources" }))),
      this.body,
    );
    this.sweepsEl = el("div", { class: "sweeps" });
    this.sourcesEl = el("div", { class: "sources" });
    this.root = el("div", { class: "ladder-view" }, this.bannerEl, table, this.sweepsEl, this.sourcesEl);
    this.body.addEventListener("click", (ev) => {
      const tr = (ev.target as HTMLElement).closest("tr[data-key]");
      const key = tr?.getAttribute("data-key");
      if (!key) {
        return;
      }
      if (this.expanded.has(key)) {
        this.expanded.delete(key);
      } else {
        this.expanded.add(key);
      }
      if (this.last) {
        this.render(this.last);
      }
    });
  }

  setComposition(on: boolean): void {
    this.showComposition = on;
    if (!on) {
      this.expanded.clear();
    }
  }

  empty(message: string): void {
    this.last = null;
    clear(this.body);
    this.body.appendChild(el("tr", { class: "empty" }, el("td", { colspan: 4, text: message })));
    clear(this.sweepsEl);
    clear(this.sourcesEl);
    this.banner(null);
  }

  render(s: LadderState): void {
    this.last = s;
    this.banner(s.halted ? "HALTED" : s.crossed ? "CROSSED" : !s.synced ? "RESYNCING" : null);
    clear(this.body);
    const asks = [...s.asks].reverse();
    for (const r of asks) {
      this.row(r, "A");
    }
    this.body.appendChild(
      el("tr", { class: "spread" }, el("td", { colspan: 4 }, el("span", { text: s.spread === null ? "no two-way price" : `spread ${s.spread}` }))),
    );
    for (const r of s.bids) {
      this.row(r, "B");
    }
    this.sweeps(s);
    this.sources(s);
  }

  private banner(text: string | null): void {
    this.bannerEl.textContent = text ?? "";
    this.bannerEl.classList.toggle("hidden", text === null);
    this.bannerEl.dataset["kind"] = text?.toLowerCase() ?? "";
  }

  private row(r: Row, side: "A" | "B"): void {
    const key = `${side}:${r.px}`;
    const classes = [side === "A" ? "ask" : "bid", `chg-${r.change}`];
    if (r.allLastLook) {
      classes.push("last-look");
    }
    if (r.hasDuplicate) {
      classes.push("dup");
    }
    const bar = el("div", { class: "bar", style: `width:${Math.round(r.bar * 100)}%` });
    const sizeCell = el("td", { class: "num size" }, bar, el("span", { text: qty(r.qty) }));
    const pxCell = el(
      "td",
      { class: "px" },
      el("span", { class: "big", text: r.parts.big }),
      el("span", { class: "pips", text: r.parts.pips }),
      el("span", { class: "pipette", text: r.parts.pipette }),
    );
    const srcCell = el("td", { class: "src" });
    if (this.showComposition) {
      srcCell.textContent = r.contributions.map((c) => c.s.split(":").pop()).join(" ");
      srcCell.title = r.contributions.map((c) => `${c.s} ${qty(c.q)}${c.f ? " [" + c.f + "]" : ""}`).join("\n");
    }
    this.body.appendChild(
      el("tr", { class: classes.join(" "), "data-key": this.showComposition ? key : undefined },
        el("td", { class: "num cum", text: qty(r.cum) }), sizeCell, pxCell, srcCell),
    );
    if (this.showComposition && this.expanded.has(key)) {
      for (const c of r.contributions) {
        const f = flagsOf(c);
        const tags = [...f].map((t) => el("span", { class: `tag tag-${t.toLowerCase()}`, text: t }));
        this.body.appendChild(
          el("tr", { class: `contrib ${side === "A" ? "ask" : "bid"}${f.has("DUP") ? " dup" : ""}` },
            el("td", {}), el("td", { class: "num", text: qty(c.q) }), el("td", { class: "px src-name", text: c.s }),
            el("td", { class: "src" }, ...tags)),
        );
      }
    }
  }

  private sweeps(s: LadderState): void {
    clear(this.sweepsEl);
    // pipette precision, same as the ladder prices: "1.08500" not "1.085"
    const decimals = pipDecimals(s.pair) + 1;
    const fmt = (r: SweepResult): string => (r.vwap === null ? `– (${qty(r.filled)})` : r.vwap.toFixed(decimals));
    const head = el("tr", {}, el("th", { text: "Sweep" }), el("th", { text: "Sell @" }), el("th", { text: "Buy @" }));
    const rows = s.sweeps.bid.map((b, i) => {
      const a = s.sweeps.ask[i];
      return el("tr", {}, el("td", { text: qty(b.size) }), el("td", { class: "bid", text: fmt(b) }),
        el("td", { class: "ask", text: a ? fmt(a) : "" }));
    });
    this.sweepsEl.appendChild(el("table", { class: "sweep-table" }, el("thead", {}, head), el("tbody", {}, ...rows)));
  }

  private sources(s: LadderState): void {
    clear(this.sourcesEl);
    if (!this.showComposition || s.sourceShare.length === 0) {
      return;
    }
    const rows = s.sourceShare.map((x) =>
      el("tr", {}, el("td", { text: x.source }), el("td", { class: "num bid", text: qty(x.bidQty) }),
        el("td", { class: "num ask", text: qty(x.askQty) }), el("td", { class: "num", text: `${Math.round(x.topShare * 100)}%` })),
    );
    this.sourcesEl.appendChild(
      el("table", { class: "source-table" },
        el("thead", {}, el("tr", {}, el("th", { text: "Source" }), el("th", { text: "Bid" }), el("th", { text: "Ask" }),
          el("th", { text: "Touch" }))),
        el("tbody", {}, ...rows)),
    );
  }
}
