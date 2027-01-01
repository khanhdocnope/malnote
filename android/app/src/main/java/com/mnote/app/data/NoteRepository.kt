package com.mnote.app.data

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.note_core.AttachmentDto
import uniffi.note_core.NoteCore
import uniffi.note_core.NoteDetail
import uniffi.note_core.NoteSummary
import uniffi.note_core.PageDto
import uniffi.note_core.SortDirection
import uniffi.note_core.SortField
import java.io.File
import java.util.UUID

/**
 * Thin IO wrapper around the Rust [NoteCore]. Every call hops to Dispatchers.IO
 * and only DTOs / file paths cross the FFI boundary — never whole media files —
 * so a 2 GB RAM device does not spike while scrolling the list.
 */
class NoteRepository(context: Context) {

    private val appContext: Context = context.applicationContext

    val mediaDir: File = File(appContext.filesDir, "media").apply { mkdirs() }

    val core: NoteCore = NoteCore(
        dbPath = File(appContext.filesDir, "malnote.db").absolutePath,
        mediaDir = mediaDir.absolutePath,
    )

    suspend fun listNotes(
        folderId: String? = null,
        query: String? = null,
        tagId: String? = null,
        sortField: SortField = SortField.UPDATED_AT,
        direction: SortDirection = SortDirection.DESC,
        cursorValue: String? = null,
        cursorId: String? = null,
        limit: Long = 50,
    ): Pair<List<NoteSummary>, Long> = withContext(Dispatchers.IO) {
        val result = core.listNotes(folderId, query, tagId, sortField, direction, cursorValue, cursorId, limit)
        result.items to result.total
    }

    suspend fun countNotes(folderId: String? = null): Long =
        withContext(Dispatchers.IO) { core.countNotes(folderId) }

    suspend fun createNote(folderId: String?, title: String): String =
        withContext(Dispatchers.IO) { core.createNote(folderId, title) }

    suspend fun getNote(noteId: String): NoteDetail =
        withContext(Dispatchers.IO) { core.getNote(noteId) }

    suspend fun savePageText(noteId: String, pageId: String, text: String): PageDto =
        withContext(Dispatchers.IO) { core.savePageText(noteId, pageId, text) }

    suspend fun savePageStrokes(noteId: String, pageId: String, strokesJson: String): PageDto =
        withContext(Dispatchers.IO) { core.savePageStrokes(noteId, pageId, strokesJson) }

    suspend fun addPage(noteId: String): PageDto =
        withContext(Dispatchers.IO) { core.addPage(noteId) }

    suspend fun deletePage(pageId: String) =
        withContext(Dispatchers.IO) { core.deletePage(pageId) }

    suspend fun reorderPages(noteId: String, orderedPageIds: List<String>) =
        withContext(Dispatchers.IO) { core.reorderPages(noteId, orderedPageIds) }

    suspend fun setTitle(noteId: String, title: String) =
        withContext(Dispatchers.IO) { core.setTitle(noteId, title) }

    suspend fun setStarred(noteId: String, starred: Boolean) =
        withContext(Dispatchers.IO) { core.setStarred(noteId, starred) }

    suspend fun listTrash(): List<NoteSummary> =
        withContext(Dispatchers.IO) { core.listTrash() }

    suspend fun restoreNote(noteId: String) =
        withContext(Dispatchers.IO) { core.restoreNote(noteId) }

    suspend fun purgeNote(noteId: String) =
        withContext(Dispatchers.IO) { core.purgeNote(noteId) }

    suspend fun setTemplate(noteId: String, template: String) =
        withContext(Dispatchers.IO) { core.setTemplate(noteId, template) }

    suspend fun setFormat(
        noteId: String,
        fontSize: Long,
        fontFamily: String,
        textAlign: String,
        isBold: Boolean,
    ) = withContext(Dispatchers.IO) {
        core.setFormat(noteId, fontSize, fontFamily, textAlign, isBold)
    }

    suspend fun softDelete(noteId: String) =
        withContext(Dispatchers.IO) { core.softDelete(noteId) }

    suspend fun searchNotes(query: String, limit: Long = 50, offset: Long = 0): List<NoteSummary> =
        withContext(Dispatchers.IO) { core.searchNotes(query, limit, offset) }

    suspend fun undo(noteId: String): PageDto? =
        withContext(Dispatchers.IO) { core.undo(noteId) }

    suspend fun redo(noteId: String): PageDto? =
        withContext(Dispatchers.IO) { core.redo(noteId) }

    suspend fun listFolders() = withContext(Dispatchers.IO) { core.listFolders() }

    suspend fun createFolder(name: String, parentId: String? = null): String =
        withContext(Dispatchers.IO) { core.createFolder(name, parentId) }

    suspend fun listTags() = withContext(Dispatchers.IO) { core.listTags() }

    suspend fun createTag(name: String): String =
        withContext(Dispatchers.IO) { core.createTag(name) }

    suspend fun setTags(noteId: String, tagIds: List<String>) =
        withContext(Dispatchers.IO) { core.setTags(noteId, tagIds) }

    fun mediaFile(relPath: String): File = File(mediaDir, relPath)

    /** Copy a picked/captured file into app storage and register the attachment. */
    suspend fun attachFromUri(
        noteId: String,
        pageId: String?,
        uri: Uri,
        kind: String,
    ): AttachmentDto? = withContext(Dispatchers.IO) {
        val mime = appContext.contentResolver.getType(uri) ?: defaultMime(kind)
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            ?: uri.path?.substringAfterLast('.', "bin")
            ?: "bin"
        val fileName = "${UUID.randomUUID()}.$ext"
        val dest = File(mediaDir, fileName)
        try {
            val copied = appContext.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
                true
            } ?: false
            if (!copied) error("Không mở được tệp đã chọn")
            attachFileInternal(noteId, pageId, dest, kind, mime)
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
    }

    /** Register a file that is already on disk (camera capture, voice recording). */
    suspend fun attachFile(
        noteId: String,
        pageId: String?,
        source: File,
        kind: String,
        mime: String,
    ): AttachmentDto? = withContext(Dispatchers.IO) {
        val dest = File(mediaDir, "${UUID.randomUUID()}.${source.extension.ifBlank { "bin" }}")
        try {
            source.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
            attachFileInternal(noteId, pageId, dest, kind, mime)
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
    }

    private fun attachFileInternal(
        noteId: String,
        pageId: String?,
        file: File,
        kind: String,
        mime: String,
    ): AttachmentDto? {
        val (width, height) = imageSize(file)
        core.addAttachment(
            noteId = noteId,
            pageId = pageId,
            kind = kind,
            relPath = file.name,
            mime = mime,
            sizeBytes = file.length(),
            width = width.toLong(),
            height = height.toLong(),
            durationMs = null,
        )
        return core.getNote(noteId).attachments.lastOrNull { it.relPath == file.name }
    }

    private fun imageSize(file: File): Pair<Int, Int> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        return opts.outWidth.coerceAtLeast(0) to opts.outHeight.coerceAtLeast(0)
    }

    private fun defaultMime(kind: String): String = when (kind) {
        "PDF" -> "application/pdf"
        "AUDIO" -> "audio/*"
        else -> "image/jpeg"
    }

    /** Export the note as .mnote into a cache file, then copy it to [destUri] (SAF). */
    suspend fun exportMnoteToUri(noteId: String, destUri: Uri) = withContext(Dispatchers.IO) {
        val tmp = File(appContext.cacheDir, "export-$noteId.mnote")
        try {
            core.exportMnote(noteId, tmp.absolutePath)
            val out = appContext.contentResolver.openOutputStream(destUri)
                ?: error("Không mở được tệp đích")
            out.use { tmp.inputStream().use { it.copyTo(out) } }
        } finally {
            tmp.delete()
        }
    }

    suspend fun exportTextFile(noteId: String): File = withContext(Dispatchers.IO) {
        val tmp = File(appContext.cacheDir, "export-$noteId.txt")
        core.exportText(noteId, tmp.absolutePath)
        tmp
    }

    /** Word (.docx) export, generated by the Rust core. */
    suspend fun exportDocxFile(noteId: String): File = withContext(Dispatchers.IO) {
        val tmp = File(appContext.cacheDir, "export-$noteId.docx")
        core.exportDocx(noteId, tmp.absolutePath)
        tmp
    }

    suspend fun copyFileToUri(file: File, uri: Uri) = withContext(Dispatchers.IO) {
        val out = appContext.contentResolver.openOutputStream(uri)
            ?: error("Không mở được tệp đích")
        out.use { file.inputStream().use { it.copyTo(out) } }
    }

    /**
     * PDF export via Android's PdfDocument, rendered page by page so only one
     * page's lines are on the canvas at a time (low-RAM friendly, and system
     * fonts handle Vietnamese diacritics correctly).
     */
    suspend fun exportPdfFile(noteId: String): File = withContext(Dispatchers.IO) {
        val detail = core.getNote(noteId)
        val outFile = File(appContext.cacheDir, "export-$noteId.pdf")
        val doc = PdfDocument()
        try {
        val pageWidth = 595 // A4
        val pageHeight = 842
        val margin = 48f
        val contentWidth = pageWidth - margin * 2
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 22f
            color = Color.BLACK
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT
            textSize = 13f
            color = Color.BLACK
        }
        val lineHeight = (bodyPaint.fontMetrics.descent - bodyPaint.fontMetrics.ascent) * 1.35f
        val usableHeight = pageHeight - margin * 2
        val linesPerPage = (usableHeight / lineHeight).toInt().coerceAtLeast(1)
        val titleLines = if (detail.title.isBlank()) emptyList()
            else wrapText(detail.title, titlePaint, contentWidth).take(2)
        val titleBlockHeight = if (titleLines.isEmpty()) 0f
            else titleLines.size * (titlePaint.fontMetrics.descent - titlePaint.fontMetrics.ascent) * 1.3f + 24f
        val firstPageLines = ((usableHeight - titleBlockHeight) / lineHeight).toInt().coerceAtLeast(1)

        var pageNumber = 1
        fun drawPage(lines: List<String>, withTitle: Boolean) {
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber++).create()
            val page = doc.startPage(info)
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            var y = margin
            if (withTitle) {
                val titleLineHeight =
                    (titlePaint.fontMetrics.descent - titlePaint.fontMetrics.ascent) * 1.3f
                titleLines.forEach { line ->
                    y += titleLineHeight
                    canvas.drawText(line, margin, y - titlePaint.fontMetrics.descent, titlePaint)
                }
                y += 24f
            }
            lines.forEach { line ->
                y += lineHeight
                canvas.drawText(line, margin, y - bodyPaint.fontMetrics.descent, bodyPaint)
            }
            doc.finishPage(page)
        }

        if (detail.pages.isEmpty()) {
            drawPage(emptyList(), withTitle = true)
        }
        detail.pages.forEachIndexed { index, page ->
            val wrapped = wrapText(page.bodyText, bodyPaint, contentWidth).ifEmpty { listOf("") }
            var rest = wrapped
            var firstChunk = true
            while (rest.isNotEmpty()) {
                val cap = if (index == 0 && firstChunk) firstPageLines else linesPerPage
                val chunk = rest.take(cap)
                drawPage(chunk, withTitle = index == 0 && firstChunk)
                rest = rest.drop(cap)
                firstChunk = false
            }
        }
        if (detail.attachments.isNotEmpty()) {
            val lines = mutableListOf("", "Đính kèm:")
            detail.attachments.forEach { att ->
                lines.addAll(wrapText("- ${att.relPath} (${att.kind}, ${att.sizeBytes} bytes)", bodyPaint, contentWidth))
            }
            lines.chunked(linesPerPage).forEach { drawPage(it, withTitle = false) }
        }

        outFile.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        outFile
    }

    private fun wrapText(text: String, paint: Paint, width: Float): List<String> {
        val result = mutableListOf<String>()
        for (paragraph in text.split("\n")) {
            if (paragraph.isBlank()) {
                result.add("")
                continue
            }
            var current = ""
            for (word in paragraph.split(" ")) {
                if (word.isEmpty()) continue
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) <= width) {
                    current = candidate
                    continue
                }
                if (current.isNotEmpty()) {
                    result.add(current)
                    current = ""
                }
                if (paint.measureText(word) <= width) {
                    current = word
                    continue
                }
                var rest = word
                while (paint.measureText(rest) > width) {
                    var end = rest.length.coerceAtLeast(1)
                    while (end > 1 && paint.measureText(rest.substring(0, end)) > width) end--
                    result.add(rest.substring(0, end))
                    rest = rest.substring(end)
                }
                current = rest
            }
            if (current.isNotEmpty()) result.add(current)
        }
        return result
    }

    suspend fun importMnoteFromUri(uri: Uri): String = withContext(Dispatchers.IO) {
        val tmp = File(appContext.cacheDir, "import-${UUID.randomUUID()}.mnote")
        try {
            val input = appContext.contentResolver.openInputStream(uri)
                ?: error("Không mở được tệp đã chọn")
            input.use { src -> tmp.outputStream().use { out -> src.copyTo(out) } }
            core.importMnote(tmp.absolutePath)
        } finally {
            tmp.delete()
        }
    }
}
