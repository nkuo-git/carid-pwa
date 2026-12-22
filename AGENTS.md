# 大便龍的萬能軟體：給 Codex 的工作說明

Nick 的 Android App。外殼是很薄的 WebView，畫面全部是這個 repo 根目錄的網頁，放在 GitHub Pages。
2026-12 以前由 Claude 維護，之後由 Codex 接手。這份檔案加上 `docs/` 就是全部的交接，沒有其他隱藏的文件。

- 網站：<https://nkuo-git.github.io/carid-pwa/>（`main` 的根目錄，沒有 build 步驟）
- 最新 APK（網址永遠不變）：<https://github.com/nkuo-git/carid-pwa/releases/latest/download/carid.apk>
- 目前版本：0.17.62（APK 17、網頁 62）

動手前先看相關的那一份：

| 要做的事 | 先看 |
| --- | --- |
| 改任何功能 | [docs/architecture.md](docs/architecture.md)：每個功能在哪、資料存哪、踩過的坑 |
| 上線、換版、編 APK、簽章 | [docs/release.md](docs/release.md) |
| Firebase、Gemini、寄信、GitHub Secrets | [docs/services.md](docs/services.md) |
| 接下來做什麼 | [docs/backlog.md](docs/backlog.md) |

## 跟 Nick 合作的規矩

這些是 Nick 親口訂的，不是建議。

1. **用台灣的繁體中文回覆。** 先講結果和他要按哪裡，少講術語。
2. **改介面要先給他看圖，他說好才寫進 App。** 版面、顏色、按鈕、文字都算。用什麼做圖都可以（HTML 做的假畫面截圖就行）。例外兩種：不改外觀的修 bug，以及他已經講得很具體的指令（例如「把改車的 TAB 完全拿掉」），這兩種直接做。
3. **App 不可以自己更新。** 有新版只跳一條橫幅，他按了才換。外殼和網頁同時有新版時也只跳一條。
4. **回報版本一律寫 0.x.y**（0.APK 編號.網頁編號，例如 0.16.62），跟 App 標題旁印的一樣。
5. **這週用量超過 70% 就停下所有工作，問他要不要繼續。** 你看不到用量的話，收到任何用量警告就當作超過。
6. 畫面上不要出現 AI 引擎的名字，不要「判斷依據」那種說明；辨識結果就是一張表。
7. 風格：深色儀表板、橘色主色 `#FF6A1F`。App 名字一律是「大便龍的萬能軟體」，不是舊名「辨車軟體」。
8. 他偶爾會傳一長串 `cccccb…`，那是 YubiKey 誤觸，不用理。

## 絕對不要做

- **不要換簽章金鑰，不要改套件名 `com.nkuo.carid`。** 換了手機就裝不上新版，只能移除重裝，紀錄全部不見。
- **這個 repo 是公開的。** 密碼、Gemini 金鑰、金鑰庫檔、使用者的 email 都不能 commit。`app.js` 裡的 Firebase 設定、reCAPTCHA key ID、Apps Script 網址是公開值，留著沒關係。
- **不要放 Mojang 的圖檔**（麥塊的材質全是程式畫的），也不要放沒有授權的照片。
- **不要整份覆蓋 Firestore 規則。** 那個 Firebase 專案跟 Nick 的另一個 App 共用，只能加自己那一段。
- 使用者手機裡的 localStorage 鍵名、IndexedDB 結構不要隨便改名；真的要改就寫搬資料的程式。
- 不要為了省事關掉或跳過測試。

## 改完一定要做

```bash
node scripts/bump-web.mjs            # 動到任何網頁檔（html、css、js）就加一號，一次改好 9 個地方
node scripts/bump-web.mjs --check    # 確認版號一致
cd tests && npm install && npx playwright install --with-deps chromium && npm test
```

Codex 雲端環境預設在工作時不能上網，所以測試工具要在環境的 setup script 先裝好（不用任何 Secret）：

```bash
cd tests && npm install && npx playwright install --with-deps chromium
```

裝不起來就開 PR，讓 GitHub Actions 的「檢查」跑。

- 只改文件、`scripts/`、`news/`、`android/` 不用加網頁版號。
- 推到 GitHub 後，Actions 的「檢查」會再跑一次；動到 `android/**` 的 PR 會另外試編一次 APK（不發行）。
- 畫面有改就在 390×844 和橫的 844×390 都截圖看過。很多錯只有看圖才抓得到。
- 有些東西只有真手機測得到（辨車、登入信、背景 GPS、錄影存相簿、App 內更新、通知）。沒在手機上試過就照實說「還沒在手機上試」，並告訴 Nick 怎麼試。

## 上線方式

- **網頁**：合併進 `main` 就上線，一兩分鐘後 App 裡會跳「有新版本」。
- **外殼**：`android/**` 或 `.github/workflows/android.yml` 的改動一進 `main`，就會自動編 APK 並發行，所有人的 App 都會看到更新。所以不要為了整理檔案去動 `android/`。推完要去看 Actions 有沒有編成功。
- 新網頁會跑在舊外殼上：呼叫 `CaridApp` 的新功能前先檢查 `typeof CaridApp.xxx === "function"`，沒有就請使用者更新 App。

## 程式風格

- 純 HTML、CSS、ES modules，沒有框架、沒有打包工具。不要引進。
- 註解和給人看的文字用繁體中文，註解寫「為什麼」。
- commit 訊息用中文寫使用者看得懂的改變，例如「行車錄影：關掉錄影後回到行車紀錄主頁」。
- `.md` 檔不要出現連續兩個左大括號，也不要出現左大括號接百分號：GitHub Pages 會當成範本語法，整個網站會發佈失敗。

改了架構、規矩或外部服務，就順手更新這份和 `docs/`。
