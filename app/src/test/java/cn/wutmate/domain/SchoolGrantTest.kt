package cn.wutmate.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SchoolGrantTest {
    private val owner=stableHash("office-user|test_student")
    private val s=AcademicSnapshot(owner=owner,auto=true)
    private val g=SchoolGrant("test_student","模拟内容&%")

    @Test fun onlyVerifiedStudentCanEnroll(){
        assertTrue(g.allowed(s))
        assertFalse(g.allowed(s.copy(owner="")))
        assertFalse(g.allowed(s.copy(owner=stableHash("office-user|other"))))
        assertFalse(g.allowed(s.copy(recover=false)))
        assertFalse(g.allowed(s.copy(expired=true,issue="身份发生变化")))
        assertFalse(s.copy(expired=true,issue="身份发生变化").mayEnroll())
    }
    @Test fun onlyExactLoginServiceMayReceiveForm(){
        assertTrue(isLoginForm(OFFICE_LOGIN))
        for(url in listOf(null,OFFICE_HOME,PASSIVE_LOGIN,OFFICE_LOGIN+"#fragment",OFFICE_LOGIN+"&next=foo",
            OFFICE_LOGIN.replace("https:","http:"),OFFICE_LOGIN.replace("zhlgd","other"),
            OFFICE_LOGIN.replace("/login","/login2"),OFFICE_LOGIN.replace("whut.edu.cn/","whut.edu.cn.example.org/"))){
            assertFalse(isLoginForm(url))
        }
    }
    @Test fun persistedSubmissionCannotRepeatAfterRestart(){
        val saved=Json.encodeToString(SchoolGrant.serializer(),g.submitted())
        val after=Json.decodeFromString<SchoolGrant>(saved)
        assertFalse(after.allowed(s))
        assertTrue(after.verified().allowed(s))
        assertFalse(after.verified().allowed(s.copy(owner="other")))
        assertFalse(after.toString().contains("模拟内容"))
        assertFalse(after.toString().contains("test_student"))
    }
    @Test fun interruptionAndChallengeNeedUserAction(){
        for(reason in listOf(INTERRUPTED,CHALLENGE,REJECTED,VERIFY_REQUIRED)){
            val expired=s.copy(expired=true,issue=reason)
            assertFalse(expired.periodicAllowed())
            assertFalse(g.allowed(expired))
            assertTrue(expired.mayEnroll())
        }
    }
    @Test fun malformedInputCannotEnableSubmission(){
        for(invalid in listOf("","a\nb","x".repeat(129)))assertFalse(SchoolGrant(g.number,invalid).matches(s))
        assertFalse(SchoolGrant("other","模拟内容").matches(s))
    }
}
