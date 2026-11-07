# kang

`kang` 是面向 Android 8.0 及以上手机和平板的只读 Samba 媒体播放器。它使用 Material 3 / Monet 界面，可管理多个 SMB 服务器，扫描并归纳纯图片、纯视频和混合媒体目录，并通过 libmpv 播放视频。

## 主要功能

- 多服务器 SMB 浏览，支持访客、账号密码和域账号认证。
- 默认使用 SMB 2/3；SMB1 仅在单个服务器明确启用并确认风险后回退。
- 用户选择扫描根目录后手动扫描；扫描可暂停、继续或取消。
- 目录分类、收藏、图片网格与全屏缩放浏览。
- 视频播放、音轨/字幕轨、外挂字幕、手势、画中画与断点续播。
- Android Keystore 凭据保护，以及可选的隐私锁、最近任务预览保护和历史记录控制。
- 所有远程访问均为只读；媒体缩略图只保存在进程内存，不写入磁盘。

## 构建

项目使用 JDK 17 与 Android SDK 36：

```text
./gradlew assembleDebug
```

正式发布由 GitHub Actions 构建 ARM64 和通用 APK。签名流程需要仓库 Secrets：`SIGNING_KEYSTORE`、`SIGNING_KEY_ALIAS`、`SIGNING_STORE_PASSWORD` 和 `KEY_PASSWORD`。

## 来源与修改说明

本项目基于 Apache-2.0 许可的 [REX Player](https://github.com/mpvRex/REX-Player) 二次开发。REX Player 源自 [mpvEx](https://github.com/marlboro-advance/mpvEx) 与 [mpv-android](https://github.com/mpv-android/mpv-android)。

Kang 的主要修改包括品牌与包名、Material 3 四栏导航、多服务器安全凭据、SMB1 显式回退、媒体目录扫描与分类、图片查看器、纯内存缩略图策略、隐私设置，以及面向私有分发的构建流程。原项目名称和商标不代表上游对本修改版的认可。

第三方库及其版本可在 `gradle/libs.versions.toml` 和 Gradle 构建文件中查阅。发布时必须保留本仓库的 `LICENSE`、本说明及各第三方组件适用的许可证声明。

## 许可证

代码按 [Apache License 2.0](LICENSE) 发布。详见 `LICENSE`。
