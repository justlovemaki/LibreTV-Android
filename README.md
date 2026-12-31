# LibreTV Android

[![Build and Release Android APK](https://github.com/justlovemaki/LibreTV-Android/actions/workflows/release-apk.yml/badge.svg)](https://github.com/justlovemaki/LibreTV-Android/actions/workflows/release-apk.yml)
[![Latest Release](https://img.shields.io/github/v/release/justlovemaki/LibreTV-Android?label=Release)](https://github.com/justlovemaki/LibreTV-Android/releases/latest)
[![Android Min SDK](https://img.shields.io/badge/Android-5.0%2B%20(API%2021)-34D399)](https://github.com/justlovemaki/LibreTV-Android/releases)

> 本项目是开源网页影视聚合项目 [**LibreSpark/LibreTV**](https://github.com/LibreSpark/LibreTV) 的全端原生 Android / Android TV 客户端，配置格式（`LibreTV-Settings v2.0.0` JSON）与点播源生态完全互通。

液态玻璃拟态（Liquid Glassmorphism）全端安卓客户端，**单一 APK 原生适配手机竖屏、平板横屏与 Android TV（Leanback + 遥控器 D-Pad 导航）**，零服务端依赖，安装即用。

---

## 下载安装

前往 [Releases 页面](https://github.com/justlovemaki/LibreTV-Android/releases/latest) 下载最新的 `LibreTV-Android-v*.apk` 直接安装（支持 Android 5.0+ 手机、平板与 Android TV / 电视盒子）。

---

## 核心特性

### 1. 手机竖屏 & TV 横屏双态原生适配
- **手机竖屏**：底部悬浮液态玻璃胶囊导航（进入点播详情自动隐藏释放全屏高度）、首页/直播原生下拉刷新、16:9 顶部播放器、全屏手势调节亮度/音量/进度、**Android 8+ 画中画（PiP）小窗连播**。
- **平板 / Android TV**：极窄左侧玻璃导航栏、防 Overscan 裁切安全边距、设置内手动「TV 大屏模式」、焦点白金发光环与弹簧微缩放、首页双击返回防误退。
- **TV 遥控器深度操控**：
  - 全屏点播：左右键连续防抖快进/快退、**下键/菜单键呼出侧边「选集 / 换源」OSD 抽屉**。
  - 全屏直播：上下键 / `CH+` / `CH-` 切台、**数字键 `0-9` 输入台号直切频道**、左键/菜单键呼出选台抽屉。

### 2. 发现首页（零服务端直连）
- **三源推荐**：影视热榜（豆瓣周榜 / 华语剧集 / 全球剧集 / 综艺 / 百度热播）、豆瓣分类（支持分页加载更多）、Bangumi 新番放送表。
- **继续观看 & 追剧收藏**：首页横向剧场条直达断点续播与追剧收藏，按标准化片名自动去重合并。

### 3. 点播搜索与播放（VOD）
- **多源生态与 TVBox 爬虫原生支持**：
  - 内置精选 Apple CMS V10 点播源，开箱即用，支持按 URL 自动去重；
  - 原生兼容 **TVBox 订阅与 `type=3` CatVod `spider.jar` 爬虫**（含本地回环代理、Guard 壳兼容、多播放线路切换、防爬虫非法退出拦截）；
  - 支持主流网盘（夸克、UC、阿里、百度、天翼、115、123、迅雷、移动云等）扫码授权与 4K 原画播放，并支持一键清理网盘 Cookie 与授权记录。
- **App 原生内置多平台弹幕引擎**：
  - 零登录、不依赖 TVBox 宿主，官采源 / 爬虫源 / 网盘源 / 自建源全站通用；
  - 自动按片名、年份、类别与集号精准匹配，原生直连 **B站 / 腾讯视频 / 爱奇艺 / 优酷 / 芒果TV** 五大弹幕接口；
  - 按当前播放进度优先并发拉取前 5 分钟（约 1 秒秒出），后台渐进无闪烁补齐整集；60fps 原生 Canvas 渲染于上半屏，绝不遮挡底部字幕，跟随倍速与 Seek 平滑同步。
- **极简纯图标液态玻璃播放器**：
  - 顶栏与底栏所有控制按钮统一为纯圆形图标，界面清爽无文字干扰，倍速与画面比例切换附带轻量中央悬浮提示。
- **TVBox 风格拼音首字母搜索**：支持 `qyn → 庆余年` 实时联想与横屏 A-Z 拼音键盘、最近 10 条历史记录。
- **搜索前/后按点播源筛选**：搜索前可指定单源直搜；全源搜索后可零请求即时按源过滤并按命中数排序。
- **跨源聚合 & 智能实测测速**：
  - 同名影片多源折叠，详情页支持多源并发真实带宽采样测速与「选最速源」，支持超 30 集自动区间分段（`1-30 / 31-60`）、选集正/倒序与连播方向记忆及网盘长文件名智能精简展示；
  - **智能网盘白名单测速**：免登直采爬虫自动参与测速；网盘线路扫码起播一次即持久化记住所属网盘家族，测速与自动切线仅放行已授权网盘、自动跳过未授权网盘，彻底杜绝后台乱弹二维码。
- **每部影片独立「跳过片头 / 片尾」**：按片名独立记住片头与片尾剩余秒数（换源同样生效），支持一键把当前播放进度/剩余时长设为片头/片尾点，播放至片尾且有下一集时自动无缝切集。
- **全能解码与加速**：Media3 ExoPlayer + Jellyfin FFmpeg 音频软解（AC3 / EAC3 / DTS 等）、HLS 多线程分片预缓冲加速、实时画质/编码显示（如 `1080P · HEVC`）、离线 HLS 缓存下载、多协议投屏（DLNA / AirPlay / 系统投屏等）。

### 4. IPTV 电视直播
- 内置默认直播源，支持远程 M3U 订阅与本地 M3U 文件持久化导入。
- 频道分组、搜索、收藏、XMLTV（`.xml` / `.xml.gz`）本地节目单解析、流式测活，支持记忆并自动续播上次观看的频道。

### 5. 配置管理与同步
- **点播源管理**：虚拟化长列表百源流畅滚动、搜索与 `全部 / 内置 / 已启用 / 已停用 / 失效` 筛选、**与 LibreTV Web 一致的单源/批量测活**（校验 `ac=videolist&wd=test` 搜索可用性）、一键清理失效源。
- **对称导入导出 & 局域网网页推送**：完整兼容 LibreTV Web `LibreTV-Settings v2.0.0` JSON 与 TVBox 订阅；手机/电脑扫码即可向电视推送配置、直链或片名搜索。

---

## 本地编译

环境要求：**JDK 17**、**Android SDK 35**。

```bash
# 编译 Debug APK
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk

# 编译 Release APK
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

---

## GitHub Actions 自动构建与发布

仓库已配置自动化工作流 [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml)：

### 触发方式
1. **推送版本标签自动发布（推荐）**：
   ```bash
   git tag v1.1.0
   git push origin v1.1.0
   ```
2. **手动触发**：在 GitHub 仓库 → **Actions** → **Build and Release Android APK** → **Run workflow**，填写 Tag（如 `v1.0.1`）后运行。

构建完成后会自动在 **Releases** 页面发布带版本号的 `LibreTV-Android-v*.apk` 及 `SHA256SUMS.txt` 校验文件。

### 配置正式签名（可选）
默认未配置 Secret 时会自动使用调试签名，确保发布的 APK 可直接安装；如需长期固定正式签名用于覆盖升级，在仓库 **Settings → Secrets and variables → Actions** 中添加以下 4 个 Secret：

| Secret 名称 | 说明 |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | `.jks` / `.keystore` 文件的 Base64 编码字符串 |
| `KEYSTORE_PASSWORD` | Keystore 密码 |
| `KEY_ALIAS` | 密钥别名（Alias） |
| `KEY_PASSWORD` | 密钥密码 |

---

## 附：Cloudflare Workers 桥接（可选）

[`cf-worker/hg-cms-bridge/`](cf-worker/hg-cms-bridge/README.md) 提供了一个独立的零依赖 Cloudflare Worker 示例项目，用于将自定义协议源转换为标准 Apple CMS V10 接口。
