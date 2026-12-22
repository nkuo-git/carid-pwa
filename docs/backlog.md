# 還沒做完的事（2026-12-22 交接時）

## 等 Nick

1. **簽章金鑰移出 repo**（[PR #1](https://github.com/nkuo-git/carid-pwa/pull/1)）：要先有 Secret `CARID_KEYSTORE_B64` 才能合併。沒有就合併的話，下一次編 APK 會直接失敗，不會發出簽錯的版本。合併會自動編一版新的 APK，編完看指紋檢查那一步有沒有過。
2. **Firestore 規則**：還沒確認貼過（內容在 [services.md](services.md)）。沒貼的話登入後的雲端備份不能用。
3. **Gemini 額度**：辨車用的預付額度 2026-09-25 用完過，之後沒確認有沒有儲值。車訊用的金鑰到 12 月都還能用。

## 已知問題

- **車訊偶爾缺一篇**：2026-12-16（週三）沒有出刊。`gemini-flash-latest` 忙線三次後換 `gemini-flash-lite-latest`，它回的不是合法 JSON，程式就放棄了，補跑那班也一樣。可以改 `scripts/news.mjs` 的 `gemini()`：JSON 解析失敗時同一個模型再試一次。那篇可以手動補：種類 `lux`、日期 `2026-12-16`。
- **`android/.gradle/` 被 commit 進來了**，是沒用的快取。但一動 `android/` 就會發新 APK，所以等下次要改外殼時再順手刪。
- Actions 有 Node.js 20 停用的警告，`actions/checkout`、`setup-node`、`setup-java`、`upload-artifact` 之後要換新的大版號。

## 做好了，但沒聽到 Nick 說在手機上試過

- 錄影存相簿的長度（0.16.62 的修正）
- 在真的路上記一趟、錄一段
- email 登入、換手機把紀錄拿回來
- 車訊置頂、車訊通知、App 內更新

已確認可以用的：多張照片辨車、車訊直接寄信。

## 提過、Nick 還沒決定

- 一般記錄畫面也把 Android 狀態列藏起來。外殼已經有 `setFullscreen`，錄影畫面就在用。
- 麥塊讓使用者匯入自己的材質包，檔案只留在手機裡。
