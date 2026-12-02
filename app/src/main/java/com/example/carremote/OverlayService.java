package com.example.carremote;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class OverlayService extends Service implements LocationListener {
  private static final long GPS_INTERVAL_MS = 5000;
  private static final String COLS = "cols";
  private static final long PLAY_DELAY_MS = 3000;
  private static final long NAV_DELAY_MS = 1500;
  static volatile OverlayService instance; // BtReceiver·MainActivity가 같은 프로세스에서 호출
  private String currentCar; // 이 리모컨을 켠 차의 블루투스 MAC. 수동으로 켰으면 null
  private Location last;
  private WindowManager wm;
  private WindowManager.LayoutParams lp;
  private LinearLayout bar;
  private AudioManager audio;

  /** 패널의 열 수. 버튼 6개를 이 열 수로 나눠 배치한다 (1=세로, 2=2열×3줄, 3=3열×2줄, 6=가로). */
  static int columns(Context c) {
    return c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).getInt(COLS, 1);
  }

  static void setColumns(Context c, int cols) {
    c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).edit().putInt(COLS, cols).apply();
  }

  @Override public IBinder onBind(Intent i) { return null; }

  @Override public int onStartCommand(Intent i, int flags, int id) {
    if (i != null && i.hasExtra("car")) {
      currentCar = i.getStringExtra("car");
      onCarConnected();
    }
    if (bar != null) return START_STICKY;
    NotificationChannel ch = new NotificationChannel("remote", "음악 리모컨", NotificationManager.IMPORTANCE_LOW);
    getSystemService(NotificationManager.class).createNotificationChannel(ch);
    Notification n = new Notification.Builder(this, "remote")
        .setContentTitle("음악 리모컨 실행 중").setSmallIcon(android.R.drawable.ic_media_play).build();
    boolean hasGps = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    // location 타입은 권한 없이 선언하면 Android 14+에서 SecurityException
    int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        | (hasGps ? ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0);
    try {
      startForeground(1, n, type);
    } catch (SecurityException e) { // 백그라운드 시작 시 위치 타입이 거부되면 위치 없이라도 패널은 띄운다
      hasGps = false;
      startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
    }
    instance = this;

    audio = getSystemService(AudioManager.class);
    wm = getSystemService(WindowManager.class);
    lp = new WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
    lp.gravity = Gravity.END | Gravity.CENTER_VERTICAL; // x: 오른쪽 가장자리에서, y: 세로 중앙에서의 거리
    SharedPreferences sp = getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE);
    lp.x = sp.getInt("x", 0);
    lp.y = sp.getInt("y", 0);
    addBar();

    if (hasGps) {
      LocationManager lm = getSystemService(LocationManager.class);
      // GPS는 실내에서 안 잡히므로 네트워크 위치도 함께 받는다
      for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
        try {
          lm.requestLocationUpdates(p, GPS_INTERVAL_MS, 0, this); // 주차 위치만 필요하니 자주 받을 필요 없다
        } catch (IllegalArgumentException e) { // 기기에 없는 provider
        }
      }
    }
    return START_STICKY;
  }

  // 차 블루투스가 연결됐을 때: 사용자가 고른 음악 앱을 열어 재생하고, 고른 실행 앱(네비 등)을 그 위에 연다.
  private void onCarConnected() {
    SharedPreferences sp = getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE);
    Handler handler = new Handler(Looper.getMainLooper());
    String music = sp.getString(Parked.MUSIC_PKG, null);
    if (music != null) {
      launch(music);
      // 차 스피커로 소리 경로가 잡히고 앱이 뜰 때까지 잠깐 걸려서 기다렸다가 재생 신호를 보낸다
      handler.postDelayed(() -> playIn(music), PLAY_DELAY_MS);
    }
    String nav = sp.getString(Parked.NAV_PKG, null);
    if (nav != null) { // 음악 앱이 먼저 뜨고 네비가 그 위에 오도록 조금 늦춘다
      handler.postDelayed(() -> launch(nav), music != null ? NAV_DELAY_MS : 0);
    }
  }

  private void launch(String pkg) {
    Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
    if (launch == null) return; // 지정한 앱을 지운 경우
    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); // '다른 앱 위에 표시' 권한이 있어서 백그라운드에서도 열 수 있다
    startActivity(launch);
  }

  // 마지막에 쓴 앱이 아니라 고른 앱에만 '재생' 키를 보낸다. 재생 키는 이미 재생 중이어도 안전하다(멈추지 않음).
  // shortcut: 미디어 버튼 신호를 받는 앱에서만 동작, 안 받는 앱이면 앱만 열림 — 필요하면 앱 열기 후 직접 재생 유도
  private void playIn(String pkg) {
    for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
      sendBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg)
          .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PLAY)));
    }
  }

  // ---- 패널 ----

  /** 배치 설정이 바뀌면 설정 화면에서 호출해 패널을 다시 만든다. */
  void rebuild() {
    if (bar == null) return;
    wm.removeView(bar);
    addBar();
  }

  private void addBar() {
    bar = buildBar();
    wm.addView(bar, lp);
    // 크기가 정해진 뒤에 화면 안으로 들여온다 (배치가 바뀌어 커졌거나 저장된 위치가 화면 밖일 때)
    bar.post(() -> {
      if (bar == null) return;
      clampToScreen();
      wm.updateViewLayout(bar, lp);
    });
  }

  private LinearLayout buildBar() {
    LinearLayout b = new LinearLayout(this);
    b.setOrientation(LinearLayout.VERTICAL);
    int pad = Ui.dp(this, 6);
    b.setPadding(pad, pad, pad, pad);
    b.setBackground(Ui.roundBg(this, 0x99000000, 36));
    b.setGravity(Gravity.CENTER_HORIZONTAL);
    LinearLayout header = new LinearLayout(this); // 끌어서 옮기는 손잡이 + 끄기 버튼
    header.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    header.addView(handle());
    header.addView(closeButton());
    b.addView(header);

    View[] keys = {
        key("⏮", () -> media(KeyEvent.KEYCODE_MEDIA_PREVIOUS)),
        key("⏯", () -> media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)),
        key("⏭", () -> media(KeyEvent.KEYCODE_MEDIA_NEXT)),
        key("＋", () -> volume(AudioManager.ADJUST_RAISE)),
        key("－", () -> volume(AudioManager.ADJUST_LOWER)),
        key("P", this::saveParked),
    };
    int cols = Math.max(1, columns(this));
    LinearLayout row = null;
    for (int i = 0; i < keys.length; i++) {
      if (i % cols == 0) {
        row = new LinearLayout(this);
        b.addView(row);
      }
      row.addView(keys[i]);
    }
    return b;
  }

  // 손잡이를 끌면 패널이 이동하고, 놓은 위치를 저장한다. 누르는 동안 눌림 효과와 진동으로 알려 준다.
  private TextView handle() {
    TextView h = new TextView(this);
    h.setText("≡");
    h.setTextSize(22);
    h.setTextColor(0xFFD1D5DB);
    h.setGravity(Gravity.CENTER);
    h.setBackground(Ui.pressable(this, 0x00000000, 16));
    h.setMinWidth(Ui.dp(this, 44));
    h.setLayoutParams(new LinearLayout.LayoutParams(0, Ui.dp(this, 36), 1f));
    final float[] down = new float[4]; // 터치 시작의 rawX, rawY, lp.x, lp.y
    h.setOnTouchListener((v, e) -> {
      switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          v.setPressed(true);
          v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
          down[0] = e.getRawX(); down[1] = e.getRawY(); down[2] = lp.x; down[3] = lp.y;
          return true;
        case MotionEvent.ACTION_MOVE:
          lp.x = (int) (down[2] - (e.getRawX() - down[0]));
          lp.y = (int) (down[3] + (e.getRawY() - down[1]));
          clampToScreen();
          wm.updateViewLayout(bar, lp);
          return true;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_CANCEL:
          v.setPressed(false);
          getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).edit()
              .putInt("x", lp.x).putInt("y", lp.y).apply();
          return true;
        default:
          return false;
      }
    });
    return h;
  }

  // 앱을 닫아도 패널은 남도록 만든 서비스라서, 패널에서 바로 끌 수 있게 한다.
  private TextView closeButton() {
    TextView x = new TextView(this);
    x.setText("✕");
    x.setTextSize(16);
    x.setTextColor(0xFFD1D5DB);
    x.setGravity(Gravity.CENTER);
    x.setBackground(Ui.pressable(this, 0x00000000, 16));
    x.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
    x.setOnClickListener(v -> {
      v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
      stopSelf();
    });
    return x;
  }

  // shortcut: 화면 회전 직후에는 저장 위치를 다시 보정하지 않음, 필요하면 회전 시 clampToScreen 호출 추가
  private void clampToScreen() {
    DisplayMetrics m = getResources().getDisplayMetrics();
    int maxX = Math.max(0, m.widthPixels - bar.getWidth());
    int maxY = Math.max(0, (m.heightPixels - bar.getHeight()) / 2);
    lp.x = clamp(lp.x, 0, maxX);
    lp.y = clamp(lp.y, -maxY, maxY);
  }

  private static int clamp(int v, int lo, int hi) {
    return Math.max(lo, Math.min(hi, v));
  }

  private TextView key(String label, Runnable action) {
    TextView b = new TextView(this);
    b.setText(label);
    b.setTextSize(22);
    b.setTextColor(Color.WHITE);
    b.setGravity(Gravity.CENTER);
    b.setBackground(Ui.pressable(this, 0xCC1F2937, 28));
    int px = Ui.dp(this, 56);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px, px);
    p.setMargins(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
    b.setLayoutParams(p);
    b.setOnClickListener(v -> {
      v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
      action.run();
    });
    return b;
  }

  // ---- 위치 / 주차 ----

  @Override public void onLocationChanged(Location loc) {
    last = loc;
  }

  // API 26~29에서 추상 메서드로 남아 있어 비워 둔다
  @Override public void onStatusChanged(String p, int s, Bundle e) {}
  @Override public void onProviderEnabled(String p) {}
  @Override public void onProviderDisabled(String p) {}

  // 차 블루투스가 끊기면 마지막 위치를 그 차의 주차 위치로 저장하고 리모컨을 끈다.
  void parkAndStop(String mac) {
    if (last != null) {
      Parked.save(this, mac, last);
      Toast.makeText(this, Parked.carName(this, mac) + " 주차 위치를 저장했어요", Toast.LENGTH_LONG).show();
    }
    stopSelf();
  }

  private void saveParked() {
    if (last == null) {
      Toast.makeText(this, "GPS 신호를 아직 못 받았어요", Toast.LENGTH_SHORT).show();
      return;
    }
    Parked.save(this, currentCar != null ? currentCar : Parked.defaultKey(this), last);
    Toast.makeText(this, "주차 위치를 저장했어요", Toast.LENGTH_SHORT).show();
  }

  // ---- 미디어 ----

  private void media(int code) {
    audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
    audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
  }

  private void volume(int dir) {
    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI);
  }

  @Override public void onDestroy() {
    instance = null;
    getSystemService(LocationManager.class).removeUpdates(this);
    if (bar != null) wm.removeView(bar);
    bar = null;
    super.onDestroy();
  }
}
