package cn.wutmate.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import cn.wutmate.domain.*
import cn.wutmate.sources.canReadSchedule
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

/** Only a committed transaction is published to observers. All writers share the application store. */
class Store(context:Context, name:String = "mate.db") : SQLiteOpenHelper(context.applicationContext,name,null,1) {
    private val app=context.applicationContext
    private val writer=Mutex()
    private val value=MutableStateFlow<Data?>(null)
    val state=value.asStateFlow()
    val failure=MutableStateFlow(false)
    var changed: (Data,Data)->Unit={_,_->}

    init { setWriteAheadLoggingEnabled(true) }
    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE record (kind TEXT NOT NULL, rid TEXT NOT NULL, body TEXT NOT NULL, stamp INTEGER NOT NULL, PRIMARY KEY(kind,rid))")
        db.execSQL("CREATE INDEX dated ON record(kind,stamp DESC)")
        db.execSQL("CREATE VIRTUAL TABLE words USING fts4(kind,rid,terms,notindexed=kind,notindexed=rid)")
    }
    override fun onUpgrade(db:SQLiteDatabase, oldVersion:Int,newVersion:Int) {
        error("缺少数据库升级路径，请保留旧数据")
    }

    // Keep ordinary records in one query. A large timetable revision can exceed an
    // Android CursorWindow. Split on byte boundaries, then decode UTF-8 once.
    private fun SQLiteDatabase.largeRow(row:Long,size:Int):String {
        val all=ByteArray(size)
        var offset=0
        while(offset<size) {
            rawQuery("SELECT substr(CAST(body AS BLOB),?,131072) FROM record WHERE rowid=?",
                arrayOf((offset+1).toString(),row.toString())).use { chunk->
                check(chunk.moveToFirst())
                val data=chunk.getBlob(0)
                check(data.isNotEmpty() && data.size<=size-offset)
                data.copyInto(all,offset)
                offset+=data.size
            }
        }
        return all.toString(Charsets.UTF_8)
    }

    private inline fun <reified T> SQLiteDatabase.rows(kind:String):List<T> =
        rawQuery("""SELECT rowid,length(CAST(body AS BLOB)),
            CASE WHEN length(CAST(body AS BLOB))<=524288 THEN body END
            FROM record WHERE kind=? ORDER BY stamp DESC,rowid DESC""",arrayOf(kind)).use { c ->
            buildList {
                while(c.moveToNext()) {
                    val json=if(c.isNull(2))largeRow(c.getLong(0),c.getInt(1))else c.getString(2)
                    add(codec.decodeFromString<T>(json))
                }
            }
        }

    private fun readAll():Data = readableDatabase.run {
        val base=rows<Data>("settings").firstOrNull() ?: Data()
        base.copy(
            courses=rows("course"), todos=rows("todo"), messages=rows("notice"),
            revisions=rows("revision"), stats=rows("stats"), observations=rows("observation"),
            chat=rows<Turn>("turn").reversed(), memories=rows("memory"), labels=rows("label")
        )
    }

    suspend fun load():Data = value.value ?: withContext(Dispatchers.IO) {
        writer.withLock {
            value.value ?: try {
                val saved=readAll()
                val safe=if(saved.iwut.enabled && !app.canReadSchedule()){
                    val clean=saved.copy(iwut=revokedCalendar())
                    writableDatabase.transaction {
                        diff("settings",listOf(saved.settings()),listOf(clean.settings()),{"v1"})
                    }
                    clean
                }else saved
                safe.also { failure.value=false; value.value=it }
            } catch(e:Exception) { failure.value=true; throw e }
        }
    }

    private fun terms(raw:String) = raw.lowercase().asSequence().filter { it.isLetterOrDigit() }
        .take(12000).distinct().joinToString(" ") { "u"+it.code.toString(16) }
    suspend fun search(raw:String):Set<String> = withContext(Dispatchers.IO) {
        val query=terms(raw.take(80))
        if(query.isEmpty()) return@withContext emptySet()
        readableDatabase.rawQuery("SELECT rid FROM words WHERE terms MATCH ?",arrayOf(query)).use { c ->
            buildSet { while(c.moveToNext()) add(c.getString(0)) }
        }
    }

    private fun Data.settings() = copy(courses=emptyList(), todos=emptyList(),messages=emptyList(),revisions=emptyList(),
        stats=emptyList(),observations=emptyList(),chat=emptyList(),memories=emptyList(),labels=emptyList())

    private inline fun <reified T> SQLiteDatabase.diff(kind:String, previous:List<T>, current:List<T>,
        id:(T)->String, stamp:(T)->Long={0L}, index:(T)->String={""}) {
        if(previous===current) return
        val old=previous.associateBy(id)
        val ids=current.mapTo(hashSetOf(),id)
        require(ids.size==current.size) { "数据编号重复" }
        val deleted=old.keys-ids
        if(deleted.isNotEmpty() && current.isEmpty()) {
            delete("record","kind=?",arrayOf(kind))
            delete("words","kind=?",arrayOf(kind))
            return
        }
        // rid is deliberately not tokenized. Avoid a full FTS scan for each expired message.
        for(group in deleted.chunked(300)) {
            val where="kind=? AND rid IN ("+group.joinToString(","){"?"}+")"
            val args=(listOf(kind)+group).toTypedArray()
            delete("record",where,args)
            delete("words",where,args)
        }
        for(item in current) {
            val key=id(item)
            if(old[key]==item) continue
            execSQL("INSERT OR REPLACE INTO record(kind,rid,body,stamp) VALUES (?,?,?,?)",
                arrayOf<Any>(kind,key,codec.encodeToString(item),stamp(item)))
            val text=index(item)
            if(old.containsKey(key)) {
                val before=index(old.getValue(key))
                if(text==before)continue
                if(before.isNotBlank())delete("words","kind=? AND rid=?",arrayOf(kind,key))
            }
            if(text.isNotBlank()) execSQL("INSERT INTO words(kind,rid,terms) VALUES (?,?,?)",arrayOf(kind,key,terms(text)))
        }
    }

    suspend fun update(op:(Data)->Data):Data = withContext(Dispatchers.IO) {
        load()
        writer.withLock {
            val old=checkNotNull(value.value)
            val new=op(old)
            if(new===old || old==new) return@withLock old
            writableDatabase.transaction {
                diff("settings",listOf(old.settings()),listOf(new.settings()),{"v1"})
                diff("course",old.courses,new.courses,{it.id},{it.onDay}){"${it.name} ${it.teacher} ${it.place}"}
                diff("todo",old.todos,new.todos,{it.id},{it.created}){"${it.title} ${it.note} ${it.tags.joinToString()}"}
                diff("notice",old.messages,new.messages,{it.id},{it.received}){"${it.text} ${it.origins.joinToString { src->src.name }}"}
                diff("revision",old.revisions,new.revisions,{it.id},{it.at})
                diff("stats",old.stats,new.stats,{it.day.toString()},{it.day})
                diff("observation",old.observations,new.observations,{it.id},{it.last})
                diff("turn",old.chat,new.chat,{it.id},{it.at})
                diff("memory",old.memories,new.memories,{it.id},index={"${it.word} ${it.note}"})
                diff("label",old.labels,new.labels,{it.id})
            }
            value.value=new
            changed(old,new)
            new
        }
    }
}
