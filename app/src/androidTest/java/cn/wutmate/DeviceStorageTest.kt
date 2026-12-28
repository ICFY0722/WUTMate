package cn.wutmate

import android.content.ContentValues
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wutmate.data.Store
import cn.wutmate.data.Vault
import cn.wutmate.domain.*
import cn.wutmate.io.Documents
import cn.wutmate.io.Ocr
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal val instrumentation get()=InstrumentationRegistry.getInstrumentation()
internal val app get()=instrumentation.targetContext.applicationContext as MateApp
internal fun isolated() {
    check(BuildConfig.DEBUG && app.packageName.endsWith(".debug"))
    check(InstrumentationRegistry.getArguments().getString("isolated")=="yes")
    check(Build.FINGERPRINT.contains("generic")||Build.HARDWARE=="ranchu"||Build.MODEL.contains("SDK"))
}

@RunWith(AndroidJUnit4::class)
class DeviceStorageTest {
    @Test fun sqliteFtsConcurrentWritesReopenAndRollback()=runBlocking {
        val name="test-"+newId()+".db"
        val store=Store(app,name)
        try{
            assertTrue(store.load().todos.isEmpty())
            val first=Todo(title="数模培训签到",created=now(),steps=listOf(Step("填写反馈",true)))
            val n=Data().ingest("本周算法实践课请带电脑","测试来源").messages.single()
            store.update {it.todo(first).copy(messages=listOf(n))}
            assertTrue(first.id in store.search("培训"))
            assertTrue(n.id in store.search("算法"))
            coroutineScope {repeat(8){idx->launch(Dispatchers.IO){store.update{it.todo(Todo(title="并发 $idx"))}}}}
            assertEquals(9,store.load().todos.size)
            val state=store.load()
            val invalid=runCatching{
                store.update{it.todo(Todo(title="不应提交")).count{copy(cost=Double.NaN)}}
            }
            assertTrue(invalid.isFailure)
            assertEquals(state,store.load())
            store.close()
            val again=Store(app,name)
            try{
                assertEquals(9,again.load().todos.size)
                assertTrue(again.search("不应提交").isEmpty())
                assertEquals(first,again.load().todos.single{it.id==first.id})
                val updated=again.update{it.prune(clear=true).todo(first.copy(title="体能训练"))}
                assertTrue(updated.messages.isEmpty())
                assertFalse(first.id in again.search("培训"))
                assertFalse(n.id in again.search("算法"))
                assertTrue(first.id in again.search("训练"))
            } finally {again.close()}
        }finally{store.close();app.deleteDatabase(name)}
    }
    // On API 28 SQLiteOpenHelper has close(), but is not an AutoCloseable.
    private suspend fun withStore(name:String, block:suspend (Store)->Unit) {
        val store=Store(app,name)
        try {block(store)} finally {store.close()}
    }

    @Test fun bulkSearchPruneAndOversizedRevisionSurviveRestart()=runBlocking {
        isolated()
        val name="bulk-"+newId()+".db"
        val stamp=now()
        val sample=Data().ingest("学院教学安排","测试",stamp,received=stamp).messages.single()
        val notices=List(1800) { i->
            val text=if(i%3==0)"计算机实验课第 $i 条安排" else "学生活动第 $i 条场地通知"
            sample.copy(id=newId(),at=stamp-i,key="k$i",received=stamp-i,text=text,
                origins=listOf(Origin("隔离测试",stamp-i,body=text)))
        }
        val memo="核对课程𠮷·".repeat(160)
        val revision=Revision(label="大量课程调整",before=emptyList(),after=List(1000) {
            Course(name="第 $it 门课程",onDay=today(stamp),memo=memo+it)
        })
        val clock=android.os.SystemClock.elapsedRealtime()
        try {
            withStore(name) { store->
                store.update { it.copy(messages=notices,revisions=listOf(revision)) }
                store.readableDatabase.rawQuery("SELECT length(CAST(body AS BLOB)) FROM record WHERE kind='revision'",null).use {
                    assertTrue(it.moveToFirst())
                    assertTrue(it.getLong(0)>2*1024*1024)
                }
            }
            val saved=android.os.SystemClock.elapsedRealtime()
            withStore(name) { store->
                val state=store.load()
                assertEquals(revision,state.revisions.single())
                assertEquals(notices,state.messages)
                val loaded=android.os.SystemClock.elapsedRealtime()
                assertEquals(600,store.search("计算机实验课").size)
                assertEquals(1200,store.search("学生活动").size)
                val searched=android.os.SystemClock.elapsedRealtime()
                store.update { it.removeNotices(notices.take(1200).mapTo(hashSetOf()){ n->n.id }) }
                assertEquals(200,store.search("计算机实验课").size)
                assertEquals(600,store.load().messages.size)
                val pruned=android.os.SystemClock.elapsedRealtime()
                store.update { it.prune(clear=true) }
                assertTrue(store.search("学生活动").isEmpty())
                instrumentation.sendStatus(0,android.os.Bundle().apply {
                    putString("bulk","1800 notices + 1 large revision, ms: write="+(saved-clock)+
                        ", reopen + compare="+(loaded-saved)+", FTS x2="+(searched-loaded)+", prune + check="+(pruned-searched))
                })
            }
            withStore(name) { store->
                assertTrue(store.load().messages.isEmpty())
                assertEquals(revision,store.load().revisions.single())
                assertTrue(store.search("计算机实验课").isEmpty())
            }
        }finally{app.deleteDatabase(name)}
    }
    @Test fun vaultDoesNotStorePlaintextAndBindsAddress(){
        val service="test."+newId()
        val value=newId()
        val vault=Vault(app)
        try{
            vault.set(service,value)
            assertEquals(value,Vault(app).read(service))
            val prefs=app.getSharedPreferences("secure.local",0)
            val raw=prefs.getString(stableHash(service),null)!!
            assertFalse(raw.contains(value))
            assertFalse(prefs.contains(service))
            prefs.edit().putString(stableHash(service+"moved"),raw).commit()
            assertTrue(runCatching{vault.read(service+"moved")}.isFailure)
            vault.erase(service)
            assertEquals("",vault.read(service))
        }finally {vault.erase(service);vault.erase(service+"moved")}
    }
    @Test fun backupRoundTripAndroidCipher(){
        val old=Data().todo(Todo(title="课前预习"))
        val password=newId()+"备份"
        val out=java.io.ByteArrayOutputStream()
        Backups.write(old,password.toCharArray(),out)
        val recovered=Backups.read(out.toByteArray().inputStream(),password.toCharArray()).restoreOn(Data())
        assertEquals(old.todos,recovered.todos)
    }
    private fun draw(canvas:Canvas) {
        canvas.drawColor(Color.WHITE)
        val p=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=Color.BLACK;textSize=63f;typeface=Typeface.DEFAULT}
        canvas.drawText("高等数学",88f,105f,p)
        canvas.drawText("星期一 08:00",88f,224f,p)
    }
    @Test fun opticalTimetablePreservesEmptyWeekdayColumns()=runBlocking {
        val b=Bitmap.createBitmap(1440,640,Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(b)
            canvas.drawColor(Color.WHITE)
            val p=Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color=Color.BLACK;textSize=48f;typeface=Typeface.DEFAULT;textAlign=Paint.Align.CENTER
            }
            listOf("星期一","星期二","星期三","星期四").forEachIndexed{i,title->
                canvas.drawText(title,345f+i*300f,84f,p)
            }
            canvas.drawText("第1-2节",100f,255f,p)
            canvas.drawText("高等数学",645f,215f,p)
            canvas.drawText("第1-8周",645f,295f,p)
            canvas.drawText("第3-4节",100f,505f,p)
            canvas.drawText("大学英语",1245f,465f,p)
            canvas.drawText("第2-9周",1245f,545f,p)
            val text=Ocr(app).use{it.scan(b,timetable=true)}
            val preview=TimetableImport.preview(text,Term(parseDay("2026-09-07")!!),manual=true)
            assertTrue(text,preview.rows.any{it.raw.contains("高等数学") && it.weekday==2})
            assertTrue(text,preview.rows.any{it.raw.contains("大学英语") && it.weekday==4})
            assertTrue(preview.rows.none{it.accepted})
        } finally {b.recycle()}
    }
    @Test fun chineseOcrWithoutNetwork()=runBlocking {
        val b=Bitmap.createBitmap(940,315,Bitmap.Config.ARGB_8888)
        try{
            draw(Canvas(b))
            val text=Ocr(app).use{it.scan(b)}
            val normalized=text.replace(Regex("\\s"),"")
            assertTrue("期望中文课程名，实际识别为 $text",normalized.contains("高等数学"))
            assertTrue("期望星期或时间，实际识别为 $text",normalized.contains("星期")||normalized.contains("08"))
        }finally{b.recycle()}
    }
    private suspend fun readFixture(name:String,type:String,writer:(OutputStream)->Unit):String {
        isolated()
        if(Build.VERSION.SDK_INT<29) {
            // MediaStore.Downloads did not exist yet. Use the same production
            // stream decoding path, with no broad external storage permission.
            val data=java.io.ByteArrayOutputStream().also(writer).toByteArray()
            return Documents.readFrom(app,name,type){data.inputStream()}.text
        }
        val r=app.contentResolver
        val values=ContentValues().apply{
            put(MediaStore.MediaColumns.DISPLAY_NAME,"WUT-"+newId()+"-"+name)
            put(MediaStore.MediaColumns.MIME_TYPE,type)
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }
        val uri=requireNotNull(r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
        try{
            requireNotNull(r.openOutputStream(uri)).use(writer)
            return Documents.read(app,uri).text
        }finally{r.delete(uri,null,null)}
    }
    @Test fun pdfRenderedAndRecognized()=runBlocking {
        val text=readFixture("t.pdf","application/pdf"){out->
            val doc=PdfDocument()
            try{
                val page=doc.startPage(PdfDocument.PageInfo.Builder(940,315,1).create())
                draw(page.canvas);doc.finishPage(page);doc.writeTo(out)
            }finally{doc.close()}
        }
        assertTrue("PDF 识别结果 $text",text.replace(Regex("\\s"),"").contains("高等数学"))
    }
    @Test fun excelCellsThroughDocumentReader()=runBlocking {
        val result=readFixture("t.xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"){out->
            ZipOutputStream(out).use {zip->
                fun part(path:String,xml:String){zip.putNextEntry(ZipEntry(path));zip.write(xml.toByteArray());zip.closeEntry()}
                part("xl/sharedStrings.xml","<sst><si><t>课程名称</t></si><si><t>软件工程</t></si></sst>")
                part("xl/worksheets/sheet1.xml","""<worksheet><sheetData><row><c r="A1" t="s"><v>0</v></c><c r="B1" t="inlineStr"><is><t>日期</t></is></c><c r="C1" t="inlineStr"><is><t>开始时间</t></is></c><c r="D1" t="inlineStr"><is><t>结束时间</t></is></c></row>
                    <row><c r="A2" t="s"><v>1</v></c><c r="B2" t="inlineStr"><is><t>2026-12-24</t></is></c>
                    <c r="C2"><v>0.3333333333</v></c><c r="D2"><v>0.4</v></c></row></sheetData></worksheet>""")
            }
        }
        assertTrue(result,result.contains("软件工程") && result.contains("08:00") && result.contains("09:36"))
        val rows=TimetableImport.parse(result,Term())
        assertEquals(result,"软件工程",rows.single().candidate(Term())?.name)
    }
}
