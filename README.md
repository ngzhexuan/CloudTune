<div align="center">

# 云韵音乐 · CloudTune

**纯净离线无损音乐播放器 · 电脑整库 Wi-Fi 增量同步手机 · 车载大按钮驾驶模式**

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Windows%20%7C%20Android-2ea44f.svg)](#快速开始)
[![Audio](https://img.shields.io/badge/Audio-FLAC%20%7C%20Hi--Res%20%7C%20USB%20DAC-ec4141.svg)](#核心特性)
[![Language](https://img.shields.io/badge/UI-%E4%B8%AD%E6%96%87%20%2F%20English-7c3aed.svg)](#中英双语切换)

**中文** | [English](README_EN.md)

</div>

---

云韵音乐（CloudTune）是一套专为本地无损曲库爱好者打造的跨端离线音乐方案，包含 **Windows 独立单文件桌面端** 与 **Android 原生客户端（Jetpack Media3，适配手机、平板大屏与 Android Auto）**。零广告、零账号强绑定、零后台遥测，所有音乐文件完全掌握在你自己手中。

---

## 核心特性

### 1. 纯净离线无损（Pure Offline Lossless）
- **全格式无损解码**：原生支持 `FLAC / WAV / ALAC / APE / MP3 / M4A / AAC / OGG / Opus`，无缝播放（Gapless）与可调淡入淡出（Crossfade）。
- **发烧级音频管线**：
  - Android 端内置 64-bit 浮点 10 段参量均衡器（31Hz–16kHz）、前置增益、左右声道平衡、ReplayGain 音量均衡、防破音软限幅器，支持 **标准兼容 / AAudio 高清原生 / Android 14+ USB DAC 源码直通** 三档输出策略与实时 4 段音频链路监控。
  - Windows 端内置 Web Audio 32-bit 浮点 10 段实时均衡器、频响曲线、热切换音频输出设备、系统托盘后台播控与 Windows 媒体键（SMTC）支持。
- **双语歌词与精细曲库管理**：支持同时间戳双语 LRC 歌词合并高亮、多版本专辑区分、多碟片（Disc 1 / Disc 2）自动分段、A–Z 首字母/拼音快查、`.m3u8` 歌单导入导出，以及 3 套界面风格（流体极简 / 暗黑效率 / 发烧专业）。

### 2. 电脑整库 Wi-Fi 增量同步手机（LAN Incremental Sync）
- **局域网秒连，免数据线**：电脑与手机接入同一 Wi-Fi，手机端点击「自动发现电脑」（UDP 广播）或扫码配对即可直连。
- **一键增量同步**：仅传输新增或变动的歌曲、内嵌/高清封面、同步 `.lrc` 歌词与歌单；支持**无损原文件直传**不压缩转码，也支持手机曲目反向传回电脑并自动替换低音质版本。
- **零依赖扫码装 App**：Windows 端内置安卓安装包分发与二维码，手机浏览器扫码即可安装。

### 3. 车载大按钮模式 & Android Auto（Driver-Friendly Car Mode）
- **专为开车盲操优化**：进入「驾车模式」自动保持屏幕常亮，极暗防眩光封面模糊背景 + 顶部「本次驾驶」计时胶囊 + 超大无边框切歌/播放圆钮 + 高对比度大字双语滚动歌词 + 大字选歌列表。
- **完整车机生态**：支持手机锁屏真后台播放、导航语音播报自动压低音量、蓝牙断开自动暂停、方向盘切歌与中控元数据展示，并原生支持 **Android Auto** 媒体浏览。

---

## 界面预览

> 将截图放入 `docs/screenshots/` 目录并按以下文件名命名后，此处将自动展示。

| Windows 无损桌面端 | Android 端与车载大按钮模式 |
| :---: | :---: |
| ![Windows Desktop Player](docs/screenshots/desktop-player.png) | ![Android & Car Mode](docs/screenshots/android-car-mode.png) |

---

## 快速开始

### 方式一：直接下载安装包（推荐）
前往本仓库的 **[Releases](../../releases)** 页面下载最新构建产物：
1. **Windows 桌面端**：下载 `CloudTune-Windows-*.exe`，双击即可运行（免安装 Python，自动在同级目录创建 `Library/` 与 `Data/`）。
2. **Android 手机/平板端**：下载 `CloudTune-Android-*.apk` 安装，或在 Windows 端打开「手机互传」扫码直接安装。

### 方式二：从源码运行与打包

#### Windows 桌面端（Python 3.10+）
```bash
# 1. 创建虚拟环境并安装依赖
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt

# 2. 直接启动桌面端
python app/tray.py

# 3. （可选）打包干净的单文件 Windows EXE（输出至 release_out/）
pip install pyinstaller
python build_exe.py
```

#### Android 原生端（JDK 17 + Android SDK 34 + Gradle 8.7）
```bash
# 1. 复制本地配置模板并填写你的 Android SDK 路径
copy android\local.properties.example android\local.properties

# 2. 编译公开版 APK（输出至 release_out/ 与 dist/）
python android/build_apk.py
```

---

## 中英双语切换

Windows 端与 Android 端均内置轻量中英双语界面（默认中文）：
- **Windows 端**：侧边栏点击 **设置 → 语言 / Language**，一键切换 `中文` / `English`。
- **Android 端**：底部/侧边栏点击 **设置 → 语言 / Language**，即时切换且不中断当前播放。

---

## 可选：自行配置 Google Drive 云盘互通

公开版安装包与源码仓库**不包含任何个人 OAuth 密钥**，离线听歌与局域网 Wi-Fi 互传无需配置即可完整使用。如需启用 Google Drive `CloudTune_Music` 双向备份：
1. 在 Google Cloud Console 创建你自己的 OAuth 2.0 客户端凭据（权限仅需 `drive.file`）。
2. **Windows 端**：参考 [`desktop_oauth.local.json.example`](desktop_oauth.local.json.example)，将你的凭据保存为同目录的 `desktop_oauth.local.json`（已被 `.gitignore` 忽略）。
3. **Android 端**：参考 [`android/local.properties.example`](android/local.properties.example)，在 `android/local.properties` 中填入 `CLOUDTUNE_GDRIVE_ANDROID_CLIENT_ID` 后使用 `python android/build_apk.py --with-local-oauth` 自编译。

---

## 开源协议

本项目基于 **[MIT License](LICENSE)** 开源，欢迎自由使用、学习与二次开发。

---

## 支持与赞助

如果云韵音乐让你的本地无损听歌和开车体验更顺心，欢迎点一颗 **Star ⭐**，或通过以下方式请作者喝杯咖啡（纯属自愿，不影响任何功能）：

- ☕ **Ko-fi**：[https://ko-fi.com/your-handle]([https://ko-fi.com/your-handle](https://ko-fi.com/ngzhexuan)) *(替换为你的 Ko-fi 链接)*
- ⚡ **爱发电**：[https://afdian.com/a/your-handle](https://afdian.com/a/your-handle) *(替换为你的爱发电链接)*
