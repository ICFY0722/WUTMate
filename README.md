# 理小伴 · WUT Mate

面向武汉理工大学学生的 Android 校园助手。没有课表时可以从文件、图片或本人教务账号导入。没有网络时，照样能查看日程、记录待办、使用中文文字识别和接收已设置的提醒。

**[下载安装包](https://github.com/ICFY0722/WUTMate/releases/latest) · [安装与备份](docs/INSTALL.md) · [功能清单](docs/FEATURES.md) · [技术架构](ARCHITECTURE.md)**

![理小伴校园插画](app/src/main/res/drawable-nodpi/campus.png)

## 第一次使用

1. 在 Releases 下载签名版 APK。支持 Android 9 及以上的 ARM64 手机和 x86_64 模拟器。安装后在「我的」编辑个人档案，先核对学期起始日和节次。
2. 在「我的 → 学校账号」登录本人本科账号。登录成功后自动导入课表和考试，之后约每 3 小时检查变动，更新能明确对应的调课、考场和座位。已开启自动同步的用户升级后打开应用即可安排补查。冲突、手动修改和校方不再返回的日程会保留，去「学校账号」核对。允许通知后，同一次同步的变动会合并提醒，点按查看原安排与新安排。在「学校账号 → 查看变动记录」可回看近期变化。每批写入可在「课表 → 修改记录」撤销。
3. 在「消息」订阅需要的栏目。综合信息网需要学校允许的网络。切回校园 Wi-Fi 后应用会尝试检查更新。

**成绩统计** 在「我的 → 学校账号 → 成绩统计」查看平均绩点、加权平均分和已修学分。支持按学期筛选，并列出每门课的折算结果。新成绩和更正同步后自动重算。详见[计算方法](docs/CHANNELS.md)。

**出分通知** 允许系统通知后，教务同步发现新成绩或更正会单独提醒，解锁后默认显示课程名和分数。点通知或进入「我的 → 学校账号 → 查看出分记录」查看明细。首次查询不补发历史成绩。可关闭成绩通知或开启「隐藏通知与组件详情」。

## 登录与隐私

密码自动登录默认关闭。首次通过学校认证并核实本人身份后，可单独授权在本机加密保存学号和密码。统一认证失效时最多尝试一次，验证码由本人在校方网页完成。允许通知后可接收验证提醒。关闭密码自动登录或退出学校账号即可删除保存的密码。

本项目由个人独立开发，未获学校官方认证。教务同步和自动登录仍处于试用阶段，真实账号、校园网和不同设备的后台行为需要实际验证。重要通知和成绩请以学校系统为准。请勿在 Issue 中提供学号、密码、验证码、回跳链接、会话或含个人信息的截图。

| 想做什么 | 去哪里 |
| --- | --- |
| 安装、导入课表、备份及换机 | [安装和入门](docs/INSTALL.md) |
| 开启提醒，排查锁屏或省电问题 | [一加手机设置](docs/ONEPLUS.md) |
| 订阅学校与学院、同步掌上吾理、配置群聊和邮箱 | [消息采集和覆盖范围](docs/CHANNELS.md) |
| 选择本机模型、局域网 Ollama 或外部 API | [模型及接口](docs/MODELS.md) |
| 检查学校账号登录和同步设置 | [授权、验证码和撤销方法](docs/CHANNELS.md) |
| 了解插画和依赖来源 | [视觉资源](docs/ART.md) · [第三方许可](docs/THIRD_PARTY.md) |

## 在 Android Studio 中运行

解压源码后，打开含 `settings.gradle.kts` 的 WUTMate 文件夹。使用 Android SDK Platform 37、Build Tools 36.0.0、JDK 17 或 21。选择 Gradle Wrapper 9.4.1，同步后运行 app。首次构建需要从 Google Maven、Maven Central 及 Gradle 仓库获取依赖。支持 Android 9 及以上的 64 位 ARM 和 x86_64 设备。工程内已提供两个架构的推理库，无需先安装 NDK 或启动电脑上的模型服务。

在项目根目录打开 PowerShell 运行下列命令。其他系统使用 `./gradlew`。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
.\gradlew.bat :app:lintDebug :app:lintRelease
.\gradlew.bat :app:assembleRelease
```

输出在 `app/build/outputs/apk/`。普通源码环境会生成未签名的 Release。使用自己的签名时，可选 Android Studio 的签名 APK 向导，或在项目根的本机专用 `signing.properties` 指定 `storeFile` 与 `keyAlias`，通过进程环境变量 `WUT_MATE_STOREPASS` 提供口令。使用自有新签名无法覆盖已安装的其他签名版本。签名材料、个人配置和备份均不随源码分发。已签名的两包可使用 `python tools/verify_apks.py` 检查，需 Python 3.10 以上、Java 和环境变量 ANDROID_HOME。

## 周课表和考试安排

打开「课表」即可按节次查看一周，点课程看详情，点日期或重叠的格子看当天，点「列表」切回原来的周清单。「考试安排」汇总已排、待排和过去的考试。已开启自动同步的旧版用户升级后打开应用会安排一次补查。若仍缺课，请在「我的 → 学校账号 → 课表」检查未排入的条目及自定义作息。
