package dev.itedit.feature.editor

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.Color

/** One launcher icon choice. [alias] is an activity-alias in the app manifest; [bg] and [fg] draw the in-app preview. */
internal class LauncherIcon(val name: String, val alias: String, val bg: Color, val fg: Color)

/**
 * Home-screen icon choice. Each icon is an activity-alias; switching enables the new alias before disabling the old
 * ones, so there is never a moment with no launcher entry. Some launchers drop the shortcut or close the app on a switch.
 */
internal object LauncherIcons {
    val all = listOf(
        LauncherIcon("Cinema Reel", "IconReel", Color(0xFF0A0807), Color(0xFFFFB347)),
        LauncherIcon("Violet", "IconViolet", Color(0xFF101014), Color(0xFF7C5CFF)),
        LauncherIcon("Teal", "IconTeal", Color(0xFF061412), Color(0xFF6FD8C9)),
        LauncherIcon("Sky", "IconSky", Color(0xFF070A12), Color(0xFF8AB4FF)),
        LauncherIcon("Paper", "IconPaper", Color(0xFFFAF5EC), Color(0xFF1A1410)),
    )

    // Alias classes live in the app module's namespace, not this library's.
    private fun component(context: Context, icon: LauncherIcon) = ComponentName(context.packageName, "dev.itedit.app.${icon.alias}")

    private fun enabled(context: Context, icon: LauncherIcon): Boolean {
        val state = runCatching { context.packageManager.getComponentEnabledSetting(component(context, icon)) }.getOrNull()
        // DEFAULT means "as declared in the manifest": only the default alias is enabled there.
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
            (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && icon === all[0])
    }

    /** Index into [all] of the icon now on the home screen (the default if nothing readable). */
    fun current(context: Context): Int = all.indexOfFirst { enabled(context, it) }.coerceAtLeast(0)

    fun set(context: Context, index: Int) {
        val target = all[index]
        val pm = context.packageManager
        pm.setComponentEnabledSetting(component(context, target), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        all.filter { it !== target }.forEach {
            pm.setComponentEnabledSetting(component(context, it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }
}
