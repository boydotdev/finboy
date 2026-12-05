package dev.boy.finboy.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

class BrowseSession {
    var selectedLibraryId: String? by mutableStateOf(null)
}

private val browseSessionSaver = Saver<BrowseSession, String>(
    save = { it.selectedLibraryId },
    restore = { selected -> BrowseSession().apply { selectedLibraryId = selected } },
)

@Composable
fun rememberBrowseSession(accountKey: String?): BrowseSession = key(accountKey) {
    rememberSaveable(accountKey, saver = browseSessionSaver) { BrowseSession() }
}
