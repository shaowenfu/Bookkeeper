# AGENTS.md — 备用 agent 说明

这份文件给 Codex 等其他 coding agent 用，只在主力 agent 不可用时作为备案。
当前进度和下一步见 `HANDOFF.md`。所有回复和文档用中文（用户偏好）。

## 项目是什么

「细账」（原名“截图记账”，包名 `com.shaowenfu.bookkeeper`）：只给用户本人用的记账 App。
北极星：尽可能降低不必要的开销。

- 付完款一键截屏（Android 长按两个音量键 / 无障碍快捷方式；iOS 轻点背面 → 快捷指令），
  截图或无障碍节点文字交给 DeepSeek 识别，自动入账、去重，可撤销。
- 小票 / 商品明细、必要性印章（need / want / waste）、商户规则、品牌归并、消费习惯、
  支出助手（本地只读 SQL + 生成 HTML 卡片，可提议改账，用户确认后才执行）、JSON 导出 / 恢复、应用内反馈。
- Android 和 iOS 两个版本各自独立、纯本地存储、没有云同步；**每个新功能两边都要写**。
- 不做任何依赖导出银行流水的功能（用户明确放弃）。

## 分支现状（重要）

`main` 目前只有 README 和这两份文档，**代码都在一串叠起来的 draft PR 里**，每个 PR 以前一个为 base：

| PR | 分支 | 内容 |
|---|---|---|
| #1 | `claude/project-thread-mxhj7p` → `main` | M0 通知采样（已结束） |
| #2 | `claude/project-thread-z23qtd` | M1 截图记账 + iOS 版与 TestFlight CI |
| #3 | `claude/project-thread-zts4sn` | 0.4.0 产品化 + 0.5.0 重设计（细账） |
| #4 | `claude/project-thread-tor5wm` | 0.6.0（最新代码在这里） |

接手开发时从最新分支（目前是 PR #4 的分支）切出新分支，或在其上继续；不要自行合并或改写这串 PR 的历史，
合并顺序是用户的决定。

## 目录结构（以最新分支为准）

```
app/                         Android 应用（Kotlin, Jetpack Compose, Room, WorkManager）
  bookkeeper-debug.keystore  固定调试签名，故意提交（保证覆盖安装不丢数据；不是机密）
  src/main/java/com/shaowenfu/bookkeeper/
    capture/    无障碍服务、截屏、节点文字、快捷设置磁贴、分享导入、记账后的商品选择浮层
    recognize/  DeepSeek 客户端、提示词、识别前台服务、入账/去重、通知、撤销
    data/       Room 数据库（当前 version 3，手动迁移）、实体、DAO
    insight/    品牌归并、消费习惯、候选商品
    assistant/  支出助手
    export/     JSON 导出 / 恢复
    settings/   设置、vivo 电池引导
    ui/         Compose 界面（概览 / 账本 / 助手 / 我的）
ios/                         iOS 应用（SwiftUI + SwiftData, iOS 17+），工程由 XcodeGen 从 ios/project.yml 生成
  Bookkeeper/{App,Data,Insight,Intents,Recognize,UI}
docs/                        各版本说明：M0, M1, iOS, v0.4, v0.5, v0.6
tools/analyze_delay.py       M0 的延迟分析脚本
.github/workflows/android.yml  构建 APK 并发布 pre-release
.github/workflows/ios.yml      模拟器编译；有签名 Secrets 时上传 TestFlight
```

## 运行 / 测试 / 部署

**Android**
- 本地：`./gradlew assembleDebug`（JDK 17 + Android SDK；compileSdk 35，minSdk 30）。
  云端沙箱通常连不上 Google Maven，编不了，就以 GitHub Actions 结果为准。
- 没有单元测试；验证 = CI 编译通过 + 用户真机试用（vivo 手机）。
- 部署：任何分支 push 都会触发 `Build APK`，产物上传为 artifact，并自动发 GitHub pre-release
  （tag `v<versionName>-build<run>`）。把 Releases 页链接给用户：https://github.com/shaowenfu/Bookkeeper/releases
- 发新版要升 `app/build.gradle.kts` 里的 `versionCode` / `versionName`。

**iOS**
- 只能在 GitHub Actions（macos-15）里编译：`ios.yml` 在 `ios/**` 有改动的 push 时运行。
- 签名信息只在 GitHub Secrets（`APPLE_TEAM_ID`, `ASC_KEY_ID`, `ASC_ISSUER_ID`, `ASC_KEY_P8`）里，已配置；
  有 Secrets 时自动上传 TestFlight。只走 TestFlight，不上架 App Store。配置说明见 `docs/iOS.md`。
- 版本号在 `ios/project.yml` 的 `MARKETING_VERSION`。

**DeepSeek**：API Key 由用户在 App 设置里填，不在仓库里。默认 `https://api.deepseek.com`、模型 `deepseek-flash`。
识别请求要带 `thinking: {type: disabled}`，否则长页面会因思考耗尽 `max_tokens` 返回空内容。

## 约定

- 改数据库结构时 `version + 1` 并在 `AppDatabase.kt` 的 MIGRATIONS 里补手动迁移，**绝不用破坏性迁移**（用户数据不能丢）。
- 新界面遵循 0.5.0 的“账本纸 + 印章”设计语言（见 `docs/v0.5.md`）。
- 每个版本写一份 `docs/vX.Y.md` 说明改了什么。
- 用户偏好：不需要设计评审，按经验直接做完、出包、发链接。
- 分支：开发用 `claude/...` 或自己的功能分支，开 draft PR；不要直接往 `main` 推代码。
- 提交信息：英文祈使句概括（如 `Android 0.6.0: fix empty recognition output, ...`），中文说明放 PR 描述。
- 只改文档、不想触发构建时，提交信息里带 `[skip ci]`。
- 不要提交任何密钥、token、`.env` 或用户的导出数据（仓库是公开的）。
