// 網頁換版：版號散在好幾個檔案，漏改一個手機就會拿到新舊混在一起的檔案，所以一律用這支改。
//
//   node scripts/bump-web.mjs           全部加一號
//   node scripts/bump-web.mjs --check   只檢查每個地方是不是同一號（不改檔）

import { readFile, writeFile } from "node:fs/promises";

const ROOT = new URL("../", import.meta.url);
// [檔案, 樣式, 應該出現幾次]；樣式的第一組是前面的字，第二組是版號
const SPOTS = [
  ["app.js", /(const WEB_BUILD = )(\d+)/g, 1],
  ["app.js", /(\.\/trip\.js\?v=)(\d+)/g, 1],
  ["trip.js", /(\.\/tripcam\.js\?v=)(\d+)/g, 1],
  ["sw.js", /(const CACHE = "carid-v)(\d+)/g, 1],
  ["sw.js", /(const V = ")(\d+)/g, 1],
  ["index.html", /(\.\/(?:styles\.css|app\.js)\?v=)(\d+)/g, 2],
  ["mc.html", /(\.\/(?:mc\.css|mc\.js)\?v=)(\d+)/g, 2],
];

const files = new Map();
for (const [name] of SPOTS) if (!files.has(name)) files.set(name, await readFile(new URL(name, ROOT), "utf8"));

const found = [];
for (const [name, re, times] of SPOTS) {
  const hits = [...files.get(name).matchAll(re)];
  if (hits.length !== times) {
    console.error(`${name}：${re} 應該有 ${times} 處，找到 ${hits.length} 處。版號的寫法改過的話，這支也要一起改。`);
    process.exit(1);
  }
  for (const h of hits) found.push({ name, text: h[0], n: Number(h[2]) });
}

const numbers = [...new Set(found.map((f) => f.n))];
if (numbers.length > 1) {
  console.error("版號不一致：");
  for (const f of found) console.error(`  ${f.name}  ${f.text}`);
  process.exit(1);
}

const now = numbers[0];
if (process.argv.includes("--check")) {
  console.log(`網頁版號一致：${now}（${found.length} 處）`);
} else {
  const next = now + 1;
  for (const [name, re] of SPOTS) files.set(name, files.get(name).replace(re, `$1${next}`));
  for (const [name, text] of files) await writeFile(new URL(name, ROOT), text);
  console.log(`網頁版號 ${now} → ${next}（${found.length} 處）`);
}
