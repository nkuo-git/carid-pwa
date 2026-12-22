# 大便龍的萬能軟體

Android App，三個分頁：

- **汽車**：拍照辨識車款（辨車）、辨識過的紀錄、每週三六日出刊的車訊
- **行車紀錄**：腳踏車、開車、跑步的 GPS 時速、路線、速度曲線，可以錄影並把時速疊在影片上
- **麥塊**：自己擺方塊的建築設計，會算材料

## 安裝

用 Android 手機打開 <https://github.com/nkuo-git/carid-pwa/releases/latest/download/carid.apk>，下載後安裝。
第一次要允許「安裝不明來源的應用程式」。之後有新版，App 上面會跳一條，按了就在 App 裡更新。

網頁版在 <https://nkuo-git.github.io/carid-pwa/>，功能一樣，但背景記錄、錄影存相簿、通知只有 App 有。

## 在電腦上看

```bash
npx http-server -p 8080 .
# 開 http://localhost:8080
```

沒有 build 步驟。辨車在 localhost 會被 App Check 擋下來，這是正常的。

## 維護

- [AGENTS.md](AGENTS.md)：工作規矩、改完要做什麼
- [docs/architecture.md](docs/architecture.md)：架構、資料格式、踩過的坑
- [docs/release.md](docs/release.md)：版本、上線、APK 簽章
- [docs/services.md](docs/services.md)：Firebase、Gemini、寄信、Secrets
- [docs/backlog.md](docs/backlog.md)：還沒做完的事
