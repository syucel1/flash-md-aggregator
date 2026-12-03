// Smoke check against a running gateway, using the UI's own connection and ladder code (built
// into dist/js) with Node's WebSocket:
//
//   npm run build && node scripts/smoke.mjs ws://localhost:8080/ws EURUSD [token]
//
// Prints the top of the ladder for each book received for ~5 seconds, exits 1 if none arrived.
import { Connection, browserSocket } from "../dist/js/connection.js";
import { LadderModel } from "../dist/js/ladder.js";

const [url = "ws://localhost:8080/ws", pair = "EURUSD", token = null] = process.argv.slice(2);
const seconds = Number(process.env.SMOKE_SECONDS ?? 5);

const conn = new Connection({ url, token, socketFactory: browserSocket });
const model = new LadderModel();
let books = 0;

conn.on("state", (s) => console.log(`[state] ${s}`));
conn.on("authenticated", (a) => console.log(`[auth] ${a.user} profiles=${a.profiles.join(",")} depth<=${a.maxDepth}`));
conn.on("subscribed", (s) => console.log(`[sub] ${s.pair} ${s.profile} depth=${s.depth} every ${s.throttleMs}ms`));
conn.on("error", (e) => console.log(`[error] ${e.code}: ${e.message}`));
conn.on("rtt", (ms) => console.log(`[rtt] ${ms} ms`));
conn.on("book", (b) => {
  books++;
  const st = model.apply(b);
  const bid = st.bids[0];
  const ask = st.asks[0];
  console.log(
    `[book] ${b.pair} v${b.v} ${bid ? `${bid.qty / 1e6}m @ ${bid.px}` : "-"} / ${ask ? `${ask.px} x ${ask.qty / 1e6}m` : "-"}` +
      ` spread ${st.spread ?? "-"} sources ${st.sourceShare.map((s) => s.source).join(",") || "-"}`,
  );
});

conn.subscribe({ pair, depth: 5, composition: true, throttleMs: 250 });
conn.start();
setTimeout(() => {
  conn.stop();
  console.log(`${books} books in ${seconds}s`);
  process.exit(books > 0 ? 0 : 1);
}, seconds * 1000);
