package cn.wutmate

import android.webkit.CookieManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wutmate.data.Vault
import cn.wutmate.domain.*
import cn.wutmate.sources.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicitly requested public form compatibility check on a fresh lab profile.
 * No input data, no submit. The port callback always returns null. */
@RunWith(AndroidJUnit4::class)
class SchoolPublicFormTest {
    @Test fun noInput()=runBlocking<Unit>{
        assumeTrue(InstrumentationRegistry.getArguments().getString("publicForm")=="yes")
        isolated()
        val vault=Vault(app)
        check(!vault.contains(GRANT_KEY) && !vault.contains(AcademicSync.STORE_KEY))
        check(withContext(Dispatchers.Main){!CookieManager.getInstance().hasCookies()})
        val engine=SchoolSignIn(app)
        var reached=false
        try{
            val result=engine.signIn{reached=true;null}
            assertEquals(SignInResult.STOPPED,result)
            assertTrue("Public form did not reach the pre-fill check",reached)
        }finally{
            withContext(Dispatchers.Main){engine.discard()}
            app.academic.clearBrowser()
        }
    }
}
