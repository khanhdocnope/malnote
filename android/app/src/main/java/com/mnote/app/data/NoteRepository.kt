package com.mnote.app.data

import android.content.Context
import android.graphics.BitmapFactory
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

    suspend fun setStarred(noteId: String, starred: Boolean) =
        withContext(Dispatchers.IO) { core.setStarred(noteId, starred) }

    suspend fun setTemplate(noteId: String, template: String) =
        withContext(Dispatchers.IO) { core.setTemplate(noteId, template) }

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
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        } ?: return@withContext null
        attachFileInternal(noteId, pageId, dest, kind, mime)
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
        source.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
        attachFileInternal(noteId, pageId, dest, kind, mime)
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
        core.exportMnote(noteId, tmp.absolutePath)
        appContext.contentResolver.openOutputStream(destUri)?.use { out ->
            tmp.inputStream().use { it.copyTo(out) }
        }
        tmp.delete()
    }

    suspend fun exportTextFile(noteId: String): File = withContext(Dispatchers.IO) {
        val tmp = File(appContext.cacheDir, "export-$noteId.txt")
        core.exportText(noteId, tmp.absolutePath)
        tmp
    }

    suspend fun importMnoteFromUri(uri: Uri): String = withContext(Dispatchers.IO) {
        val tmp = File(appContext.cacheDir, "import-${UUID.randomUUID()}.mnote")
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { input.copyTo(it) }
        } ?: error("cannot open picked file")
        val id = core.importMnote(tmp.absolutePath)
        tmp.delete()
        id
    }
}
