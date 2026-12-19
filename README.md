<h1 align="center">Volare</h1>

<p align="center">
  <a href="README.en.md">English</a> · <a href="README.zh-TW.md">繁體中文</a>
</p>

**Volare** 是一款面向个人使用的 Android 输入法，基于 [Rime](https://rime.im/)（librime）引擎，fork 自 [CyIME](https://github.com/Cyletix/CyIME)（其本身基于 [Xime](https://github.com/ximeiorg/Xime) 开发）。

它把功能收敛到最常用的三种输入模式——**小鹤双拼、全拼、英文**，共用同一套标准 QWERTY 26 键布局；同时围绕**本地个人化学习**做了大量工作：所有输入学习、触点适应、语言资产与错误记忆都只保存在本机，不联网、不上传。

> 当前源码版本：`3.9.6`（versionCode `10645`）　安装标识：`com.volare.ime`　ABI：`arm64-v8a`　最低系统：Android 9.0（API 28）

## 特点

- **小鹤双拼优先**：内置标准小鹤声韵映射，针对双拼输入做了完整的纠错与排序链路——物理邻键、漏键（含裸声母漏键）、多键、颠倒纠错，结合触控概率模型与左侧上下文 bigram 评分；纠错候选不会覆盖 Rime 的首选，也不会自动上屏。
- **全拼与英文同样完整**：全拼使用雾凇拼音词库与整句解码；英文支持单词补全、句首自动大写、自动空格、邮箱后缀与中英混输，并内置大小写敏感词库（输入 `workbuddy` → `WorkBuddy`、`nodejs` → `Node.js`、`wifi` → `Wi-Fi`）。
- **本地个人化学习**：个人输入学习、触点模型（隐形热区）、个人语言档案、个人语言资产（个人词汇 / 短语前缀）、纠错案例库、个人错误记忆（PEM）全部在本机完成，使用 AES-256-GCM 加密存储。
- **隐私优先**：没有账号、没有云端，输入内容不会离开设备；密码框、`IME_FLAG_NO_PERSONALIZED_LEARNING` 与剪贴板搜索状态下自动停止学习；学习数据可随时暂停、导出或清空。
- **克制的外观与手感**：八套主题（静雪墨蓝、雾灰蛋黄、珊瑚深海、和风青橘、松针暖纸、无刻素墨、冰蓝豆沙、胭脂藕荷）、玻璃效果、按键音效与振动反馈。

## 截图

<table align="center">
  <tr>
    <td align="center"><img src="docs/theme-screenshots/3.0.9/keyboard-hhkb-snow.png" width="220"><br>静雪墨蓝（默认主题）</td>
    <td align="center"><img src="docs/theme-screenshots/3.0.9/keyboard-coral-deepsea-dark.png" width="220"><br>珊瑚深海（深色）</td>
    <td align="center"><img src="docs/theme-screenshots/3.0.9/keyboard-pine-paper.png" width="220"><br>松针暖纸</td>
  </tr>
</table>

## 功能

**输入方案与语言**

- **小鹤双拼**：标准小鹤双拼方案，26 键 QWERTY 布局，支持双拼纠错（邻键、漏键、多键、颠倒）与长句逐键选词。
- **全拼**：雾凇拼音词库与整句解码，支持候选扩展、拼音纠错、模糊音。
- **英文**：单词补全、句首自动大写、自动空格、邮箱后缀；大小写敏感词库覆盖常见品牌、技术名词与标准名称（如 `GitHub`、`macOS`、`eSIM`、`RISC-V`、`LaTeX` 等）。
- **中英混输**：无需频繁切换语言即可连续输入。
- 仅保留小鹤双拼、全拼、英文三种内置方案，界面与设置围绕它们精简；仍支持导入外部 Rime 方案包。

**智能与本地学习**

- **智能联想**：基础联想（单次联想）与智能标点（根据句末语气推荐问号、感叹号）。
- **个人输入学习**：默认在本地持续记录（可随时暂停或停用），提供学习开关、采集控制与记录管理。
- **个人语言档案**：按本机输入历史统计并归档个人用词与语言习惯。
- **个人语言资产**：个人词汇、个人短语前缀、语言习惯建议，以及本地资产的导入与导出。
- **纠错案例库**：记录并回顾「删后改码 / 改选」等纠错序列。
- **个人错误记忆（PEM）**：对重复出现的个人输入错误形成记忆，先以影子模式评估，再以「个人纠错」候选轻量提示，不替换 Rime 首选、不自动上屏。
- **触点模型**：根据个人真实触控落点自适应调整隐形热区，可查看触点分布可视化并随时重置为默认。
- **VIR 研究采集**：候选曝光与个人输入学习事件的本地采集（默认开启，上限 5,000 条），支持一键导出 ZIP 到本地，不删除本机记录。
- **输入统计**：打字统计趋势、个人输入学习统计与语言档案统计。

**键盘与交互**

- 标准 QWERTY 26 键，三种输入模式共用同一布局。
- 双击空格输入中文句号 `。` / 英文 `. `；空格键左右滑动移动光标；删除键向左滑动按字 / 词 / 句分段删除；长按删除键连续删除；上拉展开跨页候选。
- 键盘高度、尺寸与位置、底部留白校准、数字键盘、符号页、预编辑显示、候选样式与候选栏按钮、按键提示与气泡、键盘顶部 / 底部样式均可调整。
- 首次启动时若 Volare 不是系统默认输入法，会显示引导页，一步步完成「启用输入法 → 选择输入法」。

**外观与反馈**

- 八套主题：静雪墨蓝（默认）、雾灰蛋黄、珊瑚深海、和风青橘、松针暖纸、无刻素墨、冰蓝豆沙、胭脂藕荷；深浅色可跟随系统、始终浅色或始终深色。
- 玻璃效果、视觉样式、按键字号与角标提示、按键音效与振动反馈。

**剪贴板与数据管理**

- 剪贴板面板：历史记录、固定、搜索、分组，短信验证码在候选栏自动提取提示；密码框与剪贴板搜索状态下不写入记录。
- 本地备份与恢复、Google 拼音词库导入、数据版本与迁移状态查看。
- 其他设置：性能与省电、输入效率图鉴、界面语言。

## 下载与安装

目前本仓库**不发布预编译安装包**，请从源码构建（见下方「构建」）。构建产物位于：

```
app/build/outputs/apk/debug/Volare-<版本>-debug-arm64-v8a.apk
app/build/outputs/apk/release/Volare-<版本>-arm64-v8a.apk
```

安装后：

1. 在系统设置中启用 **Volare**（`设置 › 语言与输入法 › 管理输入法`）。
2. 打开任意输入框，切换到 Volare；如果尚未设为默认输入法，应用内会显示引导页。
3. 后续版本覆盖安装即可，学习数据保留在本机。

> 覆盖更新要求签名一致：本仓库默认的 Release 构建在缺少 `app/keystore.properties` 时使用本机 Android Debug 证书签名，正式分发请自行配置签名。

## 构建

需要 JDK 17、Android SDK 与 NDK `29.0.14206865`。

```bash
# 克隆项目（含子模块）
git clone --recursive https://github.com/lycheejet-ui/Volare.git
cd Volare

# 已克隆过则初始化子模块
git submodule update --init --recursive

# 调试包 / 发布包（仅 arm64-v8a）
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease -PallowDebugSignedRelease=true
```

测试：

```bash
# 定向单元测试
./gradlew :app:testDebugUnitTest --tests "com.kingzcheung.xime.*" --offline --console=plain

# 全量 JVM 回归（本机需要 3 GB 测试堆）
./gradlew :app:testDebugUnitTest --offline -I /tmp/volare-test-heap.init.gradle
```

也可使用仓库根目录的 `run_tests.sh`（设置 `VOLARE_OFFLINE=1` 后运行 `./run_tests.sh unit`）。

技术栈：Kotlin · Jetpack Compose · Material 3 · librime（JNI / C++）· OpenCC · Room · kotlinx.serialization

> 源码 namespace 与内部包名沿用 `com.kingzcheung.xime`（历史原因），安装身份与对外名称为 `com.volare.ime` / Volare。

## 隐私

- Volare 不包含任何云端账号或联网同步功能，输入内容、学习记录与语言档案只保存在本机。
- 密码框、`IME_FLAG_NO_PERSONALIZED_LEARNING`、剪贴板搜索等敏感场景下自动停止学习与记录。
- 学习数据使用 AES-256-GCM 加密存储，可在「个人数据智能」中随时暂停、导出、清空或重置。

## 更多

- [CHANGELOG.md](CHANGELOG.md)：各版本用户可见变化与验证记录。
- [AGENT_HANDOFF.md](AGENT_HANDOFF.md)：工程状态、验证证据与交接说明（面向开发者）。
- [VOLARE_PERSONAL_INTELLIGENCE_SPEC.md](VOLARE_PERSONAL_INTELLIGENCE_SPEC.md)：个人数据智能架构与隐私边界。
- [CONTRIBUTING.md](CONTRIBUTING.md)：贡献流程。
- [SECURITY.md](SECURITY.md)：安全问题反馈方式。

## 鸣谢

Volare 建立在前人工作的基础上：

| 项目 | 作者 | 说明 | 许可证 |
| --- | --- | --- | --- |
| [Xime](https://github.com/ximeiorg/Xime) | Kingz Cheung | 输入法基础工程 | GPL-3.0 |
| [CyIME](https://github.com/Cyletix/CyIME) | Cyletix | Volare 直接 fork 自 CyIME | GPL-3.0 |
| [librime](https://github.com/rime/librime) | 佛振（lotem）及 Rime 社区 | Rime 输入引擎 | BSD-3-Clause |
| [雾凇拼音](https://github.com/iDvel/rime-ice) | iDvel（Dvel） | 全拼 / 小鹤双拼词库与方案 | GPL-3.0 |
| [OpenCC](https://github.com/BYVoid/OpenCC) | BYVoid（Carbo Kuo） | 简繁转换 | Apache-2.0 |
| [ChaiPUA 字体](https://github.com/tansongchen/input) | 谭淞宸（tansongchen） | 扩展区字符显示 | 未标明 |

完整第三方组件、词库与数据来源清单见 [`app/src/main/assets/NOTICE.txt`](app/src/main/assets/NOTICE.txt) 与 [`THIRD_PARTY_LICENSES_FINAL.md`](THIRD_PARTY_LICENSES_FINAL.md)；应用内也可在「设置 › 关于 › 鸣谢」与「开源许可证」查看。

## 许可证

[GPLv3](LICENSE)。Volare 基于 [CyIME](https://github.com/Cyletix/CyIME) 与 [Xime](https://github.com/ximeiorg/Xime)（GPL-3.0）开发，源文件中原有的版权声明照常保留。第三方组件、词库与数据按各自的许可证分发，见上方鸣谢与 `app/src/main/assets/NOTICE.txt`。
