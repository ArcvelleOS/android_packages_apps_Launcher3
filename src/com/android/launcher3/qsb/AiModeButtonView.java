/*
 * Copyright (C) 2026 The Android Open Source Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.qsb;

import android.content.Context;
import android.content.Intent;
import android.speech.RecognizerIntent;
import android.util.AttributeSet;
import android.widget.ImageView;

import com.android.launcher3.Launcher;
import com.android.launcher3.Utilities;
import com.android.launcher3.views.ActivityContext;

/**
 * Launches assistant-like entry points from the hotseat QSB.
 */
public class AiModeButtonView extends ImageView {

    public AiModeButtonView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AiModeButtonView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setScaleType(ScaleType.CENTER);
        setOnClickListener(v -> launchAiEntry(context));
    }

    private void launchAiEntry(Context context) {
        if (Utilities.isAiMusicSearchEnabled(context)) {
            launchMusicSearch(context);
            return;
        }

        String searchPackage = QsbLayout.getSearchPackage(context);
        if (QsbLayout.launchFirstAvailable(context, searchPackage, true,
                new Intent("com.google.android.PIXEL_SEARCH")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                new Intent(Intent.ACTION_ASSIST)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                new Intent(QsbLayout.ACTION_VOICE_ASSIST)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                new Intent(Intent.ACTION_WEB_SEARCH)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) {
            return;
        }
        if (ActivityContext.lookupContextNoThrow(context) instanceof Launcher launcher) {
            launcher.startSearch("", false, null, true);
        }
    }

    private void launchMusicSearch(Context context) {
        String searchPackage = QsbLayout.getSearchPackage(context);
        if (QsbLayout.launchFirstAvailable(context, searchPackage, true,
                new Intent("com.google.android.googlequicksearchbox.MUSIC_SEARCH")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK),
                new Intent(RecognizerIntent.ACTION_WEB_SEARCH)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                new Intent(Intent.ACTION_WEB_SEARCH)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) {
            return;
        }
        if (ActivityContext.lookupContextNoThrow(context) instanceof Launcher launcher) {
            launcher.startSearch("", false, null, true);
        }
    }
}
