package com.android.launcher3.smartspace;

import static com.android.launcher3.util.Executors.MAIN_EXECUTOR;
import static com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR;

import android.Manifest;
import android.app.AlarmManager;
import android.app.smartspace.SmartspaceConfig;
import android.app.smartspace.SmartspaceManager;
import android.app.smartspace.SmartspaceSession;
import android.app.smartspace.SmartspaceTarget;
import android.app.smartspace.SmartspaceTargetEvent;
import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.util.Log;
import android.widget.Toast;

import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;

import java.util.ArrayList;
import java.util.Date;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import io.chaldeaprjkt.seraphixgoogle.SeraphixDataProvider;

/** Smartspace cards supplied by SmartspaceSession when available, plus local fallbacks. */
final class SmartspaceController {
    private static final String TAG = "LauncherSmartspace";
    private static final int SERAPHIX_HOST_ID = 1022;
    private static final long EVENT_WINDOW = DateUtils.HOUR_IN_MILLIS;
    private static final SmartspaceEvent[] LOCAL_ORDER = {
            SmartspaceEvent.FLASHLIGHT, SmartspaceEvent.CALENDAR, SmartspaceEvent.ALARMS,
            SmartspaceEvent.MUSIC, SmartspaceEvent.WEATHER
    };

    private final Context mContext;
    private final Consumer<List<SmartspaceCard>> mListener;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final EnumMap<SmartspaceEvent, SmartspaceCard> mLocal =
            new EnumMap<>(SmartspaceEvent.class);
    private final List<SmartspaceTarget> mTargets = new ArrayList<>();
    private final Runnable mPublish = this::publish;
    private final Runnable mQueryCalendar = this::queryCalendar;
    private SmartspaceSession mSession;
    private SmartspaceSession.OnTargetsAvailableListener mSessionListener;
    private SeraphixDataProvider mSeraphix;
    private SmartspaceBluetoothController mBluetooth;
    private SmartspaceClockController mClock;
    private SmartspaceMusicController mMusic;
    private List<SmartspaceCard> mBluetoothCards = List.of();
    private List<SmartspaceCard> mClockCards = List.of();
    private CancellationSignal mCalendarQuery;
    private CameraManager mCameraManager;
    private String mTorchCameraId;
    private boolean mTorchEnabled;
    private boolean mTorchRegistered;
    private String mWeatherText;
    private int mWeatherBmpGen;
    private boolean mActive;
    private boolean mReceiverRegistered;
    private boolean mObserverRegistered;
    private int mGeneration;

    SmartspaceController(Context context, Consumer<List<SmartspaceCard>> listener) {
        mContext = context.getApplicationContext();
        mListener = listener;
        mCameraManager = mContext.getSystemService(CameraManager.class);
    }

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED.equals(action)) {
                updateAlarm();
            } else if (Intent.ACTION_TIME_CHANGED.equals(action)
                    || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                    || Intent.ACTION_TIME_TICK.equals(action)) {
                updateAlarm();
                scheduleCalendarQuery();
            }
            publish();
        }
    };

    private final ContentObserver mCalendarObserver = new ContentObserver(mHandler) {
        @Override
        public void onChange(boolean selfChange) {
            scheduleCalendarQuery();
        }
    };

    private final CameraManager.TorchCallback mTorchCallback = new CameraManager.TorchCallback() {
        @Override
        public void onTorchModeUnavailable(String cameraId) {
            if (!mActive) return;
            if (TextUtils.equals(cameraId, mTorchCameraId)) {
                mTorchEnabled = false;
                updateFlashlight();
                publish();
            }
        }

        @Override
        public void onTorchModeChanged(String cameraId, boolean enabled) {
            if (!mActive) return;
            if (enabled || TextUtils.equals(cameraId, mTorchCameraId) || mTorchCameraId == null) {
                mTorchCameraId = cameraId;
                mTorchEnabled = enabled;
                updateFlashlight();
                publish();
            }
        }
    };

    void setActive(boolean active) {
        if (mActive == active) return;
        mActive = active;
        if (active) {
            mGeneration++;
            IntentFilter filter = new IntentFilter(Intent.ACTION_TIME_TICK);
            filter.addAction(Intent.ACTION_TIME_CHANGED);
            filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            filter.addAction(Intent.ACTION_LOCALE_CHANGED);
            filter.addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED);
            mContext.registerReceiver(mReceiver, filter, Context.RECEIVER_EXPORTED);
            mReceiverRegistered = true;

            connectSession();

            if (SmartspaceEvent.FLASHLIGHT.isEnabled(mContext) && mCameraManager != null) {
                try {
                    mCameraManager.registerTorchCallback(mTorchCallback, mHandler);
                    mTorchRegistered = true;
                } catch (RuntimeException e) {
                    Log.w(TAG, "Cannot register torch callback", e);
                }
            }
            if (SmartspaceEvent.CALENDAR.isEnabled(mContext) && hasCalendarPermission()) {
                try {
                    mContext.getContentResolver().registerContentObserver(
                            CalendarContract.CONTENT_URI, true, mCalendarObserver);
                    mObserverRegistered = true;
                    scheduleCalendarQuery();
                } catch (RuntimeException e) {
                    Log.w(TAG, "Cannot observe calendar", e);
                }
            }
            if (SmartspaceEvent.BLUETOOTH.isEnabled(mContext)) {
                mBluetooth = new SmartspaceBluetoothController(mContext, cards -> {
                    mBluetoothCards = cards;
                    publish();
                });
                mBluetooth.start();
            }
            if (SmartspaceEvent.TIMERS.isEnabled(mContext)) {
                mClock = new SmartspaceClockController(mContext, cards -> {
                    mClockCards = cards;
                    publish();
                });
                mClock.start();
            }
            if (SmartspaceEvent.MUSIC.isEnabled(mContext)) {
                mMusic = new SmartspaceMusicController(mContext, card -> {
                    if (card == null) mLocal.remove(SmartspaceEvent.MUSIC);
                    else mLocal.put(SmartspaceEvent.MUSIC, card);
                    publish();
                });
                mMusic.start();
            }
            if (SmartspaceEvent.WEATHER.isEnabled(mContext)) {
                startSeraphixWeather();
            }
            updateAlarm();
            updateFlashlight();
            publish();
        } else {
            mGeneration++;
            if (mCalendarQuery != null) {
                mCalendarQuery.cancel();
                mCalendarQuery = null;
            }
            mHandler.removeCallbacksAndMessages(null);
            if (mReceiverRegistered) mContext.unregisterReceiver(mReceiver);
            mReceiverRegistered = false;
            if (mObserverRegistered) mContext.getContentResolver().unregisterContentObserver(mCalendarObserver);
            mObserverRegistered = false;
            if (mTorchRegistered && mCameraManager != null) {
                try {
                    mCameraManager.unregisterTorchCallback(mTorchCallback);
                } catch (RuntimeException ignored) { }
            }
            mTorchRegistered = false;
            mTorchEnabled = false;
            if (mBluetooth != null) mBluetooth.stop();
            mBluetooth = null;
            mBluetoothCards = List.of();
            if (mClock != null) mClock.stop();
            mClock = null;
            mClockCards = List.of();
            if (mMusic != null) mMusic.stop();
            mMusic = null;
            stopSeraphixWeather();
            disconnectSession();
            mTargets.clear();
            mLocal.clear();
        }
    }

    private void startSeraphixWeather() {
        try {
            if (mSeraphix == null) {
                mSeraphix = new SeraphixDataProvider(
                        mContext, SERAPHIX_HOST_ID, LauncherPrefs.SERAPHIX_HOLDER_ID.get(mContext));
                mSeraphix.setOnDataUpdated(card -> {
                    if (!mActive) return;
                    String text = card.getText();
                    Bitmap image = card.getImage();
                    int bmpGen = image == null ? 0 : image.getGenerationId();
                    if (TextUtils.equals(text, mWeatherText) && bmpGen == mWeatherBmpGen) {
                        return;
                    }
                    mWeatherText = text;
                    mWeatherBmpGen = bmpGen;
                    if (TextUtils.isEmpty(text)) {
                        mLocal.remove(SmartspaceEvent.WEATHER);
                    } else {
                        Icon icon = image == null ? null : Icon.createWithBitmap(image);
                        mLocal.put(SmartspaceEvent.WEATHER,
                                new SmartspaceCard("local_weather", SmartspaceEvent.WEATHER,
                                        text, null, icon, SmartspaceCard.weatherAction(mContext),
                                        System.currentTimeMillis() + DateUtils.HOUR_IN_MILLIS));
                    }
                    publish();
                });
            }
            mSeraphix.bind(id -> LauncherPrefs.get(mContext).put(LauncherPrefs.SERAPHIX_HOLDER_ID, id));
            if (!mSeraphix.isBound()) {
                stopSeraphixWeather();
            } else {
                mSeraphix.resumeListening();
            }
        } catch (Throwable t) {
            Log.w(TAG, "Seraphix weather bind unavailable", t);
            stopSeraphixWeather();
        }
    }

    private void stopSeraphixWeather() {
        try {
            if (mSeraphix != null) {
                mSeraphix.setOnDataUpdated(null);
                mSeraphix.unbind();
            }
        } catch (Throwable ignored) { }
        mSeraphix = null;
        mWeatherText = null;
        mWeatherBmpGen = 0;
    }

    private void connectSession() {
        boolean enabled = false;
        for (SmartspaceEvent event : SmartspaceEvent.values()) enabled |= event.isEnabled(mContext);
        if (!enabled) return;

        SmartspaceManager manager = mContext.getSystemService(SmartspaceManager.class);
        if (manager == null) return;
        try {
            SmartspaceSession session = manager.createSmartspaceSession(
                    new SmartspaceConfig.Builder(mContext, "home")
                            .setSmartspaceTargetCount(20).build());
            mSession = session;
            mSessionListener = targets -> {
                if (!mActive || mSession != session) return;
                mTargets.clear();
                mTargets.addAll(targets);
                publish();
            };
            session.addOnTargetsAvailableListener(MAIN_EXECUTOR, mSessionListener);
            session.notifySmartspaceEvent(new SmartspaceTargetEvent.Builder(
                    SmartspaceTargetEvent.EVENT_UI_SURFACE_SHOWN).build());
            session.requestSmartspaceUpdate();
        } catch (RuntimeException e) {
            Log.w(TAG, "System Smartspace provider is unavailable; using local events", e);
            disconnectSession();
        }
    }

    private void disconnectSession() {
        SmartspaceSession session = mSession;
        mSession = null;
        if (session == null) return;
        try {
            if (mSessionListener != null) {
                session.removeOnTargetsAvailableListener(mSessionListener);
            }
            session.notifySmartspaceEvent(new SmartspaceTargetEvent.Builder(
                    SmartspaceTargetEvent.EVENT_UI_SURFACE_HIDDEN).build());
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot notify Smartspace service", e);
        } finally {
            mSessionListener = null;
            try {
                session.close();
            } catch (RuntimeException e) {
                Log.w(TAG, "Cannot close Smartspace session", e);
            }
        }
    }

    void notifyEvent(SmartspaceCard card, int type) {
        if (mSession == null || card == null || card.target == null) return;
        try {
            SmartspaceTargetEvent.Builder event = new SmartspaceTargetEvent.Builder(type)
                    .setSmartspaceTarget(card.target);
            if (card.actionId != null) event.setSmartspaceActionId(card.actionId);
            mSession.notifySmartspaceEvent(event.build());
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot send Smartspace event", e);
        }
    }

    private void publish() {
        if (!mActive) return;
        long now = System.currentTimeMillis();
        long nextUpdate = Long.MAX_VALUE;
        List<SmartspaceCard> cards = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        SmartspaceCard localWeather = mLocal.get(SmartspaceEvent.WEATHER);
        boolean hasRemoteWeather = false;
        boolean hasRemoteWeatherIcon = false;
        boolean hasRemoteFlashlight = false;
        boolean hasRemoteAlarm = false;
        boolean hasRemoteCalendar = false;
        boolean hasRemoteMusic = false;
        for (SmartspaceTarget target : mTargets) {
            try {
                SmartspaceCard card = SmartspaceCard.fromTarget(mContext, target);
                if (card != null && ids.add(card.id)) {
                    cards.add(card);
                    if (card.event == SmartspaceEvent.WEATHER) {
                        hasRemoteWeather = true;
                        if (card.icon != null) hasRemoteWeatherIcon = true;
                    } else if (card.event == SmartspaceEvent.FLASHLIGHT) hasRemoteFlashlight = true;
                    else if (card.event == SmartspaceEvent.ALARMS) hasRemoteAlarm = true;
                    else if (card.event == SmartspaceEvent.CALENDAR) hasRemoteCalendar = true;
                    else if (card.event == SmartspaceEvent.MUSIC) hasRemoteMusic = true;
                }
                if (target.getCreationTimeMillis() > now) {
                    nextUpdate = Math.min(nextUpdate, target.getCreationTimeMillis());
                }
                if (target.getExpiryTimeMillis() > now) {
                    nextUpdate = Math.min(nextUpdate, target.getExpiryTimeMillis());
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "Cannot read Smartspace target", e);
            }
        }
        // The system Smartspace target often carries the weather text but no icon.
        // Reuse the icon extracted from GSA's own widget instead of dropping the local
        // weather card entirely.
        if (hasRemoteWeather && !hasRemoteWeatherIcon && localWeather != null
                && localWeather.icon != null) {
            for (int i = 0; i < cards.size(); i++) {
                SmartspaceCard card = cards.get(i);
                if (card.event == SmartspaceEvent.WEATHER && card.icon == null) {
                    cards.set(i, card.withIcon(localWeather.icon));
                }
            }
        }
        for (SmartspaceCard card : mBluetoothCards) {
            if (SmartspaceEvent.BLUETOOTH.isEnabled(mContext) && ids.add(card.id)) {
                cards.add(card);
            }
        }
        for (SmartspaceCard card : mClockCards) {
            if (SmartspaceEvent.TIMERS.isEnabled(mContext) && ids.add(card.id)) {
                cards.add(card);
            }
        }
        for (SmartspaceEvent event : LOCAL_ORDER) {
            if (!event.isEnabled(mContext)) continue;
            if ((event == SmartspaceEvent.WEATHER && hasRemoteWeather)
                    || (event == SmartspaceEvent.FLASHLIGHT && hasRemoteFlashlight)
                    || (event == SmartspaceEvent.ALARMS && hasRemoteAlarm)
                    || (event == SmartspaceEvent.CALENDAR && hasRemoteCalendar)
                    || (event == SmartspaceEvent.MUSIC && hasRemoteMusic)) {
                continue;
            }
            SmartspaceCard card = mLocal.get(event);
            if (card != null && (card.expiresAt <= 0 || card.expiresAt > now) && ids.add(card.id)) {
                cards.add(card);
                if (card.expiresAt > now) nextUpdate = Math.min(nextUpdate, card.expiresAt);
            }
        }
        mListener.accept(cards);
        mHandler.removeCallbacks(mPublish);
        if (nextUpdate != Long.MAX_VALUE) {
            mHandler.postDelayed(mPublish, Math.max(1, nextUpdate - now));
        }
    }

    private void updateAlarm() {
        if (!SmartspaceEvent.ALARMS.isEnabled(mContext)) {
            mLocal.remove(SmartspaceEvent.ALARMS);
            return;
        }
        AlarmManager manager = mContext.getSystemService(AlarmManager.class);
        AlarmManager.AlarmClockInfo alarm = manager == null ? null : manager.getNextAlarmClock();
        long now = System.currentTimeMillis();
        if (alarm != null && alarm.getTriggerTime() > now
                && alarm.getTriggerTime() <= now + 12 * DateUtils.HOUR_IN_MILLIS) {
            String time = DateFormat.getTimeFormat(mContext).format(new Date(alarm.getTriggerTime()));
            mLocal.put(SmartspaceEvent.ALARMS,
                    new SmartspaceCard("local_alarm_" + alarm.getTriggerTime(),
                            SmartspaceEvent.ALARMS,
                            mContext.getText(R.string.smartspace_next_alarm), time, null,
                            SmartspaceCard.action(new Intent(AlarmClock.ACTION_SHOW_ALARMS),
                                    alarm.getShowIntent()), alarm.getTriggerTime()));
        } else {
            mLocal.remove(SmartspaceEvent.ALARMS);
        }
    }

    private void updateFlashlight() {
        if (!SmartspaceEvent.FLASHLIGHT.isEnabled(mContext) || !mTorchEnabled) {
            mLocal.remove(SmartspaceEvent.FLASHLIGHT);
            return;
        }
        mLocal.put(SmartspaceEvent.FLASHLIGHT,
                new SmartspaceCard("local_flashlight", SmartspaceEvent.FLASHLIGHT,
                        mContext.getText(R.string.smartspace_flashlight_on),
                        mContext.getText(R.string.smartspace_flashlight_summary),
                        Icon.createWithResource(mContext, R.drawable.ic_smartspace_flashlight),
                        view -> turnOffFlashlight(), 0));
    }

    private void turnOffFlashlight() {
        if (mCameraManager == null) return;
        try {
            String id = mTorchCameraId;
            if (id == null) {
                for (String candidate : mCameraManager.getCameraIdList()) {
                    CameraCharacteristics c = mCameraManager.getCameraCharacteristics(candidate);
                    Boolean flash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                    if (Boolean.TRUE.equals(flash) && facing != null
                            && facing == CameraCharacteristics.LENS_FACING_BACK) {
                        id = candidate;
                        break;
                    }
                }
            }
            if (id != null) {
                mCameraManager.setTorchMode(id, false);
                return;
            }
        } catch (CameraAccessException | RuntimeException e) {
            Log.w(TAG, "Cannot turn off flashlight", e);
        }
        Toast.makeText(mContext, R.string.smartspace_flashlight_error, Toast.LENGTH_SHORT).show();
    }

    private boolean hasCalendarPermission() {
        return mContext.checkSelfPermission(Manifest.permission.READ_CALENDAR)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void scheduleCalendarQuery() {
        if (!SmartspaceEvent.CALENDAR.isEnabled(mContext)) return;
        mHandler.removeCallbacks(mQueryCalendar);
        mHandler.postDelayed(mQueryCalendar, 150);
    }

    private void queryCalendar() {
        if (!mActive) return;
        if (!hasCalendarPermission()) {
            mLocal.remove(SmartspaceEvent.CALENDAR);
            publish();
            return;
        }
        if (mCalendarQuery != null) mCalendarQuery.cancel();
        CancellationSignal cancellation = new CancellationSignal();
        mCalendarQuery = cancellation;
        int generation = mGeneration;
        UI_HELPER_EXECUTOR.execute(() -> {
            SmartspaceCard card = readCalendar(cancellation);
            mHandler.post(() -> {
                if (!mActive || generation != mGeneration || cancellation.isCanceled()) return;
                mCalendarQuery = null;
                if (card == null) mLocal.remove(SmartspaceEvent.CALENDAR);
                else mLocal.put(SmartspaceEvent.CALENDAR, card);
                publish();
            });
        });
    }

    private SmartspaceCard readCalendar(CancellationSignal cancellation) {
        long now = System.currentTimeMillis();
        Uri.Builder uri = CalendarContract.Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(uri, now);
        ContentUris.appendId(uri, now + EVENT_WINDOW);
        String[] projection = {CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN, CalendarContract.Instances.END};
        String selection = CalendarContract.Instances.VISIBLE + "=1 AND "
                + CalendarContract.Instances.ALL_DAY + "=0 AND "
                + CalendarContract.Instances.SELF_ATTENDEE_STATUS + "!="
                + CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED + " AND "
                + CalendarContract.Instances.STATUS + "!=" + CalendarContract.Events.STATUS_CANCELED;
        try (Cursor cursor = mContext.getContentResolver().query(uri.build(), projection,
                selection, null, CalendarContract.Instances.BEGIN + " ASC", cancellation)) {
            if (cursor == null) return null;
            while (cursor.moveToNext()) {
                long end = cursor.getLong(3);
                if (end <= now) continue;
                long id = cursor.getLong(0);
                String title = cursor.getString(1);
                CharSequence time = DateUtils.getRelativeTimeSpanString(cursor.getLong(2), now,
                        DateUtils.MINUTE_IN_MILLIS);
                Intent intent = new Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(
                        CalendarContract.Events.CONTENT_URI, id));
                return new SmartspaceCard("local_calendar_" + id + "_" + cursor.getLong(2),
                        SmartspaceEvent.CALENDAR,
                        TextUtils.isEmpty(title) ? mContext.getText(R.string.smartspace_event_untitled)
                                : title, time, null, SmartspaceCard.action(intent, null), end);
            }
        } catch (RuntimeException e) {
            if (!cancellation.isCanceled()) Log.w(TAG, "Cannot read calendar", e);
        }
        return null;
    }
}
