// Tiny typed event emitter; enough for a handful of panels listening to one connection.

export type Listener<T> = (value: T) => void;

export class Emitter<Events extends Record<string, unknown>> {
  private listeners: { [K in keyof Events]?: Set<Listener<Events[K]>> } = {};

  on<K extends keyof Events>(event: K, fn: Listener<Events[K]>): () => void {
    let set = this.listeners[event];
    if (!set) {
      set = new Set();
      this.listeners[event] = set;
    }
    set.add(fn);
    return () => {
      set?.delete(fn);
    };
  }

  emit<K extends keyof Events>(event: K, value: Events[K]): void {
    const set = this.listeners[event];
    if (!set) {
      return;
    }
    for (const fn of [...set]) {
      try {
        fn(value);
      } catch (e) {
        console.error(`listener for ${String(event)} failed`, e);
      }
    }
  }

  count<K extends keyof Events>(event: K): number {
    return this.listeners[event]?.size ?? 0;
  }
}
