# 技术决策

## 目标环境

Windows 11 家庭版中文 26300，ROG Strix G16 G614PR，Ryzen 9 8940HX 32 逻辑处理器，约 15.2 GiB 可见内存，RTX 5070 Ti Laptop。已找到 Zulu JDK 21.0.9、Docker CLI 和 Ollama 0.40.18 客户端。开始时 Ollama 服务未响应，ADB 未连接任何真机。WHPX 加速检查为可用。系统盘空间有限，单独放置 SDK、AVD 和 Gradle 用户目录，不修改全局环境。手机型号、内存和厂商限制必须在设备上检测。

## 应用分层

一个 app 模块按职责分包。纯 Kotlin 领域层计算学期、课程冲突、中文时间、消息归类、提醒和离线回答。Android 基础设施层承担 SQLite、Keystore、通知、WorkManager、AlarmManager 和文件选择。Compose 只消费不可变快照和状态流。持久化写入在后台事务内完成，成功后才发布状态。用 SQLiteOpenHelper 直接管理表、索引和全文检索，不要求数据库注解处理器。WUT 校园时间以北京时间为准。

只给来源适配器最小权限。外部数据经清洗、去重与证据校验，消息保留原文。模型层按统一接口切换，外部模型输出无操作权限。离线规则优先，不把应用运行绑定到 PC。默认不开云、监听、网页同步或自动下载。独立签名与包名隔离开发和正式测试。

## 选型依据

- [Android 17 SDK](https://developer.android.com/about/versions/17/setup-sdk) 与 [AGP 9.2 兼容表](https://developer.android.com/build/releases/agp-9-2-0-release-notes)。compileSdk 与 targetSdk 37，AGP 9.2.1，Kotlin 内置 2.2.10，Gradle 9.4.1，minSdk 28，目标为 ARM64 手机和 x86_64 模拟器。
- [Compose BOM](https://developer.android.com/develop/ui/compose/bom/bom-mapping)、[WorkManager](https://developer.android.com/jetpack/androidx/releases/work)、[闹钟调度](https://developer.android.com/develop/background-work/services/alarms/schedule)、[通知监听](https://developer.android.com/reference/android/service/notification/NotificationListenerService)。
- [llama.cpp Android](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md) 可在本机直接加载 GGUF，选用 NDK + CPU。对比 [MLC](https://llm.mlc.ai/docs/deploy/android.html) 需适配编译的模型库，[LiteRT-LM](https://ai.google.dev/edge/litert-lm/overview) 需要相应模型格式，本版优先统一 GGUF 导入路径。未在目标手机上实测这些方案间的性能差异。
- 截图与 PDF 考虑中文及离线隐私，选择 [PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR) 小型文字检测与识别模型和 [ONNX Runtime](https://onnxruntime.ai/docs/tutorials/mobile/) CPU，不调用云 OCR。模型来源与许可见应用 assets/licenses。

## 关键实现

- domain 下的 Agenda、Alerts、ChineseTime、Analysis、Assistant、Sources、Campus、Mail、Backups 和 WidgetCards 只依赖 JVM。Android 层包含 data/Store、data/Vault、notify、sources、widgets、io 和 ai。ui/Hub 保存导航和异步任务，ui/Root 承载主界面。没有用户行为统计 SDK。
- [Android 密码学建议](https://developer.android.com/privacy-and-security/cryptography)下使用 Keystore 的 AES-GCM 保护接口与邮箱凭据。可迁移的备份使用独立密码、随机参数和版本头鉴别，恢复不能引入来源权限、模型地址或执行指令。SQLite 在应用沙盒中保存，应用锁负责界面访问，不等同于给整个数据库单独上锁。
- 公开栏目和邮件共享 CampusSource 和输入归档路径，站点限制见 docs/CHANNELS.md。定期联网、维护和受电量限制的复核使用 WorkManager；提醒独立使用 AlarmManager。用标准 [桌面组件](https://developer.android.com/develop/ui/views/appwidgets) 跟随数据变更与系统定时刷新，支持横纵缩放。
- 本机模型仅通过 JNI 字节数组传递输入和结果，串行推理、空闲释放，导入文件在应用私有目录。接口模式使用 OkHttp，绑定服务商和地址，禁止重定向与外部不安全传输。[Android 17 局域网权限](https://developer.android.com/privacy-and-security/local-network-permission)仅在本机模型之外的局域网 Ollama 路径需要。说明见 docs/MODELS.md。

## 签名版可运行性

调试版与签名版使用不同的包名和数据目录。Release 启用 R8 和资源压缩。WorkManager 用反射创建其内部 Room 数据库，应用自身仍使用 SQLiteOpenHelper。[AGP 9 严格完整模式](https://developer.android.com/topic/performance/app-optimization/add-keep-rules)下仅保留类型并不会保留无参构造器。在 app/proguard-rules.pro 中显式保护 WorkDatabase_Impl 的无参构造、JNI 入口与 ONNX Runtime 接口。tools/verify_apks.py 直接检查压缩后 DEX 内的公开构造器；tools/check_release_start.py 在专用模拟器上核对安装、启动、内容渲染和前台存活。仍须从真实界面测试签名版文件导入、原生模型和通知。

MainActivity 使用 FragmentActivity 承载系统身份验证。显式依赖 [AndroidX Fragment 1.8.9](https://developer.android.com/jetpack/androidx/releases/fragment#1.8.9)，避免仅由 biometric 1.1.0 传递旧版 1.2.5，后者会拒绝 ActivityResultRegistry 发出的请求码。选取图片、文件、音频、保存备份和请求权限都走系统 Activity Result，设备缺少对应页面或策略拒绝时显示原因。

## 模型文件和网络中断

- 导入、下载前在 IO 线程查询 [StorageManager 可分配空间](https://developer.android.com/reference/android/os/storage/StorageManager#getAllocatableBytes(java.util.UUID)) 与 [StatFs 当前空闲空间](https://developer.android.com/reference/android/os/StatFs#getAvailableBytes())，取较小值，另留 200 MiB。写入中继续核对剩余空间，应用不主动请求系统清理其他缓存。
- 官方文件按目录中固定的长度与 SHA-256 验证。每个任务记录 WorkManager 请求 ID。暂停与删除会先核对任务，停止网络和流写入。新任务不会采用旧任务的完成回调。文件被改名而数据库尚未落盘时，下次执行先校验成品。队列缺失时保留片段并显示暂停，避免自行重启下载。支持自选 GGUF，文件头检查只识别格式，不能替代可信文件来源。
- 分段响应要验证起止和完整长度。返回整份文件时从头写入，文件完整后先验摘要再公布。io/HttpCalls 负责在协程取消时结束 OkHttp 请求。接口权限与预算在同一数据事务中核验，用户撤销授权会中止等待及后续重试。已发送的数据无法收回，超时和不确定的计费保留预估扣减。

## 应用锁的生命周期

开启与关闭都调用系统身份验证。锁定时只渲染验证页，延后处理分享和通知跳转，后台切换立即关闭访问并在页面恢复到 RESUMED 后启动验证。ViewModel 只暂存请求类型，避免旋转屏幕时保留旧窗口引用。用户取消后可手动重试。锁定选项开启期间遮蔽组件及通知，禁用通知里的直接完成动作并为窗口设置 FLAG_SECURE。应用锁控制界面访问，数据库依靠系统应用沙箱，导出的备份另用独立密码保护。

## 消息与大记录的一致性

- 原文始终保留在 Notice 和 Origin 中。工作序号、课程别名仅用于匹配，来源或课程冲突时保留未关联记录。确认状态独立于规则和模型判断。人工核对后停止自动复核，已开始的模型推理提交前对照原文、采集状态和核对时间。
- 消息清理同时更新课表和修订内的来源引用。保留仍然有效的课表内容及其可撤销性。恢复只覆盖预览时核对过的内容，数据变化后重新选择备份。费用统计与设备应用锁不随备份转移。
- SQLite 按记录类别保存 JSON。查询把超过 512 KiB 的内容改为仅返回长度和行号，按 128 KiB 读取二进制片段，合并后再解码 UTF-8，防止截断汉字或跨平面字符。批量删除按 300 个标识分组，整类清空时一次清除该类索引。此变更不修改数据库版本。

## 文件导入的边界

- 系统只接受用户选中的 content URI。Documents 在独立线程串行处理输入流，临时文件限制为 36 MiB，退出时清理。Android 9 自动测试用内存流覆盖同一读取路径，Android 17 还通过 MediaStore 下载集合及系统选择器走查。
- Sheets 按 ZIP 内指定成员和 XML 事件读取 XLSX、ODS，不向磁盘展开目录，不执行宏、公式或外部引用。只读取已有结果，缺少结果标待核。LegacySheet 读取首张旧版表格的常用数字、标签及共享字符串。SheetRows 保留列号、在展开字符串时限制预览、提示检查多表和超限结果。用户仍须在导入页确认。
- Excel 工作簿中的日期依据文件的 1900 或 1904 设置转换，按课表列名区分教室号、日期和时间。格式依据见 [Excel 日期系统](https://support.microsoft.com/zh-cn/excel/date-systems-in-excel) 和 [工作簿属性](https://learn.microsoft.com/en-us/dotnet/api/documentformat.openxml.spreadsheet.workbookproperties.date1904?view=openxml-3.0.1)。
- 旧格式参照微软的 [记录编号](https://learn.microsoft.com/en-us/openspecs/office_file_formats/ms-xls/43684742-8fcd-4fcd-92df-157d8d7241f9)、[日期标识](https://learn.microsoft.com/en-us/openspecs/office_file_formats/ms-xls/4a5e900a-0eb0-4355-8fc1-81aab8f46e8b)、[连续数字单元格](https://learn.microsoft.com/en-us/openspecs/office_file_formats/ms-xls/d125fec1-fc58-4e11-8e87-762a762e0a3b)及[文本延续记录](https://learn.microsoft.com/en-us/openspecs/office_file_formats/ms-xls/173d9f51-e5d3-43da-8de2-be7f22e119b9)。

## 周期待办与提醒回执

- 新周期记录追加在原有 Todo 的可选 cycles 字段，保留原 previousDue 和 completions。缺字段按空表读取。逐轮保存下个截止日、原定月日、子任务标题顺序摘要及已勾选下标，最多 500 轮。备份校验同时检查周期数据。普通记录和数据库版本保持不变。
- 固定时刻和创建时提醒的回执独立于截止时间。轮转后，只有晚于上次完成时间的提醒基准才生效。用户明确忽略或稍后提醒的动作同时关联原始提醒组及固定时刻，不因改期而重发。
- 通知操作绑定当前提醒依据，在数据库写入队列中核对原回执、忽略状态和绑定信息。过期操作不会修改待办。按类别或单项更新通知设置会撤回相应旧通知，不覆盖 Android 系统渠道设置。

## 自动收取与校内访问

- `domain/Campus.kt` 固定每个栏目、解析规则与文章路径。来源由学校公开的[服务目录](https://www.whut.edu.cn/ksfw/xs/)与[组织机构](https://www.whut.edu.cn/xuexiaogaikuang/zzjg/)核实。对外只读，不带身份信息。禁止自由跳转、地址参数、任意主机、登录页和附件。HTTP 仅为明确列出的学校入口及另行配置的局域网模型使用。HTTPS 失败后没有自动降级。
- `domain/CampusReader` 按列表显示日期解析记录，最多检查三页，解析器只理解指定翻页标记。近期每轮每源最多尝试六份正文，超出额度的后续补收。原先只有标题的老订阅需扩权后才允许读取正文。网页摘录不进入后台模型分析，也不自动落入待办或课表。
- 公开列表中有指向综合信息网的通知。仅保留可验证的校内链接及公开标题。另行订阅校内来源后才会由综合信息网适配器请求同源正文。补收匹配本机收取凭据、原始来源授权、链接和七天窗口。按来源和网页地址合并证据，避免重复；已核对结果保持原样。
- `sources/Jobs` 注册 [WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work) 和[网络回调](https://developer.android.com/develop/connectivity/network-ops/reading-network-state)。负责网络恢复和到期检查。公开栏目和邮箱的成功同步保持配置间隔。工作线程请求前、写入前重新核对授权，网页按主机串行、总并发上限三。学校综合信息网要求可用的无线、以太网或 VPN 路由，Android 17 起核对本地网络权限，不读取 Wi-Fi 名称或设备位置。

- 默认网络切换到可用的 Wi-Fi、以太网或 VPN 后，若综合信息网已订阅且具有本地网络权限，单独排入 campus-arrival-v1。首次注册时已有网络仅为失败、未完整或有正文待重试的校内来源补排。保留至少 8 秒的连接稳定时间，距前次尝试不足两分钟时等到满两分钟。连续切换合并到一份任务。任务在持有主机锁后复核订阅标识、权限、路由和前次收取时间。暂停校内订阅取消该任务，其他公开订阅可继续。
- 运行时网络回调依赖进程存活。应用未运行时由周期工作检查到期状态，Android 省电、休眠和强制停止可能延迟或阻止任务。不采集 SSID，不据此断言用户处于校园内。校内页面仍要由学校网络放行且通过内容校验。

## 掌上吾理课表和提醒

- `sources/IwutBridge` 通过[系统日历提供器](https://developer.android.com/identity/providers/calendar-provider)查找类型为 LOCAL、账户与所有者均为 iwut.tokenteam.dev、内部名称为 iwut_schedule 的日历。仅授予 READ_CALENDAR 时才可查询。测试 APK 用独立 UID 生成受控事件，调试版和签名版都不要求 WRITE_CALENDAR。
- `domain/Iwut` 使用上海时区处理今天起 183 天的实例。只取名称、日期、起止时刻、地点及首行教师字段。忽略全天、取消、跨天和不完整事件。稳定的课次标识用于去重。仅原样保留的本来源课程可出现在消失建议，空结果或解析缺失不建议移除。核对时重新检查预览和当前课程，确认后与其他修订共用事务和撤销机制。
- 续查由单独的本机任务负责，不要求网络。权限或应用内开关关闭后清除未应用预览，授权状态不写入可迁移备份。通知路径使用独立白名单与系统授权，只处理原应用支持的课程和考试提醒等非聊天事件。识别为新成绩的标题直接转成通用提示，跳过详情正文。上游资料见[第三方说明](docs/THIRD_PARTY.md)。

## 学校账号与教务查询

- `ui/AcademicPage` 提供知情确认与学校登录窗口。仅允许校方统一认证及本科教务两个 HTTPS 主机，不接收来自 Intent 的登录地址。禁止文件和内容协议、混合内容、第三方 Cookie 及本地脚本桥。首次手动登录由 WebView 和学校完成，应用不从学校页面提取密码。密码自动登录使用单独授权和独立的 WebView。教务和登录窗口均使用屏幕保护。系统 WebView 由设备提供，校方可能要求额外认证。
- `domain/Academic` 仅定义本人教务查询所需的固定 JSON 接口和字段。读取本人身份后绑定学号摘要，课程参数来自当前会话，不提供输入他人学号的能力。登录、开启同步后的刷新及单次导入均可请求本人本科生上下文。不处理登录后 HTML。读取结束再次核对账号及学期，发生变化则整批放弃。课表周次对应位由学期首周换算，时刻使用本机节次。考试日期无法确认时保留在待核对列表中，不创建虚构时间。
- `sources/AcademicSync` 仅使用本应用 WebView 在当前教务 HTTPS 地址上有效的会话。使用系统证书校验，禁用 HTTP 跳转、正文日志和 HTTP 客户端的请求重放。每次请求限时 16 秒、响应限 150 万字节，整轮限时 125 秒。使用互斥锁串行处理后台、手动刷新、暂停、确认和退出。教务会话过期时，按自动恢复开关尝试校方单点登录，需要本人确认时停止周期工作。3 小时周期由 WorkManager 调度，系统可延迟。已授权密码自动登录的用户可在统一认证过期后重新登录。
- 用 Vault 在本机加密保存独立的查询快照，包含各分项最后成功时间、课程、考试、成绩及账号摘要。授权导入的日程进入主库和常规日历导出。加密备份不含会话或教务快照。退出、移除本机授权、从备份恢复均清除查询缓存和应用内学校会话。网络错误或不完整的成绩分页保留上次结果。新学期不沿用上一学期的课程和考试预览。独立的校内订阅不使用教务会话。

## 自动恢复教务登录

- `domain/OfficeRecovery.kt` 负责授权范围、一次重试、状态兼容及冷却。仅对已绑定本人的非交互刷新启用。1.2.0 旧缓存中已知的普通过期状态可以重试，因身份变化或密钥不可用而停用的账号不能自动重试。首次登录仍由本人完成。手动登录与普通查询不会递归发起恢复。
- 采用 [CAS gateway](https://apereo.github.io/cas/development/protocol/CAS-Protocol-Specification.html) 非交互方式。只访问固定的统一认证入口及经严格校验的本科教务回跳，分别使用本应用 WebView 中各地址匹配的 Cookie。禁用自动跟随跳转。无票据、异常域名、错误路径、额外参数或要求交互时停止。此步骤不使用密码。临时返回地址不写入持久层或日志。
- 只有在学号摘要与原绑定匹配且读完后学号和学期仍一致时才更新。若分项需要独立确认，仍保留能通过最终身份核对的结果。自动恢复时间随加密快照保存，退出时清除。网络异常不触发循环重试。
- 登录窗口使用 [Android WebView 自动填充](https://developer.android.com/reference/android/webkit/WebView) 和 [AutofillManager](https://developer.android.com/reference/android/view/autofill/AutofillManager)。填充选择与系统记录由用户和系统服务控制，系统管理器未启用时提供设置入口。

## 选择性保存统一认证密码

- 首次手动登录并比对教务身份后，用户可单独开启密码自动登录。学号和密码不写入 AcademicSnapshot。SchoolGrant 通过单独的 Vault 项存储，使用 Android Keystore 密钥与 AES-GCM，绑定用途。应用不会从登录页获取已有密码。此项授权允许后台解密，不能防御已控制应用进程或手机的攻击者。
- 仅在教务读取失效且单点登录未恢复后，才使用 SchoolSignIn。限制 HTTPS 主机和登录页完整地址，检查密码输入框、学号、提交按钮和表单目标。WebView 通过限定目标源的一次消息端口传递输入，密码不拼接进脚本。不会注册原生 JavaScript 接口。学校页面及其脚本是受信任的接收方。版本变更、加载失败和没有 WebView 时保留手动入口。
- 发出输入前同步落盘待确认状态，防止多次尝试。仅在重新核实本人教务身份后解除。识别到验证码时不读取短信，在进程内短暂保留页面供本人继续验证。通知不含个人字段。用户关闭授权、退出或清除时删除加密记录。连接校园网的通知订阅与此权限独立。

## 本科课表与考务应用

登录同步、定期刷新或手动导入时，在受限 WebView 的校方固定入口内使用本人会话，按学号和学期复核身份。课程先查询课表再查询校历，考试等待校方考务应用初始化并使用其 JSON 查询。两个入口均不读取页面正文，不使用 JavaScript 原生桥，不把数据写入日志。暂停自动同步后的普通刷新优先使用原有 JSON 接口，返回不完整时尝试对应应用。学号或学期不一致时停止处理。

只有本轮更新成功的日程进入合并。不同的新增日程重叠可并存，同名冲突或调课与个人日程冲突时留待核对，待定项目仅保留在预览。写入时重新检查当前日程和节次，以一次修改记录支持整批撤销。

`domain/AcademicCalendar` 在账号与学期范围内保存教务版本标识、课程号及课序号的摘要和最近写入的本机版本。完全相同的记录不重复写入。先按课程标识或名称区分，按时段、日期、周次和唯一余项匹配，沿用本机 ID。遇到手动编辑、撤销、个人日程冲突或多义匹配保留原安排，不根据消失记录自动删课。映射随查询缓存加密保存。SQLite 的日程和修改记录在一次事务中提交，查询缓存单独落盘。

升级或重新开启同步后，WorkManager 安排一次补查。应用进程运行时独立观察默认网络，覆盖未开启校内通知的情况。分项失败后切回可用无线、有线或 VPN 路由可提前补查，最短间隔 5 分钟。后台任务与手动刷新共用账号锁和写入路径。

## 教务变动提醒

- `domain/OfficeChanges` 逐项比较同一账号、同一学期两次成功查询的校方数据，沿用 `AcademicCalendar` 的课次配对规则，避免把本机编辑和撤销发成学校通知。每个分项首次成功只建立基线。不完整的课表不推断缺失，未返回或不明确的安排标为待核对。
- `AcademicSync` 在保存本次基线和变动明细后，每轮至多提交一条通知。最新一轮始终完整保存，之前的整批记录按时间倒序保留，合计最多 12 批，历史条目总预算为 2000 项。记录随校方缓存加密保存，退出学校账号时清除。新增权限或恢复通知不会重放旧批次。
- `Notifier` 使用单独的系统通知渠道，按调课提醒的响铃、振动和免打扰策略投递。锁屏隐藏，默认解锁后可阅读对比。应用锁、全局隐藏详情或用户自定义的只显示类别设置生效时，仅显示查看提示。通知使用固定入口，不传递课程或个人字段。点击进入受保护的变动页。

## 学期与累计成绩统计

`domain/GradeReport` 从当前有效的成绩查询结果派生，只在本机内存计算。新成绩、成绩更正、重开加密缓存时重新生成。独立统计不写入数据库、备份或通知。学期视图使用相同的成绩折算规则，再按所属学期筛选。计算依据见[本科生学籍管理规定第十六、二十五、二十九和三十二条](https://stle.whut.edu.cn/bks/jxwj/202611/P020261116387599822745.pdf)。

计算保留十进制精度，最终平均值四舍五入显示两位。分别累加绩点乘学分、成绩乘学分，再除以纳入计算的学分总量。通过的课程才获得学分。百分制及学校规定的五级、两级制分别折算。缺少有效成绩或学分时保留记录并显示未计入原因。

同一门课优先使用课程号摘要归组，其次使用原成绩编号摘要。无编号时普通课程按学期、名称和学分区分，带重修标记的记录只尝试关联唯一匹配的旧课。按成绩所属学期和考试类型排列考核顺序，累计统计默认取最高绩点，也能选择首次合格。未明确显示原考核结果的重修通过暂按 1.00 绩点估算并提示。单学期统计只计该学期的考核。课程替换、特殊认定和学院推免要求不在通用估算内。

## 成绩发布与更正

- `domain/GradeUpdate` 只比较同一账号两次成功的完整成绩查询，沿用原有分页和最终身份校验。历次成绩跨学期返回，按成绩所属学期、课程编号摘要、重修重考标记区分。旧版记录缺少编号时用课程名称匹配。先消去不变项目，再识别能唯一对应的更正。未发布占位符不算成绩，零分、等级、合格与不合格等保留。首次查询只建立基线。
- 查询结果、临时消失的已知成绩和至多 12 批出分记录随账号快照加密保存，退出时清除。先落盘再提交通知，无权限、关闭提醒或重新开启时不重放历史。出分记录使用独立的受保护视图，不写入主库、日程、对话或导出备份。
- 成绩通知与日程通知使用不同的系统渠道和标识，按重要通知的响铃和免打扰策略投递。锁屏隐藏，未开启详情保护时显示课程和分数。点击通知只传固定路由，页面在应用解锁后加载记录。

## 1.9.0 周课表和考务

本科同步对未改动的默认节次使用独立 16 节映射，不修改 Term 和手工课的时间。取到校历首周且用户没有设置学期时，周标题使用校历。分页要求总数一致、每页有效且不重复，上限 25 页、500 行。坏行单独记录，保留其余有效结果。考务先访问固定的校方统一认证服务，进入指定考务页面后才执行查询，并核对账号和学期。解析根对象、data、datas 下的数组或 rows，无法确定时间的项目只供核对。

已开启自动同步的旧缓存首次载入后安排补查。教务间重叠可并存，手动日程和无法明确配对的更改仍受保护。周网格根据实际时刻和节次定位，重叠块链接至日视图。考试汇总在受保护界面内展示教务与本机的差异。

## 1.10.0 教务核对与补齐

AcademicCalendar 分开判断校方记录、本机实际课次和历史链接。以学期、账号和本轮查询时间隔离数据，按来源标识、唯一对应的变更及对应日期的实际课次进行匹配。未出现在本机且能明确识别的课次和已排考试可补齐，使用原本机 ID 或确定性来源 ID。校方时间变动和漏导同时出现时取新值。匹配的手工课或周期课只计数，不会转为托管日程。

修改记录按新到旧识别删除与撤销，已识别的移除意图保存在加密 OfficeLink，避免修改记录滚出窗口后重复添加。单次写入仍通过 Store.update 事务和可撤销 Revision 完成，按实际合并结果再核对覆盖数量。OfficeChanges 仅比较校方两次结果。前台和网络切换发现缺口时允许提前安排核对，最短间隔 5 分钟，后台任务在锁内重新判断。无法确认身份、过期、暂停或分项读取失败时不会根据之前的缓存自动写入。

## 1.11.0 补齐与异常通知

AcademicCalendar 从实际写入的补齐项生成明细，未匹配项只使用校方字段和固定原因。临时结果不序列化到快照。写入失败时舍弃补齐明细，报告写入失败。AcademicSync 在写入结束后合并本轮校方变动、补齐和未导入项，先加密保存基线与历史，再使用既有 OFFICE_REF 通知入口。单个模块查询失败不会清除上次行级问题的去重信息。去重按账号、学期及问题类别处理，不受响应顺序影响。历史 OfficeChanges 的新增字段默认空列表。

## 1.12.0 自动补查

AcademicSnapshot 在加密缓存中记录断网状态、未完成课次的来源 ID 与重试轮数。课表和考试独立保留失败状态，切换学期重置。WorkManager 的唯一单次任务 personal-office-retry-v1 要求 CONNECTED，首次按上次检查后的五分钟冷却安排，持续失败时按 10 分钟和 20 分钟退避。保留既有周期任务及默认路由回调，以兼容校内可用但系统外网验证未通过的网络。所有入口在账号锁内检查授权、重试条件和间隔，关闭同步或退出会撤销排队任务。

自动补齐仍然依赖本轮完整身份核对和实际日程写入。标记之前失败的分项、上次无法解析的记录、待排考试以及冲突解除后真正写入的日程。新增校方条目与补齐明细去重，其他时间、地点变更仍可查看。任务标签不包含账号、密码或课程内容。

## 1.13.0 教务联网唤醒

通过 [ConnectivityManager.registerNetworkCallback](https://developer.android.com/reference/android/net/ConnectivityManager#registerNetworkCallback(android.net.NetworkRequest,%20android.app.PendingIntent)) 注册显式不可变广播。系统持有 PendingIntent，普通进程回收后可投递给未导出的 SchoolNetworkReceiver。冷启动复用已有令牌，开机和覆盖安装时按授权重建，暂停或退出时注销。模拟器实测系统投递后可能撤销监听，即使令牌仍然存在。断网后和离线启动时延迟重建监听。无新增权限，不读取 SSID，无常驻服务。[Android 15 起强行停止将取消待处理 Intent](https://developer.android.com/about/versions/15/behavior-changes-all#enhanced-stop-states)。

接收器只负责复核开关并提交 WorkManager 唯一任务 personal-office-network-v1。任务延迟为距上次核对满 5 分钟的剩余时间加 8 秒。执行时加锁复核当前默认网络、账号、交互验证和间隔，沿用原有课表与考试核对、写入和通知流程。默认网络尚未就绪时最多退避重试三次。保留进程内监听、失败重试及约 3 小时的周期工作。

另用 [WorkManager 网络约束](https://developer.android.com/reference/kotlin/androidx/work/Constraints.Builder.html) 注册独立的周期任务 personal-office-route-v1，覆盖进程已被回收且系统已释放监听的情况。周期设为 15 分钟，实际执行由系统调度。仅在适用网络上检查当前连接与上次核对时的系统网络句柄。句柄只放入本机加密教务快照，不记录网络名称。连接未变且没有等待联网时跳过，不按 15 分钟频率查询教务。

## 1.14.0 重启恢复

沿用未导出的 AlertReceiver，在 BOOT_COMPLETED 和 MY_PACKAGE_REPLACED 时提交唯一的一次性 WorkManager 任务 school-restore-v1。接收器只等待任务持久化。存储仍在[首次解锁后可用的凭据加密区](https://developer.android.com/privacy-and-security/direct-boot)，不在直接启动区保存账号、会话或学校数据。

恢复工作无需联网。两个分支各自加载最新授权并恢复定时任务和网络监听。默认网络已就绪时立即安排核对，忽略重启前可能重复使用的网络句柄。教务沿用身份校验后分项读取课表、考试和成绩的流程。综合信息网使用单独的 PendingIntent、网络约束周期工作 campus-route-v1 和唯一单次工作 campus-arrival-v1。接收器不信任外部传参，实际请求在锁内复查订阅标识、权限、路由和两分钟间隔。暂停单个来源仅撤销对应监听与队列。
