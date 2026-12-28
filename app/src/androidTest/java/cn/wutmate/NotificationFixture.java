package cn.wutmate;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Person;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * Lives in the test APK's separate UID, which has no access to the app's Kotlin runtime.
 * Only posts fixed, silent, short-lived test records on the dedicated emulator.
 */
public final class NotificationFixture extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!"ranchu".equals(Build.HARDWARE) || !"cn.wutmate.debug.test".equals(context.getPackageName())) return;
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        int mode = intent.getIntExtra("fixture", 0);
        if (mode == 0) { manager.cancelAll(); return; }
        if (mode < 1 || mode > 6) return;
        String channel = "fixture";
        manager.createNotificationChannel(new NotificationChannel(channel, "测试来源", NotificationManager.IMPORTANCE_LOW));
        Notification.MessagingStyle style = new Notification.MessagingStyle(new Person.Builder().setName("本机测试").build())
            .setGroupConversation(mode != 1)
            .addMessage("第" + mode + "项测试课程作业已布置", System.currentTimeMillis(), new Person.Builder().setName("测试老师").build());
        if (mode != 3) style.setConversationTitle(mode == 1 ? "单聊测试" : "测试班群");
        Notification notification = new Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setVisibility(mode == 2 ? Notification.VISIBILITY_SECRET : Notification.VISIBILITY_PRIVATE)
            .setStyle(style).setCategory(Notification.CATEGORY_MESSAGE).setTimeoutAfter(60000).build();
        manager.notify(56000 + mode, notification);
    }
}
