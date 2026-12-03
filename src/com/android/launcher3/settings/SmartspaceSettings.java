package com.android.launcher3.settings;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;
import androidx.preference.SwitchPreferenceCompat;

import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;
import com.android.launcher3.smartspace.SmartspaceEvent;

/** At a Glance provider-event filters within Home Settings. */
final class SmartspaceSettings implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final int REQ_CALENDAR = 1001;
    private static final int REQ_BLUETOOTH = 1002;
    private final PreferenceFragmentCompat mFragment;
    private final PreferenceGroup mEvents;

    SmartspaceSettings(PreferenceFragmentCompat fragment) {
        mFragment = fragment;
        mEvents = fragment.findPreference("smartspace_events");
        if (mEvents == null) return;
        Preference info = new Preference(context());
        info.setKey("smartspace_events_info");
        info.setSummary(R.string.smartspace_events_summary);
        info.setSelectable(false);
        info.setIconSpaceReserved(false);
        info.setOrder(-1);
        mEvents.addPreference(info);
        for (SmartspaceEvent event : SmartspaceEvent.values()) {
            SwitchPreferenceCompat preference = new SwitchPreferenceCompat(context());
            preference.setKey(event.preference.getSharedPrefKey());
            preference.setTitle(event.title);
            preference.setDefaultValue(true);
            preference.setPersistent(true);
            preference.setIconSpaceReserved(false);
            preference.setOrder(event.ordinal());
            if (event == SmartspaceEvent.CALENDAR) {
                preference.setOnPreferenceChangeListener((p, newVal) -> {
                    if (Boolean.TRUE.equals(newVal) && !hasPermission(Manifest.permission.READ_CALENDAR)) {
                        mFragment.requestPermissions(
                                new String[] {Manifest.permission.READ_CALENDAR}, REQ_CALENDAR);
                    }
                    return true;
                });
            } else if (event == SmartspaceEvent.BLUETOOTH) {
                preference.setOnPreferenceChangeListener((p, newVal) -> {
                    if (Boolean.TRUE.equals(newVal)
                            && !hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
                        mFragment.requestPermissions(
                                new String[] {Manifest.permission.BLUETOOTH_CONNECT}, REQ_BLUETOOTH);
                    }
                    return true;
                });
            }
            mEvents.addPreference(preference);
        }
        refresh();
    }

    private boolean hasPermission(String permission) {
        return context().checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private Context context() {
        return mFragment.getPreferenceManager().getContext();
    }

    void refresh() {
        if (mEvents == null) return;
        boolean enabled = LauncherPrefs.SHOW_SMARTSPACE.get(context());
        mEvents.setEnabled(enabled);
        mEvents.setSummary(enabled
                ? R.string.smartspace_events_summary : R.string.smartspace_events_disabled_summary);
    }

    void start() {
        LauncherPrefs.getPrefs(context()).registerOnSharedPreferenceChangeListener(this);
        refresh();
    }

    void stop() {
        LauncherPrefs.getPrefs(context()).unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (key == null || LauncherPrefs.SHOW_SMARTSPACE.getSharedPrefKey().equals(key)) refresh();
    }
}
