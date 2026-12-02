// Entry point: connection, header, panels.

import { Connection, ConnState, browserSocket, gatewayUrl } from "./connection.js";
import { el } from "./dom.js";
import { rtt } from "./format.js";
import { Panel } from "./panel.js";
import { DEFAULT_SETTINGS, MAX_PANELS, PanelSettings, Settings, load, safeStorage, save } from "./settings.js";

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
  private readonly panels = new Map<string, Panel>();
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
    const pairInput = el("input", { type: "text", placeholder: "add pair, e.g. AUDUSD", maxlength: 7, size: 12 });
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
        const pair = /([A-Z]{6})/.exec(e.message)?.[1];
        const p = pair ? this.panels.get(pair) : undefined;
        if (p) {
          p.showError(e.message);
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
    const pair = raw.replace("/", "").trim().toUpperCase();
    if (!/^[A-Z]{6}$/.test(pair)) {
      this.message(`'${raw}' isn't a currency pair`);
      return;
    }
    if (this.panels.has(pair)) {
      return;
    }
    if (this.panels.size >= MAX_PANELS) {
      this.message(`at most ${MAX_PANELS} panels`);
      return;
    }
    const base = DEFAULT_SETTINGS.panels[0];
    const ps: PanelSettings = { pair, profile: base?.profile ?? "EFFECTIVE", depth: 10, composition: true, throttleMs: 100 };
    this.settings.panels.push(ps);
    this.mount(ps);
    this.persist();
  }

  private mount(ps: PanelSettings): void {
    const panel = new Panel(
      ps,
      this.conn,
      this.settings.sweepSizes,
      (updated) => {
        this.settings.panels = this.settings.panels.map((p) => (p.pair === updated.pair ? updated : p));
        this.persist();
      },
      () => this.remove(ps.pair),
    );
    this.panels.set(ps.pair, panel);
    this.grid.appendChild(panel.root);
  }

  private remove(pair: string): void {
    this.panels.get(pair)?.dispose();
    this.panels.delete(pair);
    this.settings.panels = this.settings.panels.filter((p) => p.pair !== pair);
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

