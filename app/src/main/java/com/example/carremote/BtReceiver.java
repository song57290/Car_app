package com.example.carremote;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

// 등록한 차의 블루투스가 연결되면 리모컨을 켜고, 끊기면 그 차의 주차 위치를 저장하고 끈다.
public class BtReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context c, Intent i) {
    BluetoothDevice d = Build.VERSION.SDK_INT >= 33
        ? i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class)
        : i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
    if (d == null) return;
    String mac = d.getAddress();
    if (!Parked.isCar(c, mac)) return;

    if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(i.getAction())) {
      if (!Settings.canDrawOverlays(c)) return;
      try {
        c.startForegroundService(new Intent(c, OverlayService.class).putExtra("car", mac));
      } catch (IllegalStateException e) { // Android 12+ 백그라운드 포그라운드 서비스 시작 제한
        Log.w("BtReceiver", "자동 시작 실패", e);
      }
    } else if (OverlayService.instance != null) {
      OverlayService.instance.parkAndStop(mac);
    }
  }
}
