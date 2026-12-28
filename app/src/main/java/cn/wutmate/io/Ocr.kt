package cn.wutmate.io

import androidx.core.graphics.createBitmap

import ai.onnxruntime.*
import cn.wutmate.domain.TimetableGrid
import cn.wutmate.domain.TimetableWord
import android.content.Context
import android.graphics.*
import kotlinx.coroutines.ensureActive
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.*

/** Horizontal Chinese text detection and CTC decoding, entirely on the device. */
class Ocr(private val ctx:Context):Closeable {
    private val env=OrtEnvironment.getEnvironment()
    private val loaded=mutableMapOf<String,OrtSession>()
    private val alphabet=ctx.assets.open("ocr/characters.txt").bufferedReader().useLines { listOf("")+it.toList()+" " }
    private fun session(kind:String):OrtSession=loaded.getOrPut(kind){
        OrtSession.SessionOptions().use{opts->
            opts.setIntraOpNumThreads(2);opts.setInterOpNumThreads(1)
            opts.setMemoryPatternOptimization(false)
            opts.setCPUArenaAllocator(false)
            ctx.assets.open("ocr/ch_PP-OCRv4_"+kind+"_infer.onnx").use { env.createSession(it.readBytes(),opts) }
        }
    }
    private fun input(img:Bitmap,area:Rect,w:Int,h:Int,det:Boolean):FloatArray {
        val target=createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(target)
        canvas.drawColor(Color.WHITE)
        val realW=if(det)w else min(w,(area.width()*h.toFloat()/area.height()).roundToInt().coerceAtLeast(1))
        canvas.drawBitmap(img,area,Rect(0,0,realW,h),Paint(Paint.FILTER_BITMAP_FLAG))
        val pixels=IntArray(w*h)
        target.getPixels(pixels,0,w,0,0,w,h)
        target.recycle()
        val values=FloatArray(w*h*3)
        val mean=if(det)floatArrayOf(.485f,.456f,.406f)else floatArrayOf(.5f,.5f,.5f)
        val std=if(det)floatArrayOf(.229f,.224f,.225f)else floatArrayOf(.5f,.5f,.5f)
        for(c in 0..2) {
            val offset=w*h*c
            for(y in 0 until h)for(x in 0 until realW) {
                val index=y*w+x
                val v=(pixels[index] ushr (8*c)) and 255
                values[offset+index]=(v/255f-mean[c])/std[c]
            }
        }
        return values
    }
    private inline fun <T> infer(kind:String,values:FloatArray,w:Int,h:Int,extract:(OnnxTensor)->T):T {
        val session=session(kind)
        OnnxTensor.createTensor(env,FloatBuffer.wrap(values), longArrayOf(1,3,h.toLong(),w.toLong())).use { tensor->
            session.run(mapOf(session.inputNames.first() to tensor)).use { result->return extract(result[0] as OnnxTensor) }
        }
    }
    private fun areas(img:Bitmap):List<Rect> {
        val ratio=(1280f/max(img.width,img.height)).coerceIn(.1f,1.5f)
        val w=(img.width*ratio/32).roundToInt().coerceIn(1,40)*32
        val h=(img.height*ratio/32).roundToInt().coerceIn(1,40)*32
        val data=input(img,Rect(0,0,img.width,img.height),w,h,true)
        val scores=infer("det",data,w,h){t->FloatArray(w*h).also {t.floatBuffer.get(it)}}
        val queue=IntArray(scores.size)
        val out=mutableListOf<Rect>()
        for(i in scores.indices) {
            if(scores[i]<.32f)continue
            var head=0;var end=0
            var x0=w;var x1=0;var y0=h;var y1=0;var sum=0f
            fun take(n:Int){
                if(scores[n]<.32f)return
                sum+=scores[n];scores[n]=0f;queue[end++]=n
            }
            take(i)
            while(head<end){
                val index=queue[head++]
                val x=index%w;val y=index/w
                x0=min(x0,x);x1=max(x1,x);y0=min(y0,y);y1=max(y1,y)
                if(x>0)take(index-1)
                if(x+1<w)take(index+1)
                if(y>0)take(index-w)
                if(y+1<h)take(index+w)
            }
            if(end<9 || x1-x0<3 || y1-y0<2 || sum/end<.5f)continue
            val pad=((x1-x0+1f)*(y1-y0+1f)*.78f/(x1-x0+y1-y0+2)).coerceAtLeast(1.5f)
            val rect=Rect(
                floor((x0-pad)*img.width/w).toInt().coerceAtLeast(0),floor((y0-pad)*img.height/h).toInt().coerceAtLeast(0),
                ceil((x1+pad+1)*img.width/w).toInt().coerceAtMost(img.width),ceil((y1+pad+1)*img.height/h).toInt().coerceAtMost(img.height))
            if(rect.width()>2 && rect.height()>2)out+=rect
            if(out.size>400)break
        }
        if(out.isEmpty() && img.width>img.height*2)out+=Rect(0,0,img.width,img.height)
        return out.sortedBy {it.centerY()}.take(300)
    }
    data class Segment(val box:Rect,val text:String,val confidence:Float)
    private fun recognize(img:Bitmap,box:Rect):Segment {
        val w=((box.width()*48f/box.height()/8).roundToInt()*8).coerceIn(64,1600)
        return infer("rec",input(img,box,w,48,false),w,48){ tensor->
            val shape=tensor.info.shape
            val count=shape.last().toInt()
            require(count==alphabet.size)
            val data=tensor.floatBuffer
            val output=StringBuilder()
            var previous=-1;var sum=0f;var n=0
            repeat(shape[1].toInt()){
                var best=0;var score=-1f
                for(idx in 0 until count){val v=data.get();if(v>score){best=idx;score=v}}
                if(best!=0 && best!=previous) {output.append(alphabet[best]);sum+=score;n++}
                previous=best
            }
            Segment(box,output.toString().trim(),sum/n.coerceAtLeast(1))
        }
    }
    suspend fun scan(img:Bitmap,timetable:Boolean=false):String {
        val segments=mutableListOf<Segment>()
        for(area in areas(img)){
            coroutineContext.ensureActive()
            val item=recognize(img,area)
            if(item.text.isNotBlank())segments+=item
        }
        val rows=mutableListOf<MutableList<Segment>>()
        segments.forEach { word->
            val row=rows.lastOrNull()
            if(row==null || abs(row.first().box.centerY()-word.box.centerY())>min(row.first().box.height(),word.box.height())*.45f)rows+=mutableListOf(word)
            else row+=word
        }
        fun Segment.marked()=if(confidence<.68f)"[待核]"+text else text
        if(timetable)return TimetableGrid.render(rows.map{row->
            row.map{TimetableWord(it.box.left,it.box.right,it.box.centerY(),it.marked())}
        })
        return rows.joinToString("\n") { row->
            row.sortedBy { it.box.left }.joinToString("\t"){it.marked()}
        }.trim()
    }
    override fun close(){loaded.values.forEach{it.close()};loaded.clear()}
}
