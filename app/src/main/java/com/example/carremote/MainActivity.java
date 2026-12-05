package com.example.carremote;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.Color;
import android.graphics.Typeface;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.InputType;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.Map;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity implements LocationListener {
  private static final long GPS_INTERVAL_MS = 5000; // 주차 위치만 필요하니 자주 받을 필요 없다
  private static final int REQ_PHOTO = 10;
  // iOS 시스템 색 (라이트 기준). 버튼 글자는 흰색이라 회색은 조금 어둡게 잡았다.
  private static final int GRAY = 0xFF636366, BLUE = 0xFF007AFF, PURPLE = 0xFF5856D6, RED = 0xFFFF3B30;
  private static final int SEPARATOR = 0x3C8E8E93;
  private static final int[] PANEL_COLS = {1, 2, 3, 6};
  private static final String[] PANEL_LABELS = {"세로 한 줄", "2열 × 3줄", "3열 × 2줄", "가로 한 줄"};
  private static final int OPACITY_MIN = 0;
  private static final int COLLAPSE_MIN_SEC = 1, COLLAPSE_MAX_SEC = 30;
  private int cBg, cCard, cText, cMuted; // 폰의 라이트/다크 설정에 따라 res/values(-night)에서 결정
  private LinearLayout parkedList;
  private TextView status;
  private TextView carBtn, musicBtn, navBtn, volumeBtn, mapBtn, layoutBtn, panelBtn, songBtn; // 행 오른쪽에 붙는 현재 값
  private ScrollView mainPage, settingsPage;
  private final Map<ResolveInfo, Drawable> appIcons = new HashMap<>(); // 앱 선택 목록의 아이콘과 이름 캐시
  private final Map<ResolveInfo, String> appLabels = new HashMap<>();
  private Location last;
  private String pendingPhotoKey; // 카메라 앱에서 돌아오기 전까지 어느 차 사진을 찍는 중인지

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    if (b != null) pendingPhotoKey = b.getString("photoKey"); // 폴더블 접기/펴기로 화면이 다시 만들어져도 유지
    Parked.migrate(this);
    cBg = getColor(R.color.bg);
    cCard = getColor(R.color.card);
    cText = getColor(R.color.text);
    cMuted = getColor(R.color.muted);

    LinearLayout root = column();
    int pad = Ui.dp(this, 20);
    root.setPadding(pad, Ui.dp(this, 24), pad, pad); // 상태바 높이는 아래 insets로 따로 더한다
    root.addView(text("차량 도우미", 34, cText, true));

    parkedList = column();
    root.addView(parkedList);

    status = text("위치 대기 중…", 14, cMuted, false); // 위치 상태는 저장 행의 부제목으로 보여 준다
    LinearLayout saveTitle = column();
    saveTitle.addView(text("주차 위치로 저장", 17, cAccent(), false));
    saveTitle.addView(status);
    root.addView(section("현재 위치"));
    root.addView(group(row(saveTitle, null, v -> saveParked())));

    root.addView(section("리모컨"));
    root.addView(group(
        row(text("리모컨 켜기", 17, cAccent(), false), null, v -> startRemote()),
        row(text("리모컨 끄기", 17, RED, false), null,
            v -> stopService(new Intent(this, OverlayService.class)))));

    LinearLayout settingsGroup = group(navRow(text("설정", 17, cText, false), null, v -> showSettings(true)));
    LinearLayout.LayoutParams settingsParams = new LinearLayout.LayoutParams(-1, -2);
    settingsParams.topMargin = Ui.dp(this, 20); // 위 리모컨 카드와 붙지 않게 띄운다
    root.addView(settingsGroup, settingsParams);

    LinearLayout settings = column();
    settings.setPadding(pad, Ui.dp(this, 24), pad, pad);
    // iOS 내비게이션 바의 뒤로 버튼처럼 누르는 영역을 넉넉히 잡는다
    LinearLayout back = new LinearLayout(this); // 큰 ‹ 기호와 글자를 따로 그려 기호를 키운다
    back.setGravity(Gravity.CENTER_VERTICAL);
    back.setMinimumHeight(Ui.dp(this, 48));
    back.setPadding(0, 0, Ui.dp(this, 16), 0);
    back.setBackground(Ui.pressable(this, 0x00000000, 10));
    back.setOnClickListener(v -> showSettings(false));
    TextView backChevron = text("‹", 36, cAccent(), true);
    backChevron.setPadding(0, 0, 0, Ui.dp(this, 6)); // 기호 글자 상자가 커서 아래로 쳐져 보여서 위로 올린다
    back.addView(backChevron);
    TextView backWord = text("뒤로", 19, cAccent(), false);
    backWord.setPadding(Ui.dp(this, 4), 0, 0, 0); // ‹와 글자가 붙어 보이지 않게 띄운다
    back.addView(backWord);
    settings.addView(back);
    settings.addView(text("설정", 34, cText, true));

    carBtn = value("");
    musicBtn = value("");
    navBtn = value("");
    volumeBtn = value("");
    mapBtn = value("");
    songBtn = value("");
    settings.addView(section("자동화"));
    settings.addView(group(
        navRow(text("내 차 블루투스", 17, cText, false), carBtn, v -> manageCars()),
        navRow(text("연결되면 재생할 앱", 17, cText, false), musicBtn,
            v -> pickLaunchApp(Parked.MUSIC_PKG, "연결되면 재생할 음악 앱")),
        navRow(text("연결되면 실행할 앱", 17, cText, false), navBtn,
            v -> pickLaunchApp(Parked.NAV_PKG, "연결되면 실행할 앱")),
        navRow(text("연결되면 음량", 17, cText, false), volumeBtn,
            v -> askNumber("연결되면 음량 (0 = 끔)", "%", 0, 100,
                remotePrefs().getInt(Parked.CONNECT_VOLUME, 0), this::saveConnectVolume)),
        navRow(text("곡 제목 표시", 17, cText, false), songBtn,
            v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))));

    settings.addView(section("주차 위치"));
    settings.addView(group(
        navRow(text("찾아가기 지도 앱", 17, cText, false), mapBtn,
            v -> pickApp(Parked.MAP_PKG, "찾아가기 지도 앱",
                new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"))))));

    layoutBtn = value("");
    panelBtn = value("");
    settings.addView(section("리모컨 패널"));
    settings.addView(group(
        navRow(text("버튼 배치", 17, cText, false), layoutBtn, v -> pickLayout()),
        navRow(text("패널 버튼 앱", 17, cText, false), panelBtn,
            v -> pickLaunchApp(Parked.PANEL_PKG, "패널 버튼으로 열 앱")),
        opacityRow("배경 투명도", true),
        opacityRow("버튼 투명도", false),
        collapseRow()));

    mainPage = scrollOf(root);
    settingsPage = scrollOf(settings);
    settingsPage.setVisibility(View.GONE);
    FrameLayout content = new FrameLayout(this);
    content.setBackgroundColor(cBg);
    // Android 15+는 앱이 상태바·내비게이션 바 밑까지 그려지므로 그 높이만큼 비워 준다
    content.setOnApplyWindowInsetsListener((v, insets) -> {
      v.setPadding(0, insets.getSystemWindowInsetTop(), 0, insets.getSystemWindowInsetBottom());
      return insets;
    });
    content.addView(mainPage);
    content.addView(settingsPage);
    setContentView(content);

    requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.POST_NOTIFICATIONS}, 0);
  }

  @Override protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putString("photoKey", pendingPhotoKey);
  }

  @Override protected void onResume() {
    super.onResume();
    startLocation();
    refreshParked(); // 리모컨 패널이나 차 연결 해제로 저장됐을 수 있음
    refreshCarButton();
    refreshAutomationButtons();
    refreshLayoutButton();
  }

  @Override protected void onPause() {
    super.onPause();
    getSystemService(LocationManager.class).removeUpdates(this);
  }

  @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
    startLocation();
  }

  // ---- 위치 ----

  private void startLocation() {
    if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
      status.setText("위치 권한이 필요합니다");
      return;
    }
    LocationManager lm = getSystemService(LocationManager.class);
    // GPS는 실내에서 안 잡히므로 네트워크 위치도 함께 받는다
    for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
      try {
        lm.requestLocationUpdates(p, GPS_INTERVAL_MS, 0, this);
      } catch (IllegalArgumentException e) { // 기기에 없는 provider
      }
    }
  }

  @Override public void onLocationChanged(Location loc) {
    last = loc;
    boolean gps = LocationManager.GPS_PROVIDER.equals(loc.getProvider());
    status.setText((gps ? "GPS" : "네트워크 위치") + " · 정확도 ±" + Math.round(loc.getAccuracy()) + "m");
  }

  // API 26~29에서 추상 메서드로 남아 있어 비워 둔다
  @Override public void onStatusChanged(String p, int s, Bundle e) {}
  @Override public void onProviderEnabled(String p) {}
  @Override public void onProviderDisabled(String p) { status.setText("위치가 꺼져 있습니다"); }

  // ---- 주차 위치 ----

  private void saveParked() {
    if (last == null) {
      Toast.makeText(this, "위치 신호를 아직 못 받았어요", Toast.LENGTH_SHORT).show();
      return;
    }
    List<String> cars = new ArrayList<>(Parked.cars(this));
    if (cars.size() <= 1) { // 어느 차인지 물을 필요 없음
      Parked.save(this, Parked.defaultKey(this), last);
      refreshParked();
      Toast.makeText(this, "주차 위치를 저장했어요", Toast.LENGTH_SHORT).show();
      return;
    }
    cars.add(Parked.MANUAL);
    String[] names = new String[cars.size()];
    for (int i = 0; i < names.length; i++) names[i] = keyTitle(cars.get(i));
    new AlertDialog.Builder(this, R.style.AppDialog).setTitle("어느 차의 주차 위치인가요?").setItems(names, (d, i) -> {
      Parked.save(this, cars.get(i), last);
      refreshParked();
      Toast.makeText(this, "주차 위치를 저장했어요", Toast.LENGTH_SHORT).show();
    }).show();
  }

  private String keyTitle(String key) {
    return Parked.MANUAL.equals(key) ? "직접 저장한 위치" : Parked.carName(this, key);
  }

  // 등록한 차마다 카드 하나. 최근에 주차한 차가 위로 온다.
  private void refreshParked() {
    parkedList.removeAllViews();
    List<String> keys = new ArrayList<>(Parked.cars(this));
    if (Parked.has(this, Parked.MANUAL)) keys.add(Parked.MANUAL);
    keys.sort((a, b) -> Long.compare(Parked.time(this, b), Parked.time(this, a)));
    if (keys.isEmpty()) {
      LinearLayout card = card();
      card.addView(text("주차 위치", 14, cMuted, false));
      card.addView(text("저장된 위치 없음", 24, cMuted, true));
      parkedList.addView(card);
      return;
    }
    for (String key : keys) parkedList.addView(parkedCard(key));
  }

  private LinearLayout parkedCard(String key) {
    boolean has = Parked.has(this, key);
    LinearLayout card = card();
    LinearLayout top = new LinearLayout(this); // 윗줄: 왼쪽은 제목과 시각, 오른쪽은 요금 칩
    LinearLayout titles = new LinearLayout(this);
    titles.setOrientation(LinearLayout.VERTICAL);
    titles.addView(text(keyTitle(key), 14, cMuted, false));
    titles.addView(text(has
        ? DateUtils.getRelativeTimeSpanString(Parked.time(this, key), System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS) + " 저장"
        : "주차 기록 없음", 24, has ? cText : cMuted, true));
    top.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
    card.addView(top);
    if (!has) return card;

    int fee = Parked.feeMinutes(this, key);
    long ends = Parked.feeEndsAt(this, key);
    String feeText = fee > 0
        ? "⏱ 요금 만료 " + new SimpleDateFormat("HH:mm", Locale.KOREA).format(new Date(ends)) + "  ·  " + remainingText(ends)
        : "⏱ 요금 타이머 설정";
    TextView feeChip = text(feeText, 14, fee > 0 ? cText : BLUE, true);
    feeChip.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
    feeChip.setBackground(Ui.roundBg(this, 0x1A007AFF, 12)); // 파란색을 옅게 깐 알약 모양
    feeChip.setGravity(Gravity.CENTER);
    feeChip.setOnClickListener(v -> askFee(key));
    top.addView(feeChip, new LinearLayout.LayoutParams(-2, -2));
    String note = Parked.note(this, key);
    if (!note.isEmpty()) card.addView(text(note, 16, cText, false));
    File photo = Parked.photoFile(this, key);
    Bitmap bmp = photo.exists() ? Ui.decode(photo, 1080) : null;
    if (bmp != null) card.addView(photoView(bmp, photo));

    card.addView(button("🚶 내 차 찾아가기", BLUE, 56,
        v -> openRoute(key)));
    LinearLayout row = new LinearLayout(this);
    row.addView(rowButton("📝 메모", GRAY, false, v -> editNote(key)));
    row.addView(rowButton(bmp != null ? "📷 다시" : "📷 사진", GRAY, true, v -> takePhoto(key)));
    row.addView(rowButton("📤 공유", GRAY, true, v -> shareParked(key)));
    card.addView(row);
    TextView clear = text("주차 기록 지우기", 15, 0xFFE0463C, false); // 파괴적 동작이라 버튼 대신 작은 링크로 둔다
    clear.setGravity(Gravity.CENTER);
    clear.setPadding(0, Ui.dp(this, 14), 0, 0);
    clear.setOnClickListener(v -> confirmClearParked(key));
    card.addView(clear);
    return card;
  }

  private static String remainingText(long endsAt) {
    long min = (endsAt - System.currentTimeMillis()) / 60_000L;
    return min > 0 ? "약 " + min + "분 남음" : "만료됨";
  }

  // 주차 요금 무료 시간(분)을 적으면 만료 10분 전에 알린다. 0이면 끔.
  private void askFee(String key) {
    EditText input = new EditText(this);
    input.setInputType(InputType.TYPE_CLASS_NUMBER);
    input.setHint("0");
    input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
    input.setGravity(Gravity.CENTER);
    input.setTextColor(cText);
    input.setHintTextColor(cMuted);
    input.setSelectAllOnFocus(true);
    input.setBackground(Ui.roundBg(this, cBg, 12));
    int pad = Ui.dp(this, 14);
    input.setPadding(pad, pad, pad, pad);
    int current = Parked.feeMinutes(this, key);
    if (current > 0) input.setText(String.valueOf(current));

    TextView hint = text("분 단위로 적어 주세요 (0이면 끔)", 13, cMuted, false);
    hint.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(-1, -2);
    hintLp.topMargin = Ui.dp(this, 8);

    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int margin = Ui.dp(this, 20);
    body.setPadding(margin, Ui.dp(this, 12), margin, margin);
    body.addView(text("무료 주차 시간", 20, cText, true));
    body.addView(input, withTop(new LinearLayout.LayoutParams(-1, -2), Ui.dp(this, 16)));
    body.addView(hint, hintLp);

    AlertDialog dialog = new AlertDialog.Builder(this, R.style.AppDialog).setView(body).create();
    dialog.show();

    LinearLayout row = new LinearLayout(this);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(0, Ui.dp(this, 20), 0, 0);
    View spacer = new View(this);
    row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
    TextView cancel = text("취소", 16, cMuted, true);
    cancel.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
    cancel.setOnClickListener(v -> dialog.dismiss());
    row.addView(cancel);
    TextView save = text("저장", 16, 0xFFFFFFFF, true);
    save.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 10));
    save.setBackground(Ui.roundBg(this, cAccent(), 12));
    save.setOnClickListener(v -> {
      int minutes;
      try {
        String t = input.getText().toString().trim();
        minutes = t.isEmpty() ? 0 : Integer.parseInt(t);
      } catch (NumberFormatException e) {
        Toast.makeText(this, "숫자로 적어 주세요", Toast.LENGTH_SHORT).show();
        return;
      }
      if (minutes > 0 && Build.VERSION.SDK_INT >= 33
          && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
      }
      Parked.setFee(this, key, minutes);
      refreshParked();
      dialog.dismiss();
    });
    row.addView(save);
    body.addView(row);
  }

  private static LinearLayout.LayoutParams withTop(LinearLayout.LayoutParams lp, int topPx) {
    lp.topMargin = topPx;
    return lp;
  }

  private void confirmClearParked(String key) {
    new AlertDialog.Builder(this, R.style.AppDialog).setTitle(keyTitle(key) + " 주차 기록을 지울까요?")
        .setMessage("위치, 시각, 메모, 사진이 지워집니다. 차 등록은 그대로 남아요.")
        .setPositiveButton("지우기", (d, w) -> {
          Parked.clear(this, key);
          refreshParked();
        })
        .setNegativeButton("취소", null).show();
  }

  private void editNote(String key) {
    EditText input = new EditText(this);
    input.setText(Parked.note(this, key));
    input.setHint("예: 지하 3층 C구역 기둥 옆");
    input.setTextColor(cText);
    input.setHintTextColor(cMuted);
    FrameLayout box = new FrameLayout(this); // 대화상자 가장자리와 간격을 둔다
    box.setPadding(Ui.dp(this, 24), Ui.dp(this, 8), Ui.dp(this, 24), 0);
    box.addView(input);
    new AlertDialog.Builder(this, R.style.AppDialog).setTitle(keyTitle(key) + " 메모").setView(box)
        .setPositiveButton("저장", (d, w) -> {
          Parked.setNote(this, key, input.getText().toString().trim());
          refreshParked();
        })
        .setNegativeButton("취소", null).show();
  }

  private ImageView photoView(Bitmap bmp, File photo) {
    ImageView iv = new ImageView(this);
    iv.setImageBitmap(bmp);
    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
    iv.setBackground(Ui.roundBg(this, cMuted, 16)); // 모서리를 둥글게 자르는 외곽선 역할
    iv.setClipToOutline(true);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 180));
    lp.topMargin = Ui.dp(this, 12);
    iv.setLayoutParams(lp);
    iv.setOnClickListener(v -> viewPhoto(photo));
    return iv;
  }

  private void viewPhoto(File photo) {
    Intent view = new Intent(Intent.ACTION_VIEW)
        .setDataAndType(PhotoProvider.uriFor(photo.getName()), "image/jpeg")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    try {
      startActivity(view);
    } catch (ActivityNotFoundException e) {
      Toast.makeText(this, "사진을 열 앱이 없어요", Toast.LENGTH_SHORT).show();
    }
  }

  // 임시 파일에 찍은 뒤 성공했을 때만 기존 사진을 교체해서, 촬영을 취소해도 이전 사진이 남는다.
  private void takePhoto(String key) {
    File tmp = Parked.photoTemp(this, key);
    tmp.getParentFile().mkdirs();
    Intent shoot = new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        .putExtra(MediaStore.EXTRA_OUTPUT, PhotoProvider.uriFor(tmp.getName()))
        .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
    pendingPhotoKey = key;
    try {
      startActivityForResult(shoot, REQ_PHOTO);
    } catch (ActivityNotFoundException e) {
      pendingPhotoKey = null;
      Toast.makeText(this, "카메라 앱을 찾을 수 없어요", Toast.LENGTH_SHORT).show();
    }
  }

  @Override protected void onActivityResult(int req, int result, Intent data) {
    super.onActivityResult(req, result, data);
    if (req != REQ_PHOTO || pendingPhotoKey == null) return;
    File tmp = Parked.photoTemp(this, pendingPhotoKey);
    File finalFile = Parked.photoFile(this, pendingPhotoKey);
    if (result == RESULT_OK && tmp.length() > 0) {
      finalFile.delete();
      if (!tmp.renameTo(finalFile)) {
        Toast.makeText(this, "사진을 저장하지 못했어요", Toast.LENGTH_SHORT).show();
      }
    } else {
      tmp.delete();
    }
    pendingPhotoKey = null;
    refreshParked();
  }

  private void shareParked(String key) {
    String note = Parked.note(this, key);
    String text = keyTitle(key) + " 주차 위치\n" + (note.isEmpty() ? "" : note + "\n")
        + "https://maps.google.com/?q=" + Parked.coords(this, key);
    Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
    startActivity(Intent.createChooser(send, "주차 위치 공유"));
  }

  // ---- 차 등록 ----

  private void refreshCarButton() {
    Set<String> cars = Parked.cars(this);
    carBtn.setText(cars.isEmpty() ? "선택 안 함"
        : cars.size() == 1 ? Parked.carName(this, cars.iterator().next())
        : cars.size() + "대");
  }

  private void manageCars() {
    if (Build.VERSION.SDK_INT >= 31
        && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1);
      Toast.makeText(this, "블루투스 권한을 허용한 뒤 다시 눌러 주세요", Toast.LENGTH_LONG).show();
      return;
    }
    BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
    if (adapter == null) {
      Toast.makeText(this, "이 기기는 블루투스를 지원하지 않아요", Toast.LENGTH_LONG).show();
      return;
    }
    List<String> macs = new ArrayList<>();
    List<String> names = new ArrayList<>();
    for (BluetoothDevice d : adapter.getBondedDevices()) {
      macs.add(d.getAddress());
      names.add(d.getName() != null ? d.getName() : d.getAddress());
    }
    for (String mac : Parked.cars(this)) { // 페어링이 풀린 차도 목록에 남겨 해제할 수 있게 한다
      if (!macs.contains(mac)) {
        macs.add(mac);
        names.add(Parked.carName(this, mac));
      }
    }
    boolean[] checked = new boolean[macs.size()];
    for (int i = 0; i < checked.length; i++) checked[i] = Parked.isCar(this, macs.get(i));

    new AlertDialog.Builder(this, R.style.AppDialog).setTitle("내 차 블루투스 선택 (여러 대 가능)")
        .setMultiChoiceItems(names.toArray(new String[0]), checked, (d, i, on) -> checked[i] = on)
        .setPositiveButton("확인", (d, w) -> {
          boolean any = false;
          for (int i = 0; i < checked.length; i++) {
            if (checked[i]) {
              Parked.addCar(this, macs.get(i), names.get(i));
              any = true;
            } else {
              Parked.removeCar(this, macs.get(i));
            }
          }
          refreshCarButton();
          refreshParked();
          if (any) askAlwaysLocation();
        })
        .setNegativeButton("취소", null).show();
  }

  // 차에 타면 앱이 꺼진 상태에서 자동 시작되므로 위치를 '항상 허용'해야 주차 위치가 저장된다.
  private void askAlwaysLocation() {
    if (Build.VERSION.SDK_INT >= 29
        && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        && checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
      Toast.makeText(this, "위치를 '항상 허용'으로 바꿔 주세요", Toast.LENGTH_LONG).show();
      requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 2);
    }
  }

  // ---- 연결되면 자동으로 할 일 ----

  private SharedPreferences remotePrefs() {
    return getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE);
  }

  private void saveConnectVolume(int percent) {
    remotePrefs().edit().putInt(Parked.CONNECT_VOLUME, percent).apply();
    refreshAutomationButtons();
  }

  private String connectVolumeLabel(int percent) {
    return percent == 0 ? "끔" : percent + "%";
  }

  private void openRoute(String key) {
    try {
      startActivity(Parked.routeIntent(this, key));
    } catch (ActivityNotFoundException e) { // 고른 지도 앱이 설치되어 있지 않다
      Toast.makeText(this, "선택한 지도 앱을 찾을 수 없어요", Toast.LENGTH_LONG).show();
    }
  }

  private void refreshAutomationButtons() {
    musicBtn.setText(appLabelOrNone(Parked.MUSIC_PKG));
    navBtn.setText(appLabelOrNone(Parked.NAV_PKG));
    String map = remotePrefs().getString(Parked.MAP_PKG, null);
    mapBtn.setText(map == null ? "구글 지도" : appLabel(map));
    volumeBtn.setText(connectVolumeLabel(remotePrefs().getInt(Parked.CONNECT_VOLUME, 0)));
    panelBtn.setText(appLabelOrNone(Parked.PANEL_PKG));
    songBtn.setText(songAccessOn() ? "켜짐" : "허용 필요");
  }

  private String appLabelOrNone(String prefKey) {
    String pkg = remotePrefs().getString(prefKey, null);
    return pkg == null ? "없음" : appLabel(pkg);
  }

  private String appLabel(String pkg) {
    try {
      return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString();
    } catch (PackageManager.NameNotFoundException e) { // 지정한 앱을 지운 경우
      return "없음 (앱이 삭제됨)";
    }
  }

  // 설치된 앱 목록에서 하나를 골라 prefKey에 저장한다 ("사용 안 함"이면 지움).
  private void pickLaunchApp(String prefKey, String title) {
    pickApp(prefKey, title, new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER));
  }

  // query에 맞는 앱만 목록에 보인다. 예: 지도 앱은 geo: 주소를 처리하는 앱만.
  private void pickApp(String prefKey, String title, Intent query) {
    PackageManager pm = getPackageManager();
    List<ResolveInfo> all = new ArrayList<>(pm.queryIntentActivities(query, 0));
    all.sort((a, b) -> a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString()));
    all.add(0, null); // 맨 위는 "사용 안 함"
    List<ResolveInfo> shown = new ArrayList<>(all);
    String current = remotePrefs().getString(prefKey, null); // 지금 골라 둔 앱은 체크로 표시한다
    BaseAdapter adapter = new BaseAdapter() {
      @Override public int getCount() { return shown.size(); }
      @Override public Object getItem(int i) { return shown.get(i); }
      @Override public long getItemId(int i) { return i; }
      @Override public View getView(int i, View convertView, ViewGroup parent) {
        return appRow(shown.get(i), pm, current);
      }
    };
    ListView list = new ListView(this);
    list.setAdapter(adapter);
    list.setDivider(new ColorDrawable(SEPARATOR));
    list.setDividerHeight(Ui.dp(this, 1));
    int chosenIndex = 0; // 지금 골라 둔 앱이 보이도록 목록을 그 위치까지 내린다
    for (int i = 0; i < shown.size(); i++) {
      ResolveInfo ri = shown.get(i);
      if (ri == null ? current == null : ri.activityInfo.packageName.equals(current)) chosenIndex = i;
    }
    int scrollTo = chosenIndex;
    list.post(() -> list.setSelectionFromTop(scrollTo, 0));

    EditText search = new EditText(this);
    search.setHint("앱 검색");
    search.setSingleLine(true);
    search.setTextColor(cText);
    search.setHintTextColor(cMuted);
    search.setBackground(Ui.roundBg(this, cBg, 10));
    int side = Ui.dp(this, 16);
    search.setPadding(side, Ui.dp(this, 10), side, Ui.dp(this, 10));
    search.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
        String query = s.toString().trim().toLowerCase();
        shown.clear();
        for (ResolveInfo ri : all) {
          if (ri == null ? query.isEmpty() : ri.loadLabel(pm).toString().toLowerCase().contains(query)) {
            shown.add(ri);
          }
        }
        adapter.notifyDataSetChanged();
      }
      @Override public void afterTextChanged(Editable s) {}
    });

    LinearLayout body = column();
    body.setPadding(side, Ui.dp(this, 20), side, 0);
    body.addView(text(title, 20, cText, true)); // 제목을 본문에 넣어 검색 칸과의 간격을 직접 잡는다
    LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, -2);
    searchParams.topMargin = Ui.dp(this, 16);
    searchParams.bottomMargin = Ui.dp(this, 12);
    body.addView(search, searchParams);
    int listHeight = getResources().getDisplayMetrics().heightPixels / 2; // 화면 절반 높이로 넉넉하게 보여 준다
    body.addView(list, new LinearLayout.LayoutParams(-1, listHeight));
    AlertDialog dialog = new AlertDialog.Builder(this, R.style.AppDialog).setView(body).create();
    list.setOnItemClickListener((parent, view, i, id) -> {
      ResolveInfo picked = shown.get(i);
      SharedPreferences.Editor e = remotePrefs().edit();
      if (picked == null) e.remove(prefKey); else e.putString(prefKey, picked.activityInfo.packageName);
      e.apply();
      refreshAutomationButtons();
      Toast.makeText(this, (picked == null ? "사용 안 함" : picked.loadLabel(pm).toString()) + " 선택됨",
          Toast.LENGTH_SHORT).show();
      dialog.dismiss();
    });
    dialog.show();
    dialog.getWindow().setGravity(Gravity.CENTER); // 기기에 따라 아래쪽에 붙어 떠서, 화면 가운데에 고정한다
    int dialogWidth = getResources().getDisplayMetrics().widthPixels * 9 / 10;
    dialog.getWindow().setLayout(dialogWidth, WindowManager.LayoutParams.WRAP_CONTENT);
  }

  // 목록 한 줄: 모양을 맞춘 아이콘 + 이름. "사용 안 함"(ri가 null)은 빈 칸 아이콘.
  private LinearLayout appRow(ResolveInfo ri, PackageManager pm, String current) {
    LinearLayout r = new LinearLayout(this);
    r.setGravity(Gravity.CENTER_VERTICAL);
    r.setMinimumHeight(Ui.dp(this, 64));
    int side = Ui.dp(this, 4);
    r.setPadding(side, Ui.dp(this, 8), side, Ui.dp(this, 8));
    ImageView icon = new ImageView(this);
    int size = Ui.dp(this, 40);
    icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
    icon.setBackground(Ui.roundBg(this, 0x1F8E8E93, 10));
    icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
    icon.setOutlineProvider(new ViewOutlineProvider() { // 앱마다 제각각인 아이콘 모양을 둥근 사각형으로 통일
      @Override public void getOutline(View v, Outline outline) {
        outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Ui.dp(MainActivity.this, 10));
      }
    });
    icon.setClipToOutline(true);
    if (ri != null) {
      icon.setImageDrawable(appIcons.computeIfAbsent(ri, k -> k.loadIcon(pm))); // 스크롤마다 다시 읽지 않도록 저장해 둔다
    } else { // "사용 안 함"은 X 아이콘으로 표시
      icon.setImageResource(android.R.drawable.ic_menu_close_clear_cancel);
      icon.setColorFilter(cMuted);
      icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
    }
    TextView label = text(ri == null ? "사용 안 함" : appLabels.computeIfAbsent(ri, k -> k.loadLabel(pm).toString()),
        17, cText, false);
    label.setPadding(Ui.dp(this, 16), 0, 0, 0);
    r.addView(icon);
    r.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
    boolean selected = ri == null ? current == null : ri.activityInfo.packageName.equals(current);
    if (selected) { // 고른 앱은 파란 배경과 굵은 글자, 체크로 한눈에 보이게 한다
      r.setBackground(Ui.roundBg(this, 0x1A007AFF, 12));
      label.setTextColor(cAccent());
      label.setTypeface(null, Typeface.BOLD);
      TextView check = text("✓", 20, cAccent(), true);
      check.setPadding(0, 0, Ui.dp(this, 14), 0); // 체크를 오른쪽 가장자리에서 안쪽으로 띄운다
      r.addView(check);
    }
    return r;
  }

  // ---- 리모컨 ----

  private int layoutIndex() {
    int cols = OverlayService.columns(this);
    for (int i = 0; i < PANEL_COLS.length; i++) if (PANEL_COLS[i] == cols) return i;
    return 0;
  }

  private void refreshLayoutButton() {
    layoutBtn.setText(PANEL_LABELS[layoutIndex()]);
  }

  private void pickLayout() {
    new AlertDialog.Builder(this, R.style.AppDialog).setTitle("리모컨 버튼 배치")
        .setSingleChoiceItems(PANEL_LABELS, layoutIndex(), (d, i) -> {
          OverlayService.setColumns(this, PANEL_COLS[i]);
          if (OverlayService.instance != null) OverlayService.instance.rebuild(); // 떠 있으면 바로 반영
          refreshLayoutButton();
          d.dismiss();
        }).show();
  }

  // 투명도 슬라이더. 0%까지 내려갈 수 있고, 최소 제한은 두지 않는다.
  private LinearLayout opacityRow(String title, boolean background) {
    LinearLayout line = new LinearLayout(this);
    line.setGravity(Gravity.CENTER_VERTICAL);
    line.setMinimumHeight(Ui.dp(this, 52));
    int side = Ui.dp(this, 16);
    line.setPadding(side, 0, side, 0);
    line.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    TextView valueLabel = text("", 14, cMuted, false);
    SeekBar slider = new SeekBar(this);
    slider.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
    slider.setMax(100 - OPACITY_MIN);
    slider.setProgress((background ? OverlayService.bgOpacity(this) : OverlayService.btnOpacity(this)) - OPACITY_MIN);
    slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
        if (background) OverlayService.setBgOpacity(MainActivity.this, progress + OPACITY_MIN);
        else OverlayService.setBtnOpacity(MainActivity.this, progress + OPACITY_MIN);
        if (OverlayService.instance != null) OverlayService.instance.applyOpacity();
        valueLabel.setText(progress + OPACITY_MIN + "%");
      }
      @Override public void onStartTrackingTouch(SeekBar s) {}
      @Override public void onStopTrackingTouch(SeekBar s) {}
    });
    line.addView(text(title, 17, cText, false), new LinearLayout.LayoutParams(Ui.dp(this, 120), -2));
    line.addView(slider);
    line.addView(valueLabel, new LinearLayout.LayoutParams(Ui.dp(this, 56), -2));
    valueLabel.setText(slider.getProgress() + OPACITY_MIN + "%");
    valueLabel.setOnClickListener(v -> askNumber(title, "%", OPACITY_MIN, 100,
        slider.getProgress() + OPACITY_MIN, percent -> {
          if (background) OverlayService.setBgOpacity(this, percent);
          else OverlayService.setBtnOpacity(this, percent);
          if (OverlayService.instance != null) OverlayService.instance.applyOpacity();
          slider.setProgress(percent - OPACITY_MIN);
          valueLabel.setText(percent + "%");
        })); // 숫자를 누르면 직접 입력한다
    return line;
  }

  // 메인 화면과 설정 화면을 번갈아 보여 준다
  private void showSettings(boolean show) {
    mainPage.setVisibility(show ? View.GONE : View.VISIBLE);
    settingsPage.setVisibility(show ? View.VISIBLE : View.GONE);
  }

  @Override public void onBackPressed() {
    if (settingsPage.getVisibility() == View.VISIBLE) showSettings(false);
    else super.onBackPressed();
  }

  private ScrollView scrollOf(View page) {
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.addView(page);
    return scroll;
  }

  // 알림 접근이 켜져 있는지. 곡 제목을 읽으려면 이 권한이 필요하다.
  private boolean songAccessOn() {
    String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
    return enabled != null && enabled.contains(getPackageName());
  }

  // 조작이 없을 때 패널이 접히기까지의 시간(초)
  private LinearLayout collapseRow() {
    LinearLayout line = new LinearLayout(this);
    line.setGravity(Gravity.CENTER_VERTICAL);
    line.setMinimumHeight(Ui.dp(this, 52));
    int side = Ui.dp(this, 16);
    line.setPadding(side, 0, side, 0);
    line.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    TextView valueLabel = text("", 14, cMuted, false);
    SeekBar slider = new SeekBar(this);
    slider.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
    slider.setMax(COLLAPSE_MAX_SEC - COLLAPSE_MIN_SEC);
    slider.setProgress(OverlayService.collapseSec(this) - COLLAPSE_MIN_SEC);
    slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
        OverlayService.setCollapseSec(MainActivity.this, progress + COLLAPSE_MIN_SEC);
        valueLabel.setText(progress + COLLAPSE_MIN_SEC + "초");
      }
      @Override public void onStartTrackingTouch(SeekBar s) {}
      @Override public void onStopTrackingTouch(SeekBar s) {}
    });
    line.addView(text("자동 접기", 17, cText, false), new LinearLayout.LayoutParams(Ui.dp(this, 120), -2));
    line.addView(slider);
    line.addView(valueLabel, new LinearLayout.LayoutParams(Ui.dp(this, 56), -2));
    valueLabel.setText(OverlayService.collapseSec(this) + "초");
    valueLabel.setOnClickListener(v -> askNumber("자동 접기 시간", "초", COLLAPSE_MIN_SEC, COLLAPSE_MAX_SEC,
        OverlayService.collapseSec(this), sec -> {
          OverlayService.setCollapseSec(this, sec);
          slider.setProgress(sec - COLLAPSE_MIN_SEC);
          valueLabel.setText(sec + "초");
        })); // 숫자를 누르면 직접 입력한다
    return line;
  }

  private void askNumber(String title, String unit, int min, int max, int current, IntConsumer onApply) {
    String range = min + "~" + max + unit;
    EditText input = new EditText(this);
    input.setInputType(InputType.TYPE_CLASS_NUMBER);
    input.setBackground(Ui.roundBg(this, cBg, 12));
    input.setTextColor(cText);
    input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
    input.setGravity(Gravity.CENTER);
    input.setSelectAllOnFocus(true);
    int pad = Ui.dp(this, 14);
    input.setPadding(pad, pad, pad, pad);
    input.setText(String.valueOf(current));

    TextView hint = text(range + " 사이로 입력", 13, cMuted, false);
    hint.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
    hintParams.topMargin = Ui.dp(this, 8);

    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int margin = Ui.dp(this, 20);
    body.setPadding(margin, Ui.dp(this, 8), margin, 0);
    body.addView(input, new LinearLayout.LayoutParams(-1, -2));
    body.addView(hint, hintParams);

    AlertDialog dialog = new AlertDialog.Builder(this, R.style.AppDialog)
        .setTitle(title)
        .setView(body)
        .setNegativeButton("취소", null)
        .setPositiveButton("확인", null) // 아래에서 직접 연결해 범위가 틀리면 닫지 않는다
        .create();
    dialog.show();
    styleDialogButton(dialog.getButton(AlertDialog.BUTTON_POSITIVE), cAccent(), true);
    styleDialogButton(dialog.getButton(AlertDialog.BUTTON_NEGATIVE), cMuted, false);
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      Integer value = parseInRange(input.getText().toString(), min, max);
      if (value == null) {
        hint.setText(range + " 사이 숫자만 입력할 수 있어요");
        hint.setTextColor(RED);
        return;
      }
      onApply.accept(value);
      dialog.dismiss();
    });
  }

  // 범위 밖이거나 숫자가 아니면 null
  private static Integer parseInRange(String text, int min, int max) {
    try {
      int value = Integer.parseInt(text.trim());
      return value < min || value > max ? null : value;
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private void styleDialogButton(Button button, int color, boolean bold) {
    button.setTextColor(color);
    button.setTypeface(null, bold ? Typeface.BOLD : Typeface.NORMAL);
  }

  private void startRemote() {
    if (!Settings.canDrawOverlays(this)) {
      Toast.makeText(this, "다른 앱 위에 표시 권한을 허용해 주세요", Toast.LENGTH_LONG).show();
      startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
      return;
    }
    if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
      Toast.makeText(this, "위치 권한을 허용해 주세요", Toast.LENGTH_LONG).show();
      requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 0);
      return;
    }
    startForegroundService(new Intent(this, OverlayService.class));
  }

  // ---- UI 헬퍼 ----

  private int cAccent() {
    return getColor(R.color.accent);
  }

  // ---- iOS 스타일 목록: 섹션 제목, 흰 카드 하나에 든 행들, 구분선 ----

  private TextView value(String s) {
    TextView t = text(s, 17, cMuted, false);
    t.setPadding(0, 0, Ui.dp(this, 8), 0);
    return t;
  }

  private TextView section(String s) {
    TextView t = text(s, 13, cMuted, false);
    t.setPadding(Ui.dp(this, 16), Ui.dp(this, 24), 0, Ui.dp(this, 6));
    return t;
  }

  private LinearLayout group(View... rows) {
    LinearLayout g = column();
    g.setBackground(Ui.roundBg(this, cCard, 12));
    for (int i = 0; i < rows.length; i++) {
      if (i > 0) g.addView(separator());
      g.addView(rows[i]);
    }
    return g;
  }

  private View separator() {
    View v = new View(this);
    v.setBackgroundColor(SEPARATOR);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 1));
    lp.leftMargin = Ui.dp(this, 16);
    v.setLayoutParams(lp);
    return v;
  }

  // 왼쪽 제목, 오른쪽 값. l이 있으면 누를 수 있다.
  private LinearLayout row(View title, View trailing, View.OnClickListener l) {
    LinearLayout r = new LinearLayout(this);
    r.setGravity(Gravity.CENTER_VERTICAL);
    r.setMinimumHeight(Ui.dp(this, 52));
    int side = Ui.dp(this, 16);
    r.setPadding(side, 0, side, 0);
    r.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
    if (trailing != null) r.addView(trailing);
    if (l != null) {
      r.setBackground(Ui.pressable(this, 0x00000000, 0));
      r.setOnClickListener(l);
      Ui.addPressEffect(r);
    }
    return r;
  }

  // 누르면 설정 화면이 열리거나 목록이 나오는 행. 오른쪽에 ›를 붙인다.
  private LinearLayout navRow(TextView title, View trailing, View.OnClickListener l) {
    LinearLayout r = row(title, trailing, l);
    r.addView(text("›", 22, cMuted, false));
    return r;
  }

  private LinearLayout column() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  private LinearLayout card() {
    LinearLayout c = column();
    int pad = Ui.dp(this, 20);
    c.setPadding(pad, pad, pad, pad);
    c.setBackground(Ui.roundBg(this, cCard, 12));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.topMargin = Ui.dp(this, 20);
    c.setLayoutParams(lp);
    return c;
  }

  private TextView text(String s, int sp, int color, boolean bold) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(sp);
    t.setTextColor(color);
    if (bold) t.setTypeface(null, Typeface.BOLD);
    return t;
  }

  private Button button(String label, int color, int heightDp, View.OnClickListener l) {
    Button btn = new Button(this);
    btn.setText(label);
    btn.setAllCaps(false);
    btn.setTextSize(17);
    btn.setTypeface(null, Typeface.BOLD);
    btn.setTextColor(Color.WHITE);
    btn.setBackground(Ui.pressable(this, color, 16));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, heightDp));
    lp.topMargin = Ui.dp(this, 12);
    btn.setLayoutParams(lp);
    btn.setOnClickListener(l);
    Ui.addPressEffect(btn);
    return btn;
  }

  // 한 줄에 여럿을 놓는 버튼. 바깥쪽 끝은 위 전체 폭 버튼과 맞추고 버튼 사이에만 간격을 둔다.
  private Button rowButton(String label, int color, boolean notFirst, View.OnClickListener l) {
    Button btn = button(label, color, 52, l);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 52), 1f);
    lp.topMargin = Ui.dp(this, 12);
    if (notFirst) lp.leftMargin = Ui.dp(this, 8);
    btn.setLayoutParams(lp);
    return btn;
  }
}
