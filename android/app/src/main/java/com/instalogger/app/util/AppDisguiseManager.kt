package com.instalogger.app.util

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.instalogger.app.MainActivity
import com.instalogger.app.R
import java.util.UUID

enum class AppDisguisePreset(
    val key: String,
    val aliasSuffix: String,
    @StringRes val labelRes: Int,
    @DrawableRes val mipmapRes: Int,
    @DrawableRes val bgDrawableRes: Int?,
    @DrawableRes val fgDrawableRes: Int?
) {
    DEFAULT(
        key = "default",
        aliasSuffix = ".alias.Default",
        labelRes = R.string.app_name,
        mipmapRes = R.mipmap.ic_launcher,
        bgDrawableRes = null,
        fgDrawableRes = R.drawable.ic_instalogger_logo
    ),
    CALCULATOR(
        key = "calculator",
        aliasSuffix = ".alias.Calculator",
        labelRes = R.string.disguise_name_calculator,
        mipmapRes = R.mipmap.ic_disguise_calculator,
        bgDrawableRes = R.drawable.ic_disguise_calculator_bg,
        fgDrawableRes = R.drawable.ic_disguise_calculator_fg
    ),
    NOTES(
        key = "notes",
        aliasSuffix = ".alias.Notes",
        labelRes = R.string.disguise_name_notes,
        mipmapRes = R.mipmap.ic_disguise_notes,
        bgDrawableRes = R.drawable.ic_disguise_notes_bg,
        fgDrawableRes = R.drawable.ic_disguise_notes_fg
    ),
    WEATHER(
        key = "weather",
        aliasSuffix = ".alias.Weather",
        labelRes = R.string.disguise_name_weather,
        mipmapRes = R.mipmap.ic_disguise_weather,
        bgDrawableRes = R.drawable.ic_disguise_weather_bg,
        fgDrawableRes = R.drawable.ic_disguise_weather_fg
    ),
    CALENDAR(
        key = "calendar",
        aliasSuffix = ".alias.Calendar",
        labelRes = R.string.disguise_name_calendar,
        mipmapRes = R.mipmap.ic_disguise_calendar,
        bgDrawableRes = R.drawable.ic_disguise_calendar_bg,
        fgDrawableRes = R.drawable.ic_disguise_calendar_fg
    ),
    CLOCK(
        key = "clock",
        aliasSuffix = ".alias.Clock",
        labelRes = R.string.disguise_name_clock,
        mipmapRes = R.mipmap.ic_disguise_clock,
        bgDrawableRes = R.drawable.ic_disguise_clock_bg,
        fgDrawableRes = R.drawable.ic_disguise_clock_fg
    ),
    TASKS(
        key = "tasks",
        aliasSuffix = ".alias.Tasks",
        labelRes = R.string.disguise_name_tasks,
        mipmapRes = R.mipmap.ic_disguise_tasks,
        bgDrawableRes = R.drawable.ic_disguise_tasks_bg,
        fgDrawableRes = R.drawable.ic_disguise_tasks_fg
    ),
    FILES(
        key = "files",
        aliasSuffix = ".alias.Files",
        labelRes = R.string.disguise_name_files,
        mipmapRes = R.mipmap.ic_disguise_files,
        bgDrawableRes = R.drawable.ic_disguise_files_bg,
        fgDrawableRes = R.drawable.ic_disguise_files_fg
    ),
    COMPASS(
        key = "compass",
        aliasSuffix = ".alias.Compass",
        labelRes = R.string.disguise_name_compass,
        mipmapRes = R.mipmap.ic_disguise_compass,
        bgDrawableRes = R.drawable.ic_disguise_compass_bg,
        fgDrawableRes = R.drawable.ic_disguise_compass_fg
    );

    companion object {
        fun fromKey(key: String?): AppDisguisePreset {
            return entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
        }
    }
}

enum class NotificationIconStyle(
    val key: String,
    @DrawableRes val iconRes: Int,
    @StringRes val labelRes: Int
) {
    DEFAULT("default", R.drawable.ic_notification, R.string.stealth_notif_icon_default),
    DOT("dot", R.drawable.ic_notif_dot, R.string.stealth_notif_icon_dot),
    BELL("bell", R.drawable.ic_notif_bell, R.string.stealth_notif_icon_bell),
    MAIL("mail", R.drawable.ic_notif_mail, R.string.stealth_notif_icon_mail),
    CHECK("check", R.drawable.ic_notif_check, R.string.stealth_notif_icon_check),
    CALCULATOR("calculator", R.drawable.ic_notif_calculator, R.string.stealth_notif_icon_calc),
    CLOUD("cloud", R.drawable.ic_notif_cloud, R.string.stealth_notif_icon_cloud);

    companion object {
        fun fromKey(key: String?): NotificationIconStyle {
            return entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DOT
        }
    }
}

object AppDisguiseManager {

    fun getActiveLauncherPreset(context: Context): AppDisguisePreset {
        val pm = context.packageManager
        val pkg = context.packageName
        for (preset in AppDisguisePreset.entries) {
            val cn = ComponentName(pkg, pkg + preset.aliasSuffix)
            val state = pm.getComponentEnabledSetting(cn)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return preset
            }
        }
        return AppDisguisePreset.DEFAULT
    }

    /**
     * Switches the active launcher icon & name via manifest activity-alias components.
     * Enables the target alias BEFORE disabling others so the launcher always sees
     * at least one active entry point.
     */
    fun applyLauncherPreset(context: Context, target: AppDisguisePreset): Boolean {
        return runCatching {
            val pm = context.packageManager
            val pkg = context.packageName

            val targetCn = ComponentName(pkg, pkg + target.aliasSuffix)
            pm.setComponentEnabledSetting(
                targetCn,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )

            for (preset in AppDisguisePreset.entries) {
                if (preset == target) continue
                val cn = ComponentName(pkg, pkg + preset.aliasSuffix)
                val current = pm.getComponentEnabledSetting(cn)
                if (current != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                    pm.setComponentEnabledSetting(
                        cn,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            }
            true
        }.getOrDefault(false)
    }

    fun applyRecentsTaskDescription(
        activity: Activity,
        preset: AppDisguisePreset,
        customName: String? = null
    ) {
        runCatching {
            val resCtx = LanguageManager.getLocalizedAppContext(activity)
            val resolvedLabel = customName?.trim()?.takeIf { it.isNotBlank() }
                ?: resCtx.getString(preset.labelRes)

            val taskDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ActivityManager.TaskDescription.Builder()
                    .setLabel(resolvedLabel)
                    .setIcon(preset.mipmapRes)
                    .build()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(resolvedLabel, preset.mipmapRes)
            } else {
                val bmp = renderPresetBitmap(activity, preset, 192)
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(resolvedLabel, bmp)
            }
            activity.setTaskDescription(taskDesc)
        }
    }

    fun canPinHomeShortcuts(context: Context): Boolean {
        return ShortcutManagerCompat.isRequestPinShortcutSupported(context)
    }

    /**
     * Pins a custom home screen shortcut with any user-entered label and either a
     * Photo Picker image URI or a built-in disguise icon.
     */
    fun pinCustomHomeShortcut(
        context: Context,
        label: String,
        customImageUri: Uri?,
        fallbackPreset: AppDisguisePreset
    ): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val cleanLabel = label.trim().ifBlank {
            LanguageManager.getLocalizedAppContext(context).getString(fallbackPreset.labelRes)
        }

        val bitmap = customImageUri?.let { decodeSquareBitmap(context, it, 256) }
            ?: renderPresetBitmap(context, fallbackPreset, 256)
            ?: return false

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        val shortcut = ShortcutInfoCompat.Builder(context, "custom_stealth_${UUID.randomUUID()}")
            .setShortLabel(cleanLabel)
            .setLongLabel(cleanLabel)
            .setIcon(IconCompat.createWithAdaptiveBitmap(bitmap))
            .setIntent(launchIntent)
            .build()

        return runCatching {
            ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
        }.getOrDefault(false)
    }

    fun renderPresetBitmap(context: Context, preset: AppDisguisePreset, sizePx: Int): Bitmap? {
        return runCatching {
            val drawable = ContextCompat.getDrawable(context, preset.mipmapRes) ?: return null
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(canvas)
            bitmap
        }.getOrNull()
    }

    private fun decodeSquareBitmap(context: Context, uri: Uri, targetSizePx: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / sample > targetSizePx * 2 && bounds.outHeight / sample > targetSizePx * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return null

            val side = minOf(decoded.width, decoded.height)
            val left = (decoded.width - side) / 2
            val top = (decoded.height - side) / 2
            val output = Bitmap.createBitmap(targetSizePx, targetSizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(
                decoded,
                Rect(left, top, left + side, top + side),
                RectF(0f, 0f, targetSizePx.toFloat(), targetSizePx.toFloat()),
                paint
            )
            if (decoded != output) decoded.recycle()
            output
        }.getOrNull()
    }
}
