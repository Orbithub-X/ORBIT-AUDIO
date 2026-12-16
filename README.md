# Orbit Audio

独立 Android 中文 AI 朗读工具：粘贴文章、自动分段、调用 Fish Audio 生成 MP3、逐段播放并保存到手机。

> 当前版本 0.4.1。Fish Audio 免费模型可能限流、排队或暂时不可用；不承诺永久免费或始终稳定。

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
- 单段文本上限 4000 字符；客户端默认按约 1200 字符分段。

模型：`fish-audio/s3-pro:free`。上游接口：`POST https://openrouter.ai/api/v1/audio/speech`，请求格式为 `{"model":"fish-audio/s3-pro:free","input":"...","response_format":"mp3"}`。

## 安全与限制

- APK 不包含 OpenRouter API Key；密钥只存在 Cloudflare Worker Secrets。
- Worker 的 TTS 路由验证访问密码并限制单次文本长度。
- 请使用 HTTPS Worker 地址。
- 当前版本没有账号系统、云端历史记录或整篇音频合并。Worker 内置基础限流：同一 IP 十分钟内认证失败超过 10 次或语音生成超过 60 次会返回 429。该限流是单实例尽力而为，不是全局硬配额；如需更强防护，可再在 Cloudflare 层配置 Rate Limiting。错误响应不返回上游详情、密钥或密码。部署后可用 `node --test backend/test/rate-limit.test.mjs` 运行后端限流测试。
- 免费模型的可用性、排队和限流由上游服务决定。

## 数据导出和迁移

在「音频库」页面可以导出全部文章、分段状态、播放进度和 MP3 为 ZIP 数据包，也可以导入数据包。数据包不包含 Worker 地址和访问密码，导入不会覆盖现有文章。旧 Debug 版迁移到 Release 版的完整步骤见 [docs/DATA_MIGRATION.md](docs/DATA_MIGRATION.md)。
