package cn.wutmate.domain

import org.junit.Test
import org.junit.Assert.*

class AlarmRegressionTest {
    private val monday=parseDay("2026-09-07")!!
    private val at=time(monday,8*60)
    private val quiet=Channel.entries.associateWith{AlertRule(Sound.OFF)}
    @Test fun overlappingRemindersDoNotReappear(){
        val task=Todo(title="模拟作业",created=at-2*DAY,due=at+10*MINUTE,
            rule=AlertRule(early=listOf(15,10),repeats=1,every=5))
        val data=Data(todos=listOf(task),reminders=Reminders(defaults=quiet))
        val events=data.alerts(at,nearestOnly=true)
        val due=events.filter{it.at<=at}
        assertEquals(3,due.size)
        assertEquals(1,due.groupBy{it.ref}.size)
        val marked=data.deliveryState(due,at,events.last().at)
        assertEquals(at+5*MINUTE,marked.alerts(at+1,nearestOnly=true).single().at)
    }
    @Test fun scheduleOnlyBuildsTheEarliestFuture(){
        val courses=List(28){i->Course(name="课程$i",weekday=i%7+1,start=420+i*9,end=480+i*9,
            weeks=(1..20).toList(),rule=AlertRule(early=listOf(120,30,10),clocks=listOf(330),repeats=2,every=10))}
        val tasks=List(40){i->Todo(title="作业$i",created=at-5*DAY,due=at+i*120*MINUTE)}
        val d=Data(courses=courses,todos=tasks,term=Term(monday,holidays=mapOf(monday+3 to 0)))
        for(t in listOf(at-6*DAY,at,at+72*MINUTE,at+2*DAY,at+4*DAY,at+60*DAY,at+100*DAY,at+151*DAY)){
            val planned=d.alerts(t)
            val short=d.alerts(t,nearestOnly=true)
            assertEquals(planned.filter { it.at<=t },short.filter{it.at<=t})
            assertEquals(planned.firstOrNull { it.at>t }?.at, short.firstOrNull{it.at>t}?.at)
            assertTrue(short.count{ it.at>t }<=1)
        }
    }
    @Test fun snoozeRoundTripAndRuleChange(){
        val task=Todo(title="测试",created=at-60000,due=at+MINUTE,rule=AlertRule(Sound.VIBRATE,early=listOf(1)))
        val d=Data(todos=listOf(task),reminders=Reminders(defaults=quiet))
        val a=d.alerts(at).single()
        val snoozed=d.deliveryState(listOf(a),at,0).snooze(a,at,10)
        val again=codec.decodeFromString<Data>(codec.encodeToString(snoozed))
        assertTrue(again.alarm.snoozed.single().basis.matches(Regex("[0-9a-f]{64}")))
        assertEquals(at+10*MINUTE,again.alerts(at).single().at)
        assertTrue(again.todo(task.copy(rule=AlertRule(Sound.OFF))).alerts(at).isEmpty())
    }
}
