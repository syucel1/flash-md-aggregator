// One pair and tenor: controls, ladder, size bands, and the subscription that feeds them.

import { BAND_MODES, BAND_MODE_LABEL, BandMode } from "./bands.js";
import { BandsView } from "./bandsView.js";
import { Connection } from "./connection.js";
import { FrameScheduler, el, select } from "./dom.js";
import { LadderModel, isWellOrdered } from "./ladder.js";
import { LadderView } from "./ladderView.js";
import { pairLabel } from "./format.js";
import { BookMsg, FilterProfile, PROFILES, ViewsMsg, isSpot } from "./protocol.js";
import { PanelSettings, TENORS, panelKey } from "./settings.js";

const BANDS_OFF = "off";
type BandChoice = BandMode | typeof BANDS_OFF;

const DEPTHS = ["5", "10", "15", "20"] as const;

export class Panel {
  readonly root: HTMLElement;
  private readonly view = new LadderView();
  private readonly bandsView = new BandsView();
  private readonly model: LadderModel;
  private readonly frame: FrameScheduler;
  private readonly title: HTMLElement;
  private readonly meta: HTMLElement;
  private latest: BookMsg | null = null;
  private latestViews: ViewsMsg | null = null;
  private books = 0;
  private outOfOrder = 0;
  private readonly unsubscribers: (() => void)[] = [];

  constructor(
    private settings: PanelSettings,
    private readonly conn: Connection,
    sweepSizes: number[],
    private readonly onChange: (s: PanelSettings) => void,
    onRemove: () => void,
  ) {
    this.model = new LadderModel(sweepSizes);
    this.frame = new FrameScheduler(() => this.draw());
    this.title = el("h2", { text: title(settings) });
    this.meta = el("span", { class: "meta" });
    const profile = select<FilterProfile>(PROFILES, settings.profile, (p) => this.update({ profile: p }),
      (p) => p.replace("_", " ").toLowerCase());
    // tenors the picker doesn't list (typed in the add box, "4M") still show as selected
    const tenors = TENORS.includes(settings.tenor) ? TENORS : [...TENORS, settings.tenor];
    const tenor = select(tenors, settings.tenor, (t) => this.update({ tenor: t }));
    tenor.title = "tenor";
    const bands = select<BandChoice>([BANDS_OFF, ...BAND_MODES], settings.bands ?? BANDS_OFF,
      (b) => this.update({ bands: b === BANDS_OFF ? null : b }),
      (b) => (b === BANDS_OFF ? "no bands" : BAND_MODE_LABEL[b]));
    bands.title = "size bands from the engine";
    const depth = select(DEPTHS, String(settings.depth) as (typeof DEPTHS)[number], (d) => this.update({ depth: Number(d) }));
    const comp = el("input", { type: "checkbox", title: "show composition" });
    comp.checked = settings.composition;
    comp.addEventListener("change", () => this.update({ composition: comp.checked }));
    const close = el("button", { class: "icon", title: "remove panel", text: "×" });
    close.addEventListener("click", onRemove);
    this.root = el(
      "section",
      { class: "panel" },
      el("header", {}, this.title, this.meta, el("div", { class: "controls" }, tenor, profile, depth, bands,
        el("label", { class: "check" }, comp, "sources"), close)),
      this.view.root,
      this.bandsView.root,
    );
    this.bandsView.setMode(settings.bands);
    this.view.setComposition(settings.composition);
    this.view.empty("waiting for book…");
    this.unsubscribers.push(conn.on("book", (b) => {
      if (this.mine(b.pair, b.tenor)) {
        this.latest = b;
        this.books++;
        this.frame.request();
      }
    }));
    this.unsubscribers.push(conn.on("views", (v) => {
      if (this.mine(v.pair, v.tenor)) {
        this.latestViews = v;
        this.frame.request();
      }
    }));
    this.unsubscribers.push(conn.on("subscribed", (m) => {
      if (this.mine(m.pair, m.tenor) && !m.available) {
        this.view.empty(m.valueDate ? `no ${m.tenor} book yet (${m.valueDate})` : "waiting for book…");
      }
    }));
    this.subscribe();
  }

  get pair(): string {
    return this.settings.pair;
  }

  get key(): string {
    return panelKey(this.settings);
  }

  /** Books from a gateway before forwards have no tenor: those are spot. */
  private mine(pair: string, tenor: string | undefined): boolean {
    return pair === this.settings.pair && (isSpot(tenor) ? isSpot(this.settings.tenor) : tenor === this.settings.tenor);
  }

  private update(patch: Partial<PanelSettings>): void {
    const before = this.settings;
    this.settings = { ...this.settings, ...patch };
    if (before.tenor !== this.settings.tenor) {
      // a different book altogether: drop the old subscription, the gateway keys them by tenor
      this.conn.unsubscribe(before.pair, before.tenor);
      this.title.textContent = title(this.settings);
    }
    this.view.setComposition(this.settings.composition);
    this.bandsView.setMode(this.settings.bands);
    this.model.reset();
    this.latest = null;
    this.latestViews = null;
    this.view.empty("updating…");
    this.subscribe();
    this.onChange(this.settings);
  }

  private subscribe(): void {
    const s = this.settings;
    this.conn.subscribe({
      pair: s.pair,
      tenor: s.tenor,
      profile: s.profile,
      depth: s.depth,
      composition: s.composition,
      throttleMs: s.throttleMs,
      views: s.bands !== null,
    });
  }

  /** Server said no (entitlements etc.). */
  showError(message: string): void {
    this.view.empty(message);
  }

  private draw(): void {
    const b = this.latest;
    if (!b) {
      return;
    }
    if (!isWellOrdered(b)) {
      this.outOfOrder++;
    }
    const state = this.model.apply(b);
    this.view.render(state);
    if (this.latestViews) {
      this.bandsView.render(this.latestViews);
    }
    const date = b.valueDate && !isSpot(b.tenor) ? ` · ${b.valueDate}` : "";
    this.meta.textContent = `${b.profile.toLowerCase()}${date} · v${b.v}${this.outOfOrder ? " · ⚠ order" : ""}`;
  }

  stats(): { books: number } {
    return { books: this.books };
  }

  dispose(): void {
    for (const u of this.unsubscribers) {
      u();
    }
    this.conn.unsubscribe(this.settings.pair, this.settings.tenor);
    this.root.remove();
  }
}

function title(s: PanelSettings): string {
  return isSpot(s.tenor) ? pairLabel(s.pair) : `${pairLabel(s.pair)} ${s.tenor}`;
}
