package dev.boy.finboy.requests

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import dev.boy.finboy.core.ui.FinboySearchBar

@Composable
internal fun RequestSearchField(
    query: String,
    onChange: (String) -> Unit,
    online: Boolean,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    FinboySearchBar(
        value = query,
        onValueChange = onChange,
        placeholder = "Search titles",
        modifier = modifier,
        enabled = online || query.isNotEmpty(),
        readOnly = !online,
        clearDescription = "Clear search",
        onSearch = { focus.clearFocus() },
    )
}
