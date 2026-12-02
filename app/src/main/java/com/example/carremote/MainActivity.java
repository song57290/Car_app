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
import android.text.format.DateUtils;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity implements LocationListener {
  private static final long GPS_INTERVAL_MS = 5000; // 주차 위치만 필요하니 자주 받을 필요 없다
  private static final int REQ_PHOTO = 10;
  private static final int GREEN = 0xFF16A34A, GRAY = 0xFF6B7280, BLUE = 0xFF2563EB, PURPLE = 0xFF7C3AED;
  private static final int[] PANEL_COLS = {1, 2, 3, 6};
  private static final String[] PANEL_LABELS = {"세로 한 줄", "2열 × 3줄", "3열 × 2줄", "가로 한 줄"};
  private int cBg, cCard, cText, cMuted; // 폰의 라이트/다크 설정에 따라 res/values(-night)에서 결정
  private LinearLayout parkedList;
  private TextView status;
  private Button carBtn, musicBtn, navBtn, layoutBtn;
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
    root.addView(text("차량 도우미", 26, cText, true));

    parkedList = column();
    root.addView(parkedList);

    LinearLayout here = card();
    here.addView(text("현재 위치", 14, cMuted, false));
    status = text("위치 대기 중…", 16, cText, false);
    here.addView(status);
    here.addView(button("지금 위치를 주차 위치로 저장", GRAY, 52, v -> saveParked()));
    root.addView(here);

    LinearLayout auto = card();
    auto.addView(text("자동화", 14, cMuted, false));
    carBtn = button("", PURPLE, 56, v -> manageCars());
    auto.addView(carBtn);
    musicBtn = button("", GRAY, 52, v -> pickLaunchApp(Parked.MUSIC_PKG, "연결되면 재생할 음악 앱"));
    auto.addView(musicBtn);
    navBtn = button("", GRAY, 52, v -> pickLaunchApp(Parked.NAV_PKG, "연결되면 실행할 앱"));
    auto.addView(navBtn);
    root.addView(auto);

    LinearLayout remote = card();
    remote.addView(text("리모컨", 14, cMuted, false));
    layoutBtn = button("", GRAY, 56, v -> pickLayout());
    remote.addView(layoutBtn);
    LinearLayout row = new LinearLayout(this);
    row.addView(rowButton("리모컨 켜기", BLUE, false, v -> startRemote()));
    row.addView(rowButton("리모컨 끄기", GRAY, true,
        v -> stopService(new Intent(this, OverlayService.class))));
    remote.addView(row);
    root.addView(remote);

    ScrollView scroll = new ScrollView(this);
    scroll.setBackgroundColor(cBg);
    scroll.setFillViewport(true);
    // Android 15+는 앱이 상태바·내비게이션 바 밑까지 그려지므로 그 높이만큼 비워 준다
    scroll.setOnApplyWindowInsetsListener((v, insets) -> {
      v.setPadding(0, insets.getSystemWindowInsetTop(), 0, insets.getSystemWindowInsetBottom());
      return insets;
    });
    scroll.addView(root);
    setContentView(scroll);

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
      return;
    }
    cars.add(Parked.MANUAL);
    String[] names = new String[cars.size()];
    for (int i = 0; i < names.length; i++) names[i] = keyTitle(cars.get(i));
    new AlertDialog.Builder(this, R.style.AppDialog).setTitle("어느 차의 주차 위치인가요?").setItems(names, (d, i) -> {
      Parked.save(this, cars.get(i), last);
      refreshParked();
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
    card.addView(text(keyTitle(key), 14, cMuted, false));
    card.addView(text(has
        ? DateUtils.getRelativeTimeSpanString(Parked.time(this, key), System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS) + " 저장"
        : "주차 기록 없음", 24, has ? cText : cMuted, true));
    if (!has) return card;

    String note = Parked.note(this, key);
    if (!note.isEmpty()) card.addView(text(note, 16, cText, false));
    File photo = Parked.photoFile(this, key);
    Bitmap bmp = photo.exists() ? Ui.decode(photo, 1080) : null;
    if (bmp != null) card.addView(photoView(bmp, photo));

    card.addView(button("🚶 내 차 찾아가기", GREEN, 64,
        v -> startActivity(new Intent(Intent.ACTION_VIEW, Parked.routeUri(this, key)))));
    LinearLayout row = new LinearLayout(this);
    row.addView(rowButton("📝 메모", GRAY, false, v -> editNote(key)));
    row.addView(rowButton(bmp != null ? "📷 다시" : "📷 사진", GRAY, true, v -> takePhoto(key)));
    row.addView(rowButton("📤 공유", GRAY, true, v -> shareParked(key)));
    card.addView(row);
    return card;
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
    carBtn.setText(cars.isEmpty() ? "🚗 내 차 블루투스 선택"
        : cars.size() == 1 ? "🚗 " + Parked.carName(this, cars.iterator().next()) + " · 자동 실행"
        : "🚗 내 차 " + cars.size() + "대 · 자동 실행");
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

  private void refreshAutomationButtons() {
    musicBtn.setText("🎵 연결되면 재생할 음악 앱 · " + appLabelOrNone(Parked.MUSIC_PKG));
    navBtn.setText("🧭 연결되면 실행할 앱 · " + appLabelOrNone(Parked.NAV_PKG));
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
    PackageManager pm = getPackageManager();
    Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
    List<String[]> apps = new ArrayList<>(); // {이름, 패키지}
    for (ResolveInfo ri : pm.queryIntentActivities(launcher, 0)) {
      apps.add(new String[]{ri.loadLabel(pm).toString(), ri.activityInfo.packageName});
    }
    apps.sort((a, b) -> a[0].compareToIgnoreCase(b[0]));
    apps.add(0, new String[]{"사용 안 함", null});
    String[] names = new String[apps.size()];
    for (int i = 0; i < names.length; i++) names[i] = apps.get(i)[0];
    new AlertDialog.Builder(this, R.style.AppDialog).setTitle(title).setItems(names, (d, i) -> {
      SharedPreferences.Editor e = remotePrefs().edit();
      if (apps.get(i)[1] == null) e.remove(prefKey); else e.putString(prefKey, apps.get(i)[1]);
      e.apply();
      refreshAutomationButtons();
    }).show();
  }

  // ---- 리모컨 ----

  private int layoutIndex() {
    int cols = OverlayService.columns(this);
    for (int i = 0; i < PANEL_COLS.length; i++) if (PANEL_COLS[i] == cols) return i;
    return 0;
  }

  private void refreshLayoutButton() {
    layoutBtn.setText("🎛 배치 · " + PANEL_LABELS[layoutIndex()]);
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

  private LinearLayout column() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  private LinearLayout card() {
    LinearLayout c = column();
    int pad = Ui.dp(this, 20);
    c.setPadding(pad, pad, pad, pad);
    c.setBackground(Ui.roundBg(this, cCard, 24));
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
    btn.setTextSize(18);
    btn.setTextColor(Color.WHITE);
    btn.setBackground(Ui.pressable(this, color, 16));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, heightDp));
    lp.topMargin = Ui.dp(this, 12);
    btn.setLayoutParams(lp);
    btn.setOnClickListener(l);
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
