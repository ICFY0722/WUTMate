package cn.wutmate.domain

import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class AcademicTest {
    private val stamp=time(parseDay("2026-09-01")!!,480)
    private val source=AcademicSnapshot()
    private val term="2026-2027-1"
    private val payload=mapOf(
        OfficeApi.SELF to """{"datas":{"userId":"student_A","welcomeInfo":{"xnxqdm":"$term"}}}""",
        OfficeApi.TERM to """{"datas":{"cxxljc":{"rows":[{"XQKSRQ":"2026-09-07 00:00:00"}]}}}""",
        OfficeApi.LESSONS to """{"datas":{"cxxskcb":{"rows":[{"KCM":"算法","SKXQ":"2","SKJS":"测试教师","JASMC":"楼一","KSJC":1,"JSJC":2,"SKZC":"10110"}]}}}""",
        OfficeApi.GRADES to """{"datas":{"xscjcx":{"rows":[{"KCM":"数学","ZCJ":87,"XF":3,"XNXQDM_DISPLAY":"上学期"}],"totalSize":1}}}""",
        OfficeApi.EXAMS to """{"arranged":[{"KCM":"算法","KSSJMS":"2026年12月5日 9:00-11:00","ZWH":32,"JASMC":"教一"}],"notArranged":[{"KCM":"物理"}]}"""
    )
    private fun obj(text:String)=Json.parseToJsonElement(text).jsonObject
    private val call:OfficeCall={api,_->obj(payload.getValue(api))}
    private fun sync(s:AcademicSnapshot=source,at:Long=stamp,read:OfficeCall=call)=runBlocking{s.readOffice(defaultPeriods(),at,read)}

    private val callback=OFFICE_HOME+"&ticket=unit-test-only"
    @Test fun passiveGatewayOnlyReturnsToFixedService()=runBlocking<Unit>{
        val visited=mutableListOf<String>()
        assertTrue(passiveOfficeSession{url->
            visited+=url
            if(url==PASSIVE_LOGIN)GatewayStep(302,callback) else GatewayStep(302,OFFICE_HOME)
        })
        assertEquals(listOf(OFFICE_LOGIN+"&gateway=true",callback),visited)
        assertFalse(passiveOfficeSession{GatewayStep(200)})
        assertFalse(passiveOfficeSession{GatewayStep(401)})
        assertThrows(java.io.IOException::class.java){runBlocking{passiveOfficeSession{GatewayStep(429)}}}
    }
    @Test fun noInteractionOrUnexpectedRedirectStopsImmediately()=runBlocking<Unit>{
        for(target in listOf(OFFICE_HOME,OFFICE_LOGIN,callback.replace("https:","http:"),callback+"#end",
            callback.replace(OFFICE_HOST,"example.org"),callback+"&target=other",
            callback.replace("index.do","other.do"),callback+"&ticket=extra",callback.replace("forceCas=1","x=1"))){
            var hits=0
            assertFalse(passiveOfficeSession{hits++;GatewayStep(302,target)})
            assertEquals(1,hits)
        }
        assertFalse(passiveOfficeSession{url->if(url==PASSIVE_LOGIN)GatewayStep(302,callback)else GatewayStep(302,OFFICE_LOGIN)})
    }
    @Test fun expiresThenRestoresOnceAndRechecksOwner()=runBlocking<Unit>{
        val old=sync().copy(auto=true)
        var restored=0
        var identities=0
        val result=old.readWithRecovery(defaultPeriods(),stamp+1,false,{api,p->
            if(api==OfficeApi.SELF && ++identities==1)throw OfficeExpired()
            call(api,p)
        }){restored++;true}
        assertEquals(1,restored)
        assertEquals(3,identities)
        assertTrue(result.periodicAllowed())
        assertEquals(stamp+1,result.lastRecovered)
        assertEquals(stamp+1,result.gradeTime)
        assertEquals(old.owner,result.owner)
        assertEquals(old.lessons,result.lessons)
    }
    @Test fun noLoopsOnExpiredOrInteractiveSignIn(){
        val old=sync().copy(auto=true)
        val broken:OfficeCall={_,_->throw OfficeExpired()}
        var attempts=0
        fun run(s:AcademicSnapshot,interactive:Boolean=false){
            assertThrows(OfficeExpired::class.java){runBlocking{
                s.readWithRecovery(defaultPeriods(),stamp+10,interactive,broken){attempts++;true}
            }}
        }
        run(old)
        assertEquals(1,attempts)
        run(old,true)
        run(old.copy(recover=false))
        run(old.copy(lastRecoveryAttempt=stamp))
        run(old.copy(expired=true,issue=VERIFY_REQUIRED))
        run(source)
        assertEquals(1,attempts)
        assertFalse(old.copy(expired=true,issue=VERIFY_REQUIRED).periodicAllowed())
        assertTrue(old.copy(expired=true,issue=LEGACY_EXPIRED).periodicAllowed())
        assertFalse(old.copy(auto=false).periodicAllowed())
    }
    @Test fun accountSwitchAfterGatewayDiscardsEverything(){
        val old=sync()
        var verified=false
        assertThrows(OtherStudent::class.java){runBlocking{
            old.readWithRecovery(defaultPeriods(),stamp+1,false,{api,_->
                assertEquals(OfficeApi.SELF,api)
                if(!verified)throw OfficeExpired()
                obj(payload.getValue(api).replace("student_A","student_B"))
            }){verified=true;true}
        }}
        assertTrue(verified)
    }
    @Test fun partialChallengeKeepsVerifiedSectionsWhenNoSession()=runBlocking<Unit>{
        val old=sync()
        val next=old.readWithRecovery(defaultPeriods(),stamp+1,false,{api,p->
            if(api==OfficeApi.GRADES)throw OfficeExpired()
            call(api,p)
        }){false}
        assertTrue(next.partialAuth)
        assertEquals(stamp,next.gradeTime)
        assertEquals(stamp+1,next.examTime)
        assertEquals(0L,next.lastRecovered)
        assertEquals(stamp+1,next.lastRecoveryAttempt)
    }
    @Test fun healthySessionSkipsRecoveryAndCancellationPropagates(){
        val good=sync()
        assertEquals(good,runBlocking{good.readWithRecovery(defaultPeriods(),stamp,false,call){error("unexpected")}})
        assertThrows(CancellationException::class.java){runBlocking{
            good.readWithRecovery(defaultPeriods(),stamp+1,false,{_,_->throw OfficeExpired()}){throw CancellationException()}
        }}
    }
    @Test fun fixedHttpsAndExactCallback(){
        assertTrue(schoolAddress(OFFICE_LOGIN))
        assertTrue(schoolAddress(OFFICE_HOME,true))
        for(url in listOf("http://jwxt.whut.edu.cn/","https://jwxt.whut.edu.cn.bad/","javascript:alert(0)",
            "file:///data/","https://user@jwxt.whut.edu.cn/","https://jwxt.whut.edu.cn:8443/","https://jwxt.whut.edu.cn\\@bad/"))
            assertFalse(schoolAddress(url))
        assertFalse(schoolAddress("https://jwxt.whut.edu.cn/?to=/jwapp/sys/homeapp/index.do",true))
        assertFalse(schoolAddress(OFFICE_LOGIN,true))
        assertTrue(OfficeApi.entries.all{it.url.startsWith("https://jwxt.whut.edu.cn/jwapp/sys/")})
    }
    @Test fun oneSessionReadAndPreview(){
        var checks=0
        val s=sync {api,fields->
            if(api==OfficeApi.SELF)checks++
            if(api==OfficeApi.LESSONS)assertEquals(mapOf("XH" to "student_A","XNXQDM" to term),fields)
            if(api==OfficeApi.EXAMS)assertEquals(mapOf("XNXQDM" to term),fields)
            call(api,fields)
        }
        assertEquals(2,checks)
        assertEquals("",s.issue)
        assertEquals(listOf("2026-09-08","2026-09-22","2026-09-29"),s.lessons.map{date(it.onDay).toString()})
        assertEquals(480,s.lessons.first().start)
        assertEquals(580,s.lessons.first().end)
        assertEquals(listOf("物理"),s.unscheduled)
        assertEquals(540,s.exams.single().start)
        assertEquals("教一",s.exams.first().place)
        assertTrue(s.exams.first().memo.contains("32"))
        assertEquals("87",s.grades.single().result)
        assertFalse(s.toString().contains("student_A"))
        assertEquals(s,sync(s))
    }
    @Test fun guardsAgainstChangedAccountAndAuthExpiry(){
        val s=sync()
        val other=obj(payload.getValue(OfficeApi.SELF).replace("student_A","other"))
        assertThrows(OtherStudent::class.java){sync(s){api,_->assertEquals(OfficeApi.SELF,api);other}}
        var seq=0
        assertThrows(OtherStudent::class.java){sync{api,p->if(api==OfficeApi.SELF && seq++==1)other else call(api,p)}}
        assertThrows(OfficeExpired::class.java){sync(s){api,p->if(api!=OfficeApi.SELF)throw OfficeExpired() else call(api,p)}}
        var identity=0
        assertThrows(OfficeExpired::class.java){sync(s){api,p->
            if(api==OfficeApi.SELF && ++identity==2)throw OfficeExpired() else call(api,p)
        }}
        assertThrows(CancellationException::class.java){sync(s){api,p->if(api==OfficeApi.EXAMS)throw CancellationException() else call(api,p)}}
    }
    @Test fun aSeparateGrantDoesNotEraseOtherAuthorizedSections(){
        val prior=sync()
        val updated=sync(prior,stamp+5000){api,p->if(api==OfficeApi.GRADES)throw OfficeExpired() else call(api,p)}
        assertEquals(stamp+5000,updated.lessonTime)
        assertEquals(stamp+5000,updated.examTime)
        assertEquals(prior.gradeTime,updated.gradeTime)
        assertEquals(prior.grades,updated.grades)
        assertTrue(updated.issue.contains("成绩未更新"))
        assertFalse(updated.expired)
    }
    @Test fun malformedOrEmptyPageCannotErasePriorResults(){
        val s=sync()
        val after=sync(s,stamp+1){api,p->when(api){
            OfficeApi.LESSONS->obj(payload.getValue(api).replace("10110","bogus"))
            OfficeApi.GRADES->obj("""{"datas":{"xscjcx":{"rows":[],"totalSize":0}}}""")
            else->call(api,p)
        }}
        assertEquals(s.grades,after.grades)
        assertEquals(s.lessons,after.lessons)
        assertEquals(stamp,after.lessonTime)
        assertEquals(stamp+1,after.examTime)
        assertTrue(after.additions(Data(),false).isEmpty())
        assertTrue(after.issue.contains("课表、成绩"))
    }
    @Test fun pagedGradesAndTruncatedPage(){
        val s=sync {api,p->if(api!=OfficeApi.GRADES)call(api,p) else obj(
            payload.getValue(api).replace("数学","数学"+p.getValue("pageNumber")).replace("Size\":1","Size\":2")
        )}
        assertEquals(listOf("数学1","数学2"),s.grades.map{it.name})
        val broken=sync(s,stamp+2){api,p->if(api!=OfficeApi.GRADES)call(api,p) else obj(
            payload.getValue(api).replace("Size\":1","Size\":2")
        )}
        assertEquals(s.grades,broken.grades)
        assertEquals(s.gradeTime,broken.gradeTime)
        assertTrue(broken.issue.contains("成绩"))
    }
    @Test fun rolloverDropsOldSchedulesAndRetainsGrades(){
        val old=sync()
        val next=sync(old,stamp+1){api,p->when(api){
            OfficeApi.SELF->obj(payload.getValue(api).replace(term,"2026-2027-2"))
            OfficeApi.LESSONS,OfficeApi.EXAMS->obj("{}")
            else->call(api,p)
        }}
        assertTrue(next.exams.isEmpty() && next.lessons.isEmpty())
        assertEquals(old.grades,next.grades)
        assertEquals(0L,next.lessonTime)
    }
    @Test fun confirmationAddsNewOnlyAndBackupExcludesPrivateCache(){
        val d=Data()
        val s=sync()
        val ids=s.additions(d,false).mapTo(hashSetOf()){it.id}
        assertTrue(d.courses.isEmpty())
        val after=d.acceptAcademic(d,s,false,ids)
        assertEquals(3,after.courses.size)
        assertTrue(s.additions(after,false).isEmpty())
        assertThrows(IllegalArgumentException::class.java){after.acceptAcademic(d,s,false,ids)}
        val exams=after.acceptAcademic(after,s,true,setOf(s.exams.single().id))
        assertEquals(1,exams.courses.count{it.exam})
        exams.snapshot(stamp).validate()
        assertFalse(exams.snapshot(stamp).toString().contains("数学"))
        assertTrue(s.copy(expired=true).additions(d,false).isEmpty())
    }
}
