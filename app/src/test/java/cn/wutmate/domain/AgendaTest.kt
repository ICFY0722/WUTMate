package cn.wutmate.domain

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.encodeToString

class AgendaTest {
    private val mon=parseDay("2026-09-07")!!
    private val term=Term(monday=mon, weeks=18)
    private val a=Course(name="测试课程",weeks=listOf(1,3,5),weekday=1,start=480,end=580)
    private val s=Data(term=term,courses=listOf(a))
    private val t=time(mon,360)
    @Test fun semesterBoundaries(){
        assertEquals(0,term.week(mon-1))
        assertEquals(1,term.week(mon+6))
        assertEquals(2,term.week(mon+7))
        assertEquals(0,Term().week(mon))
        assertEquals(listOf(1,3,5),parseWeeks("1-6",18,1))
        assertEquals(listOf(2,4,8),parseWeeks("第1至4周，8",18,2))
        assertNull(parseWeeks("5-4"));assertNull(parseWeeks("5-59000"))
    }
    @Test fun holidaysAndExceptions(){
        val h=term.copy(holidays=mapOf(mon to 0L,mon+5 to mon))
        assertFalse(a.meets(mon,h));assertTrue(a.meets(mon+5,h))
        assertFalse(a.meets(mon+7,h));assertTrue(a.meets(mon+14,h))
        assertFalse(a.copy(cancelled=setOf(mon+5)).meets(mon+5,h))
        assertTrue(a.copy(onDay=mon,exam=true).meets(mon,h))
        assertEquals(listOf(mon+5,mon+14,mon+28),a.days(h))
    }
    @Test fun collisionsAndEndpoints(){
        assertTrue(s.conflicts(a.copy(id="x",start=580,end=620)).isEmpty())
        assertEquals(3,s.conflicts(a.copy(id="x",start=579,end=620)).size)
        assertTrue(s.conflicts(a.copy(id="x",weeks=listOf(2))).isEmpty())
        assertEquals(listOf(Period(580,720)),s.free(mon,480,720))
        assertEquals(listOf(Period(480,720)),s.free(mon+1,480,720))
    }
    @Test fun revisionUndoRespectsLaterEdit(){
        val first=s.revise("变更",listOf(a),listOf(a.copy(place="教室")))
        assertEquals(s.courses,first.undo(first.revisions.first()).courses)
        val second=first.revise("再次变更",first.courses,listOf(a.copy(place="其他教室")))
        assertThrows(IllegalArgumentException::class.java){second.undo(first.revisions.first())}
    }
    @Test fun customTimesFollowSlotEdits(){
        val before=s.copy(courses=listOf(a.copy(fromSlot=1,toSlot=2)))
        val after=before.updateTerm(term.copy(slots=listOf(Period(500,545),Period(555,600))))
        assertEquals(500,after.courses.single().start);assertEquals(600,after.courses.single().end)
        assertEquals(before.term,after.undo(after.revisions.single()).term)
    }
    @Test fun repeatAndUndo(){
        val task=Todo(title="作业",due=time(mon+4,720),created=t,repeat=Repeat.WEEKDAY)
        val done=task.toggle(time(mon+4,730))
        assertEquals(time(mon+7,720),done.due)
        assertFalse(done.done)
        assertEquals(task.due,done.undoDone().due)
        assertTrue(done.undoDone().completions.isEmpty())
    }
    @Test fun courseAndTaskDefaults(){
        val classic=s.alerts(t).filter{it.type==Channel.LESSON && it.at<time(mon+1,0)}
        assertEquals(listOf(time(mon,450),time(mon,470)),classic.map{it.at})
        val task=Todo(title="项目",due=t+2*DAY,created=t)
        val d=Data(todos=listOf(task))
        val events=d.alerts(t).filter { it.task }
        assertEquals(listOf(t+DAY,t+2*DAY-180*MINUTE,t+2*DAY-30*MINUTE),events.map{it.at})
        assertFalse(d.todo(task.toggle(t)).alerts(t).any{it.task})
        val delayed=d.todo(task.postpone(1,t))
        assertEquals(t+2*DAY,delayed.alerts(t).first{it.task}.at)
    }
    @Test fun deliveryIdempotencyAndSnooze(){
        val rule=AlertRule(early=listOf(10),repeats=2,every=5)
        val task=Todo(title="习题",due=t+10*MINUTE,created=t-10*MINUTE,rule=rule)
        val d=Data(todos=listOf(task))
        val first=d.alerts(t).filter{it.task}
        assertEquals(3,first.size)
        val posted=d.deliveryState(listOf(first.first()),t,first[1].at)
        assertEquals(2,posted.alerts(t).count{it.task})
        val snoozed=posted.snooze(first.first(),t,7)
        assertEquals(t+7*MINUTE,snoozed.alerts(t).single {it.task}.at)
        assertTrue(snoozed.todo(task.toggle(t)).alerts(t).none{it.task})
    }
    @Test fun quietWindowCrossesMidnight(){
        val w=QuietWindow(title="周一夜",start=1380,end=420,days=setOf(1))
        assertTrue(w.contains(time(mon,1380)));assertTrue(w.contains(time(mon+1,410)))
        assertFalse(w.contains(time(mon+1,420)));assertFalse(w.contains(time(mon,360)))
        val alert=Alert("a","g","",t,Channel.TASK,"","",AlertRule())
        assertEquals(Sound.QUIET,s.delivery(alert,time(mon,516)))
        assertEquals(Sound.BOTH,s.delivery(alert.copy(type=Channel.IMPORTANT),time(mon,516)))
    }
    @Test fun fullStateCodec(){
        val d=s.copy(reminders=Reminders(defaults=mapOf(Channel.LESSON to AlertRule(sound=Sound.OFF))),todos=listOf(Todo(title="测试")))
        assertEquals(d,codec.decodeFromString<Data>(codec.encodeToString(d)))
        assertTrue(d.alerts(t).none {it.type==Channel.LESSON})
    }
}
