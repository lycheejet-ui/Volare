# VOLARE_ARCHITECTURE.md
# Volare 系统架构文档

> **版本**: 1.1.0 (Phase 1 — 2026-11-26)
> 反映 Phase 1 品牌重构（`com.volare.ime`）、权限收敛（`allowBackup=false`、移除短信/通讯录/相机/麦克风/无障碍/安装权限）及模块裁剪（已移除语音、OCR、手写、离线翻译、字幕、多语言与插件市场打包与 UI 入口）。

---

## 一、高层架构

```mermaid
flowchart TD
    subgraph UI["UI 层 (Jetpack Compose)"]
        KB["KeyboardLayout.kt\n主键盘 UI"]
        CB["CandidateBar\n候选词栏"]
        MB["MenuBar / ToolbarButtonItem\n工具栏"]
        EMO["EmojiKeyboardLayout\nEmoji 键盘"]
        CLIP["ClipboardHistory\n剪贴板历史"]
    end

    subgraph SVC["服务层"]
        IME["XimeInputMethodService.kt\n(Android InputMethodService)"]
        ROUTER["ImeKeyRouter.kt\n按键路由与手势处理"]
        EN_INPUT["EnglishLiteralInput.kt\n英文直接输入"]
        PAUSE["OmissionPause.kt\n自适应暂停检测"]
    end

    subgraph DECODE["解码层"]
        RIME["RimeEngine.kt\nJNI → librime"]
        QUEUE["InputCommandQueue.kt\nFIFO 协程队列"]
        NGRAM["NgramFusionEngine.kt\nN-gram 重排"]
        LEARN["PersonalLearningData.kt\n个人学习数据"]
    end

    subgraph NATIVE["Native 层 (C++ / JNI)"]
        LIBRIME["librime\n(ximeiorg fork)"]
        CYLM["CyLM (cylm_jni)\n本地语言模型\n默认禁用"]
        T9DEC["t9_joint_decoder.h\nT9/全拼/双拼联合解码"]
        CAND["candidate_policy.cc\n候选策略"]
        SNAPPY["snappy\n压缩库"]
        OCT["librime-octagram\n八元语法"]
        PRED["librime-predict\n预测"]
    end

    subgraph AI["AI 层 (Phase 2)"]
        DS["DeepSeek API\ndeepseek-flash\n默认关闭"]
        TOUCH["TouchStats.kt\n触点概率模型\n(Phase 2 接入)"]
    end

    subgraph ASSETS["Rime 资产 (待替换)"]
        SCHEMA["rime schema\n当前: rime-wubi\n目标: 小鹤双拼官方"]
    end

    KB -->|按键事件| ROUTER
    ROUTER --> IME
    ROUTER --> PAUSE
    IME --> QUEUE
    QUEUE --> RIME
    RIME --> LIBRIME
    LIBRIME --> T9DEC
    LIBRIME --> CAND
    LIBRIME --> OCT
    LIBRIME --> PRED
    LIBRIME --> SCHEMA
    CAND --> NGRAM
    NGRAM --> LEARN
    NGRAM --> CB
    EN_INPUT --> CB
    TOUCH -.->|Phase 2| QUEUE
    DS -.->|Phase 2 异步重排| CB
    CYLM -.->|默认禁用| NGRAM
```

---

## 二、输入流水线（详细）

```mermaid
sequenceDiagram
    participant U as 用户
    participant KB as KeyButton (Compose)
    participant TS as TouchStats
    participant ROUTER as ImeKeyRouter
    participant QUEUE as InputCommandQueue
    participant RIME as RimeEngine (JNI)
    participant LIB as librime (Native)
    participant NGRAM as NgramFusionEngine
    participant CB as CandidateBar

    U->>KB: 点击按键
    KB->>TS: 记录触点坐标（xy, 时间戳）
    KB->>ROUTER: KeyEvent(keyCode, label)
    ROUTER->>ROUTER: OmissionPause 检测 (180-450ms)
    ROUTER->>QUEUE: enqueue(RimeCommand)
    QUEUE->>RIME: processKey() [rimeLock]
    RIME->>LIB: Rime C++ API
    LIB->>LIB: t9_joint_decoder 解码
    LIB->>LIB: candidate_policy 排序
    LIB-->>RIME: Candidates[]
    RIME-->>QUEUE: CandidateState
    QUEUE-->>NGRAM: 候选列表
    NGRAM->>NGRAM: N-gram 融合重排
    NGRAM->>NGRAM: PersonalLearning 加权
    NGRAM-->>CB: 最终候选列表
    CB-->>U: 显示候选词
    Note over DS,CB: Phase 2: DeepSeek 异步重排（不阻塞上方流程）
```

---

## 三、关键文件索引

| 职责 | 文件路径 |
|---|---|
| **IME 入口** | `app/src/main/java/.../service/XimeInputMethodService.kt` |
| **按键路由** | `app/src/main/java/.../service/ImeKeyRouter.kt` |
| **RIME 桥接** | `app/src/main/java/.../rime/RimeEngine.kt` |
| **输入命令队列** | `app/src/main/java/.../rime/InputCommandQueue.kt` |
| **自适应暂停** | `app/src/main/java/.../service/OmissionPause.kt` |
| **英文输入** | `app/src/main/java/.../service/EnglishLiteralInput.kt` |
| **小鹤映射** | `app/src/main/java/.../settings/DoublePinyinScheme.kt` |
| **模糊音纠错** | `app/src/main/java/.../settings/SpellingPatches.kt` |
| **键盘主 UI** | `app/src/main/java/.../ui/keyboard/KeyboardLayout.kt` |
| **键盘几何** | `app/src/main/java/.../ui/keyboard/KeyboardGeometry.kt` |
| **按键外观** | `app/src/main/java/.../ui/keyboard/KeyVisualPolicy.kt` |
| **空格键** | `app/src/main/java/.../ui/keyboard/SpaceKeyButton.kt` |
| **N-gram 融合** | `app/src/main/java/.../association/NgramFusionEngine.kt` |
| **触点统计** | `app/src/main/java/.../stats/TouchStats.kt` |
| **词库管理** | `app/src/main/java/.../settings/PersonalDictManager.kt` |
| **主题系统** | `app/src/main/java/.../ui/theme/VisualStyle.kt` |
| **JNI 解码器** | `app/src/main/jni/cyime_rime/t9_joint_decoder.h` |

---

## 四、子模块依赖图

```mermaid
graph TD
    LIBRIME["librime\n(ximeiorg/librime)"] --> SNAPPY["snappy\n(google/snappy)"]
    LIBRIME --> OCT["librime-octagram\n(lotem)"]
    LIBRIME --> PRED["librime-predict\n(rime)"]
    LIBRIME --> LUA["librime-lua\n(hchunhui)"]
    LUA --> LUADEPS["librime-lua-deps\n(thirdparty branch)"]
    ASSETS["assets/rime\n(kingzcheung/rime-wubi)"] -.->|需替换| FLYPY["小鹤双拼\n(rime/rime-double-pinyin)"]

    style LUA fill:#ff9999,color:#000
    style LUADEPS fill:#ff9999,color:#000
    style ASSETS fill:#ffcc99,color:#000
    style FLYPY fill:#99ff99,color:#000
```

> 🔴 红色 = Phase 1 移除
> 🟠 橙色 = Phase 1 替换
> 🟢 绿色 = Phase 1 目标

---

## 五、安全与隐私架构

```mermaid
flowchart LR
    subgraph PRIVACY["隐私控制"]
        INC["IncognitoState\n隐私模式"]
    end
    INC -->|关闭| RIME_LEARN["Rime 学习\n（禁用）"]
    INC -->|关闭| CYLM_LEARN["CyLM 学习\n（禁用）"]
    INC -->|关闭| ASSOC["PersonalLearning\n（禁用）"]
    INC -->|关闭| CLIP_HIST["剪贴板历史\n（禁用）"]
    INC -->|关闭| DS_API["DeepSeek API\n（禁用）"]

    subgraph APIKEY["API Key 安全"]
        ENC_PREF["EncryptedSharedPreferences"]
    end
    DS_API -.->|Phase 2| ENC_PREF
```

---

*最后更新: 2026-11-25 by Antigravity*
