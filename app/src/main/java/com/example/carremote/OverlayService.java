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
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.graphics.Typeface;
import android.content.res.Configuration;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class OverlayService extends Service implements LocationListener {
  private static final long GPS_INTERVAL_MS = 5000;
  private static final String COLS = "cols";
  private static final String BG_OPACITY = "bgOpacity";
  private static final String BTN_OPACITY = "btnOpacity";
  private static final long PLAY_STATE_SETTLE_MS = 300;
  private static final long PLAY_DELAY_MS = 3000;
  private static final long NAV_DELAY_MS = 1500;
  static volatile OverlayService instance; // BtReceiver·MainActivity가 같은 프로세스에서 호출
  private Location last;
  private WindowManager wm;
  private WindowManager.LayoutParams lp;
  private LinearLayout bar;
  private AudioManager audio;
  private ImageView playPauseKey; // 재생 중이면 일시정지 그림, 멈춰 있으면 재생 그림
  private GradientDrawable barBackground; // 패널 배경. 투명도는 여기에만 준다
  private TextView titleLabel; // 지금 재생 중인 곡 제목 (패널 맨 위)
  private String nowTitle;
  private String nowNext; // 대기열의 다음 곡 (없으면 null)
  private final Handler playHandler = new Handler(Looper.getMainLooper());
  // 음악이 재생되거나 멈출 때마다 재생 버튼 모양을 바꾼다
  private final AudioManager.AudioPlaybackCallback playbackCallback = new AudioManager.AudioPlaybackCallback() {
    @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
      // 시스템 재생 상태가 반영되기 전에 읽으면 예전 값이 나오므로 잠깐 기다렸다가 읽는다
      playHandler.postDelayed(OverlayService.this::refreshPlayIcon, PLAY_STATE_SETTLE_MS);
    }
  };

  /** 패널의 열 수. 버튼 6개를 이 열 수로 나눠 배치한다 (1=세로, 2=2열×3줄, 3=3열×2줄, 6=가로). */
  static int columns(Context c) {
    return c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).getInt(COLS, 1);
  }

  static void setColumns(Context c, int cols) {
    c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).edit().putInt(COLS, cols).apply();
  }

  /** 패널 배경 투명도(%). 100이 불투명. */
  static int bgOpacity(Context c) {
    return c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).getInt(BG_OPACITY, 100);
  }

  /** 버튼 투명도(%). 100이 불투명. */
  static int btnOpacity(Context c) {
    return c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).getInt(BTN_OPACITY, 100);
  }

  static void setBgOpacity(Context c, int percent) {
    c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).edit().putInt(BG_OPACITY, percent).apply();
  }

  static void setBtnOpacity(Context c, int percent) {
    c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).edit().putInt(BTN_OPACITY, percent).apply();
  }

  @Override public IBinder onBind(Intent i) { return null; }

  @Override public int onStartCommand(Intent i, int flags, int id) {
    if (i != null && i.hasExtra("car")) {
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
    audio.registerAudioPlaybackCallback(playbackCallback, playHandler);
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
    SongListener.refresh(); // 패널을 새로 켰으니 지금 곡 제목을 다시 보낸다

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
      handler.postDelayed(() -> sendMediaKey(music, KeyEvent.KEYCODE_MEDIA_PLAY), PLAY_DELAY_MS);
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

  // 고른 앱에만 미디어 키를 보낸다. 시스템이 활성으로 본 다른 앱으로 키가 가는 것을 막는다.
  // shortcut: 미디어 버튼 신호를 받는 앱에서만 동작, 안 받는 앱이면 앱만 열림 — 필요하면 앱 열기 후 직접 재생 유도
  private void sendMediaKey(String pkg, int code) {
    for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
      sendBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg)
          .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(action, code)));
    }
  }

  // 음악 앱을 고른 경우 그 앱에만, 아니면 시스템 방식으로 재생/일시정지 키를 보낸다
  private void togglePlayPause() {
    String music = getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).getString(Parked.MUSIC_PKG, null);
    if (music == null) media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
    else sendMediaKey(music, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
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
    applyOpacity();
    // 크기가 정해진 뒤에 화면 안으로 들여온다 (배치가 바뀌어 커졌거나 저장된 위치가 화면 밖일 때)
    bar.post(() -> {
      if (bar == null) return;
      clampToScreen();
      wm.updateViewLayout(bar, lp);
    });
  }

  /** 설정 화면에서 투명도를 바꾸면 떠 있는 패널에 바로 반영한다. */
  void applyOpacity() {
    if (barBackground == null) return;
    // 배경 투명도는 패널 배경색의 알파에만, 버튼 투명도는 그 안의 버튼과 줄에만 준다
    int alpha = Math.round(bgOpacity(this) * 0xCC / 100f);
    barBackground.setColor((alpha << 24) | (isDark() ? 0x1C1C1E : 0xFFFFFF));
    setButtonAlpha(bar, btnOpacity(this) / 100f);
  }

  // 그룹(줄)은 건너뛰고 안의 버튼들에만 투명도를 준다. 패널 배경은 건드리지 않는다.
  private static void setButtonAlpha(View v, float alpha) {
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) setButtonAlpha(group.getChildAt(i), alpha);
    } else {
      v.setAlpha(alpha);
    }
  }

  private LinearLayout buildBar() {
    LinearLayout b = new LinearLayout(this);
    b.setOrientation(LinearLayout.VERTICAL);
    int pad = Ui.dp(this, 6);
    b.setPadding(pad, pad, pad, pad);
    barBackground = Ui.roundBg(this, 0xCC1C1C1E, 26);
    b.setBackground(barBackground);
    b.setGravity(Gravity.CENTER_HORIZONTAL);
    LinearLayout header = new LinearLayout(this); // 끌어서 옮기는 손잡이 + 끄기 버튼
    header.setGravity(Gravity.CENTER_HORIZONTAL);
    header.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    header.addView(handle());
    header.addView(closeButton());
    b.addView(header);
    titleLabel = new TextView(this);
    titleLabel.setTextColor(textColor());
    titleLabel.setTextSize(13);
    titleLabel.setTypeface(null, Typeface.BOLD);
    titleLabel.setMaxLines(2);
    titleLabel.setEllipsize(TextUtils.TruncateAt.END);
    titleLabel.setMaxWidth(Ui.dp(this, 150));
    titleLabel.setGravity(Gravity.CENTER_HORIZONTAL);
    titleLabel.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), Ui.dp(this, 4));
    setNowPlaying(nowTitle, nowNext);
    b.addView(titleLabel);

    List<View> keys = new ArrayList<>();
    keys.add(key("⏮", () -> media(KeyEvent.KEYCODE_MEDIA_PREVIOUS)));
    keys.add(playPauseKey = playPauseButton(audio.isMusicActive()));
    keys.add(key("⏭", () -> media(KeyEvent.KEYCODE_MEDIA_NEXT)));
    keys.add(key("＋", () -> volume(AudioManager.ADJUST_RAISE)));
    keys.add(key("－", () -> volume(AudioManager.ADJUST_LOWER)));
    Drawable panelIcon = panelAppIcon();
    if (panelIcon != null) keys.add(appKey(panelIcon));
    int cols = Math.max(1, columns(this));
    LinearLayout row = null;
    for (int i = 0; i < keys.size(); i++) {
      if (i % cols == 0) {
        row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_HORIZONTAL); // 세로 목록 안의 줄은 기본이 왼쪽 정렬이라 직접 가운데로 맞춘다
        b.addView(row);
      }
      row.addView(keys.get(i));
    }
    return b;
  }

  // 곡 제목을 패널에 보여 준다. 패널이 꺼져 있으면 다음에 만들 때 반영한다.
  static void showNowPlaying(String title, String next) {
    if (instance != null) instance.setNowPlaying(title, next);
  }

  private void setNowPlaying(String title, String next) {
    nowTitle = title;
    nowNext = next;
    if (titleLabel == null) return;
    titleLabel.setVisibility(title == null ? View.GONE : View.VISIBLE);
    if (title == null) return;
    SpannableStringBuilder text = new SpannableStringBuilder(title);
    if (next != null) { // 다음 곡 줄은 작고 흐리게
      int start = text.length();
      text.append("\n다음: ").append(next);
      text.setSpan(new RelativeSizeSpan(0.85f), start, text.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
      text.setSpan(new ForegroundColorSpan(mutedColor()), start, text.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    titleLabel.setText(text);
  }

  // 시스템 다크 모드 여부. 패널의 모든 색을 여기에 맞춘다.
  private boolean isDark() {
    return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
        == Configuration.UI_MODE_NIGHT_YES;
  }

  private int textColor() { return isDark() ? Color.WHITE : Color.BLACK; }

  private int mutedColor() { return isDark() ? 0xFF8E8E93 : 0xFF6C6C70; }

  private int keyColor() { return isDark() ? 0xFF3A3A3C : 0xFFE5E5EA; }

  // 다크/라이트 모드가 바뀌면 패널을 다시 만들어 색을 맞춘다
  @Override public void onConfigurationChanged(Configuration newConfig) {
    super.onConfigurationChanged(newConfig);
    if (bar != null) rebuild();
  }

  // 설정에서 고른 앱의 아이콘. 고르지 않았거나 앱이 지워졌으면 null이라 버튼을 만들지 않는다.
  private Drawable panelAppIcon() {
    String pkg = getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).getString(Parked.PANEL_PKG, null);
    if (pkg == null) return null;
    try {
      return getPackageManager().getApplicationIcon(pkg);
    } catch (PackageManager.NameNotFoundException e) {
      return null;
    }
  }

  // 누르면 설정에서 고른 앱을 연다. 앱 아이콘을 그대로 보여 준다.
  private ImageView appKey(Drawable icon) {
    ImageView b = new ImageView(this);
    b.setImageDrawable(icon);
    int pad = Ui.dp(this, 8);
    b.setPadding(pad, pad, pad, pad);
    b.setBackground(Ui.pressable(this, 0xFF3A3A3C, 26));
    int px = Ui.dp(this, 52);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px, px);
    p.setMargins(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
    b.setLayoutParams(p);
    b.setOnClickListener(v -> {
      v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
      launch(getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).getString(Parked.PANEL_PKG, ""));
    });
    Ui.addPressEffect(b);
    return b;
  }

  // 손잡이를 끌면 패널이 이동하고, 놓은 위치를 저장한다. 누르는 동안 눌림 효과와 진동으로 알려 준다.
  private TextView handle() {
    TextView h = new TextView(this);
    h.setText("≡");
    h.setTextSize(22);
    h.setTextColor(mutedColor());
    h.setGravity(Gravity.CENTER);
    h.setBackground(Ui.pressable(this, 0x00000000, 16));
    h.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 36)));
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
    x.setTextColor(mutedColor());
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
    b.setTextColor(textColor());
    b.setGravity(Gravity.CENTER);
    b.setBackground(Ui.pressable(this, keyColor(), 26));
    int px = Ui.dp(this, 52);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px, px);
    p.setMargins(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
    b.setLayoutParams(p);
    b.setOnClickListener(v -> {
      v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
      action.run();
    });
    Ui.addPressEffect(b);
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

  // ---- 미디어 ----

  private void media(int code) {
    audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
    audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
  }

  private void refreshPlayIcon() {
    if (playPauseKey != null) playPauseKey.setImageResource(playIcon(audio.isMusicActive()));
  }

  private static int playIcon(boolean playing) {
    return playing ? R.drawable.ic_pause_key : R.drawable.ic_play_key;
  }

  // 글자 대신 흰색 그림을 쓴다. 글꼴에 따라 색이 입히거나 안 보이는 문제를 피한다.
  private ImageView playPauseButton(boolean playing) {
    ImageView b = new ImageView(this);
    b.setImageResource(playIcon(playing));
    b.setColorFilter(textColor());
    int pad = Ui.dp(this, 14); // 24dp 그림을 52dp 원 가운데에 둔다
    b.setPadding(pad, pad, pad, pad);
    b.setBackground(Ui.pressable(this, keyColor(), 26));
    int px = Ui.dp(this, 52);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px, px);
    p.setMargins(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
    b.setLayoutParams(p);
    b.setOnClickListener(v -> {
      v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
      togglePlayPause();
    });
    Ui.addPressEffect(b);
    return b;
  }

  private void volume(int dir) {
    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI);
  }

  @Override public void onDestroy() {
    instance = null;
    audio.unregisterAudioPlaybackCallback(playbackCallback);
    getSystemService(LocationManager.class).removeUpdates(this);
    if (bar != null) wm.removeView(bar);
    bar = null;
    super.onDestroy();
  }
}
