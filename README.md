<div align="center">

<a href="https://github.com/morenb3396/kang/releases/latest">
  <img src="docs/images/kang-hero-banner.jpg" alt="Kang — Private SMB Media Player · libmpv · Liquid Glass" width="100%" />
</a>

<br />

<img src="docs/images/kang-icon.png" alt="Kang App Icon" width="76" />

<h1>Kang</h1>

<p>
  <strong>极简私密 · 局域网 SMB 液态玻璃影音播放器</strong><br />
  基于 <code>libmpv</code> 打造 · Apple iOS 26 实时折射液态玻璃 · 192 MiB 纯内存无缝 A-B 循环 · 零存储权限
</p>

<p>
  <a href="https://github.com/morenb3396/kang/releases/latest">
    <img src="https://img.shields.io/badge/Release-v2.8.1-38BDF8?style=for-the-badge&logo=github&logoColor=white&labelColor=0F172A" alt="Latest Release v2.8.1" />
  </a>
  <img src="https://img.shields.io/badge/Android-8.0%20--%2016-34D399?style=for-the-badge&logo=android&logoColor=white&labelColor=0F172A" alt="Android 8.0 - 16" />
  <img src="https://img.shields.io/badge/Engine-libmpv%20%2B%20SMB2%2F3-FFB300?style=for-the-badge&labelColor=0F172A" alt="libmpv + SMB2/3" />
  <img src="https://img.shields.io/badge/Storage-0%20Perms%20%C2%B7%20Pure--RAM-A78BFA?style=for-the-badge&labelColor=0F172A" alt="Zero Storage Permissions" />
  <a href="LICENSE-MIT">
    <img src="https://img.shields.io/badge/License-MIT%20%2F%20Apache--2.0-94A3B8?style=for-the-badge&labelColor=0F172A" alt="License MIT / Apache-2.0" />
  </a>
</p>

<p>
  <a href="#-核心特性一览">核心特性</a> &nbsp;·&nbsp;
  <a href="#-播放器界面与单手手势">单手手势</a> &nbsp;·&nbsp;
  <a href="#-纯内存缓存与慢网架构">纯内存架构</a> &nbsp;·&nbsp;
  <a href="#-跨设备-nas-零密码同步">跨设备同步</a> &nbsp;·&nbsp;
  <a href="#-下载与安装">下载安装</a> &nbsp;·&nbsp;
  <a href="#-本地构建与测试">本地构建</a>
</p>

</div>

---

## ✨ 核心特性一览

<div align="center">
  <img src="docs/images/kang-bento.svg" alt="Kang Core Features Bento Grid" width="100%" />
</div>

<br />

- **Apple iOS 26 液态玻璃与物理动效**：基于 `Kyant0 Backdrop` 实时折射采样与果冻弹簧回弹，全局统一深浅双色玻璃质感；集成 `Telegram OpenGL ES 3.0` 真粒子消散特效（长按收藏触发「不再出现」）；原生支持 **ColorOS 16 / Android 16 流体云**实时状态胶囊。
- **硬件级隐私防线与防误触老板键**：Android 13–16 启用硬件级 `setRecentsScreenshotEnabled(false)` 与纯黑任务卡片底色，切后台、快滑多任务绝不漏图，且**不影响正常截屏与录屏**；**同时按下音量 + 与音量 −** 触发 0ms 静音暂停、挂起锁屏真实文件名并黑屏退回桌面；彻底禁用自动画中画，仅允许手动触发小窗。
- **单手影音、Shorts、随心划与漫画**：专为单手握持优化底部液态玻璃拇指区；Shorts 采用**动态权重均衡调度**防止超大目录刷屏，且默认折叠文件名；随心划共享 Shorts 目录、支持伴随封面图过滤与长按刷新/撤回上一组；漫画默认从首页进入并支持弹窗一键恢复上次阅读页码。
- **起飞记录与节律看板**：30 秒内起飞自动过滤不入账，长按悬浮方块可随时暂停/恢复并同步至流体云，双连击结束自动暂停视频并弹出小结胶囊；提供三指标统计、7 列月历打卡热力圆点筛选与极轻草稿（`< 220 B`）防杀后台丢失保护。

---

## 🎬 播放器界面与单手手势

<div align="center">
  <img src="docs/images/kang-hero.svg" alt="Kang Liquid Glass Player Showcase" width="100%" />
</div>

<br />

| 场景 | 交互手势 / 入口 | 实际效果 |
| :--- | :--- | :--- |
| **多高光书签** | 单击 / 长按 / 双击高光键 | 单视频最多记录 **12 个高光点**；单击循环跳转，长按记录当前位置，双击打开管理面板，进度条显示金色吸附刻度 |
| **无缝 A-B 循环** | 单击 / **长按** `A⇄B` 键 | 单击依次设置 A 点 / B 点 / 清除；**长按一键设置当前点 ±15s 循环**；标 A 时内存自动扩至 `192 MiB` 零重缓冲 |
| **单手缩放与平移** | 中区 **双击按住上下滑** | 单指在画面中区双击按住并上下拖动平滑缩放（`1.0x–4.6x`），放大态单指自由平移，再次双击秒复位 `1.0x` |
| **精细拖进度** | 拖动进度条时 **向上滑** | 适用于普通视频与 Shorts，上滑距离越大精度越细，单手轻松精准落点 |
| **液态玻璃控制中心** | 底栏 `更多` 按钮 | 单页一屏整合 A-B、循环模式、画面比例、水平镜像、旋转、手动小窗、夜间调光、解码切换、液态倍速条与定时关闭 |
| **防误触老板键** | **同时按 音量 + 与 音量 −** | 0ms 静音、暂停播放、挂起锁屏媒体卡片、暂停起飞并黑屏退回桌面；连按单音量键零误触 |
| **随心划 & 防误触退出** | 长按图片 / 长按随机 / 长按收藏 | 长按图片刷新本组；长按随机按钮找回上一组；长按收藏触发粒子消散「不再出现」；非首页单滑回首页、首页双击退出 |

---

## ⚡ 纯内存缓存与慢网架构

<div align="center">
  <img src="docs/images/kang-architecture.svg" alt="Kang Pure-RAM & Slow-Network Architecture" width="100%" />
</div>

<br />

| 模块 | 核心策略 | 实际收益 |
| :--- | :--- | :--- |
| **视频播放缓存** | `cache-on-disk=no`，日常 `160 MiB` 前向 + `96 MiB` 回看；标定 A 点时动态扩容至 `192 MiB` 并锁定可寻址段 | **0 字节写盘**不消耗手机存储；A-B 循环与高光回跳 0ms 命中内存不重新拉流 |
| **慢网封面引擎** | 同名图片封面优先 → 复用共享 SMB 会话 → `128 KiB` 轻量探测块直取内嵌封面或首关键帧 | 探测流量减少 **16 倍**；耗时 `> 1.2s` 自动切换单线程串行防拥塞；全内存缓存不写盘并自动清理旧缓存 |
| **SMB 自动连接** | 进入任意已保存服务器目录即自动静默建连与预加载，无需手动点连接按钮 | 开箱即看，结合视口优先调度确保当前浏览页封面优先加载 |
| **极简权限模型** | 彻底移除 `READ/WRITE/MANAGE_EXTERNAL_STORAGE` 及多余外部插件权限 | 不索要手机本地文件管理权限，纯局域网按需读取 |

---

## ☁️ 跨设备 NAS 零密码同步

在设置中指定一个 SMB 共享文件夹后，Kang 会在其中维护一份轻量级的 `kang-sync.json`（`schema v2`，向下兼容 `v1`），换机或平板/手机双持时自动无感合并进度与偏好，并提供 **收藏与目录状态**、**应用偏好**、**自动同步** 三个独立开关。

| ✅ 同步内容（跨设备可移植） | 🔒 严格拦截（绝不写入 NAS） |
| :--- | :--- |
| 收藏视频 / 图片 / 文件夹与屏蔽列表 | SMB 服务器账号、密码与域名凭据 |
| 首页置顶目录、Shorts 共享扫描目录 | 服务器主机 IP、端口与本地绝对路径 |
| 每个视频的最多 12 个多高光书签 | 生物识别解锁状态与隐私锁配置 |
| 漫画阅读记忆进度与起飞记录历史 | GitHub 更新镜像通道与敏感令牌 |
| 白名单安全偏好（外观、手势、播放、流体云等） | 任何仅限本机生效的临时缓存与设备标识 |

---

## 📦 下载与安装

前往 [**GitHub Releases**](https://github.com/morenb3396/kang/releases/latest) 获取最新签名安装包：

| 安装包 | 推荐设备 | 体积参考 | 说明 |
| :--- | :--- | :--- | :--- |
| **`kang-*-arm64.apk`** | **现代 Android 手机（推荐）** | ~38 MB | 仅包含 `arm64-v8a` 原生库，体积轻巧、安装迅速 |
| **`kang-*-universal.apk`** | 全架构兼容（平板 / 模拟器 / 旧机） | ~99 MB | 完整内置 `arm64-v8a` / `armeabi-v7a` / `x86` / `x86_64` |
| `SHA256.txt` | 完整性校验 | < 1 KB | 用于核对 APK 下载文件哈希 |

> **提示**：应用内置版本检查与多镜像下载通道（支持直连 GitHub 及镜像加速），后续版本可直接在「设置 → 检查更新」中一键下载升级。

---

## 🛠️ 本地构建与测试

**环境要求**：JDK 17 · Android SDK 36 · Gradle Wrapper（仓库内置）

```bash
# 1. 克隆仓库
git clone https://github.com/morenb3396/kang.git
cd kang

# 2. 编译 Debug APK
./gradlew assembleDebug

# 3. 运行 Kang 全部单元测试（17 套 / 74 项用例）
./gradlew :app:testDebugUnitTest --tests "xyz.mpv.rex.kang.*"
```

> Windows PowerShell 环境下将 `./gradlew` 替换为 `.\gradlew.bat` 即可。

---

## 🙏 致谢与许可证

- **致谢开源生态**：[REX Player](https://github.com/mpvRex/REX-Player)（上游基座）· [libmpv](https://mpv.io/)（解码核心）· [Kyant0 Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)（液态玻璃折射）· [SMBJ](https://github.com/hierynomus/smbj)（SMB2/3 客户端）· [Telegram Android](https://github.com/DrKLO/Telegram)（粒子消散动效灵感）
- **双重许可说明**：
  - 本仓库中由 Kang 贡献者新增与修改的代码采用 **MIT License** 开源，详见 [`LICENSE-MIT`](LICENSE-MIT)。
  - 来自上游 [REX Player](https://github.com/mpvRex/REX-Player) 的代码继续遵守 **Apache License 2.0**，详见 [`LICENSE`](LICENSE)，并完整保留 [`NOTICE`](NOTICE) 及相关第三方版权声明。

<div align="center">
  <br />
  <img src="docs/images/kang-icon.png" alt="Kang" width="32" />
  <br />
  <sub>Crafted for private LAN playback · Liquid Glass · Pure-RAM Precision</sub>
</div>
