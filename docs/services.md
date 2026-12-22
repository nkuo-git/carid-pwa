# 外部服務

全部都在 Nick 自己的帳號底下。App 執行時沒有用到 Claude 的任何東西。

| 用途 | 服務 | 去哪裡管 |
| --- | --- | --- |
| 網站、APK 發行、排程 | GitHub `nkuo-git/carid-pwa` | repo 的 Actions、Releases、Settings |
| 辨車、登入、雲端紀錄 | Firebase 專案 `beaupower-307a5`（BeauPower） | <https://console.firebase.google.com/project/beaupower-307a5> |
| Gemini 額度 | Google AI Studio | 儲值 <https://aistudio.google.com/billing>，用量 <https://aistudio.google.com/rate-limit>，上限 <https://aistudio.google.com/spend> |
| 車訊寄信 | Google Apps Script，帳號 sl2827.bot@gmail.com | <https://script.google.com>（用那個帳號登入） |
| 地圖底圖 | OpenStreetMap 公開圖磚 | 不用帳號 |

## GitHub Secrets

| 名稱 | 用途 |
| --- | --- |
| `CARID_KEY_PASS` | APK 簽章密碼 |
| `GEMINI_API_KEY` | 車訊產生器用的 Gemini 金鑰（跟辨車那條路是分開的） |
| `CARID_KEYSTORE_B64` | 金鑰庫檔（`carid.jks`）的 base64 |

Secrets 只給 GitHub Actions 用。Codex 的環境不需要放任何一個。

## 辨車：Firebase AI Logic

使用者不用申請金鑰。網頁用 Firebase JS SDK（從 gstatic 動態載入，版號寫在 `app.js` 的 `FIREBASE_SDK`）呼叫 Gemini，由 App Check（reCAPTCHA Enterprise）證明請求來自這個網站。所有人用的都是 Nick 的額度。

- 模型依序試 `gemini-3.5-flash-lite`、`gemini-3.8-flash`（`MODEL_CHAIN`），兩個都失敗才顯示錯誤。寫死版本名稱，不用 `-latest`。
- Firebase 專案裡另一個 Android App `tw.beau.powerapp` 跟這裡無關，不要動。

**額度用完**：帳戶是預付制，餘額 0 時 Google 回 429（訊息是 `Your prepayment credits are depleted`）或 402，App 顯示「預付額度用完了」。同一個帳單帳戶下所有專案會一起停。請 Nick 去儲值，不是程式的問題。

**辨車說「驗證沒過」時的查法**（都不花錢，金鑰用 `app.js` 裡公開的 `apiKey`）：

1. 直接叫 `generativelanguage.googleapis.com/v1beta/models` 應該回 403 `API_KEY_SERVICE_BLOCKED`，代表金鑰限制正常。
2. 不帶 App Check 叫 `firebasevertexai.googleapis.com` 的 `countTokens` 應該回 401，代表有強制檢查。
3. 都正常就是 reCAPTCHA 分數太低或網域沒加。先去 Firebase → App Check 看被拒的比例，考慮調低門檻。

真的通行證只有真手機或正式網站拿得到，localhost 一定會被擋。

## 帳號與雲端紀錄

Firebase Authentication 的 email 連結登入，沒有密碼。資料在 Firestore 的 `users/{uid}` 底下，格式寫在 `account.js` 最上面。

Firestore 要有這段規則（**加進現有規則裡，不要整份取代**）：

```
match /users/{uid}/{document=**} {
  allow read, write: if request.auth != null
    && request.auth.uid == uid
    && request.auth.token.email_verified == true;
}
```

Nick 還沒確認貼過。沒貼的話 App 會顯示「雲端還不讓這個帳號存紀錄」。

- Authentication → Sign-in method 的「電子郵件連結」要打開，沒開會看到 `auth/operation-not-allowed`。
- 免費的 Spark 方案一天只能寄 5 封登入信。

## 車訊寄信

程式在 `scripts/mailer/Code.gs`，手動貼到 Apps Script 部署成網頁應用程式；改 repo 裡的檔案不會自動生效。部署網址寫在 `app.js` 的 `MAILER`。

- 只收 `{to, id}`，自己去網站拿那篇車訊組信，所以只寄得出車訊。
- 限制：同一個信箱一小時 5 封，一天 60 封。
- 部署設定：執行身分「我」，存取權「**所有人**」。設錯的話手機會說「沒寄出去」，打開 `/exec` 網址會看到「無法開啟這個檔案」。
- 改了程式要「管理部署作業 → 編輯 → 新版本」，網址才會維持同一個。開新的部署會換網址。
- 瀏覽器同時登入好幾個 Google 帳號時授權頁會壞掉，用無痕視窗只登那一個帳號。
- 檢查：打開 `/exec` 網址看到一行有 `hello` 的 JSON 就是好的。

## 車訊排程

`.github/workflows/news.yml`，台北週三汽車介紹（`lux`）、週六新車快訊（`new`）、週日汽車原理（`how`），表定 06:10，07:30 補跑。

- 事實只來自 RSS 和維基百科，Gemini 只負責挑和改寫；連結、來源、照片由程式帶回，不經過 AI。Nick 要真的新聞，這條不能破。照片只用 Wikimedia Commons 有自由授權的，或新聞來源自己附的。
- GitHub 的排程常常晚好幾個小時才跑，這是正常的。
- **補發**：Actions → 車訊 → Run workflow，填種類和日期（日期填那一格的那天，例如 2026-12-16）。
- **試抓來源**：同一個畫面勾 `probe`，不寫文章也不花額度。改 `FEEDS` 或 `TOPICS` 後先跑這個。
- 題目各 40 個，照順序用；到 2026-12-20 用了 `lux` 11 個、`how` 13 個。用完要補 `scripts/news.mjs` 的 `TOPICS`。
- 本機測試不花額度：`node scripts/news.mjs --kind lux --mock 檔案.json`（會連維基百科，會改 `news/`，測完還原）。
