<h1 align="center">Volare</h1>

<p align="center">
  <a href="README.md">简体中文</a> · <a href="README.en.md">English</a>
</p>

**Volare** 是一款面向個人使用的 Android 輸入法，基於 [Rime](https://rime.im/)（librime）引擎，fork 自 [CyIME](https://github.com/Cyletix/CyIME)（其本身基於 [Xime](https://github.com/ximeiorg/Xime) 開發）。

它把功能收斂到最常用的三種輸入模式——**小鶴雙拼、全拼、英文**，共用同一套標準 QWERTY 26 鍵佈局；同時圍繞**本機個人化學習**做了大量工作：所有輸入學習、觸點適應、語言資產與錯誤記憶都只保存在本機，不聯網、不上傳。

> 目前原始碼版本：`3.9.6`（versionCode `10645`）　安裝識別：`com.volare.ime`　ABI：`arm64-v8a`　最低系統：Android 9.0（API 28）

## 特點

- **小鶴雙拼優先**：內建標準小鶴聲韻映射，針對雙拼輸入做了完整的糾錯與排序鏈路——實體鄰鍵、漏鍵（含裸聲母漏鍵）、多鍵、顛倒糾錯，結合觸控機率模型與左側上下文 bigram 評分；糾錯候選不會覆蓋 Rime 的首選，也不會自動上屏。
- **全拼與英文同樣完整**：全拼使用霧凇拼音詞庫與整句解碼；英文支援單字補全、句首自動大寫、自動空格、郵箱後綴與中英混輸，並內建大小寫敏感詞庫（輸入 `workbuddy` → `WorkBuddy`、`nodejs` → `Node.js`、`wifi` → `Wi-Fi`）。
- **本機個人化學習**：個人輸入學習、觸點模型（隱形熱區）、個人語言檔案、個人語言資產（個人詞彙／短語前綴）、糾錯案例庫、個人錯誤記憶（PEM）全部在本機完成，使用 AES-256-GCM 加密儲存。
- **隱私優先**：沒有帳號、沒有雲端，輸入內容不會離開裝置；密碼框、`IME_FLAG_NO_PERSONALIZED_LEARNING` 與剪貼簿搜尋狀態下自動停止學習；學習資料可隨時暫停、匯出或清空。
- **克制的外觀與手感**：八套主題（靜雪墨藍、霧灰蛋黃、珊瑚深海、和風青橘、松針暖紙、無刻素墨、冰藍豆沙、胭脂藕荷）、玻璃效果、按鍵音效與震動回饋。

## 截圖

<table align="center">
  <tr>
    <td align="center"><img src="docs/theme-screenshots/3.0.9/keyboard-hhkb-snow.png" width="220"><br>靜雪墨藍（預設主題）</td>
    <td align="center"><img src="docs/theme-screenshots/3.0.9/keyboard-coral-deepsea-dark.png" width="220"><br>珊瑚深海（深色）</td>
    <td align="center"><img src="docs/theme-screenshots/3.0.9/keyboard-pine-paper.png" width="220"><br>松針暖紙</td>
  </tr>
</table>

## 功能

**輸入方案與語言**

- **小鶴雙拼**：標準小鶴雙拼方案，26 鍵 QWERTY 佈局，支援雙拼糾錯（鄰鍵、漏鍵、多鍵、顛倒）與長句逐鍵選詞。
- **全拼**：霧凇拼音詞庫與整句解碼，支援候選擴展、拼音糾錯、模糊音。
- **英文**：單字補全、句首自動大寫、自動空格、郵箱後綴；大小寫敏感詞庫覆蓋常見品牌、技術名詞與標準名稱（如 `GitHub`、`macOS`、`eSIM`、`RISC-V`、`LaTeX` 等）。
- **中英混輸**：無需頻繁切換語言即可連續輸入。
- 僅保留小鶴雙拼、全拼、英文三種內建方案，介面與設定圍繞它們精簡；仍支援匯入外部 Rime 方案包。

**智慧與本機學習**

- **智慧聯想**：基礎聯想（單次聯想）與智慧標點（依句末語氣推薦問號、驚嘆號）。
- **個人輸入學習**：預設在本機持續記錄（可隨時暫停或停用），提供學習開關、擷取控制與記錄管理。
- **個人語言檔案**：依本機輸入歷史統計並歸檔個人用詞與語言習慣。
- **個人語言資產**：個人詞彙、個人短語前綴、語言習慣建議，以及本機資產的匯入與匯出。
- **糾錯案例庫**：記錄並回顧「刪後改碼／改選」等糾錯序列。
- **個人錯誤記憶（PEM）**：對重複出現的個人輸入錯誤形成記憶，先以影子模式評估，再以「個人糾錯」候選輕量提示，不替換 Rime 首選、不自動上屏。
- **觸點模型**：依個人真實觸控落點自適應調整隱形熱區，可檢視觸點分佈視覺化並隨時重設為預設。
- **VIR 研究採集**：候選曝光與個人輸入學習事件的本機採集（預設開啟，上限 5,000 條），支援一鍵匯出 ZIP 到本機，不刪除本機記錄。
- **輸入統計**：打字統計趨勢、個人輸入學習統計與語言檔案統計。

**鍵盤與互動**

- 標準 QWERTY 26 鍵，三種輸入模式共用同一佈局。
- 雙擊空格輸入中文句號 `。`／英文 `. `；空格鍵左右滑動移動游標；刪除鍵向左滑動按字／詞／句分段刪除；長按刪除鍵連續刪除；上拉展開跨頁候選。
- 鍵盤高度、尺寸與位置、底部留白校準、數字鍵盤、符號頁、預編輯顯示、候選樣式與候選欄按鈕、按鍵提示與氣泡、鍵盤頂部／底部樣式均可調整。
- 首次啟動時若 Volare 不是系統預設輸入法，會顯示引導頁，一步步完成「啟用輸入法 → 選擇輸入法」。

**外觀與回饋**

- 八套主題：靜雪墨藍（預設）、霧灰蛋黃、珊瑚深海、和風青橘、松針暖紙、無刻素墨、冰藍豆沙、胭脂藕荷；深淺色可跟隨系統、始終淺色或始終深色。
- 玻璃效果、視覺樣式、按鍵字號與角標提示、按鍵音效與震動回饋。

**剪貼簿與資料管理**

- 剪貼簿面板：歷史記錄、固定、搜尋、分組，簡訊驗證碼在候選欄自動擷取提示；密碼框與剪貼簿搜尋狀態下不寫入記錄。
- 本機備份與還原、Google 拼音詞庫匯入、資料版本與遷移狀態檢視。
- 其他設定：效能與省電、輸入效率圖鑑、介面語言。

## 下載與安裝

目前本倉庫**不發佈預編譯安裝包**，請從原始碼建置（見下方「建置」）。建置產物位於：

```
app/build/outputs/apk/debug/Volare-<版本>-debug-arm64-v8a.apk
app/build/outputs/apk/release/Volare-<版本>-arm64-v8a.apk
```

安裝後：

1. 在系統設定中啟用 **Volare**（`設定 › 語言與輸入法 › 管理輸入法`）。
2. 開啟任意輸入框，切換到 Volare；如果尚未設為預設輸入法，應用內會顯示引導頁。
3. 後續版本覆蓋安裝即可，學習資料保留在本機。

> 覆蓋更新要求簽章一致：本倉庫預設的 Release 建置在缺少 `app/keystore.properties` 時使用本機 Android Debug 憑證簽章，正式發佈請自行設定簽章。

## 建置

需要 JDK 17、Android SDK 與 NDK `29.0.14206865`。

```bash
# 複製專案（含子模組）
git clone --recursive https://github.com/lycheejet-ui/Volare.git
cd Volare

# 已複製過則初始化子模組
git submodule update --init --recursive

# 除錯包／發佈包（僅 arm64-v8a）
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease -PallowDebugSignedRelease=true
```

測試：

```bash
# 定向單元測試
./gradlew :app:testDebugUnitTest --tests "com.kingzcheung.xime.*" --offline --console=plain

# 全量 JVM 回歸（本機需要 3 GB 測試堆）
./gradlew :app:testDebugUnitTest --offline -I /tmp/volare-test-heap.init.gradle
```

也可使用倉庫根目錄的 `run_tests.sh`（設定 `VOLARE_OFFLINE=1` 後執行 `./run_tests.sh unit`）。

技術棧：Kotlin · Jetpack Compose · Material 3 · librime（JNI／C++）· OpenCC · Room · kotlinx.serialization

> 原始碼 namespace 與內部套件名沿用 `com.kingzcheung.xime`（歷史原因），安裝識別與對外名稱為 `com.volare.ime`／Volare。

## 隱私

- Volare 不包含任何雲端帳號或聯網同步功能，輸入內容、學習記錄與語言檔案只保存在本機。
- 密碼框、`IME_FLAG_NO_PERSONALIZED_LEARNING`、剪貼簿搜尋等敏感場景下自動停止學習與記錄。
- 學習資料使用 AES-256-GCM 加密儲存，可在「個人資料智慧」中隨時暫停、匯出、清空或重設。

## 更多

- [CHANGELOG.md](CHANGELOG.md)：各版本使用者可見變化與驗證記錄。
- [AGENT_HANDOFF.md](AGENT_HANDOFF.md)：工程狀態、驗證證據與交接說明（面向開發者）。
- [VOLARE_PERSONAL_INTELLIGENCE_SPEC.md](VOLARE_PERSONAL_INTELLIGENCE_SPEC.md)：個人資料智慧架構與隱私邊界。
- [CONTRIBUTING.md](CONTRIBUTING.md)：貢獻流程。
- [SECURITY.md](SECURITY.md)：安全問題回報方式。

## 鳴謝

Volare 建立在前人工作的基礎上：

| 專案 | 作者 | 說明 | 授權 |
| --- | --- | --- | --- |
| [Xime](https://github.com/ximeiorg/Xime) | Kingz Cheung | 輸入法基礎工程 | GPL-3.0 |
| [CyIME](https://github.com/Cyletix/CyIME) | Cyletix | Volare 直接 fork 自 CyIME | GPL-3.0 |
| [librime](https://github.com/rime/librime) | 佛振（lotem）及 Rime 社群 | Rime 輸入引擎 | BSD-3-Clause |
| [霧凇拼音](https://github.com/iDvel/rime-ice) | iDvel（Dvel） | 全拼／小鶴雙拼詞庫與方案 | GPL-3.0 |
| [OpenCC](https://github.com/BYVoid/OpenCC) | BYVoid（Carbo Kuo） | 簡繁轉換 | Apache-2.0 |
| [ChaiPUA 字型](https://github.com/tansongchen/input) | 譚淞宸（tansongchen） | 擴充區字元顯示 | 未標明 |

完整第三方元件、詞庫與資料來源清單見 [`app/src/main/assets/NOTICE.txt`](app/src/main/assets/NOTICE.txt) 與 [`THIRD_PARTY_LICENSES_FINAL.md`](THIRD_PARTY_LICENSES_FINAL.md)；應用內也可在「設定 › 關於 › 鳴謝」與「開源授權」檢視。

## 授權

[GPLv3](LICENSE)。Volare 基於 [CyIME](https://github.com/Cyletix/CyIME) 與 [Xime](https://github.com/ximeiorg/Xime)（GPL-3.0）開發，原始碼檔案中原有的著作權聲明照常保留。第三方元件、詞庫與資料依各自的授權分發，見上方鳴謝與 `app/src/main/assets/NOTICE.txt`。
