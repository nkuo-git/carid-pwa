# 架構

```
Android App（android/，很薄的 WebView）
  └─ 載入 https://nkuo-git.github.io/carid-pwa/
       ├─ index.html + styles.css
       │    ├─ app.js       辨車、紀錄、車訊、登入畫面、設定、更新
       │    ├─ account.js   登入與雲端同步（要用才載）
       │    ├─ trip.js      行車紀錄
       │    └─ tripcam.js   行車錄影（要用才載）
       ├─ mc.html + mc.css + mc.js   麥塊（獨立的一頁）
       ├─ login.html        登入信的中繼頁
       └─ sw.js             離線快取、換版
news/          車訊內容，由 Actions 產生，不要手改
scripts/       news.mjs 車訊產生器、mailer/Code.gs 寄信、bump-web.mjs 換版
tests/         smoke.mjs 基本檢查
firebase.json  沒在用（早期 Firebase Hosting 的設定）
```

## 畫面與網址

底部分頁：汽車、行車紀錄、麥塊。汽車上面再分辨車、紀錄、車訊。新的大功能就在底部多一格，跟車有關的放進汽車裡。

`#car`、`#history`、`#history/<id>`、`#news`、`#news/<id>`、`#login`、`#trip`、`#trip/<id>`、`#settings`，全部由 `app.js` 的 `route()` 處理。
底部分頁在 `index.html` 和 `mc.html` 各寫了一份，要改就兩邊一起改。

## 資料存在哪

| 位置 | 內容 |
| --- | --- |
| IndexedDB `carid` / `history` | 辨車紀錄，最多 300 筆。新格式照片在 `photos` 陣列，很舊的紀錄只有 `photo`，讀的時候用 `recPhotos()` |
| IndexedDB `carid-trip` / `trips` | 行車紀錄，最多 200 趟 |
| localStorage `carid.*` | 設定、置頂的車訊、寄過的信箱、同步進度 |
| localStorage `mc.*` | 麥塊作品 |
| Firestore `users/{uid}/…` | 登入後的雲端備份：`history`、`photos`、`trips` |
| App 私有檔案 | 記到一半的行車紀錄、錄到一半的影片（App 被關掉還救得回來） |

同步的原則：畫面永遠讀手機裡的資料，雲端只是備份。每筆有 `owner`（誰的）和 `dirty`（還沒傳）。刪除會在雲端留 `del` 標記，別支手機才知道要跟著刪。登出只是藏起來，不刪資料。

手機裡可能還有舊的改車遊戲存檔（localStorage `carid.tune`）。遊戲已搬到 [beau-car-game](https://github.com/nkuo-git/beau-car-game)，這個鍵不要刪，Nick 沒確認搬過去了沒。

## 外殼與網頁怎麼溝通

網頁叫外殼：`window.CaridApp.*`，全部定義在 `MainActivity.java` 的 `Bridge`。

| 功能 | 方法 |
| --- | --- |
| 登入 | `ready`、`openMail` |
| 車訊通知 | `newsNotify`、`setNewsNotify`、`newsSeen` |
| 更新 | `installUpdate` |
| 行車紀錄 | `tripStart`、`tripPause`、`tripResume`、`tripStop`、`tripState`、`tripPoints`、`tripPending`、`tripPendingClear`、`openLocationSettings` |
| 錄影 | `videoBegin`、`videoChunk`、`videoFinish`（舊的 `videoEnd` 還留著）、`videoOpen`、`videoShare`、`keepScreenOn`、`setFullscreen` |

外殼叫網頁：`window.caridLink`、`caridNotifyChanged`、`caridUpdateProgress`、`caridTrip`、`caridVideoSaved`。

外殼的其他檔案：`TripService`（前景服務，背景記 GPS）、`NewsCheck` 和 `NewsJobService`（大約每小時看一次有沒有新車訊，沒有推播伺服器）、`AppUpdate`、`CamSaver`、`Mp4Fix`。

## 辨車

最多 5 張照片放同一個請求（單張縮到 1600px，多張時每張 1280px）。要改辨識內容就改 `app.js` 的 `PROMPT`，欄位對應在結果畫面的 `row(...)`。多張時 `promptFor(n)` 會用字串取代的方式換掉開頭，改 `PROMPT` 的字句時要確認那幾段還對得上。提示詞要求不讀車牌、不描述人。

## 登入

App 裡寄的信 → Firebase 的網址 → `login.html?via=app` → `carid://login` 跳回 App → `window.caridLink()` 完成登入。網頁版（`via=web`）直接回網頁。
第一次登入會設一組隨機密碼，防止別人先用同一個 email 註冊。

## 行車紀錄

- 三種模式 `MODES`，十一種面板 `GAUGES`。數字、賽車、簡潔是 HTML，其他是 SVG。
- 風格面板（科幻、復古、數位、霓虹、真空管、夜光）會讓整個記錄畫面換色：`body.tgs` 加 `data-gstyle`，顏色用 `--tg-*` 變數。
- GPS 一秒一筆，畫面用 `requestAnimationFrame` 慢慢追過去，指針才不會用跳的。Nick 特別要求過，不要拿掉。
- 記錄中整頁鎖住不能捲；手機打橫是兩欄；「只看時速」把錶放到最大。
- 按結束一定先問：存起來、捨棄、繼續記。
- 地圖是自己用 canvas 畫 OpenStreetMap 圖磚，沒有用地圖套件。沒網路就只畫線。
- 夜光面板下面兩個小錶：左邊平均時速，右邊 GPS 訊號。

## 行車錄影

相機畫面和疊圖每一格都畫在一張 canvas，用 `MediaRecorder` 錄那張 canvas。每秒一段用 base64 交給外殼寫檔。

- **canvas 上不能畫地圖圖磚**，會被跨網域汙染，整支錄不了，所以影片上的小地圖只有路線。
- 錄到一半轉手機：先存這一段，換方向再錄下一段，因為一支影片中途不能換尺寸。
- `MediaRecorder` 錄出來的是分段 mp4，相簿只認得前幾秒。`Mp4Fix.java` 在存進相簿前重組成一般 mp4，只搬資料不重新壓縮。它只用 `java.io`，可以在電腦上單獨測。
- manifest 宣告了 CAMERA 權限，所以連辨車叫相機 App 拍照也要先問權限，否則 Android 會擋。

## 麥塊

自己用 2D canvas 做正投影，沒有用 three.js。四個一定會踩的坑，程式不會報錯，只有看圖才知道：

1. 指向鏡頭的向量是 `[sin(yaw)·cos(pitch), sin(pitch), cos(yaw)·cos(pitch)]`，面的法線跟它的點積大於 0 才看得到。
2. 一定要由遠到近畫，不然新方塊會被地板蓋掉。
3. 尺和按鈕浮在畫布上，`fitView` 四邊要留白。留白用參數傳，因為同一個 `draw()` 也拿去畫小圖示。
4. `setPointerCapture` 會吃掉其他按鈕的點擊，只有 `e.target === canvas` 時才抓。

點到哪一面，是另外畫一張每面顏色都不同的隱藏圖，再讀那一點的顏色。

## Service Worker

- 導覽請求和 `news/` 先連網，沒網路才用快取；其他檔案先用快取，背景更新。
- 這些一律不快取：Google API、reCAPTCHA、GitHub API、Apps Script、`login.html`。加新的外部服務時記得想一下要不要加進這份名單。
