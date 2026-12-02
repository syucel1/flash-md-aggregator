// One pair: controls, ladder, and the subscription that feeds it.

import { Connection } from "./connection.js";
import { FrameScheduler, el, select } from "./dom.js";
import { LadderModel, isWellOrdered } from "./ladder.js";
import { LadderView } from "./ladderView.js";
import { pairLabel } from "./format.js";
import { BookMsg, FilterProfile, PROFILES } from "./protocol.js";
import { PanelSettings } from "./settings.js";

const DEPTHS = ["5", "10", "15", "20"] as const;

export class Panel {
  readonly root: HTMLElement;
  private readonly view = new LadderView();
  private readonly model: LadderModel;
  private readonly frame: FrameScheduler;
  private readonly title: HTMLElement;
  private readonly meta: HTMLElement;
  private latest: BookMsg | null = null;
  private books = 0;
  private outOfOrder = 0;
  private unsubscribeBook: () => void;

  constructor(
    private settings: PanelSettings,
    private readonly conn: Connection,
    sweepSizes: number[],
    private readonly onChange: (s: PanelSettings) => void,
    onRemove: () => void,
  ) {
    this.model = new LadderModel(sweepSizes);
    this.frame = new FrameScheduler(() => this.draw());
    this.title = el("h2", { text: pairLabel(settings.pair) });
    this.meta = el("span", { class: "meta" });
    const profile = select<FilterProfile>(PROFILES, settings.profile, (p) => this.update({ profile: p }),
      (p) => p.replace("_", " ").toLowerCase());
    const depth = select(DEPTHS, String(settings.depth) as (typeof DEPTHS)[number], (d) => this.update({ depth: Number(d) }));
    const comp = el("input", { type: "checkbox", title: "show composition" });
    comp.checked = settings.composition;
    comp.addEventListener("change", () => this.update({ composition: comp.checked }));
    const close = el("button", { class: "icon", title: "remove panel", text: "×" });
    close.addEventListener("click", onRemove);
    this.root = el(
      "section",
      { class: "panel" },
      el("header", {}, this.title, this.meta, el("div", { class: "controls" }, profile, depth,
        el("label", { class: "check" }, comp, "sources"), close)),
      this.view.root,
    );
    this.view.setComposition(settings.composition);
    this.view.empty("waiting for book…");
    this.unsubscribeBook = conn.on("book", (b) => {
      if (b.pair === this.settings.pair) {
        this.latest = b;
        this.books++;
        this.frame.request();
      }
    });
    this.subscribe();
  }

  get pair(): string {
    return this.settings.pair;
  }

  private update(patch: Partial<PanelSettings>): void {
    this.settings = { ...this.settings, ...patch };
    this.view.setComposition(this.settings.composition);
    this.model.reset();
    this.latest = null;
    this.view.empty("updating…");
    this.subscribe();
    this.onChange(this.settings);
  }

  private subscribe(): void {
    const s = this.settings;
    this.conn.subscribe({ pair: s.pair, profile: s.profile, depth: s.depth, composition: s.composition, throttleMs: s.throttleMs });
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
    this.meta.textContent = `${b.profile.toLowerCase()} · v${b.v}${this.outOfOrder ? " · ⚠ order" : ""}`;
  }

  stats(): { books: number } {
    return { books: this.books };
  }

  dispose(): void {
    this.unsubscribeBook();
    this.conn.unsubscribe(this.settings.pair);
    this.root.remove();
  }
}
