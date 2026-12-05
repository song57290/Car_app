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
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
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
import android.view.ViewConfiguration;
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
  private static final String LOCKED = "locked";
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
  private boolean lastDark; // 패널을 마지막으로 만들었을 때의 다크 모드 여부
  private static final String COLLAPSE_SEC = "collapseSec";
  private static final long FADE_MS = 150;
  private boolean collapsed; // 접힌 상태: 손잡이(≡)만 보이는 작은 알약
  private final Runnable collapsePanel = () -> {
    if (bar == null || collapsed) return;
    collapsed = true;
    setCollapsed(true);
  };

  // 조작할 때마다 접히기까지의 시간을 다시 잰다
  private void wakePanel() {
    if (bar == null) return;
    playHandler.removeCallbacks(collapsePanel);
    playHandler.postDelayed(collapsePanel, collapseSec(this) * 1000L);
  }

  // 접기/펼치기: 창은 그대로 두고 손잡이 말고는 숨겨서 크기를 줄이거나 되돌린다
  // 접기/펼치기: 손잡이 가운데를 기준으로 패널이 줄어들어 들어가거나, 손잡이에서 튀어나온다
  private void setCollapsed(boolean on) {
    if (bar == null) return;
    pivotOnHandle();
    if (on) {
      bar.animate().scaleX(0.2f).scaleY(0.2f).alpha(0f).setDuration(FADE_MS).withEndAction(() -> {
        if (bar == null || !collapsed) return; // 그사이 펼쳤으면 접지 않는다
        applyCollapsed(true);
        bar.setScaleX(1f);
        bar.setScaleY(1f);
        bar.setAlpha(1f);
      }).start();
    } else {
      applyCollapsed(false);
      bar.setScaleX(0.2f);
      bar.setScaleY(0.2f);
      bar.setAlpha(0f);
      bar.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(FADE_MS).start();
    }
  }

  // 크기 변화의 기준점을 손잡이 가운데로 둔다
  private void pivotOnHandle() {
    View header = bar.getChildAt(0);
    View handle = ((ViewGroup) header).getChildAt(0);
    bar.setPivotX(header.getLeft() + handle.getLeft() + handle.getWidth() / 2f);
    bar.setPivotY(header.getTop() + handle.getTop() + handle.getHeight() / 2f);
  }

  private void applyCollapsed(boolean on) {
    int visibility = on ? View.GONE : View.VISIBLE;
    ViewGroup header = (ViewGroup) bar.getChildAt(0);
    for (int i = 1; i < header.getChildCount(); i++) header.getChildAt(i).setVisibility(visibility);
    for (int i = 1; i < bar.getChildCount(); i++) bar.getChildAt(i).setVisibility(visibility);
    bar.setMinimumWidth(on ? 0 : Ui.dp(this, 150)); // 접힌 알약은 손잡이 폭만큼만 쓴다
    bar.post(() -> {
      if (bar == null) return;
      clampToScreen();
      wm.updateViewLayout(bar, lp);
    });
  }

  // 접힌 손잡이를 짧게 누르면 원래 크기로 펼친다
  private void expandPanel() {
    collapsed = false;
    setCollapsed(false);
    wakePanel();
  }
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

  /** 조작이 없을 때 패널이 접히기까지의 시간(초). */
  static int collapseSec(Context c) {
    return c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).getInt(COLLAPSE_SEC, 5);
  }

  static void setCollapseSec(Context c, int sec) {
    c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).edit().putInt(COLLAPSE_SEC, sec).apply();
  }

  /** 패널 잠금. 켜면 버튼과 손잡이가 반응하지 않는다(✕와 잠금 버튼은 그대로 동작). */
  static boolean locked(Context c) {
    return c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).getBoolean(LOCKED, false);
  }

  static void setLocked(Context c, boolean on) {
    c.getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).edit().putBoolean(LOCKED, on).apply();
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
    lp.gravity = Gravity.START | Gravity.TOP; // x: 왼쪽 가장자리에서, y: 위쪽 가장자리에서의 거리 (손잡이가 접혀도 제자리)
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
    applyConnectVolume(sp.getInt(Parked.CONNECT_VOLUME, 0));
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

  // 설정한 퍼센트(0이면 끔)만큼 미디어 음량을 맞춘다. 음량 단계는 기기마다 달라서 비율로 계산한다.
  private void applyConnectVolume(int percent) {
    if (percent <= 0) return;
    int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
    audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * percent / 100f), 0);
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
    lastDark = isDark();
    wm.addView(bar, lp);
    applyOpacity();
    wakePanel();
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
    b.setMinimumWidth(collapsed ? 0 : Ui.dp(this, 150)); // 패널 폭을 고정해서 제목 길이에 따라 위치가 바뀌지 않게 한다
    LinearLayout header = new LinearLayout(this); // 끌어서 옮기는 손잡이 + 끄기 버튼
    boolean horizontal = columns(this) >= 6; // 가로 한 줄: ≡는 왼쪽, ✕는 오른쪽 끝에 둔다
    header.setGravity(Gravity.CENTER_VERTICAL); // 손잡이는 항상 왼쪽에 둔다
    header.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    header.addView(handle());
    if (collapsed) { // 접힌 상태: 손잡이만 남긴다
      b.addView(header);
      return b;
    }
    // 빈 칸은 남는 폭을 다 먹지 않도록 고정 폭으로 둔다: 키 6개(한 칸 58dp)의 폭에서 ≡와 ✕ 폭을 뺀 값
    if (horizontal) header.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 6 * 58 - 44 - 36), 0));
    header.addView(lockButton());
    header.addView(closeButton());
    b.addView(header);
    titleLabel = new TextView(this);
    titleLabel.setTextColor(textColor());
    titleLabel.setTextSize(horizontal ? 16 : 13);
    titleLabel.setTypeface(null, Typeface.BOLD);
    titleLabel.setMaxLines(2);
    titleLabel.setEllipsize(TextUtils.TruncateAt.END);
    titleLabel.setLayoutParams(new LinearLayout.LayoutParams(-1, -2)); // 제목 길이와 상관없이 패널 폭에 맞춘다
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

  // 다크/라이트 모드가 실제로 바뀐 때만 패널을 다시 만들어 색을 맞춘다 (다른 설정 변화에는 다시 만들지 않는다)
  @Override public void onConfigurationChanged(Configuration newConfig) {
    super.onConfigurationChanged(newConfig);
    if (bar != null && isDark() != lastDark) rebuild();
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
    // 적응형 아이콘은 바탕(검은 정사각형 등)을 빼고 로고만 쓴다. 바탕은 패널의 버튼 색이 맡는다.
    // 전경에는 기본 여백이 있어서 음수 여백으로 키워 로고가 버튼 안에서 제 크기로 보이게 한다.
    Drawable logo = icon instanceof AdaptiveIconDrawable ? ((AdaptiveIconDrawable) icon).getForeground() : icon;
    b.setImageDrawable(icon instanceof AdaptiveIconDrawable ? new InsetDrawable(logo, -Ui.dp(this, 18)) : logo);
    int pad = Ui.dp(this, 8);
    b.setPadding(pad, pad, pad, pad);
    b.setBackground(Ui.pressable(this, keyColor(), 26));
    int px = Ui.dp(this, 52);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px, px);
    p.setMargins(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
    b.setLayoutParams(p);
    b.setOnClickListener(v -> {
      wakePanel();
      if (locked(this)) return;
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
    final int slop = ViewConfiguration.get(this).getScaledTouchSlop(); // 이보다 적게 움직이면 손가락 누름(탭)으로 본다
    h.setOnTouchListener((v, e) -> {      switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          wakePanel();
          down[0] = e.getRawX(); down[1] = e.getRawY(); down[2] = lp.x; down[3] = lp.y; // 잠겨 있어도 탭은 알아야 한다
          if (locked(this)) return true; // 잠금 중에는 손잡이로 옮기지 못한다
          v.setPressed(true);
          v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
          return true;
        case MotionEvent.ACTION_MOVE:
          wakePanel();
          if (locked(this)) return true; // 잠금 중에는 끌어도 움직이지 않는다
          lp.x = (int) (down[2] + (e.getRawX() - down[0]));
          lp.y = (int) (down[3] + (e.getRawY() - down[1]));
          clampToScreen();
          wm.updateViewLayout(bar, lp);
          return true;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_CANCEL:
          v.setPressed(false);
          if (collapsed && Math.abs(e.getRawX() - down[0]) < slop && Math.abs(e.getRawY() - down[1]) < slop) {
            expandPanel(); // 접힌 손잡이를 짧게 눌렀으면 펼친다
            return true;
          }
          getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).edit()
              .putInt("x", lp.x).putInt("y", lp.y).apply();
          return true;
        default:
          return false;
      }
    });
    return h;
  }

  // 잠금 버튼: 누를 때마다 잠금을 켜고 끈다. 잠금 상태는 저장되어 패널을 다시 켜도 유지된다.
  private ImageView lockButton() {
    ImageView l = new ImageView(this);
    setLockIcon(l);
    int pad = Ui.dp(this, 6);
    l.setPadding(pad, pad, pad, pad);
    l.setBackground(Ui.pressable(this, 0x00000000, 16));
    l.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
    l.setOnClickListener(v -> {
      v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
      wakePanel();
      setLocked(this, !locked(this));
      setLockIcon(l);
    });
    Ui.addPressEffect(l);
    return l;
  }

  // 잠기면 자물쇠를 진하게, 풀리면 열린 자물쇠를 연하게 보여 준다. 패널의 다른 아이콘과 같은 색을 쓴다.
  private void setLockIcon(ImageView l) {
    boolean on = locked(this);
    l.setImageResource(on ? R.drawable.ic_lock_key : R.drawable.ic_unlock_key);
    l.setColorFilter(on ? textColor() : mutedColor());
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
    int maxY = Math.max(0, m.heightPixels - bar.getHeight());
    lp.x = clamp(lp.x, 0, maxX);
    lp.y = clamp(lp.y, 0, maxY);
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
      wakePanel();
      if (locked(this)) return;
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
    // 시동을 끄면 고른 음악 앱을 멈춘다
    String music = getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).getString(Parked.MUSIC_PKG, null);
    if (music != null) sendMediaKey(music, KeyEvent.KEYCODE_MEDIA_PAUSE);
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
      wakePanel();
      if (locked(this)) return;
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
    playHandler.removeCallbacks(collapsePanel);
    getSystemService(LocationManager.class).removeUpdates(this);
    if (bar != null) wm.removeView(bar);
    bar = null;
    super.onDestroy();
  }
}
