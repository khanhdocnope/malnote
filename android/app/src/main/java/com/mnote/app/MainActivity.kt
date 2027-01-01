package com.mnote.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mnote.app.data.NoteRepository
import com.mnote.app.ui.EditorScreen
import com.mnote.app.ui.ListScreen
import com.mnote.app.ui.MalColors
import com.mnote.app.ui.MalNoteTheme
import com.mnote.app.ui.ThemeMode
import com.mnote.app.ui.ThemePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge-to-edge (mandatory on Android 15 / targetSdk 35). Screens handle
        // status/nav/IME insets via WindowInsets.safeDrawing; icon polarity is
        // set by MalNoteTheme for the active light/dark theme.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Apply the saved palette before the first frame so a light-theme user
        // never sees a black flash while Compose starts.
        val initialMode = ThemePrefs.load(this)
        MalColors.applyDark(ThemePrefs.resolve(initialMode, ThemePrefs.systemDark(this)))
        setContent {
            var themeModeName by rememberSaveable { mutableStateOf(initialMode.name) }
            val themeMode = runCatching { ThemeMode.valueOf(themeModeName) }
                .getOrDefault(ThemeMode.SYSTEM)
            MalNoteTheme(themeMode) {
                Surface(
                    modifier = Modifier.fillMaxSize().background(MalColors.Bg),
                    color = MalColors.Bg,
                ) {
                    MalNoteApp(
                        themeMode = themeMode,
                        onThemeChange = { mode ->
                            themeModeName = mode.name
                            ThemePrefs.save(this, mode)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MalNoteApp(
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    // Opening SQLite + creating the schema happens off the main thread so a
    // weak 2 GB device never freezes on the first frame.
    val repoResult by produceState<Result<NoteRepository>?>(initialValue = null, appContext) {
        value = withContext(Dispatchers.IO) { runCatching { NoteRepository(appContext) } }
    }
    val result = repoResult
    if (result == null) {
        Box(
            Modifier.fillMaxSize().background(MalColors.Bg),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = MalColors.TextSecondary)
        }
        return
    }
    val repo = result.getOrNull()
    if (repo == null) {
        Box(
            Modifier.fillMaxSize().background(MalColors.Bg).padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "Không khởi tạo được dữ liệu",
                    color = MalColors.Error,
                    textAlign = TextAlign.Center,
                )
                Text(
                    result.exceptionOrNull()?.message ?: "Lỗi không xác định",
                    color = MalColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        return
    }

    var selectedNoteId by rememberSaveable { mutableStateOf<String?>(null) }
    // Keeps list filters/search/sort (and editor state) when moving between
    // the list and a note, so Back returns to the same folder and position.
    val holder = rememberSaveableStateHolder()
    val noteId = selectedNoteId
    if (noteId == null) {
        holder.SaveableStateProvider("list") {
            ListScreen(
                repo = repo,
                themeMode = themeMode,
                onThemeChange = onThemeChange,
                onOpenNote = { selectedNoteId = it },
            )
        }
    } else {
        holder.SaveableStateProvider("editor-$noteId") {
            EditorScreen(
                repo = repo,
                noteId = noteId,
                themeMode = themeMode,
                onThemeChange = onThemeChange,
                onBack = { selectedNoteId = null },
            )
        }
    }
}
