package com.example.carremote;

import android.content.Context;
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
  private static final String CARS = "cars";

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
        .remove("note_" + key).apply();
    photoFile(c, key).delete();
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

  // 구글 지도 앱을 도보(mode=w)로 바로 연다. dir 링크의 travelmode는 앱이 마지막 이동수단으로 바꿔 여는 경우가 있다.
  static Uri routeUri(Context c, String key) {
    return Uri.parse("google.navigation:q=" + coords(c, key) + "&mode=w");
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
