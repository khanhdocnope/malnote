package com.mnote.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mnote.app.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Pure AMOLED palette from the reference screenshots. */
object MalColors {
    val Bg = Color(0xFF000000)
    val Surface = Color(0xFF1C1C1E)
    val SurfaceHigh = Color(0xFF262626)
    val MenuBg = Color(0xFF2C2C2E)
    val Border = Color(0xFF3A3A3C)
    val DividerDashed = Color(0xFF55555A)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFF9A9AA0)
    val Accent = Color(0xFFFF6B4A)
    val FabBg = Color(0xFF3A3A3C)
}

// Plain, highly readable system fonts. Cursive was removed: it lacked proper
// Vietnamese diacritics and was hard to read on an AMOLED black background.
// All three families are system fonts (Roboto / Noto), so no font files are
// bundled and Vietnamese text renders correctly everywhere.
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
fun MalNoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = MalColors.Accent,
            background = MalColors.Bg,
            surface = MalColors.Surface,
            surfaceVariant = MalColors.SurfaceHigh,
            onBackground = MalColors.TextPrimary,
            onSurface = MalColors.TextPrimary,
        ),
        typography = Typography,
        content = content,
    )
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
}
