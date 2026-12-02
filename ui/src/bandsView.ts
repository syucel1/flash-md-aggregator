// The size band table under a ladder: one row per band, bid / spread / ask, with who or how much
// next to each price. Redrawn from scratch, it's a handful of rows.

import { BAND_MODE_LABEL, BandCell, BandMode, bandRows, runnerUp } from "./bands.js";
import { clear, el } from "./dom.js";
import { displayPrice } from "./decimal.js";
import { ViewsMsg } from "./protocol.js";

export class BandsView {
  readonly root: HTMLElement;
  private readonly body: HTMLTableSectionElement;
  private readonly caption: HTMLElement;
  private mode: BandMode | null = null;

  constructor() {
    this.body = el("tbody");
    this.caption = el("div", { class: "bands-caption" });
    this.root = el(
      "div",
      { class: "bands hidden" },
      this.caption,
      el(
        "table",
        { class: "band-table" },
        el("thead", {}, el("tr", {}, el("th", { text: "Size" }), el("th", { class: "num", text: "Bid" }),
          el("th", { class: "num", text: "Spd" }), el("th", { text: "Ask" }))),
        this.body,
      ),
    );
  }

  setMode(mode: BandMode | null): void {
    this.mode = mode;
    this.root.classList.toggle("hidden", mode === null);
    this.caption.textContent = mode ? BAND_MODE_LABEL[mode] : "";
    clear(this.body);
    if (mode) {
      this.body.appendChild(el("tr", { class: "empty" }, el("td", { colspan: 4, text: "waiting for views…" })));
    }
  }

  render(v: ViewsMsg): void {
    if (!this.mode) {
      return;
    }
    clear(this.body);
    const rows = bandRows(v, this.mode);
    if (rows.length === 0) {
      this.body.appendChild(el("tr", { class: "empty" }, el("td", { colspan: 4, text: "no bands configured for this pair" })));
      return;
    }
    rows.forEach((r, i) => {
      const band = v.bands[i];
      const bid = cell(r.bid, v.pair, "bid");
      const ask = cell(r.ask, v.pair, "ask");
      if (this.mode === "fa" && band) {
        bid.title = runnerUp(band, "bid") ?? "";
        ask.title = runnerUp(band, "ask") ?? "";
      }
      this.body.appendChild(el("tr", {}, el("td", { class: "size", text: r.label }), bid,
        el("td", { class: "spd", text: r.spread ?? "" }), ask));
    });
  }
}

function cell(c: BandCell, pair: string, side: "bid" | "ask"): HTMLTableCellElement {
  const td = el("td", { class: `${side}${c.partial ? " partial" : ""}` });
  if (c.px === null) {
    td.textContent = "–";
    return td;
  }
  const px = el("span", { class: "px", text: displayPrice(c.px, pair) });
  const note = c.note ? el("span", { class: "note", text: c.note }) : null;
  // bids read right to left towards the spread, asks left to right
  if (side === "bid") {
    td.append(...(note ? [note, " "] : []), px);
  } else {
    td.append(px, ...(note ? [" ", note] : []));
  }
  return td;
}
