package com.example.carremote;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** 홈 화면의 "내 차 찾아가기" 위젯. 누르면 가장 최근 주차 위치로 길안내를 연다. */
public class RouteWidget extends AppWidgetProvider {
  @Override public void onUpdate(Context c, AppWidgetManager mgr, int[] ids) {
    PendingIntent go = PendingIntent.getActivity(c, 0, new Intent(c, RouteActivity.class),
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    RemoteViews views = new RemoteViews(c.getPackageName(), R.layout.widget_route);
    views.setOnClickPendingIntent(R.id.route_button, go);
    for (int id : ids) mgr.updateAppWidget(id, views);
  }
}
