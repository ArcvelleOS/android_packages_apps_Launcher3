/*
 * Copyright (C) 2021 Chaldeaprjkt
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
package io.chaldeaprjkt.seraphixgoogle

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import io.chaldeaprjkt.seraphixgoogle.SeraphixCompanion.allChildren

class EphemeralWidgetHostViewGoogle(context: Context?) : AppWidgetHostView(context) {
    private var listener: DataProviderListener? = null
    private val providerResources: Resources? by lazy {
        try {
            context?.createPackageContext(SeraphixDataProvider.QSB_PACKAGE, 0)?.resources
        } catch (_: Exception) {
            null
        }
    }

    override fun updateAppWidget(remoteViews: RemoteViews?) {
        super.updateAppWidget(remoteViews)
        val weather = Card()
        val leaves = allChildren()

        // GSA reuses assistant_single_line for every At a Glance card. The weather
        // container is hidden when the current card is not weather, even though its
        // children can still hold the previous text.
        val weatherContent = findProviderView<View>("assistant_title_weather_content")
        if (weatherContent != null && weatherContent.visibility != View.VISIBLE) {
            listener?.onDataUpdated(weather)
            return
        }

        val weatherText = findProviderView<TextView>("assistant_title_weather_text")
        val tempTv = weatherText?.takeIf { !it.text.isNullOrEmpty() }
            ?: leaves.filterIsInstance<TextView>().firstOrNull { tv ->
                val t = tv.text.toString()
                t.contains("°") || t.contains("℃") || t.contains("℉")
            }
        if (tempTv == null) {
            listener?.onDataUpdated(weather)
            return
        }

        weather.text = tempTv.text.toString().trim()
        val weatherIcon = findProviderView<ImageView>("assistant_title_weather_icon")?.drawable
        weather.image = (weatherIcon?.takeUnless { it is ColorDrawable }
            ?: pickWeatherIconDrawable(leaves, tempTv))?.let(::drawableToBitmap)
        if (weather.image == null) {
            Log.d(SeraphixDataProvider.TAG,
                "Weather icon unavailable for \"${weather.text}\" (${leaves.size} widget views)")
        }
        listener?.onDataUpdated(weather)
    }

    private fun <T : View> findProviderView(name: String): T? {
        val resources = providerResources ?: return null
        val id = resources.getIdentifier(name, "id", SeraphixDataProvider.QSB_PACKAGE)
        if (id == 0) return null
        return findViewById(id)
    }

    private data class IconCandidate(
        val view: View,
        val drawable: Drawable,
        val name: String,
        val compound: Boolean,
    )

    /**
     * Picks the current condition icon from the Google Smartspace widget. GSA has shipped
     * the icon both as an ImageView drawable and as a compound drawable on the temperature
     * TextView, so look at both instead of assuming the first image is the weather icon.
     */
    private fun pickWeatherIconDrawable(leaves: List<View>, temperature: TextView?): Drawable? {
        // The temperature line owns the condition icon on most GSA versions.
        temperature?.let { tv ->
            val compounds = tv.compoundDrawablesRelative + tv.compoundDrawables
            compounds.firstOrNull { it != null && it !is ColorDrawable }?.let { return it }
        }

        val candidates = ArrayList<IconCandidate>()
        fun add(view: View, drawable: Drawable?, compound: Boolean) {
            if (drawable == null || drawable is ColorDrawable) return
            candidates += IconCandidate(view, drawable, iconName(view), compound)
        }

        for (leaf in leaves) {
            when (leaf) {
                is TextView -> {
                    leaf.compoundDrawablesRelative.forEach { add(leaf, it, true) }
                    leaf.compoundDrawables.forEach { add(leaf, it, true) }
                }
                is ImageView -> add(leaf, leaf.drawable, false)
            }
        }
        if (candidates.isEmpty()) return null

        fun score(candidate: IconCandidate): Int {
            val name = candidate.name.lowercase()
            val description = candidate.view.contentDescription?.toString()?.lowercase().orEmpty()
            val drawable = candidate.drawable
            var score = 0
            if (name.contains("weather") || name.contains("condition") ||
                    name.contains("forecast")) score += 120
            if (name.contains("temp")) score += 80
            if (name.contains("icon")) score += 30
            if (description.isNotEmpty()) score += 70
            if (description.contains("sun") || description.contains("cloud") ||
                    description.contains("rain") || description.contains("snow") ||
                    description.contains("storm") || description.contains("clear") ||
                    description.contains("fog") || description.contains("wind") ||
                    description.contains("hail") || description.contains("weather")) score += 60
            if (drawable is BitmapDrawable) score += 40
            if (candidate.compound) score += 20
            if (candidate.view === temperature) score += 30
            if (name.contains("logo") || name.contains("brand") ||
                    name.contains("background")) score -= 200
            val width = drawable.intrinsicWidth
            val height = drawable.intrinsicHeight
            if (width > 0 && height > 0) {
                if (width <= 96 && height <= 96) score += 25
                val ratio = width.toFloat() / height.toFloat()
                if (ratio in 0.6f..1.6f) score += 20
            }
            return score
        }

        return candidates.maxByOrNull { score(it) }?.drawable
    }

    private fun iconName(view: View): String = try {
        if (view.id == View.NO_ID) "" else providerResources?.getResourceEntryName(view.id) ?: ""
    } catch (_: Exception) {
        ""
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap? {
        if (drawable is BitmapDrawable) {
            val bitmap = drawable.bitmap
            if (bitmap != null && !bitmap.isRecycled) return bitmap
        }
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: 64
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: 64
        return try {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            bitmap
        } catch (_: RuntimeException) {
            null
        }
    }

    fun setOnUpdateAppWidget(listener: DataProviderListener? = null): EphemeralWidgetHostViewGoogle {
        this.listener = listener
        return this
    }
}
