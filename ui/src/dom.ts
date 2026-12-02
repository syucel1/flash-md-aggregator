// Minimal DOM helpers; no framework, the UI is a few panels redrawn at most every 20 ms.

type Attrs = Record<string, string | number | boolean | undefined | null>;
type Child = Node | string | null | undefined | false;

export function el<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  attrs: Attrs = {},
  ...children: Child[]
): HTMLElementTagNameMap[K] {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === undefined || v === null || v === false) {
      continue;
    }
    if (k === "class") {
      e.className = String(v);
    } else if (k === "text") {
      e.textContent = String(v);
    } else if (v === true) {
      e.setAttribute(k, "");
    } else {
      e.setAttribute(k, String(v));
    }
  }
  append(e, children);
  return e;
}

export function append(parent: Node, children: Child[]): void {
  for (const c of children) {
    if (c === null || c === undefined || c === false) {
      continue;
    }
    parent.appendChild(typeof c === "string" ? document.createTextNode(c) : c);
  }
}

export function clear(e: Element): void {
  while (e.firstChild) {
    e.removeChild(e.firstChild);
  }
}

export function select<T extends string>(
  options: readonly T[],
  value: T,
  onChange: (v: T) => void,
  label?: (v: T) => string,
): HTMLSelectElement {
  const s = el("select");
  for (const o of options) {
    const opt = el("option", { value: o, text: label ? label(o) : o });
    if (o === value) {
      opt.selected = true;
    }
    s.appendChild(opt);
  }
  s.addEventListener("change", () => onChange(s.value as T));
  return s;
}

/** Coalesces redraw requests into one per animation frame. */
export class FrameScheduler {
  private pending = false;

  constructor(private readonly draw: () => void) {}

  request(): void {
    if (this.pending) {
      return;
    }
    this.pending = true;
    requestAnimationFrame(() => {
      this.pending = false;
      this.draw();
    });
  }
}
