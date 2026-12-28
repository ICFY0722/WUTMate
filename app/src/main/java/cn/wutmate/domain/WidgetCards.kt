package cn.wutmate.domain

enum class TileKind(val label:String,val tab:Int){
    TODAY("今日课表",1),NEXT("下一节课",1),TASKS("今日待办",3),EXAM("考试倒计时",1),BRIEF("每日简报",0)
}
data class Tile(val headline:String,val lines:List<String>,val link:String="")
private fun String.shortOr(limit:Int,alt:String)=takeIf { it.isNotBlank() && it.length<=limit }?:alt
fun Data.tile(kind:TileKind,at:Long,size:Int):Tile {
    if(options.lock||options.hideContent)return Tile("理小伴",listOf(if(options.lock)"解锁后查看" else "点按查看详情"))
    val day=today(at)
    val limit=listOf(8,14,20)[size]
    val rows=listOf(1,2,4)[size]
    val classes=classes(day)
    val active=classes.filter { time(day,it.end)>at }
    val tasks=pending().filter { it.due==0L || it.belongs(day) }
    return when(kind) {
        TileKind.TODAY->{
            val head=when{
                classes.isEmpty()->"今日无课"
                active.isEmpty()->"课程已结束"
                else->"还剩 ${active.size} 项"
            }
            val lines=active.take(rows).map{c->clock(c.start)+"  "+c.name.shortOr(limit-2,if(c.exam)"考试"else "课程")}
            Tile(head,lines.ifEmpty{listOf(shortDate(day)+"  "+weekName(day))},"@today")
        }
        TileKind.NEXT,TileKind.EXAM->{
            val exam=kind==TileKind.EXAM
            val e=upcoming(at,exam,1).firstOrNull()
            if(e==null)Tile(if(exam)"暂无考试" else "暂无课程",listOf("点按查看课表"),"@today")
            else {
                val c=e.course
                val title=c.name.shortOr(limit,if(exam)"近期考试"else "课程安排")
                val date=if(e.day==day)"今天" else if(e.day==day+1)"明天"else shortDate(e.day)
                val start="$date ${clock(c.start)}"
                val remaining=when {
                    e.start<=at->"进行中"
                    e.day>day->"还有 ${e.day-day} 天"
                    else->"今天"
                }
                val sub=if(exam && rows==1) "$remaining ${clock(c.start)}"else start
                val details=buildList{
                    if(exam&&rows>1)add(remaining)
                    add(sub)
                    if(c.place.length in 1..limit)add(c.place)
                    if(c.teacher.length in 1..limit)add(c.teacher)
                }
                Tile(title,details.take(rows),c.id)
            }
        }
        TileKind.TASKS->{
            val head=if(tasks.isEmpty())"今日无待办"else "${tasks.size} 项待办"
            val lines=tasks.take(rows).map{t->
                val whenDue=if(t.due==0L)"待安排"else clock(minute(t.due))
                "$whenDue  "+t.title.shortOr(limit-2,if(t.priority==2)"高优先级"else "查看详情")
            }
            Tile(head,lines.ifEmpty{listOf("点按添加待办")},"@tasks")
        }
        TileKind.BRIEF->{
            val unread=messages.count{!it.archived&&!it.read&&it.info.important}
            val late=pending().count{it.due in 1..<at}
            val head=when{
                late>0->"$late 项逾期"
                unread>0->"$unread 条重要消息"
                active.isNotEmpty()->"${active.size} 项安排"
                tasks.isNotEmpty()->"${tasks.size} 项待办"
                else->"暂无新安排"
            }
            val lines=buildList{
                add("${classes.size} 节课 · ${tasks.size} 项待办")
                if(unread>0 && late>0)add("$unread 条重要消息未读")
                active.firstOrNull()?.let{add("${clock(it.start)}  "+it.name.shortOr(limit-2,"查看课表"))}
                tasks.firstOrNull()?.let {add(it.title.shortOr(limit,"查看今日待办"))}
                add(shortDate(day)+"  "+weekName(day))
            }
            Tile(head,lines.take(rows),"@brief")
        }
    }
}
