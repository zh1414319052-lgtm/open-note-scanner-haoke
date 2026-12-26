# 开放文档扫描器（Open Note Scanner — 浩科优化版）

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-1B6B50.svg)](GPLv3.TXT)
[![Version](https://img.shields.io/badge/Release-v1.0.36--haoke.3-1B6B50.svg)](https://www.haoke.org/software/7f200f67614f861a)

> 本仓库为免费开源离线文档扫描应用 **Open Note Scanner** 的社区体验优化版对应修改源码，基于上游项目 [allgood/OpenNoteScanner](https://github.com/allgood/OpenNoteScanner)（原作者 © 2016–2025 [Claudemir Todo Bom](http://todobom.com) 及社区贡献者，基线 `15c17882` / `1.0.36`）依据 **GNU GPL-3.0** 协议进行二次优化与开源分发，**非上游官方发布**。

- **正式版公开下载入口（浩科工具站）**：https://www.haoke.org/software/7f200f67614f861a
- **上游原项目仓库**：https://github.com/allgood/OpenNoteScanner
- **开源许可证**：[GNU General Public License v3.0 (GPL-3.0)](GPLv3.TXT)

---

## 中文说明

### 当前正式版信息（v1.0.36-haoke.3 / versionCode 39）

| 项目 | 详情 |
| --- | --- |
| 应用名称 | 开放文档扫描器 / Open Note Scanner（严格按系统首选第一语言切换） |
| 包名（Application ID） | `com.todobom.opennotescanner` |
| 系统要求 | Android 5.0+（`minSdk 21`, `targetSdk 35`），含 `arm64-v8a` / `armeabi-v7a` / `x86_64` 原生库 |
| 正式安装包大小 | `66,478,521` 字节（`63.40 MB`） |
| 正式安装包 SHA-256 | `421fcc184aaed3e0ab27805d870cfd27e8bad6031e6908678d64ac946f7abd81` |
| 签名证书 SHA-256 | `2634cbd6f8e2b791b666fef1cde457f95662387ea292320c69f9a56dfc33dc01` |

### 相对上游（1.0.36）的主要改进

1. **全新「瑞士极简纸艺（Swiss Porcelain & Pine）」全量界面与同风格图标**
   - 浅雾白纸感 + 松林墨绿全套浅深双色主题（DayNight），覆盖首页取景、扫描图库、全屏预览、四角审校、隐私涂抹、证件拼 A4、设置页、全部弹窗与溢出菜单；
   - 硬件合成抗锯齿 `22dp` 圆角取景裁切与 3×3 构图微网格，支持自定义同风格 Android 自适应图标（前景/背景/Android 13+ 单色主题层）；
   - 手动模式一按快门直入四角透视微调审校页，并内置可响应系统“减少动态效果”的弹簧快门与闪白反馈。
2. **离线扫描与文档增强引擎**
   - 内置 OpenCV 4.12 原生库，彻底免安装已失效的外部 OpenCV Manager；
   - 拍后手动拖拽四角透视校正（附 2.2× 局部放大镜）与相册多图批量导入转扫描件；
   - 5 档纯离线文档滤镜：智能去阴影、柔和灰度、高清黑白、彩色增艳、原图，支持事后亮度/对比度无损再编辑。
3. **实用离线文档工具集**
   - **纯离线中英文 OCR 文字提取**：内置 Apache-2.0 协议的 Tesseract4Android 与 `tessdata_fast`（`chi_sim` + `eng`），支持一键复制、分享与导出 TXT；
   - **高级多页 PDF 导出**：支持页面拖拽/上下调序、A4/原图/Letter 排版、高清/标准/紧凑三档压缩及**双层可搜索 OCR PDF**；
   - **证件正反拼 A4**：本地按标准比例拼版到单页 A4，内置自定义斜纹防盗文字水印；
   - **隐私保护与归档管理**：多页连续批扫、本地文档文件夹分组管理、预览页 90° 旋转、马赛克/黑条涂抹、自由裁剪及 Android 10–16 分区存储（MediaStore）适配。
4. **隐私边界与浩科签名版本更新提醒**
   - 所有拍照、增强、OCR、证件排版与 PDF 生成均 100% 本地离线完成，不上传任何文档，不启用遥测/广告/旧远程弹窗；
   - 内置遵循 Android v1 协议的 Ed25519 签名更新客户端（固定公钥 `haoke-updates-000ef7a45a5a58d5`，仅向前台稳态首页与「设置 / 关于 → 检查浩科版更新」发出只读元数据请求）。

### 验证摘要与已知限制

- **自动测试与 Lint**：JVM 单元测试 9/9 通过（覆盖文件命名/分组/滤波逻辑与 Ed25519 验签/降级防篡改/单版本提醒状态机）；`:app:lintFdroidRelease` 针对受支持代码与中英资源已消除全部 `NewApi`、`UseAppTint` 与 `MissingTranslation` 错误。
- **物理真机实测（Redmi K30 Pro / Android 12 / 1080×2400）**：完成正式签名包冷启动（`778–938 ms`）、一键快门入四角审校、图库与分组芯片、不透明溢出菜单、纯离线中英文 OCR 识别（实测成功提取 269 字符）、真实 PDF 导出（实测落盘 `109,948 B` 有效 PDF）、隐私涂抹、滤镜再编辑、证件拼 A4、设置与关于弹窗、手动更新检查、浅深双色主题及 Release 流畅度采样（`Janky frames 2.63%–4.44%`，P50 `5–8 ms`，P90 `13–14 ms`，0 崩溃）。
- **已知边界**：实机未对物理纸张边缘自动触发拍照进行现场摆拍测试，且未覆盖 Android 5–7 真机实测（已通过 API 级别守卫与 Lint 核验）。

---

## English Overview

### Current Formal Release (`v1.0.36-haoke.3` / `versionCode 39`)

- **Public Download Page (Haoke Tools)**: https://www.haoke.org/software/7f200f67614f861a
- **Application ID**: `com.todobom.opennotescanner`
- **Minimum / Target SDK**: Android 5.0 (`minSdk 21`) / Android 15 (`targetSdk 35`)
- **Signed APK Size**: `66,478,521` bytes (`63.40 MB`)
- **Signed APK SHA-256**: `421fcc184aaed3e0ab27805d870cfd27e8bad6031e6908678d64ac946f7abd81`
- **Signing Certificate SHA-256**: `2634cbd6f8e2b791b666fef1cde457f95662387ea292320c69f9a56dfc33dc01`

### Key Changes Over Upstream `1.0.36`

- **Swiss Porcelain & Pine UI Redesign**: Full light/dark DayNight theme refresh across camera home, gallery, fullscreen viewer, 4-corner review, privacy editor, ID Card A4 collage, settings, menus, dialogs, and matching adaptive launcher icon.
- **Bundled OpenCV 4.12 & Offline Enhancement**: Eliminates external OpenCV Manager dependency; adds manual 4-corner perspective adjustment with 2.2× loupe, multi-photo gallery import, 5 offline document filters (Shadow-Free, Soft Grayscale, Crisp B&W, Vivid Color, Original), and post-save re-editing.
- **100% Offline OCR, Advanced PDF & Privacy Tools**: Bundled Tesseract4Android + `tessdata_fast` (`chi_sim` + `eng`) offline text extraction; multi-page PDF export with page reordering, A4/Original/Letter layout, 3 compression presets, and searchable dual-layer OCR PDF; dual-side ID Card A4 collage with anti-theft watermarks; mosaic/blackout redaction, free crop, batch scanning, folder grouping, and Scoped Storage (MediaStore) support.
- **Bilingual Primary-Language Switching & Signed Update Checker**: Strictly follows the first preferred system language (`zh*` → Simplified Chinese, others → English); integrates an Ed25519-verified Haoke update checker (metadata-only GET, zero document uploads or telemetry).

---

## 从源码构建 / Building from Source

需要 **JDK 17+**（实测使用 JDK 21）与 **Android SDK（API 35）**：

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew :app:testFdroidReleaseUnitTest :app:assembleFdroidRelease
```

生成的未签名 Release 包位于 `app/build/outputs/apk/fdroid/release/`，随后使用 `zipalign` 与您自己的密钥库经 `apksigner` 签名即可安装。本仓库不包含任何签名私钥或凭据。

---

## 许可证与第三方组件 / License & Third-Party Notices

- 主项目遵循 **[GNU General Public License v3.0 (GPL-3.0)](GPLv3.TXT)**，保留原作者 Claudemir Todo Bom 与上游社区完整版权声明（见 [LICENSE.txt](LICENSE.txt)）。
- 第三方主要组件：OpenCV for Android (Apache-2.0)、Tesseract4Android & `tessdata_fast` (Apache-2.0)、iText 7 (AGPL-3.0)、ZXing (Apache-2.0)、Coil (Apache-2.0)、Markwon (Apache-2.0)、TouchImageView (MIT)、AndroidX & Material Components (Apache-2.0)。
- 本软件按“原样”（AS IS）提供，不附带任何明示或默示担保。
