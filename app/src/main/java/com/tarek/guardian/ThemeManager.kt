package com.tarek.guardian

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import com.google.android.material.color.MaterialColors

/**
 * Manages the app's color palette (Royal Blue default + Navy, Violet, Forest)
 * and Dark/Light/System night mode across every screen.
 */
object ThemeManager {

    const val PALETTE_ROYAL = "royal"
    const val PALETTE_NAVY = "navy"
    const val PALETTE_VIOLET = "violet"
    const val PALETTE_FOREST = "forest"

    const val NIGHT_SYSTEM = "system"
    const val NIGHT_LIGHT = "light"
    const val NIGHT_DARK = "dark"

    private const val PREFS = "theme_prefs"
    private const val KEY_PALETTE = "palette"
    private const val KEY_NIGHT = "night_mode"

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getPalette(ctx: Context): String =
        sp(ctx).getString(KEY_PALETTE, PALETTE_ROYAL) ?: PALETTE_ROYAL

    fun setPalette(ctx: Context, palette: String) {
        val norm = when (palette) {
            PALETTE_NAVY, PALETTE_VIOLET, PALETTE_FOREST -> palette
            else -> PALETTE_ROYAL
        }
        sp(ctx).edit().putString(KEY_PALETTE, norm).apply()
    }

    fun getNightMode(ctx: Context): String =
        sp(ctx).getString(KEY_NIGHT, NIGHT_SYSTEM) ?: NIGHT_SYSTEM

    fun setNightMode(ctx: Context, mode: String) {
        val norm = when (mode) {
            NIGHT_LIGHT, NIGHT_DARK -> mode
            else -> NIGHT_SYSTEM
        }
        sp(ctx).edit().putString(KEY_NIGHT, norm).apply()
        applyNightMode(ctx)
    }

    fun applyNightMode(ctx: Context) {
        val flag = when (getNightMode(ctx)) {
            NIGHT_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            NIGHT_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != flag) {
            AppCompatDelegate.setDefaultNightMode(flag)
        }
    }

    /** Call inside Activity.onCreate() before super.onCreate(). */
    fun applyActivityOverlay(act: Activity) {
        applyNightMode(act)
        val overlay = when (getPalette(act)) {
            PALETTE_NAVY -> R.style.ThemeOverlay_Guardian_Navy
            PALETTE_VIOLET -> R.style.ThemeOverlay_Guardian_Violet
            PALETTE_FOREST -> R.style.ThemeOverlay_Guardian_Forest
            else -> R.style.ThemeOverlay_Guardian_Royal
        }
        act.theme.applyStyle(overlay, true)
    }

    fun primaryColor(ctx: Context): Int =
        MaterialColors.getColor(
            ctx,
            androidx.appcompat.R.attr.colorPrimary,
            ContextCompat.getColor(ctx, R.color.primary)
        )

    fun secondaryColor(ctx: Context): Int =
        MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorSecondary,
            ContextCompat.getColor(ctx, R.color.secondary)
        )

    fun isNightActive(ctx: Context): Boolean {
        val ui = ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return ui == Configuration.UI_MODE_NIGHT_YES
    }
}
