package com.android.launcher3.smartspace;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import com.android.launcher3.R;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class SmartspaceMusicController {
    private static final String TAG = "SmartspaceMusic";
    private final Context mContext;
    private final Consumer<SmartspaceCard> mListener;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final MediaSessionManager mSessionManager;
    private final List<MediaController> mControllers = new ArrayList<>();
    private boolean mActive;

    private final MediaSessionManager.OnActiveSessionsChangedListener mSessionsListener =
            this::updateSessions;

    private final MediaController.Callback mCallback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            publish();
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            publish();
        }
    };

    SmartspaceMusicController(Context context, Consumer<SmartspaceCard> listener) {
        mContext = context;
        mListener = listener;
        mSessionManager = context.getSystemService(MediaSessionManager.class);
    }

    void start() {
        if (mActive || mSessionManager == null) return;
        mActive = true;
        try {
            mSessionManager.addOnActiveSessionsChangedListener(mSessionsListener, null, mHandler);
            updateSessions(mSessionManager.getActiveSessions(null));
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot observe active media sessions", e);
        }
    }

    void stop() {
        if (!mActive) return;
        mActive = false;
        if (mSessionManager != null) {
            try {
                mSessionManager.removeOnActiveSessionsChangedListener(mSessionsListener);
            } catch (RuntimeException ignored) { }
        }
        clearControllers();
    }

    private void clearControllers() {
        for (MediaController controller : mControllers) {
            try {
                controller.unregisterCallback(mCallback);
            } catch (RuntimeException ignored) { }
        }
        mControllers.clear();
    }

    private void updateSessions(List<MediaController> controllers) {
        if (!mActive) return;
        clearControllers();
        if (controllers != null) {
            for (MediaController controller : controllers) {
                if (controller == null) continue;
                mControllers.add(controller);
                try {
                    controller.registerCallback(mCallback, mHandler);
                } catch (RuntimeException ignored) { }
            }
        }
        publish();
    }

    private void publish() {
        if (!mActive) return;
        MediaController playing = null;
        for (MediaController controller : mControllers) {
            PlaybackState state = controller.getPlaybackState();
            if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                MediaMetadata metadata = controller.getMetadata();
                if (metadata != null && !TextUtils.isEmpty(readTitle(metadata))) {
                    playing = controller;
                    break;
                }
            }
        }
        if (playing == null) {
            mListener.accept(null);
            return;
        }
        MediaMetadata metadata = playing.getMetadata();
        CharSequence title = readTitle(metadata);
        CharSequence artist = metadata.getText(MediaMetadata.METADATA_KEY_ARTIST);
        Bitmap art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art == null) art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        Icon icon = art != null ? Icon.createWithBitmap(art)
                : Icon.createWithResource(mContext, R.drawable.ic_music_note_24dp);
        PendingIntent sessionActivity = playing.getSessionActivity();
        Intent launch = sessionActivity == null
                ? mContext.getPackageManager().getLaunchIntentForPackage(playing.getPackageName())
                : null;
        mListener.accept(new SmartspaceCard("local_music_" + playing.getPackageName(),
                SmartspaceEvent.MUSIC, title, artist, icon,
                SmartspaceCard.action(launch, sessionActivity), 0));
    }

    private static CharSequence readTitle(MediaMetadata metadata) {
        if (metadata == null) return null;
        CharSequence title = metadata.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        return !TextUtils.isEmpty(title) ? title
                : metadata.getText(MediaMetadata.METADATA_KEY_TITLE);
    }
}
