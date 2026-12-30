# essebot 0.3.0

独立的 Android 个人对话助理，包豪斯风格界面，不依赖 KaijiBot 网关。主页是对话框；长期记忆、任务提醒和知识笔记会在聊天时作为上下文参考。

## 0.3.0 功能

- **对话优先**：主页直接聊天；默认连接 OpenCode Go + DeepSeek Flash（`deepseek-v4.1-flash`），也支持兼容 OpenAI Chat Completions / Anthropic Messages 的自定义接口。API Key 由 Android KeyStore 加密保存，只发送到用户填写的接口地址。
- **四层记忆**：对话记录 → 后台提取事实 → 最近摘要滚动更新 → 画像/Dream 编译；事实按重要程度（一般/重要/核心）筛选注入上下文，支持手动添加、编辑、删除、筛选、调星级和从最近对话整理。
- **任务与闹钟**：用自然语言创建一次性或每天/每周/工作日重复任务，解析后先预览再添加；支持完成、恢复、编辑、删除、清除已完成，使用 AlarmManager 到点发通知，重启或更新后自动重排。
- **主动关心**：白天按间隔检查，结合记忆、待办和最近对话生成消息；带每日上限（2 条）、安静时段、间隔设置与手动试发，从不自然的内容会跳过。
- **知识笔记本**：保存个人笔记，聊天时按关键词检索最相关的 1–2 条片段作为参考；助手回复可一键「存为笔记」。支持搜索、编辑和删除。
- **可选发现与简报**：RSS/Atom 信息源、关键词筛选、收藏、已读/隐藏、AI 今日简报和后台自动简报检查；这些是次要模块，不抢占主页。

## 构建

要求 JDK 21 与 Android SDK（platform 34）。在 `pa/` 目录执行：

```powershell
$env:JAVA_HOME = "<jdk-21>"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat --console=plain testDebugUnitTest assembleDebug
```

APK 输出：`build/outputs/apk/debug/essebot-debug.apk`。

## 已知限制

- 当前 APK 为 debug 签名，适合侧载测试。
- 模型调用需要用户自己的 API Key，可能产生费用；OpenCode Go 预设只允许 DeepSeek Flash 模型，其他模型会在设置保存时被拒绝。
- 通知权限被拒绝时仍可创建任务与主动关心，但到点不会有系统通知；可在系统设置中重新授权。
- 任务提醒受厂商省电策略影响，精确闹钟权限未授权时会退化为非精确闹钟。
- 对话和记忆只保存在本机应用数据中，卸载应用会清除这些数据。
