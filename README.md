# Kang

Kang 是一款 Android SMB 媒体播放器，适合浏览 NAS 或电脑共享里的视频和图片。支持 Android 8.0 及以上。

- 管理多个 SMB 服务器，只读浏览共享文件。
- 扫描并归类媒体目录，支持收藏、播放历史和断点续播。
- Shorts 可上下滑动混刷图片和视频，视频通过 libmpv 播放。
- 界面支持莫奈取色、深浅色与可调毛玻璃。

## 构建

使用 JDK 17 和 Android SDK 36。在 Windows 上运行 `gradlew.bat assembleDebug`，在 macOS 或 Linux 上运行 `./gradlew assembleDebug`。

## 许可证

Kang 贡献者有权授权的新增代码与修改采用 [MIT](LICENSE-MIT)。[REX Player](https://github.com/mpvRex/REX-Player) 上游代码继续适用 [Apache-2.0](LICENSE)，保留 [NOTICE](NOTICE) 及第三方许可声明。
