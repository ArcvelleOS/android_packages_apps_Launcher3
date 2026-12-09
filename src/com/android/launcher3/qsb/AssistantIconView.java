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
import android.content.Context;
import android.content.Intent;
import android.speech.RecognizerIntent;
import android.util.AttributeSet;
import android.widget.ImageView;

import com.android.launcher3.Launcher;
import com.android.launcher3.views.ActivityContext;

/**
 * Launches voice search from the hotseat QSB.
 */
public class AssistantIconView extends ImageView {

    public AssistantIconView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AssistantIconView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setScaleType(ScaleType.CENTER);
        setOnClickListener(v -> launchVoiceSearch(context));
    }

    private void launchVoiceSearch(Context context) {
        String searchPackage = QsbLayout.getSearchPackage(context);
        // Prefer standard voice-search / assistant actions; ACTION_VOICE_COMMAND routes to GSA's
        // Bluetooth hands-free activity and fails when no BT headset is connected.
        if (QsbLayout.launchFirstAvailable(context, searchPackage, true,
                new Intent(RecognizerIntent.ACTION_WEB_SEARCH)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                new Intent(QsbLayout.ACTION_VOICE_ASSIST)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                new Intent(Intent.ACTION_ASSIST)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) {
            return;
        }
        SearchManager manager = context.getSystemService(SearchManager.class);
        if (manager != null && manager.getGlobalSearchActivity() != null
                && ActivityContext.lookupContextNoThrow(context) instanceof Launcher launcher) {
            launcher.startSearch("", false, null, true);
            return;
        }
        QsbLayout.launchFirstAvailable(context, searchPackage, true,
                new Intent(Intent.ACTION_WEB_SEARCH).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
