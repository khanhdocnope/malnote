package com.mnote.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaRecorder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.mnote.app.data.NoteRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import uniffi.note_core.AttachmentDto
import uniffi.note_core.NoteDetail
import uniffi.note_core.PageDto
import uniffi.note_core.TagDto
import java.io.File

private val FONT_SIZES = listOf(13, 15, 17, 20, 24)
private val ALIGNS = listOf(TextAlign.Start, TextAlign.Center, TextAlign.End)
private val TEMPLATES = listOf("blank", "lined", "grid", "dotted")
private val FONT_FAMILIES = listOf(FontFamily.SansSerif, FontFamily.Serif, FontFamily.Monospace)
private val FONT_FAMILY_LABELS = listOf("Nét đều", "Có chân", "Đơn cách")
private val FONT_FAMILY_KEYS = listOf("sans", "serif", "mono")
private val ALIGN_KEYS = listOf("start", "center", "end")

/** Number of text lines that fit on one logical page before overflow goes to the next page. */
private const val PAGE_LINES = 18

/**
 * Insert a checklist item without stacking markers. If the cursor is on an
 * empty line, the line becomes "- [ ] "; otherwise a new checklist line is
 * inserted at the cursor (replacing any selection).
 */
private fun insertChecklist(value: TextFieldValue): TextFieldValue {
    val text = value.text
    val selStart = minOf(value.selection.start, value.selection.end).coerceIn(0, text.length)
    val selEnd = maxOf(value.selection.start, value.selection.end).coerceIn(0, text.length)
    val lineStart = if (selStart == 0) 0 else text.lastIndexOf('\n', selStart - 1) + 1
    val lineEnd = text.indexOf('\n', selStart).let { if (it < 0) text.length else it }
    val lineText = text.substring(lineStart, lineEnd)
    if (selStart == selEnd && lineText.isBlank()) {
        val newText = text.substring(0, lineStart) + "- [ ] " + text.substring(lineEnd)
        return TextFieldValue(newText, TextRange(lineStart + 6))
    }
    val newText = text.substring(0, selStart) + "\n- [ ] " + text.substring(selEnd)
    return TextFieldValue(newText, TextRange(selStart + 7))
}

/** Insert a single new line, unless the cursor is already on an empty line. */
private fun insertNewLine(value: TextFieldValue): TextFieldValue {
    val text = value.text
    val selStart = minOf(value.selection.start, value.selection.end).coerceIn(0, text.length)
    val selEnd = maxOf(value.selection.start, value.selection.end).coerceIn(0, text.length)
    if (selStart == selEnd) {
        val lineStart = if (selStart == 0) 0 else text.lastIndexOf('\n', selStart - 1) + 1
        val lineEnd = text.indexOf('\n', selStart).let { if (it < 0) text.length else it }
        if (text.substring(lineStart, lineEnd).isBlank()) return value
    }
    val newText = text.substring(0, selStart) + "\n" + text.substring(selEnd)
    return TextFieldValue(newText, TextRange(selStart + 1))
}

private fun strokesToJson(strokes: List<List<Offset>>): String {
    val sb = StringBuilder("[")
    strokes.forEachIndexed { si, stroke ->
        if (si > 0) sb.append(',')
        sb.append('[')
        stroke.forEachIndexed { pi, p ->
            if (pi > 0) sb.append(',')
            sb.append('[').append(p.x.toInt()).append(',').append(p.y.toInt()).append(']')
        }
        sb.append(']')
    }
    sb.append(']')
    return sb.toString()
}

private fun strokesFromJson(json: String?): List<List<Offset>> {
    if (json.isNullOrBlank()) return emptyList()
    return try {
        val arr = JSONArray(json)
        val strokes = mutableListOf<List<Offset>>()
        for (i in 0 until arr.length()) {
            val s = arr.optJSONArray(i) ?: continue
            val pts = mutableListOf<Offset>()
            for (j in 0 until s.length()) {
                val p = s.optJSONArray(j) ?: continue
                if (p.length() >= 2) {
                    pts.add(Offset(p.optDouble(0).toFloat(), p.optDouble(1).toFloat()))
                }
            }
            if (pts.isNotEmpty()) strokes.add(pts)
        }
        strokes
    } catch (e: Exception) {
        emptyList()
    }
}

private fun decodeSampled(path: String, maxDim: Int = 1024): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxDim && bounds.outHeight / (sample * 2) >= maxDim) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(path, opts)
}

private fun openAttachment(context: Context, file: File, mime: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime.ifBlank { "*/*" })
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Mở đính kèm"))
}

/** Reference images 2 & 5: editor with top bar, page indicator and bottom toolbar. */
@Composable
fun EditorScreen(
    repo: NoteRepository,
    noteId: String,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val textMeasurer = rememberTextMeasurer()
    val lazyState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val density = LocalDensity.current

    var detail by remember(noteId) { mutableStateOf<NoteDetail?>(null) }
    var pageIndex by remember(noteId) { mutableIntStateOf(0) }
    var field by remember(noteId) { mutableStateOf(TextFieldValue("")) }
    var loadedPageId by remember(noteId) { mutableStateOf<String?>(null) }
    var savedText by remember(noteId) { mutableStateOf("") }
    var error by remember(noteId) { mutableStateOf<String?>(null) }
    var message by remember(noteId) { mutableStateOf<String?>(null) }

    var readingMode by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }
    var showAttach by remember { mutableStateOf(false) }
    var showTags by remember { mutableStateOf(false) }
    var showTemplate by remember { mutableStateOf(false) }
    var showExportFormat by remember { mutableStateOf(false) }
    var showSortPages by remember { mutableStateOf(false) }
    var showFormat by remember { mutableStateOf(false) }
    var showTheme by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var sortIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var leaving by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }

    var fontSizeIdx by remember(noteId) { mutableIntStateOf(2) } // 17sp, như ảnh mẫu
    var fontFamilyIdx by remember(noteId) { mutableIntStateOf(0) }
    var alignIdx by remember(noteId) { mutableIntStateOf(0) }
    var bold by remember(noteId) { mutableStateOf(false) }
    var drawMode by remember { mutableStateOf(false) }
    var strokes by remember(noteId) { mutableStateOf<List<List<Offset>>>(emptyList()) }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    var contentWidthPx by remember { mutableStateOf(0f) }
    var pendingSplitJob by remember { mutableStateOf<Job?>(null) }
    var splitVersion by remember(noteId) { mutableIntStateOf(0) }
    var normalized by remember(noteId) { mutableStateOf(false) }
    var focusPending by remember { mutableStateOf(false) }
    var scrolledPage by remember(noteId) { mutableIntStateOf(-1) }

    var allTags by remember { mutableStateOf<List<TagDto>>(emptyList()) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var recording by remember { mutableStateOf(false) }

    val fontSize = FONT_SIZES[fontSizeIdx]
    val fontFamily = FONT_FAMILIES[fontFamilyIdx]
    val lineHeightSp = fontSize * 1.5f
    val editorStyle = TextStyle(
        color = MalColors.TextPrimary,
        fontSize = fontSize.sp,
        lineHeight = lineHeightSp.sp,
        fontFamily = fontFamily,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        textAlign = ALIGNS[alignIdx],
    )

    val currentPage: PageDto? = detail?.pages?.getOrNull(pageIndex)

    fun applyPage(pages: List<PageDto>, index: Int) {
        val target = pages.getOrNull(index) ?: return
        pageIndex = index
        loadedPageId = target.id
        savedText = target.bodyText
        field = TextFieldValue(target.bodyText, TextRange(target.bodyText.length))
        strokes = strokesFromJson(target.strokesJson)
        currentStroke = emptyList()
        layoutResult = null
    }

    suspend fun flushCurrentPage() {
        val pid = loadedPageId ?: return
        val text = field.text
        if (text != savedText) {
            repo.savePageText(noteId, pid, text)
            savedText = text
        }
    }

    /** Wait for in-flight page splits and read a detail that matches disk. */
    suspend fun fetchDetailConsistent(): NoteDetail {
        while (true) {
            pendingSplitJob?.join()
            val epoch = splitVersion
            val refreshed = repo.getNote(noteId)
            if (epoch == splitVersion && pendingSplitJob?.isActive != true) return refreshed
        }
    }

    fun finishAndBack() {
        if (leaving) return
        leaving = true
        scope.launch {
            try {
                // Wait for any in-flight automatic page split to finish creating
                // real page ids, then flush the active page's latest keystrokes.
                pendingSplitJob?.join()
                flushCurrentPage()
            } catch (e: Exception) {
                error = e.message ?: "Lưu thất bại"
            }
            onBack()
        }
    }

    fun switchPage(index: Int, focus: Boolean = false) {
        val d = detail ?: return
        if (index !in d.pages.indices || index == pageIndex || switching) return
        switching = true
        scope.launch {
            try {
                pendingSplitJob?.join()
                flushCurrentPage()
                val refreshed = fetchDetailConsistent()
                detail = refreshed
                applyPage(refreshed.pages, index)
                if (focus && !readingMode && !drawMode) focusPending = true
            } catch (e: Exception) {
                error = e.message ?: "Không mở được trang"
            }
            switching = false
        }
    }

    fun addNewPage() {
        scope.launch {
            try {
                pendingSplitJob?.join()
                flushCurrentPage()
                val created = repo.addPage(noteId)
                val refreshed = fetchDetailConsistent()
                detail = refreshed
                val idx = refreshed.pages.indexOfFirst { it.id == created.id }
                applyPage(refreshed.pages, if (idx >= 0) idx else refreshed.pages.lastIndex)
                if (!readingMode && !drawMode) focusPending = true
            } catch (e: Exception) {
                error = e.message ?: "Thêm trang thất bại"
            }
        }
    }

    /**
     * Apply a text edit (from the keyboard or a toolbar button). If the text
     * overflows PAGE_LINES, split at the first overflowing line and move the
     * tail to the top of the next page, creating pages as needed. Cursor follows
     * the text so typing continues seamlessly on the next page.
     */
    fun applyTextChange(newValue: TextFieldValue) {
        val note = detail ?: return
        val activeIndex = pageIndex
        if (activeIndex !in note.pages.indices) {
            field = newValue
            return
        }
        val text = newValue.text
        val widthPx = contentWidthPx
        if (widthPx <= 1f) {
            field = newValue
            return
        }
        val maxWidthPx = widthPx.toInt().coerceAtLeast(1)
        val fontSizePx = with(density) { fontSize.sp.toPx() }
        val minCharsPerLine = (widthPx / (fontSizePx * 1.35f)).toInt().coerceAtLeast(1)
        // Only skip measuring for a trivially short single line. Anything with
        // line breaks or more text must be measured: pressing Enter on a short
        // page is exactly how line 19 (page 2) gets created.
        if ('\n' !in text && '\t' !in text && text.length <= minCharsPerLine * 2) {
            field = newValue
            return
        }
        val layout = textMeasurer.measure(
            text = AnnotatedString(text),
            style = editorStyle,
            constraints = Constraints(maxWidth = maxWidthPx),
        )
        if (layout.lineCount <= PAGE_LINES) {
            field = newValue
            return
        }

        // Overflow: split the active page at the start of line PAGE_LINES+1
        // and cascade the tail into following pages (creating new pages for
        // pasted text that spans several pages).
        val pageTexts = note.pages.map { it.bodyText }.toMutableList()
        pageTexts[activeIndex] = text
        var cursorPage = activeIndex
        var cursorOffset = newValue.selection.end.coerceIn(0, text.length)
        var idx = activeIndex
        var guard = 0
        while (idx < pageTexts.size && guard < 300) {
            guard++
            val t = pageTexts[idx]
            val lay = if (idx == activeIndex) layout else textMeasurer.measure(
                text = AnnotatedString(t),
                style = editorStyle,
                constraints = Constraints(maxWidth = maxWidthPx),
            )
            if (lay.lineCount <= PAGE_LINES) {
                idx++
                continue
            }
            val splitOff = lay.getLineStart(PAGE_LINES)
            if (splitOff <= 0) {
                idx++
                continue
            }
            val head = t.substring(0, splitOff)
            val tail = t.substring(splitOff)
            pageTexts[idx] = head
            if (idx + 1 < pageTexts.size) {
                val next = pageTexts[idx + 1]
                // Keep a line boundary when the overflow tail joins the next
                // page, otherwise its last line and the next page's first line
                // would be glued together.
                pageTexts[idx + 1] = if (next.isEmpty()) tail else tail + "\n" + next
            } else {
                pageTexts.add(tail)
            }
            if (cursorPage == idx && cursorOffset >= splitOff) {
                cursorPage = idx + 1
                cursorOffset -= splitOff
            }
            idx++
        }

        val existingCount = note.pages.size
        val now = System.currentTimeMillis()
        val optimisticPages = pageTexts.mapIndexed { i, t ->
            if (i < existingCount) {
                note.pages[i].copy(bodyText = t)
            } else {
                PageDto(
                    id = "pending-$i",
                    noteId = noteId,
                    pageIndex = i.toLong(),
                    bodyText = t,
                    strokesJson = null,
                    updatedAt = now,
                )
            }
        }
        detail = note.copy(
            pages = optimisticPages,
            pageCount = optimisticPages.size.toLong(),
        )
        val targetText = pageTexts.getOrElse(cursorPage) { "" }
        pageIndex = cursorPage
        if (cursorPage != activeIndex) focusPending = true
        // Optimistic pages still hold temporary "pending-N" ids that are not in
        // SQLite yet; never point the autosave/undo paths at them.
        loadedPageId = if (cursorPage < existingCount) {
            note.pages[cursorPage].id.takeIf { !it.startsWith("pending-") }
        } else {
            null
        }
        savedText = targetText
        field = TextFieldValue(
            targetText,
            TextRange(cursorOffset.coerceIn(0, targetText.length)),
        )
        strokes = if (cursorPage < existingCount) {
            strokesFromJson(note.pages[cursorPage].strokesJson)
        } else {
            emptyList()
        }
        layoutResult = null

        // Splits are serialized: a newer split waits for the previous one and
        // supersedes it (only the latest optimistic state writes to disk), so
        // rapid overflows/held keys can never create duplicate pages or lose
        // text to a stale refresh.
        splitVersion += 1
        val myVersion = splitVersion
        val previousJob = pendingSplitJob
        pendingSplitJob = scope.launch {
            previousJob?.join()
            if (myVersion != splitVersion) return@launch
            try {
                val db = repo.getNote(noteId)
                val optimistic = detail?.pages ?: return@launch
                for (i in optimistic.indices) {
                    val text = optimistic[i].bodyText
                    val dbPage = db.pages.getOrNull(i)
                    if (dbPage != null) {
                        if (dbPage.bodyText != text) repo.savePageText(noteId, dbPage.id, text)
                    } else {
                        val created = repo.addPage(noteId)
                        if (text.isNotEmpty()) repo.savePageText(noteId, created.id, text)
                    }
                }
                if (myVersion != splitVersion) return@launch
                val refreshed = repo.getNote(noteId)
                if (myVersion != splitVersion) return@launch
                val activeSaved = optimistic.getOrNull(pageIndex)?.bodyText ?: ""
                detail = refreshed
                val targetPage = refreshed.pages.getOrNull(pageIndex)
                if (targetPage != null) {
                    loadedPageId = targetPage.id
                    savedText = activeSaved
                    if (field.text == activeSaved) {
                        strokes = strokesFromJson(targetPage.strokesJson)
                    }
                }
            } catch (e: Exception) {
                error = e.message ?: "Lưu trang thất bại"
            }
        }
    }

    /**
     * Notes created before automatic paging could hold more than PAGE_LINES
     * on a single page. On first open, find the first overflowing page and run
     * it through the normal split path so no text stays hidden below the page.
     */
    fun normalizeOverflowPages() {
        val note = detail ?: return
        val widthPx = contentWidthPx
        if (widthPx <= 1f) return
        val maxWidthPx = widthPx.toInt().coerceAtLeast(1)
        for (i in note.pages.indices) {
            val text = note.pages[i].bodyText
            if (text.isEmpty()) continue
            val layout = textMeasurer.measure(
                text = AnnotatedString(text),
                style = editorStyle,
                constraints = Constraints(maxWidth = maxWidthPx),
            )
            if (layout.lineCount > PAGE_LINES) {
                pageIndex = i
                field = TextFieldValue(text, TextRange(0))
                savedText = text
                loadedPageId = note.pages[i].id
                strokes = strokesFromJson(note.pages[i].strokesJson)
                currentStroke = emptyList()
                layoutResult = null
                applyTextChange(field)
                return
            }
        }
    }

    fun refreshDetail() {
        scope.launch {
            try {
                detail = fetchDetailConsistent()
            } catch (e: Exception) {
                error = e.message ?: "Không tải được ghi chú"
            }
        }
    }

    fun attachUri(uri: Uri, kind: String) {
        val pageId = currentPage?.id
        scope.launch {
            try {
                repo.attachFromUri(noteId, pageId, uri, kind)
                message = "Đã đính kèm $kind"
                refreshDetail()
            } catch (e: Exception) {
                error = e.message ?: "Đính kèm thất bại"
            }
        }
    }

    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) attachUri(uri, "IMAGE")
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) attachUri(uri, "PDF")
    }
    val audioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) attachUri(uri, "AUDIO")
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = pendingCameraFile
        if (ok && file != null && file.exists()) {
            val pageId = currentPage?.id
            scope.launch {
                try {
                    repo.attachFile(noteId, pageId, file, "CAMERA", "image/jpeg")
                    message = "Đã chụp ảnh"
                    refreshDetail()
                } catch (e: Exception) {
                    error = e.message ?: "Lưu ảnh chụp thất bại"
                }
                pendingCameraFile = null
            }
        }
    }

    fun launchCamera() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "capture-${System.currentTimeMillis()}.jpg")
        pendingCameraFile = file
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        cameraLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchCamera() else message = "Cần quyền máy ảnh để chụp ảnh"
    }

    @Suppress("DEPRECATION")
    fun startRecording() {
        try {
            val dir = File(context.cacheDir, "recordings").apply { mkdirs() }
            val file = File(dir, "voice-${System.currentTimeMillis()}.m4a")
            recordingFile = file
            recorder = MediaRecorder().apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recording = true
            message = "Đang ghi âm… chạm lại để dừng"
        } catch (e: Exception) {
            error = e.message ?: "Không ghi âm được"
        }
    }

    fun stopRecording() {
        try { recorder?.stop() } catch (e: Exception) { /* ignore */ }
        try { recorder?.release() } catch (e: Exception) { /* ignore */ }
        recorder = null
        recording = false
        val file = recordingFile
        val pageId = currentPage?.id
        if (file != null && file.exists() && file.length() > 0) {
            scope.launch {
                try {
                    repo.attachFile(noteId, pageId, file, "AUDIO", "audio/mp4")
                    message = "Đã lưu ghi âm"
                    refreshDetail()
                } catch (e: Exception) {
                    error = e.message ?: "Lưu ghi âm thất bại"
                }
            }
        }
        recordingFile = null
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startRecording() else message = "Cần quyền micro để ghi âm"
    }

    fun toggleRecording() {
        if (recording) {
            stopRecording()
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startRecording()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    repo.exportMnoteToUri(noteId, uri)
                    message = "Đã lưu file .mnote"
                } catch (e: Exception) {
                    error = e.message ?: "Lưu file thất bại"
                }
            }
        }
    }

    fun baseFileName(): String =
        detail?.title?.replace(Regex("[\\\\/:*?\"<>|]"), "_")?.trim()?.take(40)?.ifBlank { null }
            ?: "ghi-chu"

    fun launchExport(produce: suspend () -> File, uri: Uri?, label: String) {
        if (uri == null) return
        scope.launch {
            var tmp: File? = null
            try {
                tmp = produce()
                repo.copyFileToUri(tmp, uri)
                message = "Đã lưu $label"
            } catch (e: Exception) {
                error = e.message ?: "Lưu $label thất bại"
            } finally {
                tmp?.delete()
            }
        }
    }

    val exportPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri: Uri? -> launchExport({ repo.exportPdfFile(noteId) }, uri, "PDF") }

    val exportDocxLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        )
    ) { uri: Uri? -> launchExport({ repo.exportDocxFile(noteId) }, uri, "Word") }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? -> launchExport({ repo.exportTextFile(noteId) }, uri, "TXT") }

    fun shareNote() {
        scope.launch {
            try {
                val file = repo.exportTextFile(noteId)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_TITLE, detail?.title ?: "ghi chu")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "Chia sẻ"))
            } catch (e: Exception) {
                error = e.message ?: "Chia sẻ thất bại"
            }
        }
    }

    BackHandler {
        when {
            showOverflow -> showOverflow = false
            showAttach -> showAttach = false
            showFormat -> showFormat = false
            showRename -> showRename = false
            showTemplate -> showTemplate = false
            showExportFormat -> showExportFormat = false
            showSortPages -> showSortPages = false
            showTags -> showTags = false
            showTheme -> showTheme = false
            fullscreen -> fullscreen = false
            else -> finishAndBack()
        }
    }

    DisposableEffect(noteId) {
        onDispose {
            try { recorder?.stop() } catch (e: Exception) { /* ignore */ }
            try { recorder?.release() } catch (e: Exception) { /* ignore */ }
            recorder = null
            recording = false
        }
    }

    // Initial load
    LaunchedEffect(noteId) {
        try {
            val loaded = repo.getNote(noteId)
            fontSizeIdx = FONT_SIZES.indexOf(loaded.fontSize.toInt()).takeIf { it >= 0 } ?: 2
            fontFamilyIdx = FONT_FAMILY_KEYS.indexOf(loaded.fontFamily).takeIf { it >= 0 } ?: 0
            alignIdx = ALIGN_KEYS.indexOf(loaded.textAlign).takeIf { it >= 0 } ?: 0
            bold = loaded.isBold
            detail = loaded
            applyPage(loaded.pages, 0)
        } catch (e: Exception) {
            error = e.message ?: "Không tải được ghi chú"
        }
    }

    // Persist note-level format whenever the user changes font/size/alignment/
    // bold, then re-check whether the larger text overflows the active page.
    LaunchedEffect(fontSizeIdx, fontFamilyIdx, bold, alignIdx, detail?.id) {
        val d = detail ?: return@LaunchedEffect
        val size = FONT_SIZES[fontSizeIdx].toLong()
        val family = FONT_FAMILY_KEYS[fontFamilyIdx]
        val align = ALIGN_KEYS[alignIdx]
        if (d.fontSize == size && d.fontFamily == family &&
            d.textAlign == align && d.isBold == bold
        ) {
            return@LaunchedEffect
        }
        try {
            pendingSplitJob?.join()
            repo.setFormat(noteId, size, family, align, bold)
            if (loadedPageId != null && contentWidthPx > 1f) applyTextChange(field)
            detail = fetchDetailConsistent()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Lưu định dạng thất bại"
        }
    }

    // Debounced autosave (600ms) into the Rust core; undo stack lives there too.
    // Captures a snapshot of (page id, text) so a slow save can never write the
    // wrong page's text after the user switched pages.
    LaunchedEffect(loadedPageId, field.text) {
        val pid = loadedPageId ?: return@LaunchedEffect
        if (detail == null) return@LaunchedEffect
        val text = field.text
        if (text == savedText) return@LaunchedEffect
        delay(600)
        try {
            // A pending automatic split owns the page ids; let it finish first.
            pendingSplitJob?.join()
            if (loadedPageId != pid) return@LaunchedEffect
            repo.savePageText(noteId, pid, text)
            if (loadedPageId == pid) savedText = text
            detail = fetchDetailConsistent()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Lưu thất bại"
        }
    }

    LaunchedEffect(showTags) {
        if (showTags) {
            allTags = try { repo.listTags() } catch (e: Exception) { emptyList() }
        }
    }
    LaunchedEffect(message) {
        if (message != null) { delay(3000); message = null }
    }
    LaunchedEffect(error) {
        if (error != null) { delay(5000); error = null }
    }

    // One-time migration of legacy pages that hold more than PAGE_LINES.
    LaunchedEffect(contentWidthPx, detail?.id) {
        if (normalized) return@LaunchedEffect
        if (detail == null || loadedPageId == null || contentWidthPx <= 1f) return@LaunchedEffect
        normalized = true
        normalizeOverflowPages()
    }

    // Keep the active page and the cursor line visible above the keyboard:
    // when the active page changes and is off screen, scroll the page list to
    // it; scroll just enough to bring the cursor's line inside the viewport
    // with a 20dp comfort margin; and move focus to the active page's field
    // after tapping a page, adding a page, or overflow onto the next page so
    // the keyboard stays open.
    LaunchedEffect(
        field.selection,
        layoutResult,
        viewportHeightPx,
        pageIndex,
        focusPending,
        loadedPageId,
    ) {
        if (viewportHeightPx <= 0) return@LaunchedEffect
        var info = lazyState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == pageIndex }
        if (scrolledPage != pageIndex) {
            scrolledPage = pageIndex
            if (info == null) {
                lazyState.animateScrollToItem(pageIndex)
                info = lazyState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == pageIndex }
            }
        }
        if (focusPending && loadedPageId != null) {
            val activeId = detail?.pages?.getOrNull(pageIndex)?.id
            if (loadedPageId == activeId) {
                focusPending = false
                runCatching { focusRequester.requestFocus() }
            }
        }
        val lay = layoutResult ?: return@LaunchedEffect
        if (info == null) return@LaunchedEffect
        val cursor = field.selection.end.coerceIn(0, field.text.length)
        val line = lay.getLineForOffset(cursor)
        val padTop = with(density) { 14.dp.toPx() }
        val margin = with(density) { 20.dp.toPx() }
        val topInView = info.offset + padTop + lay.getLineTop(line)
        val bottomInView = info.offset + padTop + lay.getLineBottom(line)
        val viewportTop = lazyState.layoutInfo.viewportStartOffset.toFloat()
        val viewportBottom = lazyState.layoutInfo.viewportEndOffset.toFloat()
        val delta = when {
            bottomInView + margin > viewportBottom -> bottomInView + margin - viewportBottom
            topInView - margin < viewportTop -> topInView - margin - viewportTop
            else -> 0f
        }
        if (delta != 0f) lazyState.animateScrollBy(delta)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MalColors.Bg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        val d = detail
        when {
            d == null && error == null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MalColors.TextSecondary)
                }
            }
            d == null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(error ?: "Lỗi", color = MalColors.TextSecondary)
                }
            }
            else -> {
                Column(Modifier.fillMaxSize()) {
                    if (!fullscreen) {
                        // Top bar — title is tappable to rename the note.
                        Row(
                            Modifier.fillMaxWidth().height(56.dp).background(MalColors.Bg),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { finishAndBack() }) {
                                VecIcon(MalIcons.Back, "Quay lại")
                            }
                            Text(
                                d.title.ifBlank { "(Chưa có tiêu đề)" },
                                color = MalColors.TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        renameText = d.title
                                        showRename = true
                                    }
                                    .padding(horizontal = 4.dp, vertical = 8.dp),
                            )
                            IconButton(onClick = { readingMode = !readingMode }) {
                                Box(
                                    Modifier.clip(CircleShape)
                                        .background(if (readingMode) MalColors.SurfaceHigh else Color.Transparent)
                                        .padding(6.dp),
                                ) {
                                    VecIcon(MalIcons.Book, "Chế độ đọc", size = 22.dp)
                                }
                            }
                            IconButton(onClick = { showAttach = true }) {
                                VecIcon(MalIcons.Paperclip, "Đính kèm", size = 22.dp)
                            }
                            IconButton(onClick = { showOverflow = true }) {
                                VecIcon(MalIcons.More, "Thêm")
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(MalColors.Border))
                    }

                    // Page viewport: every page is a sheet stacked vertically in
                    // one scrolling list with a black gap and a page label between
                    // sheets. Swiping moves between pages; tapping a sheet makes it
                    // the active editing page (its text field receives focus).
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .onSizeChanged { size ->
                                viewportHeightPx = size.height
                                // Page content width = viewport width minus the
                                // 8dp sheet margin + 12dp inner padding per side.
                                contentWidthPx = (
                                    size.width - with(density) { 40.dp.toPx() }
                                ).coerceAtLeast(1f)
                            }
                    ) {
                        val horizontalPad = 12.dp
                        val verticalPad = 14.dp
                        val lineHeightPx = with(density) { lineHeightSp.sp.toPx() }
                        val verticalPadPx = with(density) { verticalPad.toPx() }
                        val pageHeight = with(density) { (lineHeightSp * PAGE_LINES).sp.toDp() } +
                            verticalPad * 2f

                        LazyColumn(
                            state = lazyState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp),
                        ) {
                            itemsIndexed(d.pages, key = { _, p -> p.id }) { i, page ->
                                val isActive = i == pageIndex
                                Column(Modifier.fillMaxWidth()) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp)
                                            .height(pageHeight)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(MalColors.Surface)
                                            .drawBehind {
                                                val rule = MalColors.Border.copy(alpha = 0.45f)
                                                when (d.template) {
                                                    "lined" -> {
                                                        var y = verticalPadPx + lineHeightPx
                                                        while (y < size.height) {
                                                            drawLine(rule, Offset(0f, y), Offset(size.width, y), 1f)
                                                            y += lineHeightPx
                                                        }
                                                    }
                                                    "grid" -> {
                                                        var y = verticalPadPx + lineHeightPx
                                                        while (y < size.height) {
                                                            drawLine(rule, Offset(0f, y), Offset(size.width, y), 1f)
                                                            y += lineHeightPx
                                                        }
                                                        var x = lineHeightPx
                                                        while (x < size.width) {
                                                            drawLine(rule, Offset(x, 0f), Offset(x, size.height), 1f)
                                                            x += lineHeightPx
                                                        }
                                                    }
                                                    "dotted" -> {
                                                        var y = verticalPadPx + lineHeightPx
                                                        while (y < size.height) {
                                                            var x = lineHeightPx
                                                            while (x < size.width) {
                                                                drawCircle(rule, radius = 1.5f, center = Offset(x, y))
                                                                x += lineHeightPx
                                                            }
                                                            y += lineHeightPx
                                                        }
                                                    }
                                                }
                                            }
                                            .border(
                                                1.dp,
                                                if (isActive) MalColors.Border else MalColors.Border.copy(alpha = 0.5f),
                                                RoundedCornerShape(14.dp),
                                            )
                                    ) {
                                        if (isActive) {
                                            androidx.compose.foundation.text.BasicTextField(
                                                value = field,
                                                onValueChange = { newValue -> applyTextChange(newValue) },
                                                readOnly = readingMode || drawMode,
                                                textStyle = editorStyle,
                                                cursorBrush = SolidColor(MalColors.TextPrimary),
                                                onTextLayout = { layoutResult = it },
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .focusRequester(focusRequester)
                                                    .padding(horizontal = horizontalPad, vertical = verticalPad),
                                            )

                                            if (drawMode) {
                                                Canvas(
                                                    Modifier
                                                        .matchParentSize()
                                                        .pointerInput(page.id) {
                                                            detectDragGestures(
                                                                onDragStart = { offset -> currentStroke = listOf(offset) },
                                                                onDrag = { change, _ -> currentStroke = currentStroke + change.position },
                                                                onDragEnd = {
                                                                    if (currentStroke.isNotEmpty()) {
                                                                        strokes = strokes + listOf(currentStroke)
                                                                        currentStroke = emptyList()
                                                                        val pid = loadedPageId
                                                                        if (pid != null) {
                                                                            scope.launch {
                                                                                try {
                                                                                    repo.savePageStrokes(noteId, pid, strokesToJson(strokes))
                                                                                } catch (e: Exception) {
                                                                                    error = e.message ?: "Lưu nét vẽ thất bại"
                                                                                }
                                                                            }
                                                                        }
                                                                    }
                                                                },
                                                            )
                                                        },
                                                ) {
                                                    val all: List<List<Offset>> =
                                                        if (currentStroke.isEmpty()) strokes else strokes + listOf(currentStroke)
                                                    all.forEach { stroke ->
                                                        if (stroke.size > 1) {
                                                            val path = Path().apply {
                                                                moveTo(stroke.first().x, stroke.first().y)
                                                                stroke.drop(1).forEach { lineTo(it.x, it.y) }
                                                            }
                                                            drawPath(path, MalColors.TextPrimary, style = Stroke(width = 3f))
                                                        }
                                                    }
                                                }
                                            }
                                        } else {
                                            Text(
                                                page.bodyText,
                                                style = editorStyle,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clickable { switchPage(i, focus = true) }
                                                    .padding(horizontal = horizontalPad, vertical = verticalPad),
                                            )
                                        }
                                    }

                                    PageAttachments(
                                        repo = repo,
                                        attachments = d.attachments.filter { it.pageId == page.id },
                                        onError = { error = it },
                                    )

                                    // Page label sits in the black gap between sheets
                                    // so page boundaries are always visible.
                                    Text(
                                        "Trang ${i + 1}",
                                        color = if (isActive) MalColors.TextSecondary else MalColors.Border,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Page indicator row — separate from the text area so it never
                    // overlaps the note content. Left side previews the next page.
                    val nextPage = d.pages.getOrNull(pageIndex + 1)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (nextPage != null) {
                            val preview = nextPage.bodyText.lineSequence()
                                .firstOrNull { it.isNotBlank() } ?: "(trống)"
                            Text(
                                "Trang ${pageIndex + 2}: $preview",
                                color = MalColors.TextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { switchPage(pageIndex + 1) }
                                    .padding(vertical = 8.dp),
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        Text(
                            "${pageIndex + 1}/${d.pages.size.coerceAtLeast(1)}",
                            color = MalColors.TextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                        TextButton(
                            onClick = { addNewPage() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text("+ Trang", color = MalColors.TextSecondary, fontSize = 12.sp)
                        }
                    }

                    if (!fullscreen) {
                        // Bottom toolbar — stays above the keyboard thanks to the
                        // safeDrawing inset on the root Box.
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .background(MalColors.Surface)
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            ToolButton(MalIcons.ToolPen, "Bút vẽ", drawMode) { drawMode = !drawMode }
                            ToolButton(MalIcons.Checklist, "Checklist", false) {
                                drawMode = false
                                readingMode = false
                                applyTextChange(insertChecklist(field))
                            }
                            ToolButton(MalIcons.Align, "Căn lề", false) {
                                alignIdx = (alignIdx + 1) % ALIGNS.size
                            }
                            ToolButton(MalIcons.FormatT, "Đậm", bold) { bold = !bold }
                            ToolButton(MalIcons.TextBox, "Hộp văn bản", false) {
                                drawMode = false
                                readingMode = false
                                applyTextChange(insertNewLine(field))
                            }
                            TextButton(
                                onClick = { showFormat = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(
                                    "${FONT_SIZES[fontSizeIdx]} ▾",
                                    color = MalColors.TextPrimary,
                                    fontSize = 15.sp,
                                )
                            }
                            ToolButton(MalIcons.Undo, "Hoàn tác", false) {
                                scope.launch {
                                    try {
                                        pendingSplitJob?.join()
                                        flushCurrentPage()
                                        val page = repo.undo(noteId)
                                        if (page != null) {
                                            val refreshed = fetchDetailConsistent()
                                            detail = refreshed
                                            val idx = refreshed.pages.indexOfFirst { it.id == page.id }
                                            if (idx >= 0) applyPage(refreshed.pages, idx)
                                        } else {
                                            message = "Không còn gì để hoàn tác"
                                        }
                                    } catch (e: Exception) {
                                        error = e.message ?: "Hoàn tác thất bại"
                                    }
                                }
                            }
                            ToolButton(MalIcons.Redo, "Làm lại", false) {
                                scope.launch {
                                    try {
                                        pendingSplitJob?.join()
                                        flushCurrentPage()
                                        val page = repo.redo(noteId)
                                        if (page != null) {
                                            val refreshed = fetchDetailConsistent()
                                            detail = refreshed
                                            val idx = refreshed.pages.indexOfFirst { it.id == page.id }
                                            if (idx >= 0) applyPage(refreshed.pages, idx)
                                        } else {
                                            message = "Không còn gì để làm lại"
                                        }
                                    } catch (e: Exception) {
                                        error = e.message ?: "Làm lại thất bại"
                                    }
                                }
                            }
                        }
                    }

                    if ((error ?: message) != null) {
                        Text(
                            error ?: message ?: "",
                            color = if (error != null) MalColors.Error else MalColors.TextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        if (fullscreen) {
            IconButton(
                onClick = { fullscreen = false },
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            ) {
                VecIcon(MalIcons.Close, "Thoát toàn màn hình", tint = MalColors.TextSecondary, size = 22.dp)
            }
        }
    }

    if (showOverflow && detail != null) {
        OverflowMenu(
            starred = detail!!.isStarred,
            onDismiss = { showOverflow = false },
            onSortPages = {
                showOverflow = false
                sortIds = detail!!.pages.map { it.id }
                showSortPages = true
            },
            onTemplate = { showOverflow = false; showTemplate = true },
            onPageSettings = { showOverflow = false; showFormat = true },
            onRename = {
                showOverflow = false
                renameText = detail?.title ?: ""
                showRename = true
            },
            onFullscreen = { showOverflow = false; fullscreen = true },
            onTag = { showOverflow = false; showTags = true },
            onTheme = { showOverflow = false; showTheme = true },
            onSaveAsFile = { showOverflow = false; showExportFormat = true },
            onToggleStar = {
                val target = !detail!!.isStarred
                scope.launch {
                    try {
                        repo.setStarred(noteId, target)
                        detail = fetchDetailConsistent()
                    } catch (e: Exception) {
                        error = e.message ?: "Đổi yêu thích thất bại"
                    }
                }
            },
            onShare = { showOverflow = false; shareNote() },
            onDelete = {
                showOverflow = false
                scope.launch {
                    try {
                        repo.softDelete(noteId)
                        onBack()
                    } catch (e: Exception) {
                        error = e.message ?: "Xóa thất bại"
                    }
                }
            },
        )
    }

    if (showTheme) {
        ThemeDialog(
            current = themeMode,
            onDismiss = { showTheme = false },
            onSelect = { onThemeChange(it) },
        )
    }

    if (showAttach) {
        AttachmentMenu(
            onDismiss = { showAttach = false },
            onPickImage = {
                showAttach = false
                photoLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onCamera = {
                showAttach = false
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED
                ) {
                    launchCamera()
                } else {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
            },
            onPickPdf = { showAttach = false; pdfLauncher.launch(arrayOf("application/pdf")) },
            onRecordVoice = { showAttach = false; toggleRecording() },
            onPickAudio = { showAttach = false; audioLauncher.launch(arrayOf("audio/*")) },
            onDraw = { showAttach = false; drawMode = true },
            onTextBox = {
                showAttach = false
                drawMode = false
                readingMode = false
                applyTextChange(insertNewLine(field))
            },
        )
    }

    if (showTags && detail != null) {
        TagDialog(
            allTags = allTags,
            selectedIds = detail!!.tags.map { it.id }.toSet(),
            onDismiss = { showTags = false },
            onSave = { chosen, newTagName ->
                scope.launch {
                    try {
                        var ids = chosen
                        if (!newTagName.isNullOrBlank()) {
                            ids = ids + repo.createTag(newTagName)
                        }
                        repo.setTags(noteId, ids.toList())
                        detail = fetchDetailConsistent()
                        message = "Đã lưu tag"
                    } catch (e: Exception) {
                        error = e.message ?: "Lưu tag thất bại"
                    }
                    showTags = false
                }
            },
        )
    }

    if (showRename && detail != null) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            containerColor = MalColors.MenuBg,
            title = { Text("Đổi tên ghi chú", color = MalColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    placeholder = { Text("Tên ghi chú", color = MalColors.TextSecondary) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MalColors.TextPrimary,
                        unfocusedTextColor = MalColors.TextPrimary,
                        focusedBorderColor = MalColors.Accent,
                        unfocusedBorderColor = MalColors.Border,
                        cursorColor = MalColors.Accent,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val newTitle = renameText.trim()
                    showRename = false
                    scope.launch {
                        try {
                            repo.setTitle(noteId, newTitle)
                            detail = fetchDetailConsistent()
                            message = if (newTitle.isEmpty()) "Đã bỏ tên tự đặt" else "Đã đổi tên"
                        } catch (e: Exception) {
                            error = e.message ?: "Đổi tên thất bại"
                        }
                    }
                }) { Text("Lưu", color = MalColors.Accent) }
            },
            dismissButton = {
                TextButton(onClick = { showRename = false }) {
                    Text("Hủy", color = MalColors.TextSecondary)
                }
            },
        )
    }

    if (showFormat) {
        AlertDialog(
            onDismissRequest = { showFormat = false },
            containerColor = MalColors.MenuBg,
            title = { Text("Định dạng", color = MalColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text("Phông chữ", color = MalColors.TextSecondary, fontSize = 13.sp)
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FONT_FAMILY_LABELS.forEachIndexed { idx, label ->
                            val selected = idx == fontFamilyIdx
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) MalColors.SurfaceHigh else Color.Transparent)
                                    .border(
                                        1.dp,
                                        if (selected) MalColors.Accent else MalColors.Border,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .clickable { fontFamilyIdx = idx }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    label,
                                    color = if (selected) MalColors.Accent else MalColors.TextPrimary,
                                    fontFamily = FONT_FAMILIES[idx],
                                    fontSize = 14.sp,
                                )
                            }
                        }
                    }
                    Text(
                        "Cỡ chữ",
                        color = MalColors.TextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FONT_SIZES.forEachIndexed { idx, size ->
                            val selected = idx == fontSizeIdx
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) MalColors.SurfaceHigh else Color.Transparent)
                                    .border(
                                        1.dp,
                                        if (selected) MalColors.Accent else MalColors.Border,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .clickable { fontSizeIdx = idx }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "$size",
                                    color = if (selected) MalColors.Accent else MalColors.TextPrimary,
                                    fontSize = 14.sp,
                                )
                            }
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp)
                            .clickable { bold = !bold }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("In đậm", color = MalColors.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(
                            if (bold) "Bật" else "Tắt",
                            color = if (bold) MalColors.Accent else MalColors.TextSecondary,
                            fontSize = 14.sp,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFormat = false }) {
                    Text("Xong", color = MalColors.Accent)
                }
            },
        )
    }

    if (showTemplate && detail != null) {
        AlertDialog(
            onDismissRequest = { showTemplate = false },
            containerColor = MalColors.MenuBg,
            title = { Text("Mẫu trang", color = MalColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    TEMPLATES.forEach { template ->
                        Text(
                            templateLabel(template),
                            color = if (detail!!.template == template) MalColors.Accent else MalColors.TextPrimary,
                            modifier = Modifier.fillMaxWidth().clickable {
                                scope.launch {
                                    try {
                                        repo.setTemplate(noteId, template)
                                        detail = fetchDetailConsistent()
                                    } catch (e: Exception) {
                                        error = e.message ?: "Đổi mẫu trang thất bại"
                                    }
                                }
                                showTemplate = false
                            }.padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTemplate = false }) {
                    Text("Đóng", color = MalColors.TextSecondary)
                }
            },
        )
    }

    if (showExportFormat) {
        AlertDialog(
            onDismissRequest = { showExportFormat = false },
            containerColor = MalColors.MenuBg,
            title = { Text("Lưu dưới dạng file", color = MalColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        "MalNote (.mnote) — đầy đủ trang, nét vẽ, đính kèm",
                        color = MalColors.TextPrimary,
                        modifier = Modifier.fillMaxWidth().clickable {
                            showExportFormat = false
                            saveAsLauncher.launch("${baseFileName()}.mnote")
                        }.padding(vertical = 13.dp),
                    )
                    Text(
                        "PDF (.pdf)",
                        color = MalColors.TextPrimary,
                        modifier = Modifier.fillMaxWidth().clickable {
                            showExportFormat = false
                            exportPdfLauncher.launch("${baseFileName()}.pdf")
                        }.padding(vertical = 13.dp),
                    )
                    Text(
                        "Word (.docx)",
                        color = MalColors.TextPrimary,
                        modifier = Modifier.fillMaxWidth().clickable {
                            showExportFormat = false
                            exportDocxLauncher.launch("${baseFileName()}.docx")
                        }.padding(vertical = 13.dp),
                    )
                    Text(
                        "Văn bản (.txt)",
                        color = MalColors.TextPrimary,
                        modifier = Modifier.fillMaxWidth().clickable {
                            showExportFormat = false
                            exportTxtLauncher.launch("${baseFileName()}.txt")
                        }.padding(vertical = 13.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showExportFormat = false }) {
                    Text("Đóng", color = MalColors.TextSecondary)
                }
            },
        )
    }

    if (showSortPages && detail != null) {
        AlertDialog(
            onDismissRequest = { showSortPages = false },
            containerColor = MalColors.MenuBg,
            title = { Text("Sắp xếp trang", color = MalColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    sortIds.forEachIndexed { index, pageId ->
                        val page = detail!!.pages.firstOrNull { it.id == pageId }
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Trang ${index + 1}: ${page?.bodyText?.lineSequence()?.firstOrNull()?.take(24) ?: ""}",
                                color = MalColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (index > 0) {
                                TextButton(onClick = {
                                    val copy = sortIds.toMutableList()
                                    val tmp = copy[index - 1]; copy[index - 1] = copy[index]; copy[index] = tmp
                                    sortIds = copy
                                }) { Text("↑", color = MalColors.TextPrimary, fontSize = 18.sp) }
                            }
                            if (index < sortIds.lastIndex) {
                                TextButton(onClick = {
                                    val copy = sortIds.toMutableList()
                                    val tmp = copy[index + 1]; copy[index + 1] = copy[index]; copy[index] = tmp
                                    sortIds = copy
                                }) { Text("↓", color = MalColors.TextPrimary, fontSize = 18.sp) }
                            }
                            TextButton(
                                onClick = {
                                    val targetId = pageId
                                    scope.launch {
                                        try {
                                            pendingSplitJob?.join()
                                            val deletingCurrent = targetId == loadedPageId
                                            if (!deletingCurrent) flushCurrentPage()
                                            repo.deletePage(targetId)
                                            val refreshed = fetchDetailConsistent()
                                            detail = refreshed
                                            sortIds = refreshed.pages.map { it.id }
                                            if (deletingCurrent) {
                                                val nextIdx = pageIndex.coerceAtMost(refreshed.pages.lastIndex)
                                                applyPage(refreshed.pages, nextIdx)
                                            } else {
                                                // A page before the active one may have
                                                // shifted its index; keep pointing at the
                                                // same loaded page id.
                                                val newIdx = refreshed.pages.indexOfFirst { it.id == loadedPageId }
                                                if (newIdx >= 0) pageIndex = newIdx
                                            }
                                            message = "Đã xóa trang"
                                        } catch (e: Exception) {
                                            error = e.message ?: "Xóa trang thất bại"
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            ) {
                                Text("Xóa", color = MalColors.Error, fontSize = 12.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showSortPages = false
                    scope.launch {
                        try {
                            pendingSplitJob?.join()
                            flushCurrentPage()
                            repo.reorderPages(noteId, sortIds)
                            val refreshed = fetchDetailConsistent()
                            detail = refreshed
                            applyPage(refreshed.pages, 0)
                            message = "Đã sắp xếp trang"
                        } catch (e: Exception) {
                            error = e.message ?: "Sắp xếp trang thất bại"
                        }
                    }
                }) { Text("Lưu", color = MalColors.Accent) }
            },
            dismissButton = {
                TextButton(onClick = { showSortPages = false }) {
                    Text("Hủy", color = MalColors.TextSecondary)
                }
            },
        )
    }
}

private fun templateLabel(template: String): String = when (template) {
    "lined" -> "Kẻ dòng"
    "grid" -> "Lưới ô"
    "dotted" -> "Chấm bi"
    else -> "Trắng"
}

@Composable
private fun ToolButton(iconRes: Int, desc: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (active) MalColors.SurfaceHigh else Color.Transparent)
            .clickable { onClick() }
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        VecIcon(iconRes, desc, size = 22.dp)
    }
}

@Composable
private fun PageAttachments(
    repo: NoteRepository,
    attachments: List<AttachmentDto>,
    onError: (String) -> Unit,
) {
    if (attachments.isEmpty()) return
    val context = LocalContext.current
    val images = attachments.filter { it.kind == "IMAGE" || it.kind == "CAMERA" }
    val others = attachments.filter { it.kind != "IMAGE" && it.kind != "CAMERA" }
    fun open(att: AttachmentDto) {
        val file = repo.mediaFile(att.relPath)
        if (!file.exists()) {
            onError("Không tìm thấy tệp đính kèm")
            return
        }
        try {
            openAttachment(context, file, att.mime)
        } catch (e: Exception) {
            onError(e.message ?: "Không mở được đính kèm")
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        if (images.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(images, key = { it.id }) { att ->
                    val path = remember(att.relPath) { repo.mediaFile(att.relPath).absolutePath }
                    val bitmap by produceState<Bitmap?>(null, path) {
                        value = withContext(Dispatchers.IO) { decodeSampled(path) }
                    }
                    val bmp = bitmap
                    if (bmp != null) {
                        androidx.compose.foundation.Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = att.kind,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 190.dp, height = 130.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, MalColors.Border, RoundedCornerShape(12.dp))
                                .clickable { open(att) },
                        )
                    }
                }
            }
        }
        others.forEach { att ->
            val label = when (att.kind) {
                "PDF" -> "PDF"
                "AUDIO" -> "Âm thanh"
                else -> att.kind
            }
            Text(
                "• $label · ${att.mime.ifBlank { "file" }} · ${(att.sizeBytes / 1024)} KB",
                color = MalColors.TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { open(att) }
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }
    }
}
