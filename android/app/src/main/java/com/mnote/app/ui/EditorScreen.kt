package com.mnote.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaRecorder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.mnote.app.data.NoteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.note_core.AttachmentDto
import uniffi.note_core.NoteDetail
import uniffi.note_core.PageDto
import uniffi.note_core.TagDto
import java.io.File

private val FONT_SIZES = listOf(13, 15, 17, 20, 24)
private val ALIGNS = listOf(TextAlign.Start, TextAlign.Center, TextAlign.End)
private val TEMPLATES = listOf("blank", "lined", "grid", "dotted")

private fun insertAtCursor(value: TextFieldValue, insertion: String): TextFieldValue {
    val start = minOf(value.selection.start, value.selection.end)
    val end = maxOf(value.selection.start, value.selection.end)
    val newText = value.text.substring(0, start) + insertion + value.text.substring(end)
    return TextFieldValue(newText, TextRange(start + insertion.length))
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
    val nums = Regex("""-?\d+""").findAll(json).map { it.value.toFloat() }.toList()
    val points = nums.chunked(2).filter { it.size == 2 }.map { Offset(it[0], it[1]) }
    return if (points.isEmpty()) emptyList() else listOf(points)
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

/** Reference images 2 & 5: editor with top bar, page indicator and bottom toolbar. */
@Composable
fun EditorScreen(
    repo: NoteRepository,
    noteId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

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
    var sortIds by remember { mutableStateOf<List<String>>(emptyList()) }

    var fontSizeIdx by remember { mutableIntStateOf(2) } // 17sp, như ảnh mẫu
    var alignIdx by remember { mutableIntStateOf(0) }
    var bold by remember { mutableStateOf(false) }
    var drawMode by remember { mutableStateOf(false) }
    var strokes by remember(noteId) { mutableStateOf<List<List<Offset>>>(emptyList()) }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }

    var allTags by remember { mutableStateOf<List<TagDto>>(emptyList()) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var recording by remember { mutableStateOf(false) }

    val currentPage: PageDto? = detail?.pages?.getOrNull(pageIndex)

    fun goToPage(index: Int) {
        val target = detail?.pages?.getOrNull(index) ?: return
        pageIndex = index
        loadedPageId = target.id
        savedText = target.bodyText
        field = TextFieldValue(target.bodyText, TextRange(target.bodyText.length))
        strokes = strokesFromJson(target.strokesJson)
        currentStroke = emptyList()
    }

    fun refreshDetail() {
        scope.launch {
            try {
                detail = repo.getNote(noteId)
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

    // Initial load
    LaunchedEffect(noteId) {
        try {
            val loaded = repo.getNote(noteId)
            detail = loaded
            val first = loaded.pages.firstOrNull()
            if (first != null) {
                loadedPageId = first.id
                savedText = first.bodyText
                field = TextFieldValue(first.bodyText, TextRange(first.bodyText.length))
                strokes = strokesFromJson(first.strokesJson)
            }
            pageIndex = 0
        } catch (e: Exception) {
            error = e.message ?: "Không tải được ghi chú"
        }
    }

    // Debounced autosave (500ms) into the Rust core; undo stack lives there too.
    LaunchedEffect(field.text) {
        val pid = loadedPageId ?: return@LaunchedEffect
        if (detail == null || field.text == savedText) return@LaunchedEffect
        delay(600)
        try {
            repo.savePageText(noteId, pid, field.text)
            savedText = field.text
            detail = repo.getNote(noteId)
        } catch (e: Exception) {
            error = e.message ?: "Lưu thất bại"
        }
    }

    LaunchedEffect(showTags) {
        if (showTags) {
            allTags = try { repo.listTags() } catch (e: Exception) { emptyList() }
        }
    }

    Box(Modifier.fillMaxSize().background(MalColors.Bg)) {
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
                        // Top bar
                        Row(
                            Modifier.fillMaxWidth().height(56.dp)
                                .background(MalColors.Bg)
                                .border(0.dp, Color.Transparent),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = onBack) {
                                VecIcon(MalIcons.Back, "Quay lại")
                            }
                            Text(
                                d.title.ifBlank { "(Chưa có tiêu đề)" },
                                color = MalColors.TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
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

                    // Page body
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .pointerInput(currentPage?.id) {
                                var dragTotal = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { dragTotal = 0f },
                                    onDragEnd = {
                                        when {
                                            dragTotal < -120f -> goToPage(pageIndex + 1)
                                            dragTotal > 120f -> goToPage(pageIndex - 1)
                                        }
                                    },
                                    onHorizontalDrag = { _, dragAmount -> dragTotal += dragAmount },
                                )
                            },
                    ) {
                        if (d.template == "lined") {
                            Canvas(Modifier.fillMaxSize()) {
                                val step = (FONT_SIZES[fontSizeIdx].toFloat() * 1.6f).dp.toPx()
                                var y = step
                                while (y < size.height) {
                                    drawLine(MalColors.Border.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 1f)
                                    y += step
                                }
                            }
                        }
                        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
                            androidx.compose.foundation.text.BasicTextField(
                                value = field,
                                onValueChange = { field = it },
                                readOnly = readingMode || drawMode,
                                textStyle = TextStyle(
                                    color = MalColors.TextPrimary,
                                    fontSize = FONT_SIZES[fontSizeIdx].sp,
                                    lineHeight = (FONT_SIZES[fontSizeIdx] * 1.5f).sp,
                                    fontFamily = FontFamily.Cursive,
                                    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                                    textAlign = ALIGNS[alignIdx],
                                ),
                                cursorBrush = SolidColor(MalColors.TextPrimary),
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                            PageAttachments(repo, d.attachments.filter { it.pageId == currentPage?.id })
                        }

                        if (drawMode) {
                            Canvas(
                                Modifier
                                    .fillMaxSize()
                                    .pointerInput(Unit) {
                                        detectDragGestures(
                                            onDragStart = { offset -> currentStroke = listOf(offset) },
                                            onDrag = { change, _ -> currentStroke = currentStroke + change.position },
                                            onDragEnd = {
                                                if (currentStroke.isNotEmpty()) {
                                                    strokes = strokes + listOf(currentStroke)
                                                    currentStroke = emptyList()
                                                    val pid = currentPage?.id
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

                        // Page indicator 1/2 (bottom-right of the page) + add-page button
                        Row(
                            Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${pageIndex + 1}/${d.pages.size.coerceAtLeast(1)}",
                                color = MalColors.TextSecondary,
                                fontSize = 11.sp,
                            )
                            TextButton(onClick = {
                                scope.launch {
                                    try {
                                        val newPage = repo.addPage(noteId)
                                        detail = repo.getNote(noteId)
                                        goToPage(detail!!.pages.lastIndex)
                                        @Suppress("UNUSED_VARIABLE") val unused = newPage
                                    } catch (e: Exception) {
                                        error = e.message ?: "Thêm trang thất bại"
                                    }
                                }
                            }) {
                                Text("+ Trang", color = MalColors.TextSecondary, fontSize = 11.sp)
                            }
                        }
                    }

                    // Next-page peek with divider (like the reference)
                    val nextPage = d.pages.getOrNull(pageIndex + 1)
                    if (nextPage != null) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .background(Color(0xFF0B0B0D))
                                .clickable { goToPage(pageIndex + 1) }
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                        ) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(MalColors.Border))
                            Text(
                                nextPage.bodyText,
                                color = MalColors.TextSecondary.copy(alpha = 0.55f),
                                fontFamily = FontFamily.Cursive,
                                fontSize = 13.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }

                    if (!fullscreen) {
                        // Bottom toolbar
                        Row(
                            Modifier.fillMaxWidth().height(54.dp).background(MalColors.Surface),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            ToolButton(MalIcons.ToolPen, "Bút vẽ", drawMode) { drawMode = !drawMode }
                            ToolButton(MalIcons.Checklist, "Checklist", false) {
                                drawMode = false
                                field = insertAtCursor(field, "- [ ] ")
                            }
                            ToolButton(MalIcons.Align, "Căn lề", false) {
                                alignIdx = (alignIdx + 1) % ALIGNS.size
                            }
                            ToolButton(MalIcons.FormatT, "Đậm", bold) { bold = !bold }
                            ToolButton(MalIcons.TextBox, "Hộp văn bản", false) {
                                drawMode = false
                                field = insertAtCursor(field, "\n\n")
                            }
                            TextButton(onClick = { fontSizeIdx = (fontSizeIdx + 1) % FONT_SIZES.size }) {
                                Text(
                                    "${FONT_SIZES[fontSizeIdx]} ▾",
                                    color = MalColors.TextPrimary,
                                    fontSize = 15.sp,
                                )
                            }
                            ToolButton(MalIcons.Undo, "Hoàn tác", false) {
                                scope.launch {
                                    try {
                                        val page = repo.undo(noteId)
                                        if (page != null && page.id == loadedPageId) {
                                            field = TextFieldValue(page.bodyText, TextRange(page.bodyText.length))
                                            savedText = page.bodyText
                                            detail = repo.getNote(noteId)
                                        }
                                    } catch (e: Exception) {
                                        error = e.message ?: "Hoàn tác thất bại"
                                    }
                                }
                            }
                            ToolButton(MalIcons.Redo, "Làm lại", false) {
                                scope.launch {
                                    try {
                                        val page = repo.redo(noteId)
                                        if (page != null && page.id == loadedPageId) {
                                            field = TextFieldValue(page.bodyText, TextRange(page.bodyText.length))
                                            savedText = page.bodyText
                                            detail = repo.getNote(noteId)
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
                            color = if (error != null) Color(0xFFFF8A80) else MalColors.TextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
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
                onPageSettings = { showOverflow = false; showTemplate = true },
                onFullscreen = { showOverflow = false; fullscreen = true },
                onTag = { showOverflow = false; showTags = true },
                onSaveAsFile = { showOverflow = false; showExportFormat = true },
                onToggleStar = {
                    val target = !detail!!.isStarred
                    scope.launch {
                        try {
                            repo.setStarred(noteId, target)
                            detail = repo.getNote(noteId)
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
                    field = insertAtCursor(field, "\n\n")
                },
            )
        }

        if (fullscreen) {
            IconButton(
                onClick = { fullscreen = false },
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            ) {
                VecIcon(MalIcons.More, "Thoát toàn màn hình", tint = MalColors.TextSecondary, size = 20.dp)
            }
        }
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
                        detail = repo.getNote(noteId)
                        message = "Đã lưu tag"
                    } catch (e: Exception) {
                        error = e.message ?: "Lưu tag thất bại"
                    }
                    showTags = false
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
                                        detail = repo.getNote(noteId)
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
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            repo.reorderPages(noteId, sortIds)
                            detail = repo.getNote(noteId)
                            goToPage(0)
                            message = "Đã sắp xếp trang"
                        } catch (e: Exception) {
                            error = e.message ?: "Sắp xếp trang thất bại"
                        }
                    }
                    showSortPages = false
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
private fun PageAttachments(repo: NoteRepository, attachments: List<AttachmentDto>) {
    if (attachments.isEmpty()) return
    val images = attachments.filter { it.kind == "IMAGE" || it.kind == "CAMERA" }
    val others = attachments.filter { it.kind != "IMAGE" && it.kind != "CAMERA" }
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
                                .border(1.dp, MalColors.Border, RoundedCornerShape(12.dp)),
                        )
                    }
                }
            }
        }
        others.forEach { att ->
            Text(
                "• ${att.kind} · ${att.mime.ifBlank { "file" }} · ${(att.sizeBytes / 1024)} KB",
                color = MalColors.TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(vertical = 3.dp),
            )
        }
    }
}
