package com.mnote.app.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.mnote.app.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Light / dark / follow-system appearance, persisted in SharedPreferences. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

object ThemePrefs {
    private const val PREFS = "malnote_settings"
    private const val KEY_THEME = "theme_mode"

    fun load(context: Context): ThemeMode {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_THEME, ThemeMode.SYSTEM.name)
        return runCatching { ThemeMode.valueOf(raw ?: "") }.getOrDefault(ThemeMode.SYSTEM)
    }

    fun save(context: Context, mode: ThemeMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_THEME, mode.name).apply()
    }

    fun label(mode: ThemeMode): String = when (mode) {
        ThemeMode.SYSTEM -> "Theo hệ thống"
        ThemeMode.LIGHT -> "Sáng"
        ThemeMode.DARK -> "Tối"
    }

    fun resolve(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    fun systemDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
}

/** Plain, basic palette: only black / white / grey plus a muted red for errors. */
data class MalPalette(
    val bg: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val menuBg: Color,
    val border: Color,
    val dividerDashed: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val fabBg: Color,
    val error: Color,
)

private val DarkPalette = MalPalette(
    bg = Color(0xFF000000),
    surface = Color(0xFF1C1C1E),
    surfaceHigh = Color(0xFF2C2C2E),
    menuBg = Color(0xFF2C2C2E),
    border = Color(0xFF3A3A3C),
    dividerDashed = Color(0xFF55555A),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF9A9AA0),
    accent = Color(0xFFEDEDED),
    fabBg = Color(0xFF2C2C2E),
    error = Color(0xFFF28B82),
)

private val LightPalette = MalPalette(
    bg = Color(0xFFFFFFFF),
    surface = Color(0xFFF2F2F2),
    surfaceHigh = Color(0xFFE5E5E5),
    menuBg = Color(0xFFFFFFFF),
    border = Color(0xFFD4D4D4),
    dividerDashed = Color(0xFFC4C4C4),
    textPrimary = Color(0xFF111111),
    textSecondary = Color(0xFF5F5F5F),
    accent = Color(0xFF1A1A1A),
    fabBg = Color(0xFFE5E5E5),
    error = Color(0xFFB3261E),
)

/**
 * Colors are read through reactive getters so every screen (including open
 * dialogs/menus) switches between light and dark without being rebuilt.
 */
object MalColors {
    private var palette by mutableStateOf(DarkPalette)

    val Bg: Color get() = palette.bg
    val Surface: Color get() = palette.surface
    val SurfaceHigh: Color get() = palette.surfaceHigh
    val MenuBg: Color get() = palette.menuBg
    val Border: Color get() = palette.border
    val DividerDashed: Color get() = palette.dividerDashed
    val TextPrimary: Color get() = palette.textPrimary
    val TextSecondary: Color get() = palette.textSecondary
    val Accent: Color get() = palette.accent
    val FabBg: Color get() = palette.fabBg
    val Error: Color get() = palette.error

    val isDark: Boolean get() = palette === DarkPalette

    fun applyDark(dark: Boolean) {
        val next = if (dark) DarkPalette else LightPalette
        if (palette !== next) palette = next
    }
}

// Plain, highly readable system fonts (Roboto / Noto) with full Vietnamese
// support. No bundled font files and no cursive handwriting font.
private val Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 38.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
    ),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp),
)

@Composable
fun MalNoteTheme(themeMode: ThemeMode, content: @Composable () -> Unit) {
    val dark = ThemePrefs.resolve(themeMode, isSystemInDarkTheme())
    SideEffect { MalColors.applyDark(dark) }

    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    val scheme = if (dark) {
        darkColorScheme(
            primary = DarkPalette.accent,
            background = DarkPalette.bg,
            surface = DarkPalette.surface,
            surfaceVariant = DarkPalette.surfaceHigh,
            onBackground = DarkPalette.textPrimary,
            onSurface = DarkPalette.textPrimary,
        )
    } else {
        lightColorScheme(
            primary = LightPalette.accent,
            background = LightPalette.bg,
            surface = LightPalette.surface,
            surfaceVariant = LightPalette.surfaceHigh,
            onBackground = LightPalette.textPrimary,
            onSurface = LightPalette.textPrimary,
        )
    }

    MaterialTheme(colorScheme = scheme, typography = Typography, content = content)
}

/** All functional icons are vector drawables — no emoji as icons. */
@Composable
fun VecIcon(
    @DrawableRes resId: Int,
    contentDescription: String? = null,
    tint: Color = MalColors.TextPrimary,
    size: Dp = 24.dp,
) {
    Icon(
        painter = painterResource(resId),
        contentDescription = contentDescription,
        tint = tint,
        modifier = Modifier.size(size),
    )
}

/** "27 Th12" style date used in the list (Vietnamese month abbreviation). */
fun formatShortDate(epochMs: Long): String {
    val fmt = SimpleDateFormat("d 'Th'M", Locale("vi", "VN"))
    return fmt.format(Date(epochMs))
}

object MalIcons {
    val Back = R.drawable.ic_back
    val Menu = R.drawable.ic_menu
    val Search = R.drawable.ic_search
    val More = R.drawable.ic_more
    val PdfPlus = R.drawable.ic_pdf_plus
    val Sort = R.drawable.ic_sort
    val ArrowDown = R.drawable.ic_arrow_down
    val ArrowUp = R.drawable.ic_arrow_up
    val PenFab = R.drawable.ic_pen_fab
    val Book = R.drawable.ic_book
    val Paperclip = R.drawable.ic_paperclip
    val ToolPen = R.drawable.ic_tool_pen
    val Checklist = R.drawable.ic_checklist
    val Align = R.drawable.ic_align
    val FormatT = R.drawable.ic_format_t
    val TextBox = R.drawable.ic_textbox
    val Undo = R.drawable.ic_undo
    val Redo = R.drawable.ic_redo
    val Star = R.drawable.ic_star
    val Share = R.drawable.ic_share
    val Delete = R.drawable.ic_delete
    val Image = R.drawable.ic_image
    val Camera = R.drawable.ic_camera
    val Mic = R.drawable.ic_mic
    val Music = R.drawable.ic_music
    val Draw = R.drawable.ic_draw
    val Close = R.drawable.ic_close
}
