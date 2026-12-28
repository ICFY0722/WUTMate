# 依赖、模型与美术来源

随包说明见「我的 → 关于理小伴 → 开源许可」，原文位于 [assets/licenses](../app/src/main/assets/licenses)。Android 工程以 [app/build.gradle.kts](../app/build.gradle.kts) 为版本依据。下列为直接使用的主要软件和素材，运行时依赖还会包含各库的传递依赖。

| 组件 | 用途与来源 | 随包说明 |
| --- | --- | --- |
| AndroidX、Compose、Material 3、WorkManager、Biometric | [AndroidX](https://developer.android.com/jetpack/androidx) 及其依赖。原生界面、系统任务、验证 | Apache 2.0 及各组件归属 |
| Kotlin、Coroutines、Serialization | [Kotlin](https://github.com/JetBrains/kotlin)、[协程](https://github.com/Kotlin/kotlinx.coroutines)、[序列化](https://github.com/Kotlin/kotlinx.serialization) | Apache 2.0 |
| OkHttp 4.12.0 与 Okio | [网络库](https://github.com/square/okhttp)用于订阅、模型文件和用户授权的服务请求 | Apache 2.0 |
| Jsoup 1.21.2 | [校方网页列表解析器](https://jsoup.org/license) | jsoup.txt，来自实际 jar 的 MIT 许可 |
| ONNX Runtime Android 1.23.2 | [Microsoft](https://github.com/microsoft/onnxruntime/tree/v1.23.2)，CPU 运行离线 OCR | ONNXRuntime.txt、[上游第三方声明](https://github.com/microsoft/onnxruntime/blob/v1.23.2/ThirdPartyNotices.txt) |
| PP-OCRv4 中文检测与识别 | [RapidOCR 1.4.4](https://pypi.org/project/rapidocr-onnxruntime/1.4.4/) 发行包内的两份 ONNX 模型。原始权重来自 [PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR)，归 Baidu 与相关权利人 | PaddleOCR.txt、Apache-2.0.txt，权重未修改 |
| 文字识别字典 | 与 [PaddleOCR 2.7 的 ppocr_keys_v1.txt](https://github.com/PaddlePaddle/PaddleOCR/blob/release/2.7/ppocr/utils/ppocr_keys_v1.txt) 逐行核对，6623 行一致。应用保存换行格式可能不同 | [PaddleOCR 仓库许可](https://github.com/PaddlePaddle/PaddleOCR/blob/release/2.7/LICENSE) |
| llama.cpp 及 GGML | [固定提交 7b923e6](https://github.com/ggml-org/llama.cpp/tree/7b923e60af99239b876f33c192b736623ab573cf)，使用 CPU 与自编 JNI，见 [native/build.ps1](../native/build.ps1) | llama.cpp.txt 和 jsonhpp.txt，MIT |
| Lucide Static 0.544.0 | [Lucide](https://lucide.dev/license) 的 SVG 路径转换为 Android 矢量图 | Lucide.txt，ISC 及部分 Feather MIT |
| 校园插画与蓝色小鱼 | 专为本次个人项目生成。创作记录见 [ART.md](ART.md)，校园采用想象绘景 | 不代表学校官方形象 |

## 本机 OCR 资源核对

| 文件 | SHA-256 |
| --- | --- |
| ch_PP-OCRv4_det_infer.onnx | d2a7720d45a54257208b1e13e36a8479894cb74155a5efe29462512d42f49da9 |
| ch_PP-OCRv4_rec_infer.onnx | 48fc40f24f6d2a207a2b1091d3437eb3cc3eb6b676dc3ef9c37384005483683b |
| characters.txt | a1c84d9bdb9ab29043c58896224d32941783eb821629618416dcb08f12886492 |

GGUF 大模型不随 APK 或源码交付。下载前阅读[模型说明和上游仓库](MODELS.md)，自选模型由本人确认来源和使用权限。校方链接只用于订阅和阅读，不内置转载新闻或登录页面。测试用 JUnit、AndroidX Test、Compose 测试、MockWebServer 和独立发通知夹具只在对应测试源集运行。

## 掌上吾理互通

[TokenTeam 的掌上吾理](https://github.com/TokenTeam/iwut)是独立的开源项目，项目注明使用 [AGPL-3.0 或后续版本](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/LICENSE)。理小伴在 2026 年 12 月 27 日核对了公开版本 cefa901 的[本机专用日历](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/services/calendar-sync.ts)、[本地提醒](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/services/course-notification.ts)和[中文通知字段](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/lib/i18n/locales/zh.json)。

上述日历和通知功能仅使用互通所需的日历标识、应用包名、频道标识和通知标题。Android 日历查询、去重、事务和确认逻辑在本项目独立编写。交付物不捆绑上游客户端、代码、图标或服务器凭据。掌上吾理及 TokenTeam 名称仅用于说明兼容来源，双方没有官方合作或背书关系。学校网页内容归原发布方，网页回放样本不随安装包或源码分发。

## 本科教务兼容性参考

1.2.0 另核对了上述开源版本的[课表字段](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/services/course-import/bachelor-import.ts)、[成绩查询](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/services/grade-import.ts)、[考试服务](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/services/exam-import/bachelor-import.ts)和[考试字段](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/services/exam-import/parser.ts)。参考范围为入口、本人查询参数与数据格式。理小伴独立编写 Kotlin 查询和本地缓存，不引入上游的登录脚本、自动填充、角色切换、服务端或账号凭据。兼容性来自开源客户端观察，校方未对这些接口作第三方稳定性承诺。Android 端采用系统 [WebView CookieManager](https://developer.android.com/reference/android/webkit/CookieManager) 和[网址范围校验](https://developer.android.com/privacy-and-security/risks/unsafe-uri-loading)。

1.4.0 参考了掌上吾理公开的[统一认证交互](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/hooks/use-zhlgd-autologin.tsx)与校方登录页控件标识，独立实现本机授权、单次提交及原网页继续验证。使用 [Android Keystore](https://developer.android.com/privacy-and-security/keystore) 和 [WebView 消息端口](https://developer.android.com/reference/android/webkit/WebMessagePort)。理小伴与校方及上游团队没有官方集成关系。

1.7.0 对照同一版本的[成绩字段](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/services/grade-import.ts)与[教务通知行为](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/services/academic-notifications.ts)，独立实现 Kotlin 成绩对比、占位符识别、分数更正与 Android 本机通知。

1.9.0 核对了掌上吾理 cefa901 的[本科节次对照](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/services/course-time.ts)和[考务认证入口](https://github.com/TokenTeam/iwut/blob/cefa9014558cce4e6721aee5b651dbac0f8365e3/services/exam-import/bachelor-import.ts)。第七节的显示值与分钟字段有 5 分钟差异，这里取显示值 13:15。实际作息以校方为准。周课表使用本项目的 Compose 组件独立实现。
