package com.example.carremote;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.ExifInterface;
import android.view.MotionEvent;
import android.view.View;

import java.io.File;
import java.io.IOException;

final class Ui {
  private Ui() {}

  static int dp(Context c, int v) {
    return Math.round(v * c.getResources().getDisplayMetrics().density);
  }

  static GradientDrawable roundBg(Context c, int color, int radiusDp) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(c, radiusDp));
    return d;
  }

  /** 누르는 동안 살짝 줄고 흐려져서 눌렸다는 게 보인다. 손을 떼면 원래대로 돌아온다. 클릭은 그대로 동작한다. */
  static void addPressEffect(View v) {
    v.setOnTouchListener((view, e) -> {
      switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          view.animate().scaleX(0.92f).scaleY(0.92f).alpha(0.6f).setDuration(80);
          break;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_CANCEL:
          view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120);
          break;
        default:
          break;
      }
      return false;
    });
  }

  /** 둥근 배경 + 누르면 퍼지는 물결 효과. 색을 직접 입히면 기본 눌림 효과가 사라지므로 이걸 쓴다. */
  static RippleDrawable pressable(Context c, int color, int radiusDp) {
    return new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF),
        roundBg(c, color, radiusDp), roundBg(c, Color.BLACK, radiusDp));
  }

  /**
   * 사진 파일을 긴 변이 maxPx 안팎이 되게 줄여서 읽고, 카메라가 기록한 회전 정보대로 세워 준다.
   * 읽지 못하면 null. shortcut: 화면 갱신 때마다 UI 스레드에서 읽음, 카드가 많아지면 캐시나 백그라운드 로딩으로 교체
   */
  static Bitmap decode(File f, int maxPx) {
    BitmapFactory.Options bounds = new BitmapFactory.Options();
    bounds.inJustDecodeBounds = true;
    BitmapFactory.decodeFile(f.getPath(), bounds);
    int sample = 1;
    while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2;
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inSampleSize = sample;
    Bitmap bmp = BitmapFactory.decodeFile(f.getPath(), opts);
    if (bmp == null) return null;
    try {
      int o = new ExifInterface(f.getPath())
          .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
      int deg = o == ExifInterface.ORIENTATION_ROTATE_90 ? 90
          : o == ExifInterface.ORIENTATION_ROTATE_180 ? 180
          : o == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
      if (deg == 0) return bmp;
      Matrix m = new Matrix();
      m.postRotate(deg);
      return Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
    } catch (IOException e) { // 회전 정보를 못 읽어도 사진은 보여 준다
      return bmp;
    }
  }
}
