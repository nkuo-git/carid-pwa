// 基本檢查：用假手機把每個分頁打開一次，確定沒有壞掉。
// 外面的網路（Google 字型、Firebase、GitHub、地圖）全部擋掉，所以結果不受網路影響，也不會花到 Gemini 額度。
//
//   cd tests && npm install && npx playwright install chromium && npm test
//   已經有 Chrome 的話可以跳過下載：CHROME_CHANNEL=chrome npm test
//
// 這裡測不到、一定要拿真手機試的：辨車（App Check）、登入信、GPS 背景記錄、錄影存相簿、App 內更新、通知。

import { createServer } from "node:http";
import { readFile } from "node:fs/promises";
import { extname, join, normalize } from "node:path";
import { fileURLToPath } from "node:url";
import { chromium } from "playwright";

const ROOT = fileURLToPath(new URL("../", import.meta.url));
const TYPES = {
  ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".json": "application/json",
  ".webmanifest": "application/manifest+json", ".png": "image/png",
};

const server = createServer(async (req, res) => {
  let path = decodeURIComponent(new URL(req.url, "http://x").pathname);
  if (path.endsWith("/")) path += "index.html";
  const file = normalize(join(ROOT, path));
  try {
    if (!file.startsWith(ROOT)) throw new Error("outside");
    const body = await readFile(file);
    res.writeHead(200, { "Content-Type": TYPES[extname(file)] || "application/octet-stream" }).end(body);
  } catch {
    res.writeHead(404).end();
  }
});
await new Promise((ok) => server.listen(0, "127.0.0.1", ok));
const BASE = `http://127.0.0.1:${server.address().port}/`;

const build = /const WEB_BUILD = (\d+)/.exec(await readFile(join(ROOT, "app.js"), "utf8"))[1];
const news = JSON.parse(await readFile(join(ROOT, "news/index.json"), "utf8"));

let failed = 0;
function check(name, ok, extra = "") {
  console.log(`${ok ? "✓" : "✗"} ${name}${ok || !extra ? "" : "：" + extra}`);
  if (!ok) failed++;
}

// CHROME_CHANNEL=chrome：用電腦上已經裝好的 Chrome，不用另外下載（GitHub Actions 就是這樣跑）
const browser = await chromium.launch({ channel: process.env.CHROME_CHANNEL || undefined });
const context = await browser.newContext({
  viewport: { width: 390, height: 844 },
  hasTouch: true,
  isMobile: true,
  locale: "zh-TW",
  timezoneId: "Asia/Taipei",
  // 不帶 CaridApp/<版號>：當作一般瀏覽器，行車紀錄才會走 navigator.geolocation
  permissions: ["geolocation"],
  geolocation: { latitude: 25.08, longitude: 121.57, accuracy: 5 },
  serviceWorkers: "block",
});
await context.route((url) => url.hostname !== "127.0.0.1", (r) => r.abort());

const page = await context.newPage();
const errors = [];
page.on("pageerror", (e) => errors.push(e.message));
const visible = (id) => page.locator("#" + id).isVisible();
const go = async (hash) => {
  await page.evaluate((h) => { location.hash = h; }, hash);
  await page.waitForTimeout(150);
};

try {
  await page.goto(BASE);
  check("辨車打得開", await visible("screenCapture"));
  check("標題旁的版本號", (await page.textContent("#brandVer")) === `0.0.${build}`, await page.textContent("#brandVer"));

  await go("history");
  check("紀錄打得開", await visible("screenHistory"));

  await go("login");
  check("登入頁打得開", (await visible("screenLogin")) && (await visible("loginEmail")));

  await go("news");
  await page.locator("#newsBody a[href^='#news/']").first().waitFor();
  check("車訊清單有文章", (await page.locator("#newsBody a[href^='#news/']").count()) > 0);

  const newest = news.items[0];
  await go("news/" + newest.id);
  check("最新一篇車訊打得開", (await page.textContent("#articleBody")).includes(newest.title), newest.id);
  await page.click("#pinTop");
  check("置頂存得進手機", (await page.evaluate(() => localStorage.getItem("carid.newsPins") || "")).includes(newest.id));

  await go("trip");
  check("行車紀錄打得開", (await visible("screenTrip")) && (await visible("tripStart")));
  await page.click("#tripStart");
  for (let i = 1; i <= 6; i++) {
    await context.setGeolocation({ latitude: 25.08 + i * 0.0002, longitude: 121.57, accuracy: 5 });
    await page.waitForTimeout(700);
  }
  check("開始記錄後可以按結束", await visible("tripStop"));
  await page.click("#tripStop");
  await page.locator("#tripEndKeep").waitFor();
  await page.click("#tripEndKeep");
  await page.waitForTimeout(500);
  const trips = await page.evaluate(() => new Promise((ok, no) => {
    const q = indexedDB.open("carid-trip", 1);
    q.onerror = () => no(q.error);
    q.onsuccess = () => {
      const all = q.result.transaction("trips").objectStore("trips").getAll();
      all.onsuccess = () => ok(all.result.map((t) => ({ dist: t.dist, points: (t.points || t.pts || []).length })));
    };
  }));
  check("存下一趟，而且有距離", trips.length === 1 && trips[0].dist > 50, JSON.stringify(trips));

  await page.goto(BASE + "mc.html");
  await page.waitForTimeout(300);
  check("麥塊打得開、版本號一樣", (await page.textContent("#brandVer")) === `0.0.${build}`);

  check("沒有程式錯誤", errors.length === 0, errors.join(" | "));
} catch (e) {
  check("跑完全部步驟", false, e.message);
} finally {
  await browser.close();
  server.close();
}

console.log(failed ? `\n${failed} 項沒過` : "\n全部通過");
process.exit(failed ? 1 : 0);
