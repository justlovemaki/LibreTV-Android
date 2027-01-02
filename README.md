# LibreTV Android

[![Build and Release Android APK](https://github.com/justlovemaki/LibreTV-Android/actions/workflows/release-apk.yml/badge.svg)](https://github.com/justlovemaki/LibreTV-Android/actions/workflows/release-apk.yml)
[![Latest Release](https://img.shields.io/github/v/release/justlovemaki/LibreTV-Android?label=Release)](https://github.com/justlovemaki/LibreTV-Android/releases/latest)
[![Android Min SDK](https://img.shields.io/badge/Android-5.0%2B%20(API%2021)-34D399)](https://github.com/justlovemaki/LibreTV-Android/releases)
[![TVBox Compatible](https://img.shields.io/badge/Config-LibreTV%20%2B%20TVBox-38BDF8)](#配置兼容与跨端同步)

> 本项目是开源网页影视聚合项目 [**LibreSpark/LibreTV**](https://github.com/LibreSpark/LibreTV) 的全端原生 Android / Android TV 客户端，**同时原生兼容 LibreTV 与 TVBox 双生态配置**——既可对称互通 `LibreTV-Settings v2.0.0` JSON，也可直接导入 TVBox 订阅接口（含加密/图片隐写配置、`type=1` 官采源、`type=3` CatVod `spider.jar` 爬虫及 `lives` 直播源）。

采用**液态玻璃拟态（Liquid Glassmorphism）**设计的全端原生安卓客户端。**单一 APK 原生适配手机竖屏、平板横屏与 Android TV（Leanback + 遥控器 D-Pad 导航）**，零服务端依赖，安装即用，Release 版经 R8 混淆与资源压缩后体积仅约 **7 MB**。

**快速导航**：[下载安装](#下载安装) · [配置兼容](#配置兼容与跨端同步) · [核心功能](#核心功能) · [操控速查](#操控速查) · [项目架构](#项目架构) · [本地编译与测试](#本地编译与测试) · [CI/CD 自动发布](#github-actions-自动构建与发布)

---

## 下载安装

前往 [Releases 页面](https://github.com/justlovemaki/LibreTV-Android/releases/latest) 下载最新的 `LibreTV-Android-v*.apk` 直接安装。

- **系统要求**：Android 5.0+（API 21+）手机、平板、Android TV / 电视盒子
- **完整性校验**：每个 Release 均附带 `SHA256SUMS.txt`

---

## 核心功能

### 1. 手机竖屏 & 平板 / Android TV 双态原生适配
- **手机竖屏**：底部悬浮液态玻璃胶囊导航（进入详情自动隐藏释放高度）、首页/直播原生下拉刷新、16:9 顶部播放器、全屏手势调节、**Android 8+ 画中画（PiP）小窗连播**。
- **平板 / Android TV**：极窄左侧玻璃导航栏、防 Overscan 裁切安全边距、设置内可手动开关「TV 大屏模式」、焦点发光环与弹簧微缩放、首页双击返回防误退、列表删除项时自动维持邻近焦点不跳顶。

### 2. 发现首页与追剧工作台
- **零服务端多榜直连**：内置影视热榜（豆瓣周榜 / 华语剧集 / 全球剧集 / 综艺 / 百度热播）、豆瓣分类（分页加载）、Bangumi 新番放送表与**红果短剧热榜**（4 大官方榜单翻页至 TOP 100）；另内置可选扩展榜单，与「过滤成人内容」开关同步控制。
- **继续观看 & 追剧收藏升级**：
  - **一键检查更新**：后台并发检测已追剧集的最新集数与更新红点徽标；
  - **进度自动联动**：播放进度自动同步至追剧卡片，直观展示已看进度、未看集数与来源状态；
  - **断源自动修复**：收藏记录的原源失效时自动跨源匹配可用片源并续播至上次进度；
  - **跨端同步**：追剧列表完整纳入 JSON 备份与局域网网页后台同步。

### 3. 点播搜索、原生弹幕与播放器（VOD）
- **多源生态 & TVBox 爬虫原生运行**：
  - 内置精选 Apple CMS V10 点播源（支持 URL 自动去重），原生兼容 **TVBox 订阅与 `type=3` CatVod `spider.jar` 爬虫**（内置本地回环代理、Guard 壳兼容与防异常退出拦截）；
  - 支持主流网盘（夸克、UC、阿里、百度、天翼、115、123、迅雷、移动云等）扫码授权、4K 原画播放及一键清理授权/Cookie。
- **TVBox 风格搜索 & 跨源聚合**：
  - 支持拼音首字母联想（如 `qyn → 庆余年`）、横屏 A-Z 键盘、搜索历史、搜索前单源指定与搜索后零请求即时按源筛选；
  - 同名影片跨源自动折叠聚合，支持超 30 集自动分段（`1-30 / 31-60`）、选集正/倒序记忆与网盘长文件名智能精简。
- **智能实测测速 & 网盘白名单**：
  - 进入详情起播时自动对前 5 个片源并发真实带宽采样并择优（手机与 TV 均自动生效，无需手动切到「片源」页），手动点击「测速」可全量测速；
  - 扫码起播网盘线路后自动记住已授权网盘家族，测速与自动切线仅放行已授权网盘、自动跳过未授权网盘，杜绝后台乱弹二维码。
- **原生内置多平台弹幕引擎**：
  - 零登录、全站通用（官采 / 爬虫 / 网盘 / 自建源均可用），按片名/年份/集号直连 **B站 / 腾讯视频 / 爱奇艺 / 优酷 / 芒果TV** 弹幕；
  - 优先并发拉取当前进度前 5 分钟（秒出）并后台渐进补齐整集，60fps 原生 Canvas 渲染于上半屏不遮挡字幕，跟随倍速与 Seek 同步。
- **全能播放、离线缓存与投屏**：
  - 纯图标极简液态玻璃播放器、每部影片独立记忆**跳过片头 / 片尾**（换源通用、片尾自动无缝切下一集）；
  - Media3 ExoPlayer + **Jellyfin FFmpeg 音频软解**（AC3 / EAC3 / DTS 等）+ HLS 多线程分片预缓冲 + 实时编码/画质徽标（如 `1080P · HEVC`）；
  - 支持 **Android 前台下载服务**（`DownloadForegroundService`）离线缓存 HLS 视频，通知栏实时显示进度，退后台稳健保活；支持 DLNA / AirPlay / 系统投屏。

### 4. IPTV 电视直播
- 内置默认直播源，支持远程 M3U 订阅与本地 M3U 文件持久化导入。
- 支持频道分组、搜索、收藏、XMLTV（`.xml` / `.xml.gz`）本地节目单解析、流式测活，自动记忆并续播上次观看频道。

### 5. 点播源管理与跨端配置同步
- **虚拟化百源管理**：支持搜索与 **`全部 / 内置 / 已启用 / 已停用 / 失效 / 18+`** 六维标签筛选、排序拖拽、单源/批量搜索可用性测活（校验 `ac=videolist&wd=test`）与一键清理失效源。
- **局域网扫码推送**：手机/电脑扫码打开内置网页控制台，即可向电视端一键推送 LibreTV / TVBox 配置、直链播放或关键词搜索。

---

## 配置兼容与跨端同步

| 配置类型 | 支持能力 |
| --- | --- |
| **LibreTV Web 配置** | 完整对称导入/导出 `LibreTV-Settings v2.0.0` JSON（点播源、启用状态、直播源与收藏、成人过滤、推荐源、观看历史及追剧收藏）及 `LibreTV-SourceList` JSON |
| **TVBox 订阅 / 本地配置** | 直接解析标准 JSON、带注释（`//`、`/* */`）JSON、Base64 及图片 `**` 隐写配置；原生支持 `sites`（`type=1` CMS 接口与 `type=3` CatVod `csp_*` `spider.jar` 爬虫、网盘扫码授权）及 `lives` 直播源 |
| **Apple CMS V10** | 内置精选源开箱即用，支持单个添加、批量导入与 URL 自动去重 |
| **IPTV & 节目单** | 支持远程 M3U 订阅、本地 M3U 文件持久化导入及 XMLTV（`.xml` / `.xml.gz`）本地节目单解析 |

---

## 操控速查

| 场景 | 手机 / 平板 | Android TV 遥控器 |
| --- | --- | --- |
| **全屏点播** | 左右滑动调节进度，左/右半屏上下滑调亮度/音量，支持 PiP 小窗 | 左右键防抖快进/快退；**下键 / 菜单键**呼出侧边「选集 / 换源」OSD 抽屉 |
| **全屏直播** | 点击唤出切台栏与节目单 | 上下键 / `CH+` / `CH-` 切台；**数字键 `0-9`** 输入台号直切；**左键 / 菜单键**呼出选台抽屉 |
| **首页 / 列表** | 下拉刷新、长按/按钮管理收藏与历史 | 方向键平滑焦点追踪，删除历史/收藏项后焦点留在原位不跳顶，首页双击返回退出 |

---

## 项目架构

基于 **Kotlin + Jetpack Compose + Material 3 + Media3 ExoPlayer + Coroutines/Flow + DataStore** 构建，按职责拆分为清晰模块：

```text
app/src/main/java/com/fongmi/android/tv/libre/
├── data/
│   ├── config/        # 统一端点配置 (AppEndpoints)
│   ├── local/         # DataStore 持久化与内置源定义 (SettingsStore)
│   ├── model/         # 数据模型与序列化实体
│   └── remote/        # 网络客户端拆分 (LibreTvApiClient / RecommendationApiClient / LiveApiClient / M3uAndCmsParser)
├── domain/            # 聚合、拼音匹配、选集格式化、配置同步 (VodAggregator / PinyinMatcher / EpisodeLabelFormatter / ConfigSyncManager)
├── viewmodel/         # MainViewModel + 状态切片 (UiStates) + 领域协调器 (HomeRecommendation / Iptv / VodFavorites)
├── ui/
│   ├── theme/         # 液态玻璃组件库与自适应尺寸度量 (GlassTheme)
│   ├── player/        # 视频播放器与 HUD 拆分 (GlassVideoPlayer / PlayerHudComponents)
│   └── screens/       # 首页(竖屏/横屏)、点播搜索与详情、IPTV 直播、设置中心
├── player/            # HLS 多线程分片预缓冲 (MediaSegmentPrefetcher)
├── download/          # 离线缓存调度与前台保活服务 (DownloadManager / DownloadForegroundService)
├── tvbox/             # CatVod spider.jar 运行时与本地回环代理 (LocalSpiderProxyServer)
├── server/            # 局域网扫码配置与网页控制台 (LanConfigController)
└── cast/              # 多协议投屏支持
```

---

## 本地编译与测试

环境要求：**JDK 17**、**Android SDK 35**。

```bash
# 运行本地单元测试（聚合器 / 拼音匹配 / 选集格式 / M3U & CMS / 榜单解析）
./gradlew testDebugUnitTest

# 编译 Debug APK
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk

# 编译 Release APK（已开启 R8 代码混淆与资源压缩）
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
# 映射：app/build/outputs/mapping/release/mapping.txt
```

> 本地未设置 `KEYSTORE_PATH` 环境变量时，`release` 构建会自动回退使用调试签名，方便直接安装验证 R8 精简包。

---

## GitHub Actions 自动构建与发布

仓库已配置自动化工作流 [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml)，发版流程包含：

1. 自动运行 `./gradlew testDebugUnitTest` 单元测试门禁；
2. 构建 R8 混淆压缩后的 `app-release.apk` 并生成 `SHA256SUMS.txt`；
3. 将 `mapping.txt` 单独归档至 Actions Artifact（保留 90 天，不随公开 Release 暴露，便于后续还原崩溃堆栈）；
4. 自动发布至 GitHub Releases。

### 触发方式
- **推送版本标签（推荐）**：
  ```bash
  git tag -a v1.2.0 -m "Release v1.2.0"
  git push origin v1.2.0
  ```
- **手动触发**：进入仓库 **Actions → Build and Release Android APK → Run workflow**，可选填 Tag 与是否标记 Pre-release。

### 配置正式签名（可选）
如需长期固定正式签名用于覆盖升级，在仓库 **Settings → Secrets and variables → Actions** 添加以下 4 个 Secret（未配置时自动使用调试签名）：

| Secret 名称 | 说明 |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | `.jks` / `.keystore` 文件的 Base64 编码字符串 |
| `KEYSTORE_PASSWORD` | Keystore 密码 |
| `KEY_ALIAS` | 密钥别名（Alias） |
| `KEY_PASSWORD` | 密钥密码 |

---

## 扩展组件：Cloudflare Workers 桥接（可选）

[`cf-worker/hg-cms-bridge/`](cf-worker/hg-cms-bridge/README.md) 提供了一个独立的零依赖 Cloudflare Worker 示例项目，用于将自定义协议源转换为标准 Apple CMS V10 接口。
