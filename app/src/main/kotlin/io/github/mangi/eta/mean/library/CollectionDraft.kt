package io.github.mangi.eta.mean.library

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel

/** Keep drafts through Activity recreation, never in a Bundle. Drop them when their route closes. */
private class CollectionDrafts : ViewModel() {
    val values = mutableMapOf<String, Any>()
}

@Composable
internal fun <T : Any> rememberCollectionDraft(key: String, create: () -> T): T {
    val activity = LocalActivity.current
    val drafts = viewModel<CollectionDrafts> { CollectionDrafts() }
    @Suppress("UNCHECKED_CAST")
    val value = remember(drafts, key) { drafts.values.getOrPut(key, create) as T }
    DisposableEffect(drafts, key, activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) drafts.values.remove(key, value)
        }
    }
    return value
}
