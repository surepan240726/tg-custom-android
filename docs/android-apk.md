# 原生 Android APK 与 Gemini 接入

项目基于 Nekogram `v11.7.0`，上游提交是 `99fb1e762ddfa3b3dbdcef9c52c0d9d20b56a069`。这是原生 Java 和 C++/JNI 工程。这个基线使用 JDK 17、Gradle 8.12、AGP 8.8.0、SDK 35、Build Tools 35.0.1、NDK 27.2.12479018、CMake 3.10.2 和 Ninja。FFmpeg、BoringSSL 等原生依赖来自该版本已提交的文件。上游版本较旧，后续接入功能时应重新评估兼容性和安全更新。

## 用手机构建和安装

1. 在 GitHub 打开仓库，进入 **Actions → Build Android Debug APK → Run workflow**，选择默认分支。大多数手机选 `arm64-v8a`，需要同时兼容更多架构时选 `universal`。若页面没有显示 **Run workflow**，可使用浏览器的桌面版网站。
2. 打开这次运行的详情。成功后，在 **Artifacts** 下载和所选架构同名的 `tg-custom-debug-…`。GitHub 会下载一个 ZIP。解压后打开里面的 APK，并按 Android 的提示允许浏览器或文件管理器安装该包。
3. Debug APK 的包名是 `io.github.surepan240726.tgcustom.beta`。GitHub 托管环境每次都生成自己的调试签名。后续 APK 若提示签名冲突，就需要用相同签名打包，或在确认可以清除客户端本地数据后卸载旧调试包再安装。

跑通编译和安装链路时可以留空 Telegram 凭据。需要登录 Telegram 时，到仓库的 **Settings → Secrets and variables → Actions** 创建 `TELEGRAM_API_ID` 和 `TELEGRAM_API_HASH`，然后重新构建。这两个值会编译到客户端。无 Firebase 配置时可以生成 APK，FCM 推送和 Firebase 分析不可用。

工作流使用 Gradle 缓存和按架构区分的 ccache。构建结束后会检查 APK 签名与 ARM64 原生库，再上传成品。

## 查看启动崩溃日志

如果点击图标后应用退出，在三星手机的 **我的文件 → 下载** 查看 `tg_crash.txt`。Android 10 起，客户端通过系统下载集合写入；较旧设备需要已授予存储权限。公开下载目录不可写时，客户端会尝试保存在应用私有目录。系统允许时，日志也会复制到剪贴板。

日志记录 Java 未捕获异常的完整堆栈。原生信号或系统直接结束进程时，Java 崩溃处理器无法生成日志。

## 使用 Gemini 翻译

在客户端进入 **Nekogram 设置 → 常规 → 翻译提供商**，选择 **Gemini**，然后打开出现的 **Gemini 设置**。

- **API Key** 在手机端输入。Android 6 起通过 Android Keystore 加密保存。Android 5 或设备无法加密时，只在当前会话保留。
- **Base URL** 默认是 `https://generativelanguage.googleapis.com/v1beta`。兼容 Gemini API 的自定义 HTTPS 地址请填到版本路径，例如 `https://proxy.example/v1beta`，客户端会拼接 `/models/<模型>:generateContent`。更换接收密钥的主机或端口时会显示确认。
- **模型** 默认 `gemini-3.5-flash-lite`，使用最低思考档 `MINIMAL`。也可在候选项中选择其他 Flash-Lite 模型或直接输入模型 ID。`gemini-2.5-flash-lite` 使用零思考预算。

单条请求只返回译文。同时到达的消息可合成最多四条一批，最多并行执行四批。重复请求合并，成功译文会写入缓存。更换地址、模型或密钥后，旧配置的译文不会被当作新配置的结果。整聊翻译默认用译文替换原文，可在原生设置里切换。

Gemini 请求与缓存实现位于 `TMessagesProj/src/main/java/tw/nekomimi/nekogram/translator/GeminiTranslator.java`，设置存储位于同目录下的 `GeminiSettings.java`。原生客户端继续复用原有的翻译入口、气泡和弹窗。
