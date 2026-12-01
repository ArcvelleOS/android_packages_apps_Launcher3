/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3.qsb;

import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;
import com.android.launcher3.Reorderable;
import com.android.launcher3.Utilities;
import com.android.launcher3.graphics.ThemeManager;
import com.android.launcher3.util.HorizontalInsettableView;
import com.android.launcher3.util.MultiTranslateDelegate;

/**
 * Bottom hotseat QSB styled close to Pixel Launcher.
 */
public class QsbLayout extends FrameLayout implements Reorderable, HorizontalInsettableView,
        SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String LENS_URI = "google://lens";

    private final MultiTranslateDelegate mTranslateDelegate = new MultiTranslateDelegate(this);
    private final ThemeManager.ThemeChangeListener mThemeChangeListener = () -> {
        updateIcons();
        refreshOuterBackground();
    };
    private float mScaleForReorderBounce = 1f;
    private float mHorizontalInsets = 0f;
    private ThemeManager mThemeManager;

    private ImageView mGIcon;
    private ImageView mMicIcon;
    private ImageButton mLensIcon;
    private ImageView mAiModeButton;

    public QsbLayout(Context context) {
        this(context, null);
    }

    public QsbLayout(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public QsbLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();

        mThemeManager = ThemeManager.INSTANCE.get(getContext());
        mGIcon = findViewById(R.id.g_icon);
        mMicIcon = findViewById(R.id.mic_icon);
        mLensIcon = findViewById(R.id.lens_icon);
        mAiModeButton = findViewById(R.id.ai_mode_button);

        setOnClickListener(v -> launchSearch());

        if (mLensIcon != null) {
            Intent lensIntent = getLensIntent(getContext());
            mLensIcon.setVisibility(lensIntent != null ? VISIBLE : GONE);
            if (lensIntent != null) {
                mLensIcon.setOnClickListener(v -> launchSafely(lensIntent));
            }
        }
        setBackground(new QsbOuterDrawable(getContext()));
        updateAiButtonBackground();
        updateIcons();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mThemeManager != null) {
            mThemeManager.addChangeListener(mThemeChangeListener);
        }
        LauncherPrefs.getPrefs(getContext()).registerOnSharedPreferenceChangeListener(this);
        updateIcons();
        refreshOuterBackground();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mThemeManager != null) {
            mThemeManager.removeChangeListener(mThemeChangeListener);
        }
        LauncherPrefs.getPrefs(getContext()).unregisterOnSharedPreferenceChangeListener(this);
        super.onDetachedFromWindow();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (LauncherPrefs.DOCK_AI_MUSIC_SEARCH.getSharedPrefKey().equals(key)) {
            updateIcons();
        } else if (LauncherPrefs.QSB_OUTER_OPACITY.getSharedPrefKey().equals(key)) {
            refreshOuterBackground();
        }
    }

    /** Draws the search box as frosted glass at the given opacity, without the outer ring. */
    public void setFrosted(boolean frosted, int opacity) {
        if (getBackground() instanceof QsbOuterDrawable outer) {
            outer.setFrosted(frosted, opacity);
        }
        updateAiButtonBackground();
    }

    private void refreshOuterBackground() {
        if (getBackground() instanceof QsbOuterDrawable outer) {
            outer.updateOpacity();
        }
        updateAiButtonBackground();
    }

    private void updateAiButtonBackground() {
        if (mAiModeButton == null
                || !(mAiModeButton.getBackground() instanceof RippleDrawable ripple)) {
            return;
        }
        ripple.mutate();
        if (!(ripple.findDrawableByLayerId(android.R.id.background)
                instanceof GradientDrawable bg)) {
            return;
        }
        bg.setStroke(0, Color.TRANSPARENT);
        bg.setColor(getContext().getColor(R.color.materialColorSurfaceBright));
    }

    private void updateIcons() {
        boolean themedIconsEnabled = mThemeManager != null && mThemeManager.isIconThemeEnabled();
        if (mGIcon != null) {
            mGIcon.setImageResource(themedIconsEnabled
                    ? R.drawable.ic_super_g_themed
                    : R.drawable.ic_super_g_color);
        }
        if (mMicIcon != null) {
            mMicIcon.setImageResource(themedIconsEnabled
                    ? R.drawable.ic_mic_themed
                    : R.drawable.ic_mic_color);
        }
        if (mLensIcon != null) {
            mLensIcon.setImageResource(themedIconsEnabled
                    ? R.drawable.ic_lens_themed
                    : R.drawable.ic_lens_color);
        }
        if (mAiModeButton != null) {
            boolean isMusicSearch = Utilities.isAiMusicSearchEnabled(getContext());
            if (themedIconsEnabled) {
                mAiModeButton.setImageResource(isMusicSearch
                        ? R.drawable.ic_music_themed
                        : R.drawable.ic_ai_mode_themed);
            } else {
                mAiModeButton.setImageResource(isMusicSearch
                        ? R.drawable.ic_music_color
                        : R.drawable.ic_ai_mode_color);
            }
        }
    }

    private void launchSearch() {
        SearchManager manager = getContext().getSystemService(SearchManager.class);
        if (manager != null && manager.getGlobalSearchActivity() != null) {
            Launcher.getLauncher(getContext()).startSearch("", false, null, true);
        } else {
            launchSafely(new Intent(Intent.ACTION_WEB_SEARCH)
                    .setPackage(Utilities.GSA_PACKAGE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    private void launchSafely(Intent intent) {
        try {
            getContext().startActivity(intent);
            return;
        } catch (ActivityNotFoundException | SecurityException ignored) {
        }
        // Fallback: try ACTION_WEB_SEARCH
        try {
            Intent search = new Intent(Intent.ACTION_WEB_SEARCH)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(search);
            return;
        } catch (ActivityNotFoundException | SecurityException ignored) {
        }
        // Last fallback: open Google app
        try {
            Intent launch = getContext().getPackageManager()
                    .getLaunchIntentForPackage(Utilities.GSA_PACKAGE);
            if (launch != null) {
                getContext().startActivity(launch);
                return;
            }
        } catch (ActivityNotFoundException | SecurityException ignored) {
        }
        Launcher.getLauncher(getContext()).startSearch("", false, null, true);
    }

    @Nullable
    private static Intent getLensIntent(Context context) {
        // Primary: launch Lens activity directly by component. Lens only accepts direct launches
        // that present themselves as its home screen shortcut, and crashes otherwise.
        Intent intent = new Intent(Intent.ACTION_MAIN)
                .setComponent(new ComponentName(
                        Utilities.GSA_PACKAGE,
                        Utilities.LENS_ACTIVITY))
                .putExtra("LensHomescreenShortcut", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        if (intent.resolveActivity(context.getPackageManager()) != null) {
            return intent;
        }
        // Fallback: try google://lens URI
        Intent uriIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(LENS_URI))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .setPackage(Utilities.GSA_PACKAGE);
        if (uriIntent.resolveActivity(context.getPackageManager()) != null) {
            return uriIntent;
        }
        return null;
    }

    @Nullable
    public static String getSearchPackage(Context context) {
        if (Utilities.isGSAEnabled(context)) {
            return Utilities.GSA_PACKAGE;
        }
        return null;
    }

    @Override
    public MultiTranslateDelegate getTranslateDelegate() {
        return mTranslateDelegate;
    }

    @Override
    public void setReorderBounceScale(float scale) {
        mScaleForReorderBounce = scale;
        super.setScaleX(scale);
        super.setScaleY(scale);
    }

    @Override
    public float getReorderBounceScale() {
        return mScaleForReorderBounce;
    }

    @Override
    public void setHorizontalInsets(float insetPercentage) {
        mHorizontalInsets = insetPercentage;
        int insetPx = (int) (getWidth() * insetPercentage);
        setPadding(insetPx, getPaddingTop(), insetPx, getPaddingBottom());
    }

    @Override
    public float getHorizontalInsets() {
        return mHorizontalInsets;
    }
}
