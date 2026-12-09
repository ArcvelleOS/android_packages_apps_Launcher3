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

import android.app.Activity;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.util.AttributeSet;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherConstants;
import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;
import com.android.launcher3.Reorderable;
import com.android.launcher3.Utilities;
import com.android.launcher3.graphics.ThemeManager;
import com.android.launcher3.util.HorizontalInsettableView;
import com.android.launcher3.util.MultiTranslateDelegate;
import com.android.launcher3.views.ActivityContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Bottom hotseat QSB styled close to Pixel Launcher.
 */
public class QsbLayout extends FrameLayout implements Reorderable, HorizontalInsettableView,
        SharedPreferences.OnSharedPreferenceChangeListener {

    static final String ACTION_VOICE_ASSIST = "android.intent.action.VOICE_ASSIST";
    private static final String LENS_URI = "google://lens";
    private static final String LENS_STANDALONE_PACKAGE = "com.google.ar.lens";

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

        updateLensButton();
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
        updateLensButton();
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
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateIcons();
        refreshOuterBackground();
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
            outer.updateTheme();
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
        bg.setColor(QsbOuterDrawable.getSearchBarFillColor(getContext()));
    }

    private void updateIcons() {
        boolean themedIconsEnabled = mThemeManager != null && mThemeManager.isIconThemeEnabled();
        boolean useNothingTint = themedIconsEnabled
                && LauncherPrefs.get(getContext()).get(LauncherPrefs.NOTHING_STYLE_ICONS);
        Integer monoForeground = null;
        if (useNothingTint) {
            boolean night = (getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            monoForeground = getContext().getColor(night
                    ? android.R.color.system_neutral1_50
                    : android.R.color.system_neutral1_900);
        }
        if (mGIcon != null) {
            mGIcon.setImageResource(themedIconsEnabled
                    ? R.drawable.ic_super_g_themed
                    : R.drawable.ic_super_g_color);
            applyMonoTint(mGIcon, monoForeground);
        }
        if (mMicIcon != null) {
            mMicIcon.setImageResource(themedIconsEnabled
                    ? R.drawable.ic_mic_themed
                    : R.drawable.ic_mic_color);
            applyMonoTint(mMicIcon, monoForeground);
        }
        if (mLensIcon != null) {
            mLensIcon.setImageResource(themedIconsEnabled
                    ? R.drawable.ic_lens_themed
                    : R.drawable.ic_lens_color);
            applyMonoTint(mLensIcon, monoForeground);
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
            applyMonoTint(mAiModeButton, monoForeground);
        }
    }

    private static void applyMonoTint(ImageView icon, @Nullable Integer monoForeground) {
        if (monoForeground != null) {
            icon.setColorFilter(monoForeground, PorterDuff.Mode.SRC_IN);
        } else {
            icon.clearColorFilter();
        }
    }

    private void updateLensButton() {
        if (mLensIcon == null) {
            return;
        }
        boolean hasLens = !getResolvableLensIntents(getContext()).isEmpty();
        mLensIcon.setVisibility(hasLens ? VISIBLE : GONE);
        mLensIcon.setOnClickListener(hasLens ? v -> launchLens() : null);
    }

    private void launchLens() {
        Activity activity = ActivityContext.lookupContextNoThrow(getContext()) instanceof Activity a
                ? a
                : null;
        for (Intent intent : getResolvableLensIntents(getContext())) {
            try {
                if ((intent.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) == 0
                        && activity != null) {
                    // LensExportedActivity requires a non-empty calling package and result token.
                    activity.startActivityForResult(
                            intent, LauncherConstants.ActivityCodes.REQUEST_LENS);
                    return;
                }
                Intent launchIntent = new Intent(intent);
                if (activity == null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                }
                getContext().startActivity(launchIntent);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Try the next Lens entry point.
            }
        }
        launchSearch();
    }

    private void launchSearch() {
        SearchManager manager = getContext().getSystemService(SearchManager.class);
        if (manager != null && manager.getGlobalSearchActivity() != null) {
            Launcher.getLauncher(getContext()).startSearch("", false, null, true);
        } else {
            Intent search = new Intent(Intent.ACTION_WEB_SEARCH)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            String searchPackage = getSearchPackage(getContext());
            if (searchPackage != null) {
                search.setPackage(searchPackage);
            }
            launchSafely(search);
        }
    }

    private void launchSafely(Intent intent) {
        try {
            getContext().startActivity(intent);
            return;
        } catch (ActivityNotFoundException | SecurityException ignored) {
        }
        // Fallback: try generic ACTION_WEB_SEARCH for vanilla/microG search providers.
        if (launchFirstAvailable(getContext(), null, false,
                new Intent(Intent.ACTION_WEB_SEARCH).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                new Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) {
            return;
        }
        // Last fallback: open the configured search package directly if available.
        String searchPackage = getSearchPackage(getContext());
        if (searchPackage != null) {
            try {
                Intent launch = getContext().getPackageManager()
                        .getLaunchIntentForPackage(searchPackage);
                if (launch != null) {
                    getContext().startActivity(launch);
                    return;
                }
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
        if (ActivityContext.lookupContextNoThrow(getContext()) instanceof Launcher launcher) {
            launcher.startSearch("", false, null, true);
        }
    }

    static boolean launchFirstAvailable(
            Context context,
            @Nullable String preferredPackage,
            boolean allowUnscopedFallback,
            Intent... templates) {
        if (preferredPackage != null && tryLaunchTemplates(context, preferredPackage, templates)) {
            return true;
        }
        if (preferredPackage == null || allowUnscopedFallback) {
            return tryLaunchTemplates(context, null, templates);
        }
        return false;
    }

    private static boolean tryLaunchTemplates(
            Context context, @Nullable String targetPackage, Intent... templates) {
        PackageManager pm = context.getPackageManager();
        for (Intent template : templates) {
            Intent candidate = new Intent(template);
            if (targetPackage != null) {
                candidate.setPackage(targetPackage);
            }
            if (candidate.resolveActivity(pm) == null) {
                continue;
            }
            try {
                context.startActivity(candidate);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Try the next entry point.
            }
        }
        return false;
    }

    private static List<Intent> getResolvableLensIntents(Context context) {
        PackageManager pm = context.getPackageManager();
        List<Intent> resolved = new ArrayList<>();

        // Primary on GMS/microG with Google App: launch Lens component without NEW_TASK so
        // startActivityForResult preserves calling package for LensExportedActivity.
        Intent gsaLens = new Intent(Intent.ACTION_MAIN)
                .setComponent(new ComponentName(
                        Utilities.GSA_PACKAGE,
                        Utilities.LENS_ACTIVITY))
                .putExtra("LensHomescreenShortcut", true);
        if (gsaLens.resolveActivity(pm) != null) {
            resolved.add(gsaLens);
        }

        // Secondary: standalone Google Lens app if installed (works even without GSA).
        Intent standaloneLens = pm.getLaunchIntentForPackage(LENS_STANDALONE_PACKAGE);
        if (standaloneLens != null) {
            resolved.add(standaloneLens);
        }

        // Tertiary: google://lens URI on GSA (for Result) or any vanilla/microG handler.
        if (Utilities.isGSAEnabled(context)) {
            Intent gsaUri = new Intent(Intent.ACTION_VIEW, Uri.parse(LENS_URI))
                    .setPackage(Utilities.GSA_PACKAGE);
            if (gsaUri.resolveActivity(pm) != null) {
                resolved.add(gsaUri);
            }
        }
        Intent genericUri = new Intent(Intent.ACTION_VIEW, Uri.parse(LENS_URI))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (genericUri.resolveActivity(pm) != null) {
            resolved.add(genericUri);
        }

        return resolved;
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
