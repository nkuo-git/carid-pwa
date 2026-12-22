# 版本、上線、簽章

## 版本號

App 標題旁印的是 `0.<外殼>.<網頁>`，例如 0.16.62。

- **外殼**：GitHub Actions「編 APK」的執行編號，等於 `versionCode`，也等於 Release 的 `apk-N`。外殼把 `CaridApp/<N>` 接在 User-Agent 後面，網頁從那裡讀。一般瀏覽器沒有這段，顯示 0。失敗的執行也佔號碼，所以會跳號（沒有 apk-13）。
- **網頁**：`app.js` 的 `WEB_BUILD`。同一個號碼散在 5 個檔案、9 個地方（`?v=` 網址、Service Worker 的快取名稱），用 `node scripts/bump-web.mjs` 一次改好，不要手改。

漏改版號的後果：手機會拿到快取裡的舊檔，新舊混在一起。

## 網頁上線

合併進 `main` → GitHub Pages 自動發佈（一兩分鐘）→ 手機上的 Service Worker 抓到新版後待命 → 跳「有新版本，要更新嗎」→ 使用者按了才換。

`sw.js` 刻意不在安裝時 `skipWaiting()`，因為 Nick 不要自動更新。

退回上一版：`git revert` 後**再加一次網頁版號**，不能把號碼改小。

## 外殼（APK）上線

`android/**` 或 `.github/workflows/android.yml` 的改動進 `main` → Actions「編 APK」→ 自動建立 Release `apk-N`，檔名固定 `carid.apk`。
也可以到 Actions → 編 APK → Run workflow 手動編一版。

App 每小時最多問一次 GitHub 有沒有新的 Release，有就跳一條。按下去由 `AppUpdate.java` 下載，檢查三件事後才交給系統安裝：網址是這個 repo 的 Release、套件名一樣、版號比較大。

推之前先在 PR 看「試編外殼」有沒有過。2026-10-31 有一次直接推 `main` 才發現編不過（執行 13）。

### 新舊外殼相容

網頁一上線，所有舊外殼都會跑到新網頁。目前的分界：

| 外殼 | 開始有的功能 |
| --- | --- |
| 7 | 相簿可以一次選好幾張 |
| 8 | 登入信跳回 App（`carid://login`） |
| 10 | 車訊通知 |
| 11 | App 內更新 |
| 14 | 行車紀錄（背景 GPS） |
| 15 | 錄影（相機、存相簿） |
| 16 | 錄影存成一般 mp4（`videoFinish`） |

## 簽章金鑰

**apk-4 起一直是同一把，永遠不要換。** 別名 `carid`，效期到 2056 年。

- 金鑰庫：GitHub Secret `CARID_KEYSTORE_B64`（`carid.jks` 的 base64）。檔案不在 repo 裡，`.gitignore` 會擋。
- 密碼：GitHub Secret `CARID_KEY_PASS`（金鑰庫和金鑰同一組）。
- 兩個 Secret 存進去後誰都讀不出來，只有 Nick 自己的備份有。舊的金鑰庫檔還留在 Git 歷史裡，有密碼保護，不要為了它改寫歷史。
- SHA-256：`EC:DD:F4:E8:15:9D:CC:6A:25:08:53:A3:73:A6:00:ED:AD:21:10:B3:E8:4A:C7:DF:1C:10:6F:F4:C9:74:DF:FB`
- SHA-1：`ED:82:DC:04:A4:29:26:58:31:CD:1B:B1:9E:2D:95:38:E9:83:6A:8A`

確認某個 APK 是不是同一把：`apksigner verify --print-certs carid.apk`。`keytool -printcert -jarfile` 讀不到，因為只有 v2 簽章。

建置時 workflow 寫出 `android/app/carid-release.jks` 和 `android/key.properties`，`build.gradle` 讀後者來簽。少了任何一個 Secret 就直接失敗，不會改用 debug 簽章，也不會自己產新的金鑰。編完會用 `apksigner` 比對上面的 SHA-256，不一樣就不發行。

自己電腦上要編正式版：把金鑰庫放到 `android/app/carid-release.jks`，再建 `android/key.properties`：

```
storeFile=carid-release.jks
storePassword=（密碼）
keyAlias=carid
keyPassword=（密碼）
```

只是要確定編得過，用 `./gradlew assembleDebug` 就好，不用金鑰。

手機的 Play Protect 每次問要不要掃描，是因為 App 不是從 Play 商店裝的，跟金鑰無關。
