package com.example.carremote;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.os.Bundle;
import android.widget.Toast;

/** 위젯 버튼이 여는 투명 화면. 화면을 보여 주지 않고 길안내 앱만 열고 바로 닫는다. */
public class RouteActivity extends Activity {
  @Override protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    String key = Parked.latestKey(this);
    if (key == null) {
      Toast.makeText(this, "주차 기록이 없어요", Toast.LENGTH_SHORT).show();
    } else {
      try {
        startActivity(Parked.routeIntent(this, key));
      } catch (ActivityNotFoundException e) { // 고른 지도 앱이 설치되어 있지 않다
        Toast.makeText(this, "선택한 지도 앱을 찾을 수 없어요", Toast.LENGTH_LONG).show();
      }
    }
    finish();
  }
}
