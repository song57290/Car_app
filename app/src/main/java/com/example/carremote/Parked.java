package com.example.carremote;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Location;
import android.net.Uri;

import java.io.File;
import java.util.HashSet;
import java.util.Set;

/** 등록한 차 목록과 차별 주차 위치(+메모, 사진). 키는 차 블루투스 MAC, 어느 차인지 모르면 MANUAL. */
final class Parked {
  static final String PREFS = "parked";
  static final String REMOTE_PREFS = "remote";
  static final String MANUAL = "manual";
  static final String MUSIC_PKG = "musicPkg"; // 차에 연결되면 재생할 음악 앱의 패키지명
  static final String NAV_PKG = "navPkg";     // 차에 연결되면 실행할 앱의 패키지명
  static final String PANEL_PKG = "panelPkg"; // 리모컨 패널의 앱 버튼으로 여는 앱의 패키지명
  static final String MAP_PKG = "mapPkg";     // 찾아가기에 쓸 지도 앱의 패키지명. 없으면 구글 지도
  static final String CONNECT_VOLUME = "connectVolume"; // 차에 연결되면 맞출 미디어 음량(%). 0이면 안 맞춤
  static final String GOOGLE_MAPS = "com.google.android.apps.maps";
  static final String NAVER_MAP = "com.nhn.android.nmap";
  static final String KAKAO_MAP = "net.daum.android.map";
  private static final String CARS = "cars";
  /** 요금 만료 이 시간 전에 알린다 */
  static final long FEE_LEAD_MS = 10 * 60_000L;

  private Parked() {}

  private static SharedPreferences parked(Context c) {
    return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  private static SharedPreferences remote(Context c) {
    return c.getSharedPreferences(REMOTE_PREFS, Context.MODE_PRIVATE);
  }

  // ---- 차 목록 ----

  /** 호출한 쪽이 마음대로 바꿔도 되는 복사본 */
  static Set<String> cars(Context c) {
    return new HashSet<>(remote(c).getStringSet(CARS, new HashSet<>()));
  }

  static boolean isCar(Context c, String mac) {
    return remote(c).getStringSet(CARS, new HashSet<>()).contains(mac);
  }

  static String carName(Context c, String mac) {
    return remote(c).getString("name_" + mac, mac);
  }

  static void addCar(Context c, String mac, String name) {
    Set<String> s = cars(c);
    s.add(mac);
    remote(c).edit().putStringSet(CARS, s).putString("name_" + mac, name).apply();
  }

  static void removeCar(Context c, String mac) {
    Set<String> s = cars(c);
    s.remove(mac);
    remote(c).edit().putStringSet(CARS, s).remove("name_" + mac).apply();
  }

  // ---- 주차 위치 ----

  /** 새로 주차한 것이므로 이전 주차의 메모와 사진은 지운다. */
  static void save(Context c, String key, Location l) {
    parked(c).edit()
        .putString("lat_" + key, String.valueOf(l.getLatitude()))
        .putString("lng_" + key, String.valueOf(l.getLongitude()))
        .putLong("t_" + key, System.currentTimeMillis())
        .remove("note_" + key).remove("fee_" + key).apply();
    photoFile(c, key).delete();
    cancelFeeAlarm(c, key); // 새 주차이므로 이전 요금 타이머는 지운다
  }

  /** 요금 무료 시간(분). 0이면 타이머 없음. */
  static int feeMinutes(Context c, String key) {
    return parked(c).getInt("fee_" + key, 0);
  }

  /** 주차 시각부터 minutes분 뒤가 요금 만료. 만료 FEE_LEAD_MS 전에 알림을 예약한다. */
  static void setFee(Context c, String key, int minutes) {
    parked(c).edit().putInt("fee_" + key, minutes).apply();
    cancelFeeAlarm(c, key);
    if (minutes <= 0) return;
    long alarmAt = time(c, key) + minutes * 60_000L - FEE_LEAD_MS;
    // shortcut: 재부팅하면 예약이 사라짐, 자주 재부팅하면 BOOT_COMPLETED에서 다시 예약
    if (alarmAt > System.currentTimeMillis()) {
      c.getSystemService(AlarmManager.class).set(AlarmManager.RTC_WAKEUP, alarmAt, feeAlarm(c, key));
    }
  }

  static long feeEndsAt(Context c, String key) {
    return time(c, key) + feeMinutes(c, key) * 60_000L;
  }

  private static PendingIntent feeAlarm(Context c, String key) {
    Intent i = new Intent(c, FeeAlarmReceiver.class).putExtra(FeeAlarmReceiver.EXTRA_KEY, key);
    return PendingIntent.getBroadcast(c, key.hashCode(), i,
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  private static void cancelFeeAlarm(Context c, String key) {
    c.getSystemService(AlarmManager.class).cancel(feeAlarm(c, key));
  }

  /** 기록이 있는 차 중 가장 최근에 저장한 키. 없으면 null. 위젯이 쓴다. */
  static String latestKey(Context c) {
    String best = null;
    for (String k : cars(c)) best = newer(c, best, k);
    return newer(c, best, MANUAL);
  }

  private static String newer(Context c, String best, String key) {
    if (!has(c, key)) return best;
    return best == null || time(c, key) > time(c, best) ? key : best;
  }

  static String title(Context c, String key) {
    return MANUAL.equals(key) ? "직접 저장한 위치" : carName(c, key);
  }

  /** 이 차의 주차 기록(위치, 시각, 메모, 사진)을 모두 지운다. 차 등록은 그대로 둔다. */
  static void clear(Context c, String key) {
    parked(c).edit()
        .remove("lat_" + key).remove("lng_" + key).remove("t_" + key).remove("note_" + key)
        .remove("fee_" + key).apply();
    photoFile(c, key).delete();
    cancelFeeAlarm(c, key);
  }

  static boolean has(Context c, String key) {
    return parked(c).contains("lat_" + key);
  }

  static long time(Context c, String key) {
    return parked(c).getLong("t_" + key, 0);
  }

  /** "위도,경도" 문자열 */
  static String coords(Context c, String key) {
    SharedPreferences p = parked(c);
    return p.getString("lat_" + key, "") + "," + p.getString("lng_" + key, "");
  }

  /** 찾아가기 인텐트. 지도 앱마다 길안내 주소 형식이 달라서 앱별로 맞춘다. 다른 지도 앱은 위치만 연다. */
  static Intent routeIntent(Context c, String key) {
    SharedPreferences p = parked(c);
    String lat = p.getString("lat_" + key, "");
    String lng = p.getString("lng_" + key, "");
    String pkg = remote(c).getString(MAP_PKG, GOOGLE_MAPS);
    Uri uri;
    switch (pkg) {
      case NAVER_MAP:
        uri = Uri.parse("nmap://route/walk").buildUpon()
            .appendQueryParameter("dlat", lat).appendQueryParameter("dlng", lng)
            .appendQueryParameter("dname", "내 차").appendQueryParameter("appname", c.getPackageName()).build();
        break;
      case KAKAO_MAP:
        uri = Uri.parse("kakaomap://route").buildUpon()
            .appendQueryParameter("ep", lat + "," + lng).appendQueryParameter("by", "FOOT").build();
        break;
      case GOOGLE_MAPS:
        uri = Uri.parse("google.navigation:q=" + lat + "," + lng + "&mode=w"); // 도보(mode=w)
        break;
      default:
        uri = Uri.parse("geo:" + lat + "," + lng + "?q=" + lat + "," + lng);
    }
    return new Intent(Intent.ACTION_VIEW, uri).setPackage(pkg);
  }

  // ---- 메모와 사진 ----

  static String note(Context c, String key) {
    return parked(c).getString("note_" + key, "");
  }

  static void setNote(Context c, String key, String note) {
    SharedPreferences.Editor e = parked(c).edit();
    if (note.isEmpty()) e.remove("note_" + key); else e.putString("note_" + key, note);
    e.apply();
  }

  static File photoFile(Context c, String key) {
    return new File(photoDir(c), safe(key) + ".jpg");
  }

  /** 촬영 중인 사진. 촬영을 마친 뒤에 photoFile로 옮겨서, 취소해도 기존 사진이 안 망가진다. */
  static File photoTemp(Context c, String key) {
    return new File(photoDir(c), "tmp_" + safe(key) + ".jpg");
  }

  private static File photoDir(Context c) {
    return new File(c.getFilesDir(), "photos");
  }

  private static String safe(String key) {
    return key.replace(':', '_');
  }

  /** 어느 차인지 따로 모를 때 저장할 곳: 등록한 차가 딱 한 대면 그 차, 아니면 MANUAL */
  static String defaultKey(Context c) {
    Set<String> s = cars(c);
    return s.size() == 1 ? s.iterator().next() : MANUAL;
  }

  /** 차 한 대만 지원하던 이전 저장 형식(carMac, lat/lng/t)을 새 형식으로 옮긴다. */
  static void migrate(Context c) {
    SharedPreferences r = remote(c);
    SharedPreferences p = parked(c);
    String oldCar = r.getString("carMac", null);
    if (oldCar != null) {
      addCar(c, oldCar, r.getString("carName", oldCar));
      r.edit().remove("carMac").remove("carName").apply();
    }
    if (p.contains("lat")) {
      String key = oldCar != null ? oldCar : MANUAL;
      p.edit()
          .putString("lat_" + key, p.getString("lat", ""))
          .putString("lng_" + key, p.getString("lng", ""))
          .putLong("t_" + key, p.getLong("t", 0))
          .remove("lat").remove("lng").remove("t").apply();
    }
  }
}
