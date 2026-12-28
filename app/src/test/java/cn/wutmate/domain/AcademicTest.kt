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

    @Test fun verifiedOfficeResponsesChangeTimetableAndSeatWithoutManualImport(){
        fun replay(old:AcademicSnapshot,at:Long,room:String,seat:String)=sync(old,at){api,_->
            obj(payload.getValue(api).replace("\"KCM\":\"算法\"","\"KCH\":\"LAB1\",\"KCM\":\"算法\"")
                .replace("楼一",room).replace("\"ZWH\":32","\"ZWH\":$seat"))
        }
        val login=replay(source,stamp,"南楼","1").copy(auto=true).mergeCalendar(source,Data())
        assertEquals(4,login.state.codes.size)
        val next=replay(login.state,stamp+180*MINUTE,"北楼","2").mergeCalendar(login.state,login.data)
        assertEquals(4,next.data.courses.size)
        assertEquals(3,next.data.courses.count{it.place=="北楼"})
        assertTrue(next.data.courses.single{it.exam}.memo.endsWith("座位 2"))
        assertEquals(login.data.courses.map{it.id},next.data.courses.map{it.id})
        assertTrue(next.state.reviewLocal.isEmpty())
    }

    @Test fun oneTapAddsBothOnlyOnceAndCanUndo(){
        val s=sync()
        val d=Data()
        val plan=s.planImport(d)
        assertEquals(3,plan.lessons)
        assertEquals(1,plan.exams)
        assertEquals(1,plan.pending)
        val next=d.importBoth(plan)
        assertEquals(4,next.courses.size)
        assertTrue(s.planImport(next).rows.isEmpty())
        assertTrue(next.undo(next.revisions.single()).courses.isEmpty())
        assertTrue(s.copy(expired=true).planImport(d).rows.isEmpty())
        assertEquals(1,s.copy(lessonTime=stamp-1).planImport(d).rows.size)
        assertEquals(3,s.copy(examTime=stamp-1).planImport(d).rows.size)
    }
    @Test fun conflictBetweenExamAndClassIsNotWritten(){
        val s=sync()
        val overlap=s.exams.first().copy(onDay=s.lessons.first().onDay,start=490,end=550)
        val d=Data(courses=listOf(s.lessons.last().copy(id="mine",name="个人日程")))
        val plan=s.copy(exams=listOf(overlap)).planImport(d)
        assertEquals(3,plan.conflicts)
        assertEquals(1,plan.rows.size)
        assertEquals(2,d.importBoth(plan).courses.size)
    }
    @Test fun schoolSectionsPaginationAndOddWeeks(){
        val s=sync{api,fields->when(api){
            OfficeApi.LESSONS->if("pageNumber" !in fields)
                obj("""{"datas":{"cxxskcb":{"totalSize":2,"rows":[{"KCM":"晚课","SKXQ":2,"KSJC":14,"JSJC":16,"SKZC":"1-5周（单）"}]}}}""")
            else{
                assertEquals("2",fields["pageNumber"])
                assertEquals("1",fields["pageSize"])
                obj("""{"datas":{"cxxskcb":{"totalSize":2,"rows":[{"KCM":"下午","SKXQ":1,"KSJC":8,"JSJC":13,"SKZC":"01"}]}}}""")
            }
            else->call(api,fields)
        }}
        assertEquals("",s.issue)
        assertEquals(4,s.lessons.size)
        assertEquals(parseDay("2026-09-07"),s.calendarMonday)
        assertEquals(listOf(1L,15L,29L),s.lessons.filter{it.start==1140 && it.end==1285}.map{it.onDay-s.calendarMonday})
        assertEquals(1140,s.lessons.single{it.start==840}.end)
        assertEquals(16,officePeriods(defaultPeriods()).size)
        val custom=listOf(Period(360,410))
        assertEquals(custom,officePeriods(custom))
    }
    @Test fun repeatedPageKeepsLastTimetableAndAllowsExamRefresh(){
        val before=sync()
        val later=sync(before,stamp+1){api,fields->if(api==OfficeApi.LESSONS)
            obj(payload.getValue(api).replace("\"rows\":","\"totalSize\":2,\"rows\":")) else call(api,fields)}
        assertEquals(before.lessons,later.lessons)
        assertEquals(stamp,later.lessonTime)
        assertTrue("分页" in later.issue)
        assertEquals(stamp+1,later.examTime)
    }
    @Test fun examRowsSurviveBadSiblingAndHandleChineseTimes(){
        val s=sync{api,fields->if(api==OfficeApi.EXAMS)
            obj("""{"data":{"arranged":{"rows":[null,
                {"KCM":"力学","KSSJMS":"2026年12月5日 星期六 09：00：00－11：00：00","ZWH":"08"},
                {"KCM":"英语","KSRQ":"2026/12/06","KSSJ":"14:30","JSSJ":"16:30"},
                {"KCM":"待查","KSSJMS":"2026-12-04 25:10-26:30"}]},"notArranged":{"rows":[{"KCM":"未排"}]}}}""")
            else call(api,fields)}
        assertEquals(listOf("力学","英语"),s.exams.map{it.name})
        assertEquals(870,s.exams.last().start)
        assertTrue("座位 08" in s.exams.first().memo)
        assertEquals(3,s.unscheduled.size)
        assertEquals(2,s.copy(auto=true).mergeCalendar(source,Data()).data.courses.count{it.exam})
    }
    @Test fun malformedRowDoesNotLoseOtherSections(){
        val s=sync{api,fields->when(api){
            OfficeApi.TERM->obj(payload.getValue(api).replace("2026-09-07 00:00:00","2026/9/7"))
            OfficeApi.LESSONS->obj(payload.getValue(api).replace("[{","""[{"KCM":"晚课","SKXQ":2,"KSJC":17,"JSJC":18,"SKZC":"1"},{"""))
            OfficeApi.EXAMS->obj("""{"datas":{"arranged":[{"KCH":"EX1","KSSJMS":"2026-12-5[周六] 9:00–11:00 考试"},{"KCM":"待定","KSSJMS":"2026-13-01 9:00-11:00"}]}}""")
            else->call(api,fields)
        }}
        assertEquals(3,s.lessons.size)
        assertEquals("EX1",s.exams.single().name)
        assertEquals(1,s.unscheduled.size)
        assertTrue(s.issue.contains("第 18 节"))
        val report=s.copy(auto=true).recordImportResult(AcademicSnapshot()).changes.single()
        assertTrue(report.preview().contains("结束于第 18 节"))
        assertTrue(report.preview().contains("考试日期或起止时间无效"))
        assertEquals(4,s.planImport(Data()).rows.size)
    }
    @Test fun moduleFailuresExplainCauseAndNeverExposePrivateResponses(){
        val s=sync{api,fields->when(api){
            OfficeApi.TERM->throw OfficeProblem("校历入口返回 HTTP 403")
            OfficeApi.EXAMS->throw java.net.SocketTimeoutException("private example")
            else->call(api,fields)
        }}
        assertTrue(s.issue.contains("403"))
        assertTrue(s.issue.contains("考试 · 教务请求超时"))
        assertFalse(s.issue.contains("private example"))
        assertEquals(stamp,s.gradeTime)
        assertThrows(OtherStudent::class.java){sync{api,fields->
            if(api==OfficeApi.EXAMS)throw OtherStudent() else call(api,fields)
        }}
    }
    @Test fun browserQueriesAreConfinedToSchoolModules(){
        assertTrue(cn.wutmate.sources.officialPage(OFFICE_HOME,false))
        assertFalse(cn.wutmate.sources.officialPage(OFFICE_HOME,true))
        assertFalse(cn.wutmate.sources.officialPage(OFFICE_HOME.replace(OFFICE_HOST,"zhlgd.whut.edu.cn"),false))
        assertThrows(IllegalArgumentException::class.java){cn.wutmate.sources.portalScript(false,term,"bad'input")}
        assertFalse(cn.wutmate.sources.portalScript(false,term,"user").contains("if(true)"))
    }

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
        assertEquals(575,s.lessons.first().end)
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
    @Test fun gradeReleaseAfterVerifiedPaginationAndRecovery(){
        val prior=sync()
        fun read(old:AcademicSnapshot,at:Long,broken:Boolean)=sync(old,at){api,p->
            if(api!=OfficeApi.GRADES)call(api,p)
            else if(p.getValue("pageNumber")=="1" || broken)obj(payload.getValue(api).replace("Size\":1","Size\":2"))
            else obj("""{"datas":{"xscjcx":{"rows":[{"KCM":"大学物理","ZCJ":96.5,"CXCKDM_DISPLAY":"补考","XSKCH":"fixture-1","XNXQDM_DISPLAY":"第一学期"}],"totalSize":2}}}""")
        }.recordGrades(old)
        val broken=read(prior,stamp+1,true)
        assertTrue(broken.gradeHistory.isEmpty())
        val good=read(broken,stamp+2,false)
        assertEquals(stableHash("fixture-1"),good.grades.last().code)
        assertEquals("3.70",good.gradeReport.overall.gpa)
        assertEquals("3",good.gradeReport.overall.earned)
        assertEquals(1,good.gradeReport.overall.excluded)
        val line=good.gradeHistory.single().entries.single()
        assertTrue("大学物理" in line && "96.5 分" in line && "补考" in line)
        assertFalse("fixture-1" in line)
        assertEquals(good.gradeHistory,read(good,stamp+3,false).gradeHistory)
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
