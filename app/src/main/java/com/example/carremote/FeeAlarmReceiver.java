package com.example.carremote;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 주차 요금 만료 전에 알림을 띄운다. 알림 권한이 없으면 시스템이 버린다. */
public class FeeAlarmReceiver extends BroadcastReceiver {
  static final String EXTRA_KEY = "key";
  private static final String CHANNEL = "fee";

  @Override public void onReceive(Context c, Intent intent) {
    String key = intent.getStringExtra(EXTRA_KEY);
    if (key == null) return;
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    nm.createNotificationChannel(new NotificationChannel(CHANNEL, "주차 요금", NotificationManager.IMPORTANCE_HIGH));
    PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
        PendingIntent.FLAG_IMMUTABLE);
    Notification n = new Notification.Builder(c, CHANNEL)
        .setContentTitle(Parked.title(c, key) + " 주차 요금이 곧 끝나요")
        .setContentText((Parked.FEE_LEAD_MS / 60_000L) + "분 뒤 무료 주차시간이 끝납니다")
        .setSmallIcon(android.R.drawable.ic_dialog_alert)
        .setContentIntent(open)
        .setAutoCancel(true)
        .build();
    nm.notify(key.hashCode(), n);
  }
}
