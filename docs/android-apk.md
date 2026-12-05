# 原生 Android APK 与 Gemini 接入

项目基于 Nekogram `v11.7.0`，上游提交是 `99fb1e762ddfa3b3dbdcef9c52c0d9d20b56a069`。这是原生 Java 和 C++/JNI 工程。这个基线使用 JDK 17、Gradle 8.12、AGP 8.8.0、SDK 35、Build Tools 35.0.1、NDK 27.2.12479018、CMake 3.10.2 和 Ninja。FFmpeg、BoringSSL 等原生依赖来自该版本已提交的文件。上游版本较旧，后续接入功能时应重新评估兼容性和安全更新。

## 用手机构建和安装

1. 在 GitHub 打开仓库，进入 **Actions → Build Android Debug APK → Run workflow**，选择默认分支。大多数手机选 `arm64-v8a`，需要同时兼容更多架构时选 `universal`。若页面没有显示 **Run workflow**，可使用浏览器的桌面版网站。
2. 打开这次运行的详情。成功后，在 **Artifacts** 下载和所选架构同名的 `tg-custom-debug-…`。GitHub 会下载一个 ZIP。解压后打开里面的 APK，并按 Android 的提示允许浏览器或文件管理器安装该包。
3. Debug APK 的包名是 `io.github.surepan240726.tgcustom.beta`。GitHub 托管环境每次都生成自己的调试签名。后续 APK 若提示签名冲突，就需要用相同签名打包，或在确认可以清除客户端本地数据后卸载旧调试包再安装。

跑通编译和安装链路时可以留空 Telegram 凭据。需要登录 Telegram 时，到仓库的 **Settings → Secrets and variables → Actions** 创建 `TELEGRAM_API_ID` 和 `TELEGRAM_API_HASH`，然后重新构建。这两个值会编译到客户端。无 Firebase 配置时可以生成 APK，FCM 推送和 Firebase 分析不可用。

工作流使用 Gradle 缓存和按架构区分的 ccache。构建结束后会检查 APK 签名与 ARM64 原生库，再上传成品。

## Gemini 原生接入清单

当前提交提供构建基线和接入计划。整聊翻译默认复用 Nekogram 的译文替换模式，可以在原有设置里开启原文对照。

| 文件 | 接入时的改动 |
| --- | --- |
| `TMessagesProj/src/main/java/tw/nekomimi/nekogram/translator/GeminiTranslator.java`（新增） | 复用 OkHttp，默认请求 `https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent`，使用 `thinkingConfig.thinkingLevel = MINIMAL`。单条只返回译文，多条用受约束的 JSON 数组保留输入顺序。 |
| `TMessagesProj/src/main/java/tw/nekomimi/nekogram/translator/Translator.java` | 注册 Gemini 提供商并复用已有的翻译回调。扩展现有 LRU 缓存及进行中请求合并，按提供商、接口地址、模型、源文本和目标语区分结果。每批最多 4 条、并发限为 4，处理 429、超时和部分失败。 |
| `TMessagesProj/src/main/java/tw/nekomimi/nekogram/settings/NekoGeneralSettingsActivity.java` | 在翻译设置中加入 Gemini API Key、HTTPS 接口地址和模型。密钥输入遮盖。更换接口地址时明确显示目标主机，重新确认密钥的发送目标。 |
| `TMessagesProj/src/main/java/tw/nekomimi/nekogram/NekoConfig.java`、`TMessagesProj/src/main/java/tw/nekomimi/nekogram/helpers/GeminiCredentials.java`（新增）和 `TMessagesProj/src/main/res/values/strings_neko.xml` | 保存非敏感偏好并添加界面文案。Android 6 起用 Android Keystore 管理 AES-GCM 密钥，Android 5 仅在当前会话保存用户输入的 Gemini Key。 |
| `TMessagesProj/src/main/java/org/telegram/messenger/TranslateController.java` | 整聊翻译的 `pushToTranslate` 已调用 `Translator.translate`。在这层按可见消息合并排队，保留消息 ID、目标语、编辑状态验证和消息缓存更新。失败时保留原文并允许后续重试。 |
| `TMessagesProj/src/main/java/org/telegram/ui/Components/TranslateAlert2.java` | 单条翻译弹窗现有调用同样经过 `Translator.translate`。保留弹窗的加载、错误与重试显示。 |
| `TMessagesProj/src/main/java/org/telegram/messenger/MessageObject.java` | 复用现有 `translatedText` 与 `showOriginal` 分支更新正文和媒体说明。主要验证编辑、切换目标语和显示原文时的结果。 |

网络请求和译文渲染都在 Java 层接入。已有 `INTERNET` 权限和 OkHttp 依赖，C++/JNI 继续处理 Telegram 原有的网络与媒体功能。
