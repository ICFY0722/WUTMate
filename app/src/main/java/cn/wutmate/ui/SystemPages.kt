package cn.wutmate.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher

/** Some managed devices have no document provider, or disallow specific permission dialogs. */
internal fun <I> ActivityResultLauncher<I>.openSystem(context:Context,input:I) {
    val message = try {
        launch(input)
        return
    } catch (_: ActivityNotFoundException) {
        "系统未提供对应页面，请检查文件管理或权限设置"
    } catch (_: SecurityException) {
        "系统限制了此操作，请检查设备权限"
    } catch (_: IllegalStateException) {
        "页面已切换，请返回后重试"
    }
    Toast.makeText(context,message,Toast.LENGTH_LONG).show()
}
