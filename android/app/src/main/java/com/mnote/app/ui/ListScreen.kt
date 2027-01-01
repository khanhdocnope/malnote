package com.mnote.app.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mnote.app.data.NoteRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uniffi.note_core.FolderDto
import uniffi.note_core.NoteSummary
import uniffi.note_core.SortDirection
import uniffi.note_core.SortField

private fun displayName(context: Context, uri: Uri): String {
    var name: String? = null
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) name = c.getString(0)
    }
    return name ?: uri.lastPathSegment ?: "PDF"
}

private fun sortLabel(field: SortField): String = when (field) {
    SortField.UPDATED_AT -> "Ngày sửa đổi"
    SortField.CREATED_AT -> "Ngày tạo"
    SortField.TITLE -> "Tên"
}

private fun cursorValueOf(item: NoteSummary, field: SortField): String = when (field) {
    SortField.UPDATED_AT -> item.updatedAt.toString()
    SortField.CREATED_AT -> item.createdAt.toString()
    SortField.TITLE -> item.title
}

/** Reference image 1: folder list with header, toolbar, sort row and FAB. */
@Composable
fun ListScreen(
    repo: NoteRepository,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    onOpenNote: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var items by remember { mutableStateOf<List<NoteSummary>>(emptyList()) }
    var total by remember { mutableLongStateOf(0L) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    // Saved across opening a note so Back returns to the same folder/search/sort.
    var sortField by rememberSaveable { mutableStateOf(SortField.UPDATED_AT) }
    var direction by rememberSaveable { mutableStateOf(SortDirection.DESC) }
    var folderId by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }

    var folders by remember { mutableStateOf<List<FolderDto>>(emptyList()) }
    var showFolders by remember { mutableStateOf(false) }
    var showNewFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var folderName by rememberSaveable { mutableStateOf("Thư mục") }
    var overflowOpen by remember { mutableStateOf(false) }
    var showTheme by remember { mutableStateOf(false) }

    var showTrash by remember { mutableStateOf(false) }
    var trash by remember { mutableStateOf<List<NoteSummary>>(emptyList()) }
    var pendingPurge by remember { mutableStateOf<NoteSummary?>(null) }
    var loadJob by remember { mutableStateOf<Job?>(null) }

    fun loadPage(reset: Boolean) {
        // A reset supersedes whatever was loading; concurrent appends are
        // dropped so items are never duplicated or appended to a stale list.
        if (!reset && loadJob?.isActive == true) return
        if (reset) loadJob?.cancel()
        loadJob = scope.launch {
            loading = true
            try {
                if (query.isNotBlank()) {
                    if (reset) {
                        val found = repo.searchNotes(query.trim(), 50, 0)
                        items = found
                        total = found.size.toLong()
                        hasMore = false
                    }
                } else {
                    val last = items.lastOrNull()
                    val (page, newTotal) = repo.listNotes(
                        folderId = folderId,
                        sortField = sortField,
                        direction = direction,
                        cursorValue = if (reset) null else last?.let { cursorValueOf(it, sortField) },
                        cursorId = if (reset) null else last?.id,
                        limit = 50,
                    )
                    items = if (reset) page else items + page
                    total = newTotal
                    hasMore = items.size.toLong() < newTotal
                }
                error = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Lỗi tải danh sách"
            } finally {
                loading = false
            }
        }
    }

    if (showTheme) {
        ThemeDialog(
            current = themeMode,
            onDismiss = { showTheme = false },
            onSelect = { onThemeChange(it) },
        )
    }

    val importMnoteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    repo.importMnoteFromUri(uri)
                    message = "Đã nhập ghi chú"
                    loadPage(true)
                } catch (e: Exception) {
                    error = e.message ?: "Nhập file thất bại"
                }
            }
        }
    }

    val importPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val title = displayName(context, uri).removeSuffix(".pdf")
                    val noteId = repo.createNote(null, title)
                    repo.attachFromUri(noteId, null, uri, "PDF")
                    onOpenNote(noteId)
                } catch (e: Exception) {
                    error = e.message ?: "Không mở được PDF"
                }
            }
        }
    }

    LaunchedEffect(sortField, direction, folderId) { loadPage(true) }
    LaunchedEffect(query) {
        if (searchOpen) {
            delay(400)
            loadPage(true)
        }
    }
    LaunchedEffect(showFolders) {
        if (showFolders) {
            folders = try { repo.listFolders() } catch (e: Exception) { emptyList() }
        }
    }

    suspend fun reloadTrash() {
        trash = try { repo.listTrash() } catch (e: Exception) { emptyList() }
    }
    LaunchedEffect(showTrash) {
        if (showTrash) reloadTrash()
    }
    LaunchedEffect(message) {
        if (message != null) { delay(3000); message = null }
    }
    LaunchedEffect(error) {
        if (error != null) { delay(5000); error = null }
    }

    Box(Modifier.fillMaxSize().background(MalColors.Bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Column(Modifier.fillMaxSize()) {
            // Header
            Column(
                Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    folderName,
                    style = MaterialTheme.typography.displayLarge.copy(fontSize = 38.sp),
                    color = MalColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Text(
                    "$total ghi chú",
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 15.sp,
                    color = MalColors.TextSecondary,
                )
            }

            // Toolbar
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { showFolders = true }) {
                    VecIcon(MalIcons.Menu, "Thư mục")
                }
                Box(Modifier.weight(1f))
                IconButton(onClick = { importPdfLauncher.launch(arrayOf("application/pdf")) }) {
                    VecIcon(MalIcons.PdfPlus, "Tạo từ PDF")
                }
                IconButton(onClick = {
                    if (searchOpen) {
                        searchOpen = false
                        query = ""
                        // Closing search must reload the normal list; the
                        // query LaunchedEffect is inactive once search is closed.
                        loadPage(true)
                    } else {
                        searchOpen = true
                    }
                }) {
                    VecIcon(MalIcons.Search, "Tìm kiếm")
                }
                Box {
                    IconButton(onClick = { overflowOpen = true }) {
                        VecIcon(MalIcons.More, "Thêm")
                    }
                    DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Nhập file .mnote") },
                            onClick = {
                                overflowOpen = false
                                importMnoteLauncher.launch(arrayOf("application/octet-stream", "application/zip", "*/*"))
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Thư mục mới") },
                            onClick = { overflowOpen = false; showNewFolder = true },
                        )
                        DropdownMenuItem(
                            text = { Text("Thùng rác") },
                            onClick = { overflowOpen = false; showTrash = true },
                        )
                        DropdownMenuItem(
                            text = { Text("Giao diện") },
                            onClick = { overflowOpen = false; showTheme = true },
                        )
                    }
                }
            }

            if (searchOpen) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Tìm toàn văn…", color = MalColors.TextSecondary) },
                    leadingIcon = { VecIcon(MalIcons.Search, null, tint = MalColors.TextSecondary, size = 20.dp) },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MalColors.TextPrimary,
                        unfocusedTextColor = MalColors.TextPrimary,
                        focusedBorderColor = MalColors.Border,
                        unfocusedBorderColor = MalColors.Border,
                        focusedContainerColor = MalColors.Surface,
                        unfocusedContainerColor = MalColors.Surface,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            // Sort row
            Row(
                Modifier.fillMaxWidth().padding(end = 16.dp, top = 2.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.clickable {
                        sortField = when (sortField) {
                            SortField.UPDATED_AT -> SortField.CREATED_AT
                            SortField.CREATED_AT -> SortField.TITLE
                            SortField.TITLE -> SortField.UPDATED_AT
                        }
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VecIcon(MalIcons.Sort, "Sắp xếp", tint = MalColors.TextSecondary, size = 20.dp)
                    Text(
                        sortLabel(sortField),
                        color = MalColors.TextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(start = 6.dp, end = 10.dp),
                    )
                }
                Box(Modifier.width(1.dp).height(18.dp).background(MalColors.Border))
                IconButton(onClick = {
                    direction = if (direction == SortDirection.DESC) SortDirection.ASC else SortDirection.DESC
                }) {
                    VecIcon(
                        if (direction == SortDirection.DESC) MalIcons.ArrowDown else MalIcons.ArrowUp,
                        "Đảo chiều sắp xếp",
                        tint = MalColors.TextSecondary,
                        size = 20.dp,
                    )
                }
            }

            when {
                loading && items.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MalColors.TextSecondary)
                    }
                }
                items.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "Chưa có ghi chú nào",
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 18.sp,
                            color = MalColors.TextSecondary,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 110.dp),
                    ) {
                        itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                            if (index == items.lastIndex && hasMore && query.isBlank()) {
                                LaunchedEffect(item.id) { loadPage(false) }
                            }
                            NoteRow(item) { onOpenNote(item.id) }
                        }
                    }
                }
            }
        }

        if (error != null || message != null) {
            Text(
                error ?: message ?: "",
                color = if (error != null) MalColors.Error else MalColors.TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, bottom = 24.dp, end = 100.dp),
            )
        }

        FloatingActionButton(
            onClick = {
                scope.launch {
                    try {
                        val id = repo.createNote(folderId, "")
                        onOpenNote(id)
                    } catch (e: Exception) {
                        error = e.message ?: "Không tạo được ghi chú"
                    }
                }
            },
            containerColor = MalColors.FabBg,
            contentColor = MalColors.Accent,
            shape = CircleShape,
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).size(62.dp),
        ) {
            VecIcon(MalIcons.PenFab, "Ghi chú mới", tint = MalColors.Accent, size = 26.dp)
        }
    }

    if (showFolders) {
        AlertDialog(
            onDismissRequest = { showFolders = false },
            containerColor = MalColors.MenuBg,
            title = { Text("Thư mục", color = MalColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        "Tất cả ghi chú",
                        color = MalColors.TextPrimary,
                        modifier = Modifier.fillMaxWidth().clickable {
                            folderId = null; folderName = "Thư mục"; showFolders = false
                        }.padding(vertical = 12.dp),
                    )
                    folders.forEach { folder ->
                        Text(
                            folder.name,
                            color = MalColors.TextPrimary,
                            modifier = Modifier.fillMaxWidth().clickable {
                                folderId = folder.id; folderName = folder.name; showFolders = false
                            }.padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFolders = false; showNewFolder = true }) {
                    Text("Thư mục mới", color = MalColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showFolders = false }) {
                    Text("Đóng", color = MalColors.TextSecondary)
                }
            },
        )
    }

    if (showNewFolder) {
        AlertDialog(
            onDismissRequest = { showNewFolder = false },
            containerColor = MalColors.MenuBg,
            title = { Text("Thư mục mới", color = MalColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    placeholder = { Text("Tên thư mục", color = MalColors.TextSecondary) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MalColors.TextPrimary,
                        unfocusedTextColor = MalColors.TextPrimary,
                        focusedBorderColor = MalColors.Border,
                        unfocusedBorderColor = MalColors.Border,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            repo.createFolder(newFolderName)
                            message = "Đã tạo thư mục"
                        } catch (e: Exception) {
                            error = e.message ?: "Không tạo được thư mục"
                        }
                        showNewFolder = false
                        newFolderName = ""
                    }
                }) { Text("Tạo", color = MalColors.Accent) }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolder = false }) {
                    Text("Hủy", color = MalColors.TextSecondary)
                }
            },
        )
    }

    if (showTrash) {
        AlertDialog(
            onDismissRequest = { showTrash = false },
            containerColor = MalColors.MenuBg,
            title = { Text("Thùng rác", color = MalColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                if (trash.isEmpty()) {
                    Text("Thùng rác trống", color = MalColors.TextSecondary)
                } else {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        trash.forEach { note ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                                Text(
                                    note.title.ifBlank { "(Không tiêu đề)" },
                                    color = MalColors.TextPrimary,
                                    fontSize = 16.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    formatShortDate(note.updatedAt),
                                    color = MalColors.TextSecondary,
                                    fontSize = 12.sp,
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            try {
                                                repo.restoreNote(note.id)
                                                message = "Đã khôi phục ghi chú"
                                                reloadTrash()
                                                loadPage(true)
                                            } catch (e: Exception) {
                                                error = e.message ?: "Khôi phục thất bại"
                                            }
                                        }
                                    }) { Text("Khôi phục", color = MalColors.Accent) }
                                    TextButton(onClick = { pendingPurge = note }) {
                                        Text("Xóa vĩnh viễn", color = MalColors.Error)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTrash = false }) {
                    Text("Đóng", color = MalColors.TextSecondary)
                }
            },
        )
    }

    val purgeTarget = pendingPurge
    if (purgeTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingPurge = null },
            containerColor = MalColors.MenuBg,
            title = { Text("Xóa vĩnh viễn?", color = MalColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Ghi chú \"${purgeTarget.title.ifBlank { "(Không tiêu đề)" }}\" sẽ bị xóa hẳn và không thể khôi phục.",
                    color = MalColors.TextPrimary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = purgeTarget.id
                    pendingPurge = null
                    scope.launch {
                        try {
                            repo.purgeNote(id)
                            message = "Đã xóa vĩnh viễn"
                            reloadTrash()
                        } catch (e: Exception) {
                            error = e.message ?: "Xóa thất bại"
                        }
                    }
                }) { Text("Xóa", color = MalColors.Error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingPurge = null }) {
                    Text("Hủy", color = MalColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun NoteRow(item: NoteSummary, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Lazy thumbnail: tiny rendered preview text, no bitmap is loaded.
        Box(
            Modifier
                .size(62.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MalColors.Surface)
                .border(1.dp, MalColors.Border, RoundedCornerShape(14.dp))
                .padding(6.dp),
        ) {
            Text(
                item.previewText.ifBlank { item.title },
                color = MalColors.TextSecondary,
                fontSize = 5.5.sp,
                lineHeight = 7.sp,
                maxLines = 7,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(Modifier.padding(start = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.title.ifBlank { "(Không tiêu đề)" },
                    color = MalColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.isStarred) {
                    VecIcon(MalIcons.Star, "Yêu thích", tint = MalColors.Accent, size = 16.dp)
                }
            }
            Text(
                formatShortDate(item.updatedAt),
                color = MalColors.TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (item.pageCount > 1) {
                Text(
                    "${item.pageCount} trang",
                    color = MalColors.TextSecondary,
                    fontSize = 11.sp,
                )
            }
        }
    }
}
