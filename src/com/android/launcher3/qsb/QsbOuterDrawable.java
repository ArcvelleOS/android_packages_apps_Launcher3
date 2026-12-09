/*
 * SPDX-FileCopyrightText: DerpFest AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.qsb;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.graphics.ThemeManager;
import com.android.launcher3.util.Themes;

public class QsbOuterDrawable extends Drawable {
    private final Paint mPaint;
    private final RectF mRect;
    private final Context mContext;
    private int mOpacity = 70;
    private int mFillColor;
    private boolean mFrosted;

    public QsbOuterDrawable(Context context) {
        mContext = context;
        mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        mRect = new RectF();
        mFillColor = getSearchBarFillColor(context);
        updateOpacity();
    }

    /** Updates outer ring opacity and search bar fill color from current preferences/theme. */
    public void updateTheme() {
        mOpacity = Utilities.getQsbOuterOpacity(mContext);
        mFillColor = getSearchBarFillColor(mContext);
        invalidateSelf();
    }

    public void updateOpacity() {
        updateTheme();
    }

    /** Returns the search bar pill fill color, matching themed app icon backgrounds when enabled. */
    public static int getSearchBarFillColor(Context context) {
        ThemeManager themeManager = ThemeManager.INSTANCE.get(context);
        if (themeManager != null && themeManager.isIconThemeEnabled()) {
            if (LauncherPrefs.get(context).get(LauncherPrefs.NOTHING_STYLE_ICONS)) {
                boolean night = (context.getResources().getConfiguration().uiMode
                        & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
                return context.getColor(night
                        ? android.R.color.system_neutral1_900
                        : android.R.color.system_neutral1_50);
            }
            return resolveThemedIconBg(context);
        }
        return context.getColor(R.color.materialColorSurfaceBright);
    }

    private static int resolveThemedIconBg(Context context) {
        android.content.res.Resources res = context.getResources();
        int id = res.getIdentifier("customColorThemeApp", "color", context.getPackageName());
        if (id == 0) {
            id = res.getIdentifier("customColorThemeApp", "color", "android");
        }
        if (id != 0) {
            return context.getColor(id);
        }
        id = res.getIdentifier("customColorSurfaceEffect0", "color", context.getPackageName());
        return context.getColor(id != 0 ? id : R.color.materialColorSurfaceBright);
    }

    /**
     * Hides the outer ring when the QSB shares the hotseat dock background while keeping the
     * solid inner search box styling intact.
     */
    public void setFrosted(boolean frosted, int opacity) {
        if (mFrosted != frosted) {
            mFrosted = frosted;
            invalidateSelf();
        }
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;

        // Get the themed color for outer shape
        int themedColor = Themes.getAttrColor(mContext, R.attr.folderBackgroundColor);

        float radius = mContext.getResources().getDimensionPixelSize(
                R.dimen.qsb_widget_height);
        if (!mFrosted) {
            // Apply opacity to outer shape only
            int alpha = (int) (mOpacity * 255 / 100);
            int outerColorWithAlpha = (themedColor & 0x00FFFFFF) | (alpha << 24);

            mPaint.setColor(outerColorWithAlpha);

            // Draw outer shape
            mRect.set(bounds);
            canvas.drawRoundRect(mRect, radius, radius, mPaint);
        }

        // Match bg_google_qsb_outer insets for inner search box
        int padding = mContext.getResources().getDimensionPixelSize(R.dimen.qsb_icon_padding);
        int rightPadding = mContext.getResources().getDimensionPixelSize(R.dimen.qsb_inner_inset_end);

        Rect innerBounds = new Rect(
                bounds.left + padding,
                bounds.top + padding,
                bounds.right - rightPadding,
                bounds.bottom - padding
        );

        mPaint.setColor(mFillColor);

        RectF innerRect = new RectF(innerBounds);
        canvas.drawRoundRect(innerRect, radius, radius, mPaint);
    }

    @Override
    public void setAlpha(int alpha) {
        // Not used
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        // Not used
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
