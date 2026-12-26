关于 开放文档扫描器（Open Note Scanner）
=======================================

**© 2016–2025 [Claudemir Todo Bom](http://todobom.com) 及社区贡献者**

本版本为基于开源项目 **Open Note Scanner**（[allgood/OpenNoteScanner](https://github.com/allgood/OpenNoteScanner)）的社区体验优化版本，保留原作者归属与 GPLv3 开源协议，非上游官方发布。

本应用是一款免费开源的本地离线文档扫描工具，可快速拍摄并整理手写笔记、图画、收据与纸质文档，支持纸张边缘自动识别、透视校正、彩色/黑白增强、本地图库管理与多页 PDF 导出，同时兼容 [预格式化页面模板](https://github.com/allgood/OpenNoteScanner/raw/master/Page%20Templates/A4%20with%202%20pages.pdf) 自动拍摄。

开源许可证与对应源码
------------------

本应用遵循 [GNU 通用公共许可证第 3 版（GPL-3.0）](https://www.gnu.org/licenses/gpl-3.0.txt)。

* **上游原仓库**：[allgood/OpenNoteScanner](https://github.com/allgood/OpenNoteScanner)
* **本版对应修改源码**：[zh1414319052-lgtm/open-note-scanner-haoke](https://github.com/zh1414319052-lgtm/open-note-scanner-haoke)（自最后一次分发起至少 3 年内持续开放对应完整机器可读源码）
* **浩科工具站详情页**：[haoke.org/software/7f200f67614f861a](https://www.haoke.org/software/7f200f67614f861a)

社区优化要点
-----------

* 全新瑞士极简纸艺（Swiss Porcelain & Pine）全量界面、弹窗与同风格自适应应用图标，支持浅深双色主题
* 内置 OpenCV 4 图像引擎，免安装已失效的外部 OpenCV Manager
* 拍后手动拖拽四角透视微调（带 2.2× 局部放大镜）与相册多图导入转扫描件
* 5 档离线文档滤镜（智能去阴影、柔和灰度、高清黑白、彩色增艳、原图）与事后亮度/对比度再编辑
* 证件正反面一键拼 A4 画布，内置自定义斜纹防盗水印，全程离线零上传
* 高级 PDF 导出：页面拖拽调序、A4/Letter/原图排版、高清/标准/紧凑三档压缩与双层可搜索 OCR PDF
* 纯离线中英文 OCR 文字提取（支持一键复制、分享、导出 TXT），基于 Apache-2.0 协议的 Tesseract4Android 与 `tessdata_fast`
* 多页连续批量扫描、本地文档文件夹分组管理、预览页 90° 旋转、隐私马赛克/黑条涂抹与自由裁剪
* 内置 Ed25519 签名校验的浩科版本更新提醒（仅检查官方签名元数据，不上传用户文档或设备遥测）
* 完整适配 Android 10–16 分区存储（MediaStore）、简中/英文严格跟随系统首选第一语言与全面屏安全区

支持原作者
---------

原项目由 Claudemir Todo Bom 业余开发并开源。如果您喜欢这款软件，可自愿通过 [PayPal](https://www.paypal.com/cgi-bin/webscr?cmd=_s-xclick&hosted_button_id=X6XHVCPMRQEL4) 或比特币（`bitcoin:1H5tqKZoWdqkR54PGe9w67EzBnLXHBFmt9`）支持原作者。

第三方开源组件
-------------

* [OpenCV for Android](https://opencv.org/)（Apache-2.0）
* [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) 与 [tesseract-ocr/tessdata_fast](https://github.com/tesseract-ocr/tessdata_fast)（Apache-2.0）
* [iText 7](https://itextpdf.com/)（AGPL-3.0）
* [ZXing](https://github.com/zxing/zxing)（Apache-2.0）
* [Coil](https://github.com/coil-kt/coil)（Apache-2.0）
* [Markwon](https://github.com/noties/Markwon)（Apache-2.0）
* [TouchImageView](https://github.com/MikeOrtiz/TouchImageView)（MIT）
* [AndroidX 与 Material Components](https://developer.android.com/jetpack)（Apache-2.0）
