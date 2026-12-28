package cn.wutmate.io

import androidx.core.graphics.createBitmap

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import cn.wutmate.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.*
import java.nio.charset.Charset
import org.jsoup.Jsoup
import kotlin.math.*

data class Reading(val text:String,val label:String,val warning:String="",val visual:Boolean=false)
private fun SheetData.reading(label:String,explanation:String):Reading {
    val notice=when {
        clipped->"表格超出预览范围，部分行或列未读取。请拆分后导入。"
        check->"多表或部分单元格需要校对，请逐项核对后勾选。"
        else->""
    }
    return Reading(text,label,explanation+notice,visual=check)
}

object Documents {
    val mime=arrayOf("image/*","text/*","application/pdf","application/vnd.ms-excel","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.oasis.opendocument.spreadsheet","application/octet-stream")
    private val one=Mutex()
    fun name(ctx:Context,u:Uri):String=runCatching {
        ctx.contentResolver.query(u,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { if(it.moveToFirst())it.getString(0)else null }
    }.getOrNull()?.take(180).orEmpty()

    suspend fun read(ctx:Context,u:Uri,timetable:Boolean=false):Reading=withContext(Dispatchers.IO) {
        require(u.scheme=="content"){"请通过文件选择器打开文件"}
        readFrom(ctx,name(ctx,u),ctx.contentResolver.getType(u).orEmpty(),timetable) {
            ctx.contentResolver.openInputStream(u)?:error("missing stream")
        }
    }

    internal suspend fun readFrom(ctx:Context,title:String,type:String,timetable:Boolean=false,
                                  open:()->InputStream):Reading=withContext(Dispatchers.IO) {
        one.withLock {
            val temp=File.createTempFile("input-",".bin",ctx.cacheDir)
            try {
                open().use { src->temp.outputStream().use{ out->
                    val bytes=ByteArray(65536);var size=0
                    while(true){ensureActive();val n=src.read(bytes);if(n<0)break;size+=n
                        require(size<=36*1024*1024){"文件较大，请分拆后导入"};out.write(bytes,0,n)}
                } }
                val head=ByteArray(8);temp.inputStream().use{it.read(head)}
                val kind=title.substringAfterLast('.',"").lowercase()
                val vision="由本机识别，可能存在错字。请核对时间和教室，标有[待核]的片段置信度较低。"
                val reading=when {
                    String(head,0,4,Charsets.US_ASCII)=="%PDF"->{
                        val pages=mutableListOf<String>()
                        var total=0
                        ParcelFileDescriptor.open(temp,ParcelFileDescriptor.MODE_READ_ONLY).use {fd->
                            PdfRenderer(fd).use {pdf->
                                total=pdf.pageCount
                                Ocr(ctx).use{ocr->
                                    repeat(min(total,12)){ i->
                                        ensureActive()
                                        pdf.openPage(i).use { page->
                                            val ratio=2100f/max(page.width,page.height)
                                            val bitmap=createBitmap(max(1,(page.width*ratio).roundToInt()),max(1,(page.height*ratio).roundToInt()),Bitmap.Config.ARGB_8888)
                                            try{
                                                bitmap.eraseColor(Color.WHITE)
                                                page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                                pages+=ocr.scan(bitmap,timetable)
                                            }finally{bitmap.recycle()}
                                        }
                                    }
                                }
                            }
                        }
                        Reading(pages.joinToString("\n"),"PDF 文档",vision+if(total>12)"共 $total 页，仅处理前 12 页。"else "",visual=true)
                    }
                    head[0]==80.toByte()&&head[1]==75.toByte()-> Sheets.read(temp).reading("表格导入","仅导入可读取的单元格，公式使用已有结果，不执行宏或公式。")
                    type.startsWith("image/")||kind in listOf("jpg","png","webp","heic","jpeg","bmp")->{
                        val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                        BitmapFactory.decodeFile(temp.path,options)
                        require(options.outWidth in 1..30000 && options.outHeight in 1..30000){"图片格式或尺寸不受支持"}
                        options.inJustDecodeBounds=false
                        while(max(options.outWidth,options.outHeight)/options.inSampleSize.coerceAtLeast(1)>2400)options.inSampleSize=options.inSampleSize.coerceAtLeast(1)*2
                        val bitmap=BitmapFactory.decodeFile(temp.path,options)?:error("image")
                        try{Reading(Ocr(ctx).use{it.scan(bitmap,timetable)},"截图识别",vision,visual=true)}finally{bitmap.recycle()}
                    }
                    head[0]==0xd0.toByte()&&head[1]==0xcf.toByte() ->LegacySheet.read(temp.readBytes()).reading("Excel 表格","仅提取首张工作表中的文本和数值，请对照原件。")
                    else->{
                        require(temp.length()<=3_000_000){"文本过长，请分批导入"}
                        val data=temp.readBytes()
                        var value=when {
                            head[0]==0xff.toByte()&&head[1]==0xfe.toByte()->data.toString(Charsets.UTF_16LE)
                            head[0]==0xfe.toByte()&&head[1]==0xff.toByte()->data.toString(Charsets.UTF_16BE)
                            else->data.toString(Charsets.UTF_8).let{if(it.contains('\uFFFD'))data.toString(Charset.forName("GB18030"))else it}
                        }.removePrefix("\uFEFF")
                        require('\u0000' !in value){"文件类型不支持"}
                        if(value.contains("<table",true)||value.contains("<Workbook",true)){
                            val doc=Jsoup.parse(value)
                            value=doc.select("tr, row").joinToString("\n"){it.select("th, td, cell").joinToString("\t"){node->node.text()}}
                        }
                        Reading(value,"文本导入")
                    }
                }
                require(reading.text.isNotBlank()){"未识别到可用文字，请换清晰图片或手动输入"}
                if(reading.text.length<=SheetRows.MAX_CHARS)reading else {
                    val headText=reading.text.take(SheetRows.MAX_CHARS)
                    val preview=if(timetable && '\n' in headText)headText.substringBeforeLast('\n')else headText
                    reading.copy(text=preview,warning=reading.warning+"超过三万字，仅显示前段，请分批导入。",visual=true)
                }
            }finally{temp.delete()}
        }
    }
}
