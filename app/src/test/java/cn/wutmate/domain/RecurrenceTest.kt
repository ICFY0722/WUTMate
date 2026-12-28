package cn.wutmate.domain

import org.junit.Assert.*
import org.junit.Test

class RecurrenceTest {
    private fun at(day:String)=time(parseDay(day)!!,1200)
    private val jan=at("2027-01-31")
    private val task=Todo(title="月末报告",created=jan-DAY,due=jan,repeat=Repeat.MONTHLY,
        steps=listOf(Step("交初稿",true),Step("复核")))
    private val quiet=Reminders(defaults=Channel.entries.associateWith{AlertRule(Sound.OFF)})

    @Test fun monthEndReturnsToTheRequestedDay(){
        val feb=task.toggle(jan)
        assertEquals(at("2027-02-28"),feb.due)
        val restored=codec.decodeFromString<Todo>(codec.encodeToString(feb))
        val march=restored.toggle(restored.due)
        assertEquals(at("2027-03-31"),march.due)
        assertEquals(at("2027-05-31"),march.toggle(at("2027-05-01")).due)
        val leap=task.copy(due=at("2028-01-30")).toggle(at("2028-01-30"))
        assertEquals(at("2028-02-29"),leap.due)
        assertEquals(at("2028-03-30"),leap.toggle(leap.due).due)
        assertEquals(at("2027-03-21"),feb.copy(due=at("2027-02-21")).toggle(feb.due).due)
    }

    @Test fun repeatUndoRestoresCheckedStepsButNotAcrossEdits(){
        val next=task.toggle(jan)
        assertTrue(next.steps.none{it.done})
        val after=next.copy(steps=listOf(Step("交初稿"),Step("复核",true)))
        val twice=after.toggle(next.due)
        val undo=twice.undoDone()
        assertEquals(after.steps,undo.steps)
        assertEquals(task.steps,undo.copy(steps=next.steps).undoDone().steps)
        assertEquals(task.steps,next.undoDone().steps)
        val changed=next.copy(steps=listOf(Step("新步骤")))
        assertEquals(changed.steps,changed.undoDone().steps)
        assertEquals(task.steps,Data(todos=listOf(next)).snapshot(jan).todos.single().undoDone().steps)
    }

    @Test fun completionDoesNotReplayEarlierAlertsForTheNextTask(){
        val t=task.copy(repeat=Repeat.DAILY,created=jan-2*MINUTE,rule=AlertRule(
            immediate=true,early=listOf(0,1440),instants=listOf(jan-MINUTE),every=5,repeats=1))
        val data=Data(todos=listOf(t),reminders=quiet)
        val sent=data.alerts(jan).filter{it.at<=jan}
        assertEquals(3,sent.size)
        val next=data.deliveryState(sent,jan,0).todo(t.toggle(jan))
        assertEquals(listOf(jan+DAY,jan+DAY+5*MINUTE),next.alerts(jan).map{it.at})
        assertEquals(jan+DAY,next.alerts(jan,nearestOnly=true).single().at)
        assertTrue(next.todo(next.todos.single().undoDone(jan)).alerts(jan).none{it.at<=jan})
    }

    @Test fun postponingDoesNotRepostTheOriginalImmediateReminder(){
        val t=task.copy(created=jan-3*MINUTE,rule=AlertRule(immediate=true,early=listOf(0)))
        val data=Data(todos=listOf(t),reminders=quiet)
        val sent=data.alerts(jan)
        assertEquals(2,sent.size)
        val after=data.deliveryState(sent,jan,0).todo(t.postpone(1,jan))
        assertEquals(listOf(jan+DAY),after.alerts(jan).map{it.at})
    }

    @Test fun staleActionsCannotCompleteOrRescheduleTheNextCycle(){
        val t=task.copy(created=jan-2*MINUTE,rule=AlertRule(immediate=true))
        val initial=Data(todos=listOf(t),reminders=quiet)
        val item=initial.alerts(jan).single()
        val posted=initial.deliveryState(listOf(item),jan,0)
        val basis=posted.snoozeBasis(t.id,Channel.TASK)
        fun valid(d:Data)=d.acceptAction(t.id,Channel.TASK,item.key,item.group,basis)
        assertTrue(valid(posted))
        assertFalse(valid(posted.todo(t.postpone(1,jan))))
        assertFalse(valid(posted.todo(t.toggle(jan))))
        assertFalse(valid(posted.snooze(item,jan,5)))
        assertFalse(valid(posted.copy(todos=emptyList())))
        val snoozed=posted.snooze(item,jan,5)
        val later=snoozed.alerts(jan+5*MINUTE).single()
        val repeated=snoozed.deliveryState(listOf(later),jan+5*MINUTE,0)
        assertTrue(repeated.acceptAction(t.id,Channel.TASK,later.key,later.group,basis))
        assertFalse(repeated.todo(t.toggle(jan)).acceptAction(t.id,Channel.TASK,later.key,later.group,basis))
    }

    @Test fun ignoredFixedInstantsStayIgnoredAfterMovingADeadline(){
        val t=task.copy(created=jan-2*MINUTE,rule=AlertRule(immediate=true,repeats=2,every=10))
        val state=Data(todos=listOf(t),reminders=quiet)
        val event=state.alerts(jan).first()
        val sent=state.deliveryState(listOf(event),jan,0)
        val ignored=sent.copy(alarm=sent.alarm.ignore(event.group,event.key,jan))
        assertTrue(ignored.todo(t.postpone(1,jan)).alerts(jan).isEmpty())
    }

    @Test fun readOldRecurringTaskWithoutCycleMetadata(){
        val previous=task.copy(due=jan+DAY,previousDue=listOf(jan),completions=listOf(jan))
        val old=codec.encodeToString(previous).replace(",\"cycles\":[]","")
        assertFalse(old.contains("\"cycles\""))
        assertEquals(jan,codec.decodeFromString<Todo>(old).undoDone().due)
        val snap=Data(todos=listOf(task.toggle(jan))).snapshot(jan)
        snap.validate()
        val invalid=snap.todos.single().copy(cycles=listOf(TodoCycle(jan,33)))
        assertThrows(IllegalArgumentException::class.java){snap.copy(todos=listOf(invalid)).validate()}
    }
}
