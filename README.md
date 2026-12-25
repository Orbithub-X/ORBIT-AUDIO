# Orbit Audio

独立 Android 中文 AI 朗读工具：把自己的长文章可靠变成属于自己的本地音频。粘贴或从其他 App 分享文章，自动分段，调用 Fish Audio 生成 MP3，逐段播放并保存在手机本地。

## 功能

- 粘贴文章或通过系统分享导入文本，自动按自然边界智能分段。
- 逐段生成 MP3 并立即保存。失败段可单独重试或改字重试，已成功分段不丢失。
- 生成任务支持暂停、继续和取消。连续失败时自动暂停，恢复后只补剩余分段。
- 本地音频库、完整播放页、后台播放、媒体通知、耳机控制和播放进度恢复。
- 分段智能标题与一句话摘要。本地标题即时可用，云端标题可由用户开关控制。
- 音频库搜索、文章置顶、继续播放卡。
- 单段与整篇合并 MP3 导出，以及不含 Worker 地址和访问密码的 ZIP 数据包导出与导入。
- 系统分享导入、剪贴板长文本提示、txt 和 md 文件导入。
- 睡眠定时含自定义分钟，15 秒快进快退。
- 深色模式与浅色模式。

## 下载

当前正式版为 [v0.5.0](https://github.com/Orbithub-X/ORBIT-AUDIO/releases/tag/v0.5.0)，全部版本见 [GitHub Releases](https://github.com/Orbithub-X/ORBIT-AUDIO/releases)。

安装步骤：

1. 打开 v0.5.0 Release 说明顶部的固定签名 APK 下载入口，下载后解压得到 APK。
2. 在 Android 8.0 及以上手机上安装。已有旧版时直接覆盖安装，保留文章、音频和播放进度，不要先卸载。卸载 App 会删除本地文章和音频，重要内容请先导出数据包或 MP3 并确认可播放。
3. 首次使用在设置页填写自己部署的 Worker HTTPS 地址和访问密码。APK 不包含 OpenRouter API Key，客户端也不填写语音服务密钥。Worker 部署方法见下方 Worker 部署一节。

Fish Audio 免费模型可能限流、排队或暂时不可用，不承诺永久免费或始终稳定。

## 截图

以下为 0.5.0 自动化验收流水线拍摄的真实 App 页面，只含验收示例音频，不含私人文章、账号信息和敏感内容。

| 朗读页（浅色） | 音频库与继续播放（深色） | 完整播放页 | 设置页（深色） |
| --- | --- | --- | --- |
| <img src="docs/screenshots/light-01-generate.png" width="220" alt="朗读页浅色截图"> | <img src="docs/screenshots/dark-02-library.png" width="220" alt="音频库深色截图"> | <img src="docs/screenshots/light-03-player.png" width="220" alt="完整播放页截图"> | <img src="docs/screenshots/dark-04-settings.png" width="220" alt="设置页深色截图"> |

## 0.5.0 更新要点

- 智能分段：按约 3、5、8 分钟目标时长和自然边界组织播放段，内部请求保持安全长度。
- 完整播放页与深色模式完整走查，睡眠定时、15 秒快进快退、继续播放卡。
- 分段智能标题与一句话摘要，云端标题可关闭，只用本地标题。
- 快捷输入：系统分享导入、剪贴板长文本提示、txt 和 md 文件导入。
- 通用设置、音频库搜索、整篇合并导出、文章置顶。
- 统一 UI 打磨三批：导航与过渡、页面呈现、高级感与丝滑。
- 自动化验收流水线：失败截图录屏，四页浅色深色截图，截图前断言真实 App 页面。

## 0.4.1 更新要点

- Worker 返回稳定错误码，客户端按错误码提示、重试和停止整批。
- 生成重试退避加长，限流按建议时间等待，自动拆小只在合适错误时触发。
- 整批连续失败自动暂停，已成功分段保留可播放，继续生成只补剩余。
- Worker 测试进入持续集成，部署后验证清单写入文档。

## 0.4.0 更新要点

- 失败分段可单独重试，长分段生成失败时自动拆小重试，默认每段 1200 字符。
- 生成任务支持暂停、继续和取消。
- 支持数据包导出和导入，包含文章、分段、播放进度和 MP3，不包含 Worker 地址和访问密码。
- 通知栏和耳机上一段、下一段控制恢复正常。
- 后端接口增加限流和滥用防护。
- Release 包启用代码压缩和资源压缩，安装包约 1.9 MB。
- 应用名称统一为 Orbit Audio，桌面图标增加留白。

已知限制：上游免费语音模型可能限流、排队或暂时不可用。旧 Debug 版数据无法直接导出数据包，仍需逐段导出 MP3。数据包未加密，请妥善保管。

## 项目结构

```text
.
├── app/
│   └── src/main/
│       ├── AndroidManifest.xml
│       └── java/com/orbit/voice/MainActivity.kt
├── backend/
│   ├── src/index.js
│   └── wrangler.jsonc
├── .github/workflows/build-apk.yml
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
└── README.md
```

## Android APK 构建

环境要求：JDK 17、Gradle 8.9、Android Gradle Plugin 8.7.3、Android SDK 35。

本地构建：

```bash
gradle assembleDebug
```

APK 输出：

```text
app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions 支持手动触发（Actions → Build Android APK → Run workflow），以及 Android 工程相关文件推送到 main 时自动构建。成功后在对应 Run 的 Artifacts 下载 `ORBIT-AUDIO-debug-apk`。

## Worker 部署

需要 Cloudflare 账号和 Wrangler。进入 `backend/` 后部署：

```bash
npx wrangler deploy
```

在 Cloudflare Worker 的 Secrets 中配置以下两个秘密，不要写入源码、提交到 Git 或打包进 APK：

```bash
npx wrangler secret put OPENROUTER_API_KEY
npx wrangler secret put APP_ACCESS_PASSWORD
```

- `OPENROUTER_API_KEY`：OpenRouter API Key，由 Worker 服务端调用 OpenRouter。
- `APP_ACCESS_PASSWORD`：客户端访问 Worker 的独立密码。它不是 OpenRouter API Key。

客户端只配置 Worker HTTPS 地址和访问密码。Worker 提供：

- `POST /api/auth`：JSON `{"password":"..."}`，验证工具访问密码。
- `POST /api/tts`：请求头 `x-app-access-password`，JSON `{"text":"..." }`，返回 `audio/mpeg`。
- 单段文本上限 4000 字符；客户端按目标播放时长和语言等效长度组织分段与内部请求。

模型：`fish-audio/s3-pro:free`。上游接口：`POST https://openrouter.ai/api/v1/audio/speech`，请求格式为 `{"model":"fish-audio/s3-pro:free","input":"...","response_format":"mp3"}`。

## 安全与限制

- APK 不包含 OpenRouter API Key；密钥只存在 Cloudflare Worker Secrets。
- Worker 的 TTS 路由验证访问密码并限制单次文本长度。
- 请使用 HTTPS Worker 地址。
- 当前版本没有账号系统或云端历史记录。Worker 内置基础限流：同一 IP 十分钟内认证失败超过 10 次或语音生成超过 60 次会返回 429。该限流是单实例尽力而为，不是全局硬配额；如需更强防护，可再在 Cloudflare 层配置 Rate Limiting。错误响应不返回上游详情、密钥或密码。部署后可用 `node --test backend/test/rate-limit.test.mjs` 运行后端限流测试。
- 免费模型的可用性、排队和限流由上游服务决定。

## 数据导出和迁移

在「音频库」页面可以导出全部文章、分段状态、播放进度和 MP3 为 ZIP 数据包，也可以导入数据包。数据包不包含 Worker 地址和访问密码，导入不会覆盖现有文章。旧 Debug 版迁移到 Release 版的完整步骤见 [docs/DATA_MIGRATION.md](docs/DATA_MIGRATION.md)。


## 贡献

欢迎通过 Issue 报告问题或提出改进建议。提交前请先说明使用场景、预期结果和实际结果。涉及新依赖、数据结构、权限扩大或删除功能的改动，请先在 Issue 中讨论确认。

开发遵循一个 Issue、一个独立分支、一个 Pull Request。不要直接修改 `main`，不要提交签名密钥、Worker 密钥、访问密码或私人文章内容。影响 Release 包的改动需要构建固定签名 APK 并完成真机回归，检查全绿不等于真机验收通过。

## 真机验收

影响安装包的 Pull Request 应写明验收包对应的提交、构建链接、过期时间和变化。建议至少验证：

1. 覆盖安装后旧文章、音频和播放进度保留。
2. 粘贴或分享导入文章后可生成，失败时已成功分段仍可播放。
3. 后台播放、锁屏、媒体通知和耳机上下段正常。
4. 深色与浅色模式下主要页面文字清楚。
5. 导出的数据包或 MP3 可以打开和播放。

报告真机问题时，请附操作步骤、预期结果、实际结果、手机型号、Android 版本和 App 版本。不要附私人文章全文、密码或敏感截图。

## 许可证

本项目采用 [MIT License](LICENSE)。
