package com.example.carremote;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * 카메라 앱이 사진을 우리 앱 내부 폴더(files/photos)에 바로 저장하게 해 주는 최소한의 파일 제공자.
 * 라이브러리(androidx FileProvider) 없이 쓰려고 직접 만들었다. exported=false라서 우리가 권한을 건네 준 앱만 접근한다.
 */
public class PhotoProvider extends ContentProvider {
  static final String AUTHORITY = "com.example.carremote.photos";

  static Uri uriFor(String fileName) {
    return Uri.parse("content://" + AUTHORITY + "/" + fileName);
  }

  @Override public boolean onCreate() { return true; }

  @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    File dir = new File(getContext().getFilesDir(), "photos");
    File file = new File(dir, uri.getLastPathSegment());
    try { // ../ 같은 경로 이탈 차단
      if (!file.getCanonicalPath().startsWith(dir.getCanonicalPath() + File.separator)) {
        throw new FileNotFoundException("허용되지 않은 경로");
      }
    } catch (IOException e) {
      throw new FileNotFoundException(e.getMessage());
    }
    return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode));
  }

  @Override public String getType(Uri uri) { return "image/jpeg"; }
  @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
  @Override public Uri insert(Uri u, ContentValues v) { return null; }
  @Override public int delete(Uri u, String s, String[] a) { return 0; }
  @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
