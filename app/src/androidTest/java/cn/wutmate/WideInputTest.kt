package cn.wutmate

import android.content.res.Configuration
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.wutmate.domain.Data
import cn.wutmate.ui.Dest
import cn.wutmate.ui.Hub
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in, actual landscape IME. The host prepares and restores this disposable emulator. */
@RunWith(AndroidJUnit4::class)
class WideInputTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()

    private fun keyboardVisible()=ui.runOnUiThread {
        ViewCompat.getRootWindowInsets(ui.activity.window.decorView)
            ?.isVisible(WindowInsetsCompat.Type.ime())==true
    }

    @Test fun answerRemainsVisibleWhenTypingAndKeyboardCloses() {
        isolated()
        assertEquals(Configuration.ORIENTATION_LANDSCAPE,ui.activity.resources.configuration.orientation)
        val old=runBlocking {app.store.load()}
        try {
            runBlocking {app.store.update {Data()}}
            val hub=ui.runOnUiThread{ViewModelProvider(ui.activity)[Hub::class.java]}
            ui.waitUntil(20_000) {hub.ready && hub.unlocked && hub.d.chat.isEmpty()}
            ui.runOnIdle {hub.open(Dest.CHAT)}
            ui.onNodeWithText("我明天早八吗？").performScrollTo().performClick()
            val result="还没有录入课表，不能判断是否有课。"
            ui.waitUntil(12_000){ui.onAllNodesWithText(result).fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithContentDescription("常用问法").performClick()
            ui.onNodeWithText("关闭").performClick()
            val field=ui.onNode(hasSetTextAction())
            field.performTouchInput {click()}
            ui.waitUntil(8_000){keyboardVisible()}
            field.performTextInput("明天下午")
            // Verify after real window-inset animation, not only during Compose's first frame.
            SystemClock.sleep(650)
            assertTrue(keyboardVisible())
            ui.onNodeWithText(result).assertIsDisplayed()
            field.assertTextContains("明天下午")
            ui.onNodeWithContentDescription("发送").assertIsDisplayed().assertIsEnabled()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            ui.waitUntil(8_000){!keyboardVisible()}
            SystemClock.sleep(450)
            assertFalse(keyboardVisible())
            ui.onNodeWithText("问理小伴").assertIsDisplayed()
            field.assertTextContains("明天下午")
            assertEquals(2,app.store.state.value!!.chat.size)
        } finally {
            runBlocking {app.store.update {old}}
        }
    }
}
