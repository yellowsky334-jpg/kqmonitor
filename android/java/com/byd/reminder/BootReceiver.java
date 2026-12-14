package com.byd.reminder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机/应用升级后恢复闹钟与服务 */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        String a = intent == null ? "" : intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
            Scheduler.scheduleAll(c);
            try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    c.startForegroundService(new Intent(c, MonitorService.class));
                } else {
                    c.startService(new Intent(c, MonitorService.class));
                }
            } catch (Exception ignored) { }
        }
    }
}
