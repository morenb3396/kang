# Kang 安卓项目交接

交接日期为 2026 年 11 月 29 日。当前正式版为 **2.7.78**，基础版本号为 `235`。项目基于 REX Player，使用 Kotlin、Jetpack Compose、libmpv、Room 和 SMBJ。最低系统为 Android 8.0（API 26），编译及目标 API 为 36。保留仓库根目录的 `LICENSE` 和 `NOTICE`。

## 接手时先确认

- 当前分支是 `codex/kang`，只有 `upstream` 远端，指向 REX Player。工作区有未提交的 Kang 改动及新文件。移交源码时要同时带上这些文件和 Room 导出的数据库结构，先用 `git status --short` 核对。
- 正式包使用 `com.kang.player`。前期调试包使用 `com.kang.player.debug`。两者独立安装、各自存储数据。首次正式版按用户决定从空白开始。现有无密码 JSON 可单独迁移服务器配置，Shorts 目录、收藏、历史、起飞记录与应用设置各自留在原应用中。
- 后续正式版沿用现有签名证书，并递增 `app/build.gradle.kts` 的 `versionCode`。当前实际包版本码为 ARM64 `2352`、通用版 `2350`。同版跨包验证采用通用版升级到 ARM64 的顺序。

## 已交付的正式包

| 文件 | 架构 | APK SHA-256 |
| --- | --- | --- |
| `app/release/kang-2.7.78-arm64.apk` | ARM64，手机优先 | `b6b5d51826697aa96741c39753dca01940f027d17c972d7fa9343b15410e4ae3` |
| `app/release/kang-2.7.78-universal.apk` | ARM64、ARMv7、x86、x86-64 | `7f237f4124e02ed682c6a74cc2fbe2fb4ca8b0d3cf9ab932375da0e5a32546cd` |

两包使用 `CN=Kang` 签名，证书 SHA-256 为 `cdb5c17b76e22deed13b5cbc0ca1e5ad814a6c1ecd04490d8859f4acf5fd91cc`。`app/release/` 与 `app/build/` 都是本机产物目录，源码交接时单独保存签名成品。

## 功能与代码入口

以下 Kotlin 路径相对于 `app/src/main/kotlin/xyz/mpv/rex/`。

| 模块 | 入口与关键行为 |
| --- | --- |
| 首页与设置 | `ui/browser/MainScreen.kt` 管理五栏导航。`kang/ui/KangSettingsScreen.kt` 和 `KangSettingsNavigation.kt` 管理统一设置入口。`ui/theme/KangGlass.kt` 提供毛玻璃三档，默认柔和。Android 12+ 主界面底栏可模糊其背景，旧系统使用半透明层。播放器菜单由 `presentation/components/PlayerSheet.kt` 统一绘制。 |
| SMB | `repository/NetworkRepository.kt` 负责服务器与凭据接入。`ui/browser/networkstreaming/clients/` 维护协议客户端。优先 SMB 2/3，SMB 1 需逐服务器显式开启。`ui/browser/networkstreaming/proxy/NetworkStreamingProxy.kt` 为播放器提供只读流。凭据通过 `security/CredentialStore.kt` 与 Android Keystore 保护。 |
| 收藏与目录扫描 | `kang/catalog/CatalogScanner.kt` 和 `CatalogScanCoordinator.kt` 管理手动递归扫描。只为直接含媒体的内容目录建卡，分类统计包含后代媒体。已收藏的失效目录会保留。`kang/ui/KangCatalogScreen.kt` 展示目录卡片和收藏文件。 |
| Shorts | `kang/ui/KangShortsScreen.kt` 管理上滑、标题、筛选和播放器交接，`ShortsPhotoPage.kt` 管理图片缩放和拖动。`kang/catalog/ShortsIndex.kt` 将所选 SMB 目录的媒体信息保存到 Room。重新进入直接读索引，新增目录自动补扫，已有目录内容变更用右上角手动刷新。子目录暂时读不到时保留其旧索引。 |
| Shorts 混刷 | `kang/player/ShortsFeedOrder.kt` 把「全部」里的完整 10 条分组打乱，每组 3 张图和 7 段视频。一类刷完时轮换该类，直到另一类的条目都出现。`ShortsPlaybackSession.kt` 记住当前文件、混刷轮次和进度。放大时暂停翻页，还原后恢复。 |
| 播放与图片 | `ui/player/PlayerActivity.kt` 是普通 libmpv 播放入口，`kang/player/SmbPlaybackBuffer.kt` 配置原画缓冲。弱网时使用原画缓冲及预计等待时间。`kang/ui/KangImageGallery.kt` 浏览 SMB 图片。缩略图与视频预览帧使用受限的内存缓存，媒体文件通过 SMB 按需读取。 |
| 起飞计时 | `kang/recording/FlightRecording.kt` 管理进程内计时与原子保存，`FlightRecordingUi.kt` 管理入口、侧边飞机按钮和记录页。方块收起时依次点击展开、进入确认、在 3 秒内保存。记录里的视频按当次保存的位置续播，早期没有位置的记录从头播放。隐私里的历史开关也控制起飞记录。 |

Room 当前为 **25**。迁移由 `di/DatabaseModule.kt` 注册，结构文件在 `app/schemas/xyz.mpv.rex.database.MpvExDatabase/`。`20 → 21` 新增 SMB 扩展和扫描目录，`21 → 22` 新增起飞记录，`22 → 23` 保存续播位置，`23 → 24` 落地 Shorts 索引，`24 → 25` 增加图片补录标记并保留旧视频索引。修改数据表时要同步更新迁移与导出的结构文件。

## Windows 构建与验签

现有机器使用 JDK 17，Android SDK 位于项目的 `.android-sdk/`，由被忽略的 `local.properties` 指定。新机器准备 Android SDK Platform 36、Build Tools 36.0.0 和平台工具，并将 `sdk.dir` 指向该 SDK。Gradle 首次构建需取得项目依赖，依赖齐全后可加 `--offline`。

在项目根目录运行以下命令。

```powershell
.\gradlew.bat testDebugUnitTest --tests '*Shorts*Test' --tests '*KangSettingsNavigationTest' --no-configuration-cache
.\gradlew.bat assembleDebug assembleRelease --no-configuration-cache
```

调试 APK 在 `app/build/outputs/apk/debug/`。本机正式流程先构建开启代码及资源压缩的无签名 APK，再签 ARM64 和通用版。输入位于 `app/build/outputs/apk/release/`。以下示例复用当前签名，后续发布时更新 `$version`。

```powershell
$version = '2.7.78'
$apkSigner = '.\.android-sdk\build-tools\36.0.0\apksigner.bat'
$signingDir = Join-Path $env:USERPROFILE '.kang-signing'
$key = Join-Path $signingDir 'kang-release.p12'
$passwordPath = Join-Path $signingDir 'kang-release-password.dpapi'
New-Item -ItemType Directory -Path '.\app\release' -Force -ErrorAction Stop | Out-Null
$secret = ConvertTo-SecureString ((Get-Content -LiteralPath $passwordPath -Raw).Trim())

try {
  $env:KANG_RELEASE_STORE_PASS = [Net.NetworkCredential]::new('', $secret).Password
  foreach ($abi in @('arm64-v8a', 'universal')) {
    $label = if ($abi -eq 'arm64-v8a') { 'arm64' } else { 'universal' }
    $inputApk = ".\app\build\outputs\apk\release\app-$abi-release-unsigned.apk"
    $outputApk = ".\app\release\kang-$version-$label.apk"
    & $apkSigner sign --ks $key --ks-type PKCS12 --ks-key-alias kang-release `
      --ks-pass env:KANG_RELEASE_STORE_PASS --key-pass env:KANG_RELEASE_STORE_PASS `
      --out $outputApk $inputApk
    if ($LASTEXITCODE -ne 0) { throw "签名失败 $outputApk" }
    & $apkSigner verify --verbose --print-certs $outputApk
    if ($LASTEXITCODE -ne 0) { throw "验签失败 $outputApk" }
  }
} finally {
  Remove-Item Env:KANG_RELEASE_STORE_PASS -ErrorAction SilentlyContinue
  $secret.Dispose()
}
```

发布前用 `aapt dump badging` 核对包名、显示版本和 ABI，并将两包的证书指纹与上面的基准比对。密码由创建密钥的 Windows 账户保护。同目录的 `查看签名密码.ps1` 可在本机打开查看窗口。跨电脑备份需单独保管加密的 `.p12` 与密码，DPAPI 密码文件依赖原 Windows 账户环境。签名材料交给指定保管人，源码和普通交接文件只随附公开证书指纹。

`.github/workflows/release.yml` 已包含标签触发的构建发布配置，目前 2.7.78 由本机签名交付。未来启用私有仓库自动发布时，使用同一把正式密钥，并在私有仓库中配置 `SIGNING_KEYSTORE`、`SIGNING_KEY_ALIAS`、`SIGNING_STORE_PASSWORD` 和 `KEY_PASSWORD`。

## 验证状态与后续回归

- 2.7.78 构建成功，16 项选定单元测试通过。两个签名包通过签名 v2/v3 验证与 ZIP 对齐校验。
- 在 Android 12 模拟器验证了首次正式安装、调试版并存、通用版升级到 ARM64、新图标、浅色和深色、三档毛玻璃、Shorts 筛选，以及播放本地样片时打开播放器菜单。
- 前期在模拟器用已有 SMB 媒体库验证了 Shorts 索引重开、图片补录、收藏、缩放和混刷。此次正式签名版的播放菜单使用本地样片验证。Android 8–11 及真机 NAS 的完整回归仍待补齐。
- 下次发布优先检查同签名覆盖升级、旧 Room 迁移、离线刷新后保留索引、切换标签后恢复当前 Shorts、SMB 播放与画中画、设置页底部可达，以及确认清空历史时同时处理起飞记录。升级验证使用测试设备上的旧版和样本数据。
