package com.android.launcher3.smartspace;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.os.UserManager;
import android.view.ContextThemeWrapper;
import android.widget.FrameLayout;

import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.LauncherState;
import com.android.launcher3.R;
import com.android.launcher3.statemanager.StateManager.StateListener;

/** Smartspace hosted by A17's non-persistent workspace model item. */
public class AtAGlanceView extends FrameLayout implements
        SharedPreferences.OnSharedPreferenceChangeListener, StateListener<LauncherState> {
    private final Launcher mLauncher;
    private SmartspaceView mSmartspace;
    private boolean mBlackForeground;
    private boolean mResumed;
    private boolean mVisible;
    private boolean mNormalState;

    public AtAGlanceView(Launcher launcher) {
        super(launcher);
        mLauncher = launcher;
        rebuildView();
    }

    private void rebuildView() {
        boolean black = LauncherPrefs.AT_A_GLANCE_BLACK.get(getContext());
        if (mSmartspace != null && black == mBlackForeground) return;
        if (mSmartspace != null) {
            mSmartspace.setActive(false);
            removeView(mSmartspace);
        }
        mBlackForeground = black;
        Context themed = black
                ? new ContextThemeWrapper(mLauncher, R.style.AtAGlanceBlack)
                : mLauncher;
        mSmartspace = new SmartspaceView(themed);
        addView(mSmartspace, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        updateListening();
    }

    private final BroadcastReceiver mScreenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateListening();
        }
    };

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mResumed = mLauncher.hasBeenResumed();
        mNormalState = mLauncher.isInState(LauncherState.NORMAL)
                && !mLauncher.getStateManager().isInTransition();
        LauncherPrefs.getPrefs(getContext()).registerOnSharedPreferenceChangeListener(this);
        mLauncher.getStateManager().addStateListener(this);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        getContext().registerReceiver(mScreenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        updateListening();
    }

    @Override
    protected void onDetachedFromWindow() {
        LauncherPrefs.getPrefs(getContext()).unregisterOnSharedPreferenceChangeListener(this);
        mLauncher.getStateManager().removeStateListener(this);
        getContext().unregisterReceiver(mScreenReceiver);
        if (mSmartspace != null) mSmartspace.setActive(false);
        super.onDetachedFromWindow();
    }

    @Override
    public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        mVisible = visible;
        if (mSmartspace != null) updateListening();
    }

    @Override
    public void onStateTransitionStart(LauncherState state) {
        mNormalState = false;
        updateListening();
    }

    @Override
    public void onStateTransitionComplete(LauncherState state) {
        mNormalState = state == LauncherState.NORMAL;
        updateListening();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (key == null || LauncherPrefs.AT_A_GLANCE_BLACK.getSharedPrefKey().equals(key)) {
            rebuildView();
        }
        if (key == null || LauncherPrefs.SHOW_SMARTSPACE.getSharedPrefKey().equals(key)) {
            updateListening();
        }
        if (key == null || key.startsWith("pref_smartspace_")) {
            if (mSmartspace != null) mSmartspace.refreshSettings();
        }
    }

    public void setResumed(boolean resumed) {
        mResumed = resumed;
        updateListening();
    }

    private void updateListening() {
        if (mSmartspace == null) return;
        PowerManager power = getContext().getSystemService(PowerManager.class);
        UserManager users = getContext().getSystemService(UserManager.class);
        mSmartspace.setActive(isAttachedToWindow() && mVisible && mResumed && mNormalState
                && power != null && power.isInteractive() && users != null && users.isUserUnlocked()
                && LauncherPrefs.SHOW_SMARTSPACE.get(getContext()));
    }
}
