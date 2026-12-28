package cn.wutmate.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
fun newId() = UUID.randomUUID().toString()
fun now() = System.currentTimeMillis()
const val MINUTE = 60_000L
const val DAY = 86_400_000L

@Serializable
data class Profile(
    val nickname: String = "同学", val school: String = "武汉理工大学", val grade: String = "",
    val major: String = "", val group: String = "", val campus: String = "",
    val interests: List<String> = emptyList(),
    val people: String = "", val clubs: String = "", val goals: String = "", val routine: String = "",
    val interestsExtra: String = ""
)
@Serializable data class Memory(val id: String = newId(), val word: String, val prefer: Boolean = true, val note: String = "")

@Serializable data class Period(val start: Int, val end: Int)
fun defaultPeriods() = listOf(480, 535, 605, 660, 840, 895, 965, 1020, 1140, 1195, 1250).map { Period(it, it + 45) }

@Serializable data class Term(
    val monday: Long = 0, val weeks: Int = 20, val slots: List<Period> = defaultPeriods(),
    val holidays: Map<Long, Long> = emptyMap() // date -> 0 if day off, teaching date otherwise
)

@Serializable
data class Course(
    val id: String = newId(), val name: String = "", val teacher: String = "",
    val place: String = "", val campus: String = "", val color: Int = 0,
    val weekday: Int = 1, val weeks: List<Int> = emptyList(), val onDay: Long = 0,
    val start: Int = 480, val end: Int = 580, val exam: Boolean = false,
    val cancelled: Set<Long> = emptySet(), val memo: String = "", val sourceId: String = "",
    val fromSlot: Int = 0, val toSlot: Int = 0, val rule: AlertRule? = null
)
@Serializable data class Revision(
    val id: String = newId(), val at: Long = now(), val label: String,
    val before: List<Course>, val after: List<Course>, val sourceId: String = "",
    val oldTerm: Term? = null, val newTerm: Term? = null, val undone: Boolean = false
)
@Serializable data class Step(val label: String, val done: Boolean = false)
@Serializable data class Attachment(val uri: String, val title: String)
@Serializable data class TodoCycle(
    val nextDue: Long, val monthDay: Int = 0, val stepLabels: String = "", val checked: List<Int> = emptyList()
)
@Serializable enum class Repeat(val label: String) { NONE("不重复"), DAILY("每天"), WEEKDAY("工作日"), WEEKLY("每周"), MONTHLY("每月") }
@Serializable data class Todo(
    val id: String = newId(), val title: String = "", val due: Long = 0, val priority: Int = 1,
    val tags: List<String> = emptyList(), val note: String = "", val steps: List<Step> = emptyList(),
    val files: List<Attachment> = emptyList(), val repeat: Repeat = Repeat.NONE,
    val sources: List<String> = emptyList(), val courseId: String = "", val created: Long = now(),
    val finished: Long = 0, val completions: List<Long> = emptyList(), val previousDue: List<Long> = emptyList(),
    val rule: AlertRule? = null, val updated: Long = created, val auto: Boolean = false,
    val history: List<String> = emptyList(), val cycles: List<TodoCycle> = emptyList()
) { val done get() = finished > 0 }

@Serializable enum class Topic(val label: String) {
    URGENT("紧急处理"), IMPORTANT("重要通知"), WORK("作业任务"), EXAM("考试安排"), CHANGE("课程变动"),
    CLASS("班级事务"), LIFE("校园生活"), EVENT("竞赛活动"), INTEREST("可能感兴趣"), OTHER("无关消息"), REVIEW("待人工确认")
}
@Serializable data class Findings(
    val topic: Topic = Topic.REVIEW, val headline: String = "", val summary: String = "",
    val grade: String = "", val major: String = "", val group: String = "", val campus: String = "",
    val course: String = "", val deadline: Long = 0, val timeEvidence: String = "",
    val location: String = "", val platform: String = "", val mandatory: Boolean? = null,
    val action: Boolean = false, val change: String = "", val urgency: Int = 0,
    val reason: String = "", val confidence: Int = 0, val related: Boolean? = null,
    val correction: String = "", val engine: String = "本机规则", val review: Boolean = false
) {
    val important get() = urgency >= 2 || topic in setOf(Topic.CHANGE, Topic.EXAM, Topic.URGENT, Topic.IMPORTANT)
}
@Serializable data class Origin(val name: String, val at: Long, val link: String = "", val body: String = "", val dateOnly:Boolean=false, val excerpt:Boolean=false)
@Serializable data class Notice(
    val id: String = newId(), val text: String, val origins: List<Origin>, val at: Long, val key: String,
    val info: Findings, val read: Boolean = false, val archived: Boolean = false, val pinned: Boolean = false,
    val linkedId: String = "", val received: Long = now(), val rule: AlertRule? = null,
    val analysisPending: Boolean = false, val scheduleHandled: Boolean = false, val attempts: Int = 0,
    val reviewedAt: Long = 0
) {
    val reviewPending get()=info.review && !scheduleHandled && reviewedAt<=0
    val category get()=if(info.topic==Topic.REVIEW && reviewedAt>0)"已核对" else info.topic.label
    fun review(confirmed:Boolean,at:Long=now())=copy(reviewedAt=if(confirmed)at else 0L,
        analysisPending=analysisPending && !confirmed)
}
@Serializable data class Feed(
    val id: String, val title: String, val type: String = "app", val enabled: Boolean = false,
    val lastOk: Long = 0, val lastAttempt: Long = 0, val failure: String = "",
    val seen: List<String> = emptyList(), val url: String = "", val selector: String = "", val etag: String = "", val report:String="",
    val detailed:Boolean=false, val incomplete:Boolean=false, val missingQuotes:List<String> = emptyList(),
    val subscriptionId:String="",val lastCampusRoute:Long=0L
)
@Serializable data class Observation(
    val id: String, val pkg: String, val label: String, val group: String = "",
    val count: Int = 0, val campus: Int = 0, val important: Int = 0, val course: Int = 0,
    val last: Long = 0, val activeDays: Set<Long> = emptySet()
)
@Serializable data class Capture(
    val listener: Boolean = false, val observeFrom: Long = 0, val blockedApps: List<String> = emptyList(),
    val groups: List<String> = emptyList(), val blockedGroups: List<String> = emptyList(),
    val contacts: List<String> = emptyList(), val onlyGroups: Boolean = false, val keywords: List<String> = emptyList(),
    val blockedWords: List<String> = emptyList(), val automaticTodo: Boolean = true, val retainDays: Int = 90,
    val webHours: Int = 6
) { fun observing(t: Long) = observeFrom > 0 && t >= observeFrom && t < observeFrom + 7 * DAY }

@Serializable enum class Sound(val label: String) {
    BOTH("响铃和振动"), RING("仅响铃"), VIBRATE("仅振动"), QUIET("静默通知"), OFF("关闭提醒")
}
@Serializable enum class Channel(val label: String) {
    LESSON("课程"), EXAM("考试"), TASK("作业和待办"), CHANGE("调课与停课"), IMPORTANT("重要通知"),
    NORMAL("普通消息汇总"), BRIEF("每日简报"), TOMORROW("明日安排")
}
@Serializable data class AlertRule(
    val sound: Sound = Sound.BOTH, val early: List<Int> = emptyList(), val immediate: Boolean = false,
    val clocks: List<Int> = emptyList(), val instants: List<Long> = emptyList(), val every: Int = 15,
    val repeats: Int = 0, val tone: String = "", val toneLabel: String = "系统默认",
    val vibration: Int = 0, val importance: Int = 3, val lock: Int = 0, val privateText: Boolean = false
)
fun standard(channel: Channel): AlertRule = when (channel) {
    Channel.LESSON -> AlertRule(early = listOf(30, 10))
    Channel.EXAM -> AlertRule(early = listOf(4320, 1440, 120), importance = 4)
    Channel.TASK -> AlertRule(early = listOf(1440, 180, 30))
    Channel.CHANGE, Channel.IMPORTANT -> AlertRule(immediate = true, importance = 4, privateText = true)
    Channel.NORMAL -> AlertRule(Sound.QUIET, clocks = listOf(720,1080))
    Channel.BRIEF -> AlertRule(Sound.QUIET, clocks = listOf(450))
    Channel.TOMORROW -> AlertRule(Sound.QUIET, clocks = listOf(1320))
}
@Serializable data class QuietWindow(
    val id: String = newId(), val title: String, val start: Int, val end: Int,
    val days: Set<Int> = (1..7).toSet(), val enabled: Boolean = true
)
@Serializable data class Reminders(
    val defaults: Map<Channel,AlertRule> = emptyMap(), val inClass: Boolean = true, val inExam: Boolean = true,
    val exception: Boolean = true, val gentle: Sound = Sound.QUIET,
    val windows: List<QuietWindow> = listOf(QuietWindow("noon","午休",750,840), QuietWindow("night","睡眠",1380,420)),
    val snooze: Int = 10, val topics: Map<Topic, AlertRule> = emptyMap()
) { fun rule(c: Channel) = defaults[c] ?: standard(c) }
@Serializable data class Snooze(val id: String = newId(), val key: String, val at: Long, val ref: String, val channel: Channel, val title: String, val detail: String, val basis: String = "")
@Serializable data class AlarmBook(
    val sent: Map<String,Long> = emptyMap(), val ignored: Map<String,Long> = emptyMap(),
    val snoozed: List<Snooze> = emptyList(), val next: Long = 0, val last: Long = 0,
    val problem: String = "", val trigger: Long = 0
)

@Serializable enum class Mode(val label: String) { LOCAL("纯本地"), MIXED("混合"), REMOTE("纯接口") }
@Serializable enum class Operation(val label: String) { CHAT("对话"), EXTRACT("消息分析"), BRIEF("每日简报"), PLAN("学习计划") }
@Serializable data class ModelFile(val id: String, val name: String, val size: Long, val hash: String = "", val status: String = "", val bytes: Long = 0, val request: String = "")
@Serializable data class Api(
    val provider: String = "DeepSeek", val url: String = "https://api.deepseek.com/v1",
    val model: String = "", val fallback: String = "", val timeout: Int = 45, val retry: Int = 0,
    val inPrice: Double = 0.0, val outPrice: Double = 0.0, val dayBudget: Double = 0.0, val monthBudget: Double = 0.0,
    val redaction: Boolean = true, val free: Boolean = false
)
@Serializable data class Intelligence(
    val mode: Mode = Mode.LOCAL, val api: Api = Api(), val granted: Set<Operation> = emptySet(),
    val active: String = "", val wifi: Boolean = true, val power: Int = 1,
    val charging: Boolean = false, val pauseLow: Boolean = true, val autoAnalyze: Boolean = false,
    val models: List<ModelFile> = emptyList(), val lastRun: String = ""
)
@Serializable data class Options(val theme: Int = 0, val lock: Boolean = false, val debug: Boolean = false, val hideContent: Boolean = false)
@Serializable data class Stats(
    val day: Long, val received: Int = 0, val merged: Int = 0, val rejected: Int = 0, val analyzed: Int = 0,
    val tasks: Int = 0, val tokens: Long = 0, val cost: Double = 0.0, val latency: Long = 0,
    val calls: Int = 0, val estimated: Long = 0, val errors: List<String> = emptyList()
)
@Serializable data class Turn(val id: String = newId(), val user: Boolean, val text: String, val at: Long = now(), val links: List<String> = emptyList())
@Serializable data class Label(val id: String, val expected: Boolean, val predicted: Boolean, val engine: String)
@Serializable data class Data(
    val version: Int = 1, val profile: Profile = Profile(), val term: Term = Term(),
    val courses: List<Course> = emptyList(), val revisions: List<Revision> = emptyList(),
    val todos: List<Todo> = emptyList(), val messages: List<Notice> = emptyList(),
    val feeds: List<Feed> = emptyList(), val observations: List<Observation> = emptyList(),
    val iwut:IwutState=IwutState(),val capture: Capture = Capture(), val reminders: Reminders = Reminders(), val alarm: AlarmBook = AlarmBook(),
    val memories: List<Memory> = emptyList(), val ai: Intelligence = Intelligence(), val options: Options = Options(),
    val stats: List<Stats> = emptyList(), val labels: List<Label> = emptyList(), val chat: List<Turn> = emptyList()
) {
    fun stat(day: Long = today()): Stats = stats.firstOrNull { it.day == day } ?: Stats(day)
    fun count(day: Long = today(), op: Stats.() -> Stats): Data =
        copy(stats = (listOf(stat(day).op()) + stats.filterNot { it.day == day }).take(400))
    fun issue(detail: String) = count { copy(errors = (listOf("${clock(minute(now()))}  ${detail.take(100)}") + errors).take(40)) }
    fun feed(f: Feed) = copy(feeds = listOf(f) + feeds.filterNot { it.id == f.id })
    fun todo(t: Todo) = copy(todos = listOf(t) + todos.filterNot { it.id == t.id })
    fun notice(n: Notice) = copy(messages = messages.map { if (it.id == n.id) n else it })
    fun log(turn: Turn) = copy(chat = (chat + turn).takeLast(100))
}
