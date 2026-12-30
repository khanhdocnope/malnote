package com.mnote.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.mnote.app.data.NoteRepository
import com.mnote.app.ui.EditorScreen
import com.mnote.app.ui.ListScreen
import com.mnote.app.ui.MalColors
import com.mnote.app.ui.MalNoteTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MalNoteTheme {
                Surface(
                    modifier = Modifier.fillMaxSize().background(MalColors.Bg),
                    color = MalColors.Bg,
                ) {
                    MalNoteApp()
                }
            }
        }
    }
}

@Composable
private fun MalNoteApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val repo = remember { NoteRepository(context) }
    var selectedNoteId by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = selectedNoteId != null) {
        selectedNoteId = null
    }

    val noteId = selectedNoteId
    if (noteId == null) {
        ListScreen(repo = repo, onOpenNote = { selectedNoteId = it })
    } else {
        EditorScreen(
            repo = repo,
            noteId = noteId,
            onBack = { selectedNoteId = null },
        )
    }
}
