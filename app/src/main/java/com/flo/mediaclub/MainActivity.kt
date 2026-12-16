package com.flo.mediaclub

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.flo.mediaclub.data.InMemoryClubRepository
import com.flo.mediaclub.ui.ItemDetailScreen
import com.flo.mediaclub.ui.LibraryScreen
import com.flo.mediaclub.ui.theme.MediaClubTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MediaClubTheme {
                MediaClub()
            }
        }
    }
}

@Composable
fun MediaClub(modifier: Modifier = Modifier) {
    val repository = remember { InMemoryClubRepository.seeded() }
    var selectedBookId by rememberSaveable { mutableStateOf("") }

    BackHandler(enabled = selectedBookId.isNotEmpty()) {
        selectedBookId = ""
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (selectedBookId.isEmpty()) {
            LibraryScreen(
                repository = repository,
                onBookClick = { selectedBookId = it },
            )
        } else {
            ItemDetailScreen(
                repository = repository,
                bookId = selectedBookId,
                onBack = { selectedBookId = "" },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun Preview() {
    MediaClubTheme {
        MediaClub()
    }
}
