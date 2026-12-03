package com.example.carremote;

import android.content.ComponentName;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;

import java.util.ArrayList;
import java.util.List;

// 알림 접근을 허용받으면 재생 중인 음악 앱의 곡 제목을 패널에 보여 준다. 제목은 패널에만 쓰고 저장하지 않는다.
public class SongListener extends NotificationListenerService {
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final List<MediaController> controllers = new ArrayList<>();
  private MediaSessionManager sessions;
  private static volatile SongListener instance;

  // 패널을 새로 켰을 때 현재 곡 제목을 다시 보내도록 한다
  static void refresh() {
    if (instance != null) instance.showCurrent();
  }

  private final MediaController.Callback callback = new MediaController.Callback() {
    @Override public void onPlaybackStateChanged(PlaybackState state) { showCurrent(); }
    @Override public void onMetadataChanged(MediaMetadata metadata) { showCurrent(); }
  };

  private final MediaSessionManager.OnActiveSessionsChangedListener sessionsChanged = this::bind;

  @Override public void onListenerConnected() {
    instance = this;
    sessions = getSystemService(MediaSessionManager.class);
    ComponentName me = new ComponentName(this, SongListener.class);
    sessions.addOnActiveSessionsChangedListener(sessionsChanged, me);
    bind(sessions.getActiveSessions(me));
  }

  @Override public void onListenerDisconnected() {
    instance = null;
    if (sessions != null) sessions.removeOnActiveSessionsChangedListener(sessionsChanged);
    unbind();
  }

  private void bind(List<MediaController> list) {
    unbind();
    for (MediaController c : list) {
      c.registerCallback(callback, handler);
      controllers.add(c);
    }
    showCurrent();
  }

  private void unbind() {
    for (MediaController c : controllers) c.unregisterCallback(callback);
    controllers.clear();
  }

  // 고른 음악 앱이 있으면 그 앱, 없으면 재생 중인 첫 앱의 제목을 보여 준다
  private void showCurrent() {
    String music = getSharedPreferences(Parked.REMOTE_PREFS, MODE_PRIVATE).getString(Parked.MUSIC_PKG, null);
    MediaController pick = null;
    for (MediaController c : controllers) {
      if (c.getPackageName().equals(music)) pick = c;
    }
    if (pick == null) {
      for (MediaController c : controllers) {
        PlaybackState s = c.getPlaybackState();
        if (s != null && s.getState() == PlaybackState.STATE_PLAYING) {
          pick = c;
          break;
        }
      }
    }
    if (pick == null && !controllers.isEmpty()) pick = controllers.get(0);
    String title = null;
    if (pick != null && pick.getMetadata() != null) {
      title = pick.getMetadata().getString(MediaMetadata.METADATA_KEY_TITLE);
    }
    String next = nextTitle(pick);
    OverlayService.showNowPlaying(title, next);
  }

  // 대기열에서 지금 곡 바로 다음 곡의 제목. 앱이 대기열을 주지 않으면 null
  private static String nextTitle(MediaController c) {
    if (c == null || c.getQueue() == null || c.getPlaybackState() == null) return null;
    long active = c.getPlaybackState().getActiveQueueItemId();
    List<MediaSession.QueueItem> queue = c.getQueue();
    for (int i = 0; i < queue.size() - 1; i++) {
      if (queue.get(i).getQueueId() == active) {
        CharSequence next = queue.get(i + 1).getDescription().getTitle();
        return next == null ? null : next.toString();
      }
    }
    return null;
  }
}
