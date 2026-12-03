import { rmSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
for (const d of ["dist", "build"]) {
  rmSync(join(root, d), { recursive: true, force: true });
}
