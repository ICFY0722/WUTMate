package cn.wutmate;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import java.time.LocalDate;
import java.time.ZoneId;

/** Separate test UID. Creates only named lab calendars and removes only IDs it created. */
public final class CalendarFixture extends BroadcastReceiver {
    private static final String ACCOUNT = "iwut.tokenteam.dev";
    private static final String UNRELATED = "wut-mate-test.invalid";
    private static final String LABEL = "WUT-Mate-QA-";
    private static final String ZONE = "Asia/Shanghai";
    private static final String LOCAL = CalendarContract.ACCOUNT_TYPE_LOCAL;

    private static Uri syncUri(String account) {
        return Calendars.CONTENT_URI.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(Calendars.ACCOUNT_NAME, account)
                .appendQueryParameter(Calendars.ACCOUNT_TYPE, LOCAL).build();
    }
    private static void clean(ContentResolver resolver, SharedPreferences own, String account) {
        long id = own.getLong(account, -1L);
        if (id <= 0) return;
        resolver.delete(syncUri(account),
                Calendars._ID + "=? AND " + Calendars.ACCOUNT_NAME + "=? AND " + Calendars.CALENDAR_DISPLAY_NAME + "=?",
                new String[]{Long.toString(id), account, LABEL + account});
        own.edit().remove(account).commit();
    }
    private static long create(ContentResolver resolver, SharedPreferences own, String account) {
        ContentValues values = new ContentValues();
        values.put(Calendars.ACCOUNT_NAME, account);
        values.put(Calendars.ACCOUNT_TYPE, LOCAL);
        values.put(Calendars.NAME, "iwut_schedule");
        values.put(Calendars.OWNER_ACCOUNT, account);
        values.put(Calendars.CALENDAR_DISPLAY_NAME, LABEL + account);
        values.put(Calendars.CALENDAR_COLOR, 0xff0077bb);
        values.put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER);
        values.put(Calendars.CALENDAR_TIME_ZONE, ZONE);
        values.put(Calendars.VISIBLE, 1);
        values.put(Calendars.SYNC_EVENTS, 1);
        long id = ContentUris.parseId(resolver.insert(syncUri(account), values));
        if (id <= 0 || !own.edit().putLong(account, id).commit()) throw new IllegalStateException();
        return id;
    }
    private static void insert(ContentResolver resolver, long id, String title, int hour, boolean weekly) {
        ZoneId zone = ZoneId.of(ZONE);
        long at = LocalDate.now(zone).plusDays(1).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli();
        ContentValues event = new ContentValues();
        event.put(Events.CALENDAR_ID, id);
        event.put(Events.TITLE, title);
        event.put(Events.EVENT_LOCATION, "武理-南湖101");
        event.put(Events.DESCRIPTION, "教师: 测试教师\n不可导入的备注");
        event.put(Events.EVENT_TIMEZONE, ZONE);
        event.put(Events.DTSTART, at);
        if (weekly) {
            event.put(Events.RRULE, "FREQ=WEEKLY;COUNT=3");
            event.put(Events.DURATION, "PT5400S");
        } else {
            event.put(Events.DTEND, at + 5400000L);
        }
        if (resolver.insert(Events.CONTENT_URI, event) == null) throw new IllegalStateException();
    }
    @Override public void onReceive(Context context, Intent intent) {
        if (!"ranchu".equals(Build.HARDWARE) || !"cn.wutmate.debug.test".equals(context.getPackageName())) return;
        if (context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED
                || context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return;
        int mode = intent.getIntExtra("fixture", -1);
        if (mode != 0 && mode != 1) return;
        ContentResolver resolver = context.getContentResolver();
        SharedPreferences own = context.getSharedPreferences("calendar-fixture", Context.MODE_PRIVATE);
        try {
            clean(resolver, own, ACCOUNT);
            clean(resolver, own, UNRELATED);
            if (mode == 1) {
                long id = create(resolver, own, ACCOUNT);
                insert(resolver, id, "离散数学测试课", 8, true);
                insert(resolver, id, "大学物理测试课", 14, false);
                insert(resolver, id, "大学物理测试课", 14, false);
                insert(resolver, create(resolver, own, UNRELATED), "同名个人日历不得导入", 18, false);
            }
            setResultCode(100 + mode);
        } catch (RuntimeException failure) {
            setResultCode(-2);
        }
    }
}
