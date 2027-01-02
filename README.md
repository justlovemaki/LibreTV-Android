# LibreTV Android

[![Build and Release Android APK](https://github.com/justlovemaki/LibreTV-Android/actions/workflows/release-apk.yml/badge.svg)](https://github.com/justlovemaki/LibreTV-Android/actions/workflows/release-apk.yml)
[![Latest Release](https://img.shields.io/github/v/release/justlovemaki/LibreTV-Android?label=Release)](https://github.com/justlovemaki/LibreTV-Android/releases/latest)
[![Android Min SDK](https://img.shields.io/badge/Android-7.0%2B%20(API%2024%20%7C%20arm64--v8a)-34D399)](https://github.com/justlovemaki/LibreTV-Android/releases)
[![Config](https://img.shields.io/badge/Config-LibreTV%20%2B%20TVBox-38BDF8)](#配置兼容)

[**LibreSpark/LibreTV**](https://github.com/LibreSpark/LibreTV) 原生 Android / Android TV 客户端（包名 `com.fongmi.android.tv.libre`），单 APK 适配手机、平板与电视盒子，原生兼容 LibreTV 与 TVBox 双生态配置（含 JAR / Python / QuickJS 爬虫），零服务端依赖，R8 精简包约 **22 MB**。

---

## 下载安装

前往 [Releases](https://github.com/justlovemaki/LibreTV-Android/releases/latest) 下载 `LibreTV-Android-v*.apk`（附带 `SHA256SUMS.txt`）。

- **系统要求**：Android 7.0+（API 24+，ARM64）手机 / 平板 / Android TV

---

## 核心特性

| 模块 | 能力 |
| --- | --- |
| **双态适配** | 手机竖屏（底部胶囊导航、手势、PiP 小窗）与平板 / Android TV（左侧栏、D-Pad 遥控焦点、低开销流畅滚动） |
| **发现与追剧** | 豆瓣 / 热榜 / Bangumi 新番 / 红果短剧直连；追剧收藏按**真实集号差集**提示更新、断源自动修复、进度精准同步 |
| **多引擎爬虫** | 原生运行 Apple CMS V10、TVBox `spider.jar`、**Python 3.12（Chaquopy）**、**QuickJS（DRPY）** 与 WebView 嗅探 |
| **换源与网盘** | 拼音联想与跨源聚合、同页切换「源/线路」、智能测速、主流网盘（夸克/UC/百度/阿里/115/天翼等）扫码授权 |
| **播放器与弹幕** | Media3 ExoPlayer + FFmpeg 音频软解 + HLS 预缓冲；原生免登录多平台弹幕；片头/片尾跳过记忆；离线缓存与投屏 |
| **IPTV 直播** | 远程/本地 M3U、XMLTV 节目单（`.xml`/`.xml.gz`）、流式测活、收藏分组与遥控器数字键直切 |
| **订阅与推送** | 订阅源管理与手动刷新（保留本地已编辑源）、百源筛选/测活、局域网扫码网页控制台一键推送 |

---

## 配置兼容

- **LibreTV Web**：对称导入/导出 `LibreTV-Settings v2.0.0` JSON（源、设置、历史、追剧收藏）
- **TVBox 订阅**：支持标准/带注释 JSON、Base64、图片隐写；解析 `sites`（官采 / JAR / Py / JS）与 `lives`
- **IPTV**：远程 M3U 订阅、本地 M3U 持久化导入、XMLTV 节目单

---

## 操控速查

| 场景 | 触控（手机 / 平板） | 遥控器（Android TV） |
| --- | --- | --- |
| **全屏点播** | 左右滑调进度，左/右上下滑调亮度/音量 | 左右键快进退；**下键 / 菜单键**打开选集与源/线路抽屉 |
| **全屏直播** | 点击唤出频道与节目单 | 上下键 / `CH±` 切台；**`0-9`** 直切；**左键 / 菜单键**开抽屉 |
| **首页 / 列表** | 下拉刷新、长按管理历史与收藏 | 方向键平滑追踪焦点，删项不跳顶，首页双击返回退出 |

---

## 目录结构

```text
app/src/main/
├── java/com/fongmi/android/tv/libre/
│   ├── data/        # 端点、DataStore 持久化、模型、CMS/M3U/榜单网络层
│   ├── domain/      # 聚合、拼音、测速、选集格式化、配置同步
│   ├── viewmodel/   # MainViewModel、状态切片与协调器
│   ├── ui/          # 液态玻璃主题、播放器 HUD、首页/点播/直播/设置页面
│   ├── tvbox/       # JAR / Python / QuickJS 爬虫引擎、本地代理与嗅探
│   ├── player/      # Media3 播放引擎、原生弹幕、HLS 预缓冲
│   ├── download/    # 离线缓存与前台保活服务
│   ├── server/      # 局域网网页推送服务
│   └── cast/        # 多协议投屏
├── python/          # Chaquopy Python 爬虫运行时
└── assets/js/       # QuickJS / DRPY 脚本运行库
```

---

## 本地编译与测试

环境：**JDK 17** · **Android SDK 35** · **Python 3.12**（Chaquopy）

```bash
./gradlew testDebugUnitTest   # 单元测试
./gradlew assembleDebug       # Debug APK -> app/build/outputs/apk/debug/
./gradlew assembleRelease     # R8 Release APK -> app/build/outputs/apk/release/
```

> 未配置 `KEYSTORE_PATH` 时，`release` 自动回退调试签名以便本地安装验证。

---

## 自动发布（GitHub Actions）

工作流 [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml) 在推送 `v*` 标签或手动触发后，自动执行单元测试、构建 R8 APK、生成 `SHA256SUMS.txt`、归档 `mapping.txt` 并发布 Release。

```bash
git tag -a v1.3.0 -m "Release v1.3.0"
git push origin v1.3.0
```

如需固定正式签名，在仓库 Secrets 配置：`SIGNING_KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`。

---

## 扩展组件

[`cf-worker/hg-cms-bridge/`](cf-worker/hg-cms-bridge/README.md)：可选的零依赖 Cloudflare Worker 桥接示例，用于将自定义接口转为 Apple CMS V10。
