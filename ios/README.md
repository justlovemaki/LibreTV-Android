# LibreTV iOS / iPadOS / tvOS（完全体）

> 与 Android 版共享同一视觉语言（**液态玻璃拟态 Liquid Glassmorphism**）、全套业务能力与双生态配置协议（**LibreTV-Settings v2.0.0 JSON + TVBox 配置生态**）的原生 SwiftUI 客户端。

---

## 目标平台与系统要求

| 平台 | 最低版本 | 形态与交互 |
| --- | --- | --- |
| **iPhone (iOS)** | iOS 16.0+ | 底部液态玻璃导航、手势亮度/音量/进度与长按 2x 倍速、原生 PiP 画中画、AirPlay 2 投屏、后台 HLS 离线缓存 |
| **iPad (iPadOS)** | iPadOS 16.0+ | `NavigationSplitView` 自适应侧边栏、多列海报墙、PiP 小窗与分屏多任务 |
| **Apple TV (tvOS)** | tvOS 16.0+ | 原生 Focus Engine 导航与大屏网格布局 |

---

## 与 Android 版功能对齐总览

| 功能域 | iOS 实现模块 | 核心能力 |
| --- | --- | --- |
| **发现首页 7 大榜单** | `RecommendationApiClient` / `GlassImageLoader` / `HomeView` | 影视热榜（60s + 豆瓣 Rexxar 兜底）、豆瓣分类（rank 优先 + 分页）、Bangumi 新番、**红果短剧** 4 榜（TOP 100）、受成人开关同步控制的 **黄果（AES-128-CBC 封面解密）/ JavRank（12h 缓存）/ JavBus** |
| **继续观看 & 追剧工作台** | `VodFavoritesCoordinator` / `SettingsStore` | 观看进度条与一键清空确认、追剧批量查更新红点（`+N集`）、置顶排序、进度联动、**原源失效自动跨源修复** |
| **点播搜索 & 聚合测速** | `VodApiClient` / `VodAggregator` / `VodSpeedTester` / `EpisodeLabelFormatter` | 流式并发搜索、爱奇艺+B站+本地拼音首字母联想（`qyn → 庆余年`）、来源按命中数过滤、进详情自动测速前 5 源择优 + 手动全量测速 + 多线路切换 + 超 30 集自动分段 |
| **5 平台原生弹幕 & 播放器** | `NativeDanmakuEngine` / `ZlibDecompressor` / `DanmakuOverlayView` / `GlassPlayerView` | 360kan 定位 + 直连 **B站 / 腾讯 / 爱奇艺 / 优酷 / 芒果TV** 渐进加载、60fps 上半屏 Canvas 渲染、PiP、AirPlay 2、锁屏媒控、每片独立跳过片头/片尾 |
| **IPTV 直播 & XMLTV** | `LiveApiClient` / `XmltvLocalParser` / `IptvView` | 多 M3U 订阅 + 本地 `.m3u` 导入、GitHub/jsDelivr 镜像回退、`.xml` / `.xml.gz` 原生解压节目单（CCTV/卫视模糊匹配）、并发流式测活、收藏与自动续播上次频道 |
| **离线缓存 & 局域网推送** | `OfflineDownloadManager` / `LanConfigServer` / `web_config.html` | iOS 原生 `AVAssetDownloadURLSession` HLS 后台离线缓存；`Network.framework` (`NWListener`) 原生 HTTP 服务复用 Android `web_config.html`，扫码 + 4 位访问码推送配置/直链/搜索 |
| **点播源管理 & 配置同步** | `CmsAndM3uParser` / `ConfigSyncManager` / `SettingsView` | `全部 / 内置 / 已启用 / 已停用 / 失效 / 18+` 6 维筛选、单源/批量测活、拖拽排序、`LibreTV-Settings v2.0.0` 对称导入导出、TVBox 注释/Base64/`**` 隐写解析 |

---

## 本地构建与 CI 自动打包

### macOS 本地构建
```bash
brew install xcodegen
cd ios
xcodegen generate
open LibreTV.xcodeproj
```

### GitHub Actions 自动测试与打包无签名 IPA
仓库已配置 [`.github/workflows/ios-build.yml`](../.github/workflows/ios-build.yml)（运行于 `macos-15`）：
- 自动执行 `xcodegen generate` → iOS 模拟器 `xcodebuild test`（全套 XCTest 单元测试）→ Release 归档生成 `LibreTV-iOS-unsigned.ipa` → 校验 `tvOS` 构建通过并上传 IPA Artifact（支持自签 / TrollStore / SideStore / AltStore 安装）。

---

## 平台说明

- **TVBox `type=3` `spider.jar`**：受限于 iOS 沙盒禁止动态加载 JVM DEX/JAR，iOS 原生支持 TVBox 配置解码、`type=1` 官采源与 `lives` 直播源；如需在 iOS 上使用 JAR 爬虫源，可搭配 `cf-worker/` 或局域网桥接服务转为标准 CMS V10 接口。
