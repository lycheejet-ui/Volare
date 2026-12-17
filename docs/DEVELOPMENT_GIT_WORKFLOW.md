# Volare 本地 Git 开发工作流规范 (`DEVELOPMENT_GIT_WORKFLOW.md`)

> 本文档面向 `/Users/JethroLai/Downloads/volāre/volare-dev` 本地 Git 仓库，用于规范后续功能开发、Bug 修复、AI 辅助改动、版本回退与 APK 备份管理。所有开发默认仅在本地仓库进行。

---

## 1. 仓库位置与目录说明

- **Git 仓库根目录（实际路径）**：`/Users/JethroLai/agy-test/volāre/volare-dev`（`/Users/JethroLai/Downloads/volāre` 为指向 `/Users/JethroLai/agy-test/volāre` 的软链接，两条路径等价）。
- **上层工作目录 `/Users/JethroLai/agy-test/volāre`**：**不纳入 Git 版本管理**，用于存放参考工程（`CyIME-main`、`YuyanIme-master` 等）、历史归档（`archive_v1/`）、压缩包、提示词文档以及已构建 APK 的归档备份（如 `../apk-backups/v1.4.1/`、`../apk-backups/v3.7.6/`）。
- **APK 备份规范**：每次发布稳定版本或重大重构前，将对应 Debug / Release APK 备份至 `../apk-backups/vX.Y.Z/`（不得覆盖历史备份目录）。
- **本地研究目录**：`research/volare-intelligence/` 为离线研究工程，独立于 APK 构建；原始个人档案与私有实验产物已被其 `.gitignore` 排除，不得提交。
- **受保护子模块**：`app/src/main/assets/rime`、`app/src/main/jni/librime*`、`snappy` 等 submodule 构建后出现的 `m` 标记必须保持原样，禁止 `git add`。

---

## 2. 分支体系

| 分支类型 | 命名格式 | 用途与约束 |
|---|---|---|
| 主分支 | `main` | 代表已通过构建与测试验证的当前稳定版本。**禁止在 `main` 上直接进行大规模实验性开发或未验证的批量修改**。 |
| 版本基线分支 | `volare-v1.3`、`volare-v1.4`、`volare-v1.6` | 对应重要大版本的开发/交付轨迹，与里程碑标签配合留档。 |
| 新功能开发 | `feature/<name>` | 例：`feature/clipboard-otp`、`feature/contacts-phonetic` |
| Bug 修复 | `fix/<name>` | 例：`fix/double-pinyin`、`fix/clipboard-crash` |
| 代码重构 | `refactor/<name>` | 例：`refactor/keyboard-ui` |
| 清理瘦身 | `cleanup/<name>` | 例：`cleanup/remove-glide` |

> 说明：仅针对极简文案或单文档小修，可直接在当前功能分支（或临时短分支）完成单次提交，不必建立复杂分支层级。

---

## 3. 版本标签与基线管理

- 使用附注标签（`git tag -a vX.Y.Z -m "..."`）标记每一个经过验证的稳定版本（如 `v1.4.1`、`v1.6.0`、`v3.7.6`），并与上层 `../apk-backups/vX.Y.Z/` 备份目录严格一一对应。
- **未通过编译或测试的版本，严禁打稳定标签，严禁快进或合并入 `main`。**
- **3.6.0–3.7.5 说明**：这些版本在交付时只保留了工作区改动与 `CHANGELOG.md` 记录，未单独提交；它们的改动与 3.7.6 一起在 `release(volare): 3.7.6 ...` 发布提交中入库，3.7.6 起每个发布版本均应有对应提交与 `vX.Y.Z` 标签。
- **发布提交顺序**：代码/资源/测试提交 → 文档/CHANGELOG/Handoff/发布报告提交 → 在最终提交上打附注标签 `vX.Y.Z` → 核对 `git status`（仅允许受保护子模块的 `m` 标记）。

---

## 4. Commit 提交规范

采用清晰的英文前缀 + 简明祈使句描述：

| 前缀 | 适用场景 | 示例 |
|---|---|---|
| `feat:` | 新增用户可见功能或核心能力 | `feat: add SMS User Consent OTP extraction` |
| `fix:` | 修复 Bug 或异常处理问题 | `fix: resolve double-pinyin decoding issue` |
| `refactor:` | 重构内部实现（不改变外部功能） | `refactor: extract shared Rime candidate state` |
| `perf:` | 性能优化（须基于实测结果） | `perf: reduce keyboard recomposition` |
| `cleanup:` | 删除无用代码、依赖或历史资源 | `cleanup: remove legacy glide input module` |
| `ui:` | 界面布局、主题或交互细节调整 | `ui: align candidate expand chevron styling` |
| `build:` | Gradle、CMake、签名或构建脚本变更 | `build: bump versionCode to 10600` |
| `docs:` | 文档、审计报告与规范更新 | `docs: add local git workflow guide` |
| `test:` | 补充或修复单元测试 / 仪器测试 | `test: add TransientOtpStore 120s TTL unit tests` |

**原则**：每个 commit 只完成一个清晰的逻辑改动，禁止将无关修改与大规模清理混在同一个提交中。

---

## 5. 每次开发（含让 AI 修改）的标准流程

### 5.1 开始修改前

```bash
git status
git branch --show-current
git log --oneline -5
```

1. 确认当前分支、工作区干净（仅允许后述 submodule `applyCyimeSourcePatches` 产生的 `m` 标记）。
2. 确认当前所基于的稳定版本或标签（例如 `v1.6.0` / `main`）。
3. 为独立开发或高风险任务从稳定基线切出新分支，或先创建一个保护点提交：
   ```bash
   git switch -c feature/my-task main
   ```

### 5.2 修改完成后提交前

```bash
git diff
git status --short
```

1. 检查实际变更范围，确认没有误改无关源码、签名配置或敏感文件。
2. 运行对应模块构建与测试（如 `:app:assembleDebug`、`:app:testDebugUnitTest`）。
3. **显式指定文件暂存**（禁止无差别执行 `git add .` 或把 submodule 指针暂存进提交），核对暂存区后再提交：
   ```bash
   git add <explicit_paths>
   git diff --staged --stat
   git commit -m "fix: describe exact change"
   ```

### 5.3 验证通过后合入 `main`

确认所有构建与回归验证通过后，再快进合入 `main` 并打标签、备份 APK：

```bash
git switch main
git merge --ff-only feature/my-task
git tag -a vX.Y.Z -m "Volare X.Y.Z stable release"
```

---

## 6. AI 协作约定

1. **一任务一分支**：让 AI 开始新需求或批量清理前，明确要求其基于稳定 `main` 新建分支或在开始前保存保护点 commit。
2. **删功能先留保护点**：执行模块删除或大规模重构前，先保留可回退提交及 APK 备份。
3. **禁止危险清理指令**：不得让 AI 未经许可执行破坏性丢弃历史/工作区的指令。
4. **先看 `git diff` 再验收**：提交前核查文件数量、Gradle 依赖、Manifest 权限及 `.gitignore` 规则是否被意外篡改。

---

## 7. 常用查看与回退命令

| 命令 | 使用场景 |
|---|---|
| `git log --oneline -15` | 查看近期提交历史与回退基准 SHA |
| `git status` | 检查工作区已修改、未跟踪与忽略文件状态 |
| `git diff` | 查看尚未暂存的工作区改动 |
| `git diff --staged` | 核对即将被 `git commit` 写入的精确内容 |
| `git show <commit>` | 查看某一次历史提交的具体改动与元信息 |
| `git revert <commit>` | 通过生成反向新提交来安全撤销某次历史改动（保留完整历史） |
| `git restore <file>` | 撤销单个文件的未提交修改（**执行前必须确认用户允许**） |
| `git switch <branch>` | 在不同本地分支之间安全切换 |
| `git branch -a` / `git branch -d <branch>` | 查看分支列表或删除已合入的本地临时分支 |
| `git tag -n1` | 查看已标记的稳定版本标签及说明 |

### ⚠️ 严禁当作常规回退使用的危险命令

以下命令可能造成未提交修改或本地历史的**不可逆丢失**，禁止在常规流程中使用：
- `git reset --hard`
- `git clean -fd` / `git clean -fdx`
- `git push --force`
- `git stash drop`
- `git checkout -- .`

---

## 8. 关于 Git Submodule 的特别说明

本仓库包含 7 个上游 submodule（`app/src/main/assets/rime`、`app/src/main/jni/{librime,librime-lua,librime-lua-deps,librime-octagram,librime-predict,snappy}`）。

- 正常执行 Gradle 构建时，`:app:applyCyimeSourcePatches` 会在局部 submodule 目录打入源码补丁，因此 `git status` 会长期显示如下 4 条 `m` 标记（modified content）：
  - ` m app/src/main/assets/rime`
  - ` m app/src/main/jni/librime`
  - ` m app/src/main/jni/librime-lua-deps`
  - ` m app/src/main/jni/librime-octagram`
- **请保持原样**：不要将其 `git add` 进主仓库提交，也不要随意执行 `git submodule update` 覆盖，以免冲掉构建补丁或阻塞后续编译。

---

## 9. 远程仓库与防误推保护

- Volare 为**纯本地开发项目**，不向公开仓库推送代码。
- 为保留查看上游 `CyIME` 历史对照的可能同时防止误执行 `git push`，已配置 `origin` 仅保留 fetch 地址并将 push 地址锁定为失效值 `DISABLED`。
- 如将来确有需要恢复推送到个人私有仓库，可手动重新设置：
  ```bash
  git remote set-url --push origin <your-private-remote-url>
  ```

---

## 10. Git 身份配置说明

- 当前已经在 `volare-dev` 仓库本地配置（`.git/config`）：`user.name = Zhijie Lai`、`user.email = lycheejet@gmail.com`。
- 注意用户全局 `~/.gitconfig` 当前存在重复/包含中文弯引号的历史配置项；本工作流仅使用仓库级 `--local` 配置以保证提交署名稳定准确。
