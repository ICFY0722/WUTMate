package cn.wutmate.domain

import org.junit.Assert.*
import org.junit.Test

class WidgetAndDeliveryTest {
    private val day=parseDay("2026-12-24")!!
    private val t=time(day,430)
    private val c=Course(name="测试课程",onDay=day,start=480,end=530,place="测一楼")
    private val e=Course(name="考试记录",onDay=day+2,start=630,end=750,exam=true)
    private val task=Todo(title="习题",due=t+40*MINUTE,created=t-2*DAY)
    private val d=Data(todos=listOf(task),courses=listOf(c,e))
    @Test fun widgetPrivacyAndSizes(){
        for(kind in TileKind.entries)for(size in 0..2){
            val tile=d.tile(kind,t,size)
            assertTrue(tile.lines.isNotEmpty())
            assertTrue(tile.lines.size<=listOf(1,2,4)[size])
            for(opt in listOf(Options(lock=true),Options(hideContent=true))) {
                val hidden=d.copy(options=opt).tile(kind,t,size)
                assertEquals("理小伴",hidden.headline)
                assertTrue(hidden.link.isEmpty())
                assertFalse(hidden.lines.joinToString().anyOf("习题","测试","楼","考试记录"))
            }
        }
        assertEquals(c.id,d.tile(TileKind.NEXT,t,1).link)
        assertEquals(e.id,d.tile(TileKind.EXAM,t,1).link)
        assertTrue("还有 2 天" in d.tile(TileKind.EXAM,t,2).lines)
        assertTrue(d.tile(TileKind.TASKS,t,2).lines.first().contains("习题"))
        assertTrue(d.todo(task.toggle(t)).tile(TileKind.TASKS,t,2).headline.contains("无"))
    }
    @Test fun snoozeRemovedAfterPostponementOrCompletion(){
        val a=d.alerts(t).first{it.ref==task.id}
        val s=d.snooze(a,t)
        assertTrue(s.alerts(t).any{it.group.startsWith("z:")})
        assertFalse(s.todo(task.postpone(1,t)).alerts(t).any{it.group.startsWith("z:")})
        assertFalse(s.todo(task.toggle(t)).alerts(t).any{it.group.startsWith("z:")})
        val changed=s.copy(courses=emptyList()).todo(task.copy(due=t+65*MINUTE))
        assertTrue(changed.deliveryState(emptyList(),t,0).alarm.snoozed.isEmpty())
    }
    @Test fun retainUnsentSnoozeWithinGraceOnly(){
        val a=d.alerts(t).first{it.ref==task.id}
        val state=d.snooze(a,t)
        val at=t+11*MINUTE
        val disabled=state.deliveryState(emptyList(),at,0,"权限已关闭")
        val due=disabled.alerts(at).single{it.group.startsWith("z:")}
        assertEquals(1,disabled.alarm.snoozed.size)
        assertTrue(disabled.deliveryState(listOf(due),at,0).alarm.snoozed.isEmpty())
        assertTrue(disabled.deliveryState(emptyList(),at+31*MINUTE,0).alarm.snoozed.isEmpty())
    }
}
