package com.mnote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uniffi.note_core.TagDto

@Composable
private fun DashedDivider(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MalColors.DividerDashed)
    )
}

/** Outlined pill button used at the top of both reference menus. */
@Composable
private fun MenuPill(
    iconRes: Int,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, MalColors.TextPrimary.copy(alpha = 0.75f), RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VecIcon(iconRes, contentDescription = label, size = 22.dp)
        Spacer(Modifier.width(12.dp))
        Text(label, color = MalColors.TextPrimary, fontSize = 17.sp)
    }
}

@Composable
private fun MenuTextRow(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = MalColors.TextPrimary,
        fontSize = 16.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 14.dp),
    )
}

/**
 * Editor "..." menu (reference image 3):
 * 3 page-action pills, then Toàn màn hình / Tag / Lưu dưới dạng file,
 * then a quick action row: favorite, share, delete.
 */
@Composable
fun OverflowMenu(
    starred: Boolean,
    onDismiss: () -> Unit,
    onSortPages: () -> Unit,
    onTemplate: () -> Unit,
    onPageSettings: () -> Unit,
    onRename: () -> Unit,
    onFullscreen: () -> Unit,
    onTag: () -> Unit,
    onTheme: () -> Unit,
    onSaveAsFile: () -> Unit,
    onToggleStar: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable { onDismiss() }
    ) {
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = 60.dp, end = 10.dp)
                .width(310.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(MalColors.MenuBg)
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) {}
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MenuPill(MalIcons.Align, "Sắp xếp trang", Modifier.fillMaxWidth()) { onSortPages() }
            MenuPill(MalIcons.Book, "Mẫu trang", Modifier.fillMaxWidth()) { onTemplate() }
            MenuPill(MalIcons.TextBox, "Định dạng trang", Modifier.fillMaxWidth()) { onPageSettings() }

            DashedDivider(Modifier.padding(vertical = 6.dp))

            MenuTextRow("Đổi tên ghi chú") { onRename() }
            MenuTextRow("Toàn màn hình") { onFullscreen() }
            MenuTextRow("Tag") { onTag() }
            MenuTextRow("Giao diện") { onTheme() }
            MenuTextRow("Lưu dưới dạng file") { onSaveAsFile() }

            DashedDivider(Modifier.padding(vertical = 6.dp))

            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.clickable { onToggleStar() }.padding(8.dp)) {
                    VecIcon(
                        MalIcons.Star, "Yêu thích",
                        tint = if (starred) MalColors.Accent else MalColors.TextPrimary,
                        size = 26.dp,
                    )
                }
                Box(Modifier.clickable { onShare() }.padding(8.dp)) {
                    VecIcon(MalIcons.Share, "Chia sẻ", size = 26.dp)
                }
                Box(Modifier.clickable { onDelete() }.padding(8.dp)) {
                    VecIcon(MalIcons.Delete, "Xóa", size = 26.dp)
                }
            }
        }
    }
}

/**
 * Attachment menu (reference image 4):
 * Ảnh / Máy ảnh / PDF pills on top, then voice & file rows.
 * Permissions are requested by the caller at click time:
 * photo picker (no permission), CAMERA, RECORD_AUDIO.
 */
@Composable
fun AttachmentMenu(
    onDismiss: () -> Unit,
    onPickImage: () -> Unit,
    onCamera: () -> Unit,
    onPickPdf: () -> Unit,
    onRecordVoice: () -> Unit,
    onPickAudio: () -> Unit,
    onDraw: () -> Unit,
    onTextBox: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable { onDismiss() }
    ) {
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = 60.dp, end = 10.dp)
                .width(310.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(MalColors.MenuBg)
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) {}
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MenuPill(MalIcons.Image, "Ảnh", Modifier.weight(1f)) { onPickImage() }
                MenuPill(MalIcons.Camera, "Máy ảnh", Modifier.weight(1f)) { onCamera() }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MenuPill(MalIcons.PdfPlus, "PDF", Modifier.weight(1f)) { onPickPdf() }
                Spacer(Modifier.weight(1f))
            }

            DashedDivider(Modifier.padding(vertical = 6.dp))

            AttachmentRow(MalIcons.Mic, "Ghi âm giọng nói") { onRecordVoice() }
            AttachmentRow(MalIcons.Music, "File âm thanh") { onPickAudio() }
            AttachmentRow(MalIcons.Draw, "Hình vẽ") { onDraw() }
            AttachmentRow(MalIcons.TextBox, "Hộp văn bản") { onTextBox() }
        }
    }
}

@Composable
private fun AttachmentRow(iconRes: Int, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VecIcon(iconRes, contentDescription = label, size = 24.dp)
        Spacer(Modifier.width(18.dp))
        Text(label, color = MalColors.TextPrimary, fontSize = 17.sp)
    }
}

/** Tag picker dialog: existing tags as checkboxes plus a quick-add field. */
@Composable
fun TagDialog(
    allTags: List<TagDto>,
    selectedIds: Set<String>,
    onDismiss: () -> Unit,
    onSave: (Set<String>, String?) -> Unit,
) {
    var chosen by remember { mutableStateOf(selectedIds) }
    var newTag by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MalColors.MenuBg,
        title = { Text("Tag", color = MalColors.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                allTags.forEach { tag ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            chosen = if (tag.id in chosen) chosen - tag.id else chosen + tag.id
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = tag.id in chosen,
                            onCheckedChange = { checked ->
                                chosen = if (checked) chosen + tag.id else chosen - tag.id
                            },
                        )
                        Text(tag.name, color = MalColors.TextPrimary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newTag,
                    onValueChange = { newTag = it },
                    placeholder = { Text("Tag mới…", color = MalColors.TextSecondary) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MalColors.TextPrimary,
                        unfocusedTextColor = MalColors.TextPrimary,
                        focusedBorderColor = MalColors.Border,
                        unfocusedBorderColor = MalColors.Border,
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(chosen, newTag.trim().ifBlank { null }) }) {
                Text("Lưu", color = MalColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy", color = MalColors.TextSecondary) }
        },
    )
}

/** Light / dark / follow-system picker; applies immediately while open. */
@Composable
fun ThemeDialog(
    current: ThemeMode,
    onDismiss: () -> Unit,
    onSelect: (ThemeMode) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MalColors.MenuBg,
        title = { Text("Giao diện", color = MalColors.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                ThemeMode.entries.forEach { mode ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(mode) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = mode == current,
                            onClick = { onSelect(mode) },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = MalColors.Accent,
                                unselectedColor = MalColors.TextSecondary,
                            ),
                        )
                        Text(
                            ThemePrefs.label(mode),
                            color = MalColors.TextPrimary,
                            fontSize = 16.sp,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Đóng", color = MalColors.Accent) }
        },
    )
}
