// Entry point: connection, header, panels.

import { Connection, ConnState, browserSocket, gatewayUrl } from "./connection.js";
import { el } from "./dom.js";
import { rtt } from "./format.js";
import { ForwardsPanel } from "./forwardsPanel.js";
import { Panel } from "./panel.js";
import {
  MAX_PANELS,
  PanelSettings,
  Settings,
  forwardsGrid,
  ladder,
  load,
  panelKey,
  parsePanelSpec,
  safeStorage,
  save,
} from "./settings.js";

type AnyPanel = Panel | ForwardsPanel;

const TOKEN_KEY = "turing-md.token";

/** Token from "#token=..." (then removed from the address bar) or the session. */
function takeToken(): string | null {
  const m = /(?:^|[#&])token=([^&]+)/.exec(location.hash);
  if (m && m[1]) {
    const t = decodeURIComponent(m[1]);
    try {
      sessionStorage.setItem(TOKEN_KEY, t);
    } catch {
      // not remembered, fine
    }
    history.replaceState(null, "", location.pathname + location.search);
    return t;
  }
  try {
    return sessionStorage.getItem(TOKEN_KEY);
  } catch {
    return null;
  }
}

class App {
  private readonly storage = safeStorage();
  private settings: Settings = load(this.storage);
  private readonly conn: Connection;
  /** by panelKey: "EURUSD", "EURUSD.1M", "EURUSD:fwd" */
  private readonly panels = new Map<string, AnyPanel>();
  private readonly grid = el("main", { class: "grid" });
  private readonly stateEl = el("span", { class: "conn down", text: "offline" });
  private readonly userEl = el("span", { class: "user" });
  private readonly rttEl = el("span", { class: "rtt" });
  private readonly msgEl = el("div", { class: "message hidden" });
  private readonly statusEl = el("span", { class: "status" });

  constructor(root: HTMLElement) {
    this.conn = new Connection({
      url: gatewayUrl(location),
      token: takeToken(),
      socketFactory: browserSocket,
    });
    const pairInput = el("input", { type: "text", placeholder: "add: AUDUSD, EURUSD 3M, EURUSD fwd", maxlength: 16, size: 24 });
    pairInput.addEventListener("keydown", (ev) => {
      if (ev.key === "Enter") {
        this.addPanel(pairInput.value);
        pairInput.value = "";
      }
    });
    const header = el(
      "header",
      { class: "top" },
      el("h1", {}, "Turing ", el("span", { text: "MD" })),
      this.stateEl,
      this.rttEl,
      this.statusEl,
      el("div", { class: "spacer" }),
      pairInput,
      this.userEl,
    );
    root.append(header, this.msgEl, this.grid);

    this.conn.on("state", (s) => this.onState(s));
    this.conn.on("rtt", (ms) => {
      this.rttEl.textContent = rtt(ms);
    });
    this.conn.on("authenticated", (a) => {
      this.userEl.textContent = a.user;
      this.message(null);
    });
    this.conn.on("status", (s) => {
      this.statusEl.textContent = `${s.books} books · ${s.clients} clients${s.gaps ? ` · ${s.gaps} gaps` : ""}`;
    });
    this.conn.on("error", (e) => {
      if (e.code === "NOT_ENTITLED" || e.code === "LIMIT") {
        // the gateway names the pair, not the panel: tell every panel of that pair
        const pair = /([A-Z]{6})/.exec(e.message)?.[1];
        const hit = [...this.panels.values()].filter((p) => p.pair === pair);
        if (hit.length > 0) {
          for (const p of hit) {
            p.showError(e.message);
          }
          return;
        }
      }
      this.message(`${e.code.replace("_", " ").toLowerCase()}: ${e.message}`);
    });
    this.conn.on("closed", (c) => {
      if (c.code === 1008) {
        this.message(`disconnected: ${c.reason || "policy"} - open the view with a fresh #token=…`);
      }
    });

    for (const p of this.settings.panels) {
      this.mount(p);
    }
    this.conn.start();
  }

  private onState(s: ConnState): void {
    this.stateEl.className = `conn ${s}`;
    this.stateEl.textContent = s === "live" ? "live" : s === "down" ? "reconnecting" : s;
    if (s !== "live") {
      this.rttEl.textContent = "";
    }
  }

  private addPanel(raw: string): void {
    const spec = parsePanelSpec(raw);
    if (!spec) {
      this.message(`'${raw}' isn't a pair, a pair and tenor ("EURUSD 3M") or a grid ("EURUSD fwd")`);
      return;
    }
    if (this.panels.has(panelKey(spec))) {
      return;
    }
    if (this.panels.size >= MAX_PANELS) {
      this.message(`at most ${MAX_PANELS} panels`);
      return;
    }
    const ps: PanelSettings = spec.kind === "forwards" ? forwardsGrid(spec.pair) : ladder(spec.pair, spec.tenor);
    this.settings.panels.push(ps);
    this.mount(ps);
    this.persist();
  }

  private mount(ps: PanelSettings): void {
    // a ladder that changes tenor changes key; follow it so remove / persist find the right one
    let slot = panelKey(ps);
    const onChange = (updated: PanelSettings): void => {
      const next = panelKey(updated);
      this.settings.panels = this.settings.panels.map((p) => (panelKey(p) === slot ? updated : p));
      const self = this.panels.get(slot);
      if (self && next !== slot) {
        this.panels.delete(slot);
        this.panels.set(next, self);
      }
      slot = next;
      this.persist();
    };
    const onRemove = (): void => this.remove(slot);
    const panel: AnyPanel = ps.kind === "forwards"
      ? new ForwardsPanel(ps, this.conn, onChange, onRemove)
      : new Panel(ps, this.conn, this.settings.sweepSizes, onChange, onRemove);
    this.panels.set(slot, panel);
    this.grid.appendChild(panel.root);
  }

  private remove(slot: string): void {
    this.panels.get(slot)?.dispose();
    this.panels.delete(slot);
    this.settings.panels = this.settings.panels.filter((p) => panelKey(p) !== slot);
    this.persist();
  }

  private persist(): void {
    save(this.storage, this.settings);
  }

  private message(text: string | null): void {
    this.msgEl.textContent = text ?? "";
    this.msgEl.classList.toggle("hidden", text === null);
  }
}

const root = document.getElementById("app");
if (root) {
  new App(root);
  document.title = `Turing MD · ${[...document.querySelectorAll(".panel h2")].map((h) => h.textContent).join(" ")}`;
} else {
  console.error("no #app element");
}

