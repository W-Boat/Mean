package io.github.mangi.eta.mean.shell

import io.github.mangi.eta.mean.Paper

internal enum class QuickEntry(val action: String) {
    CHAT("io.github.wboat.mean.shortcut.CHAT"),
    WRITE("io.github.wboat.mean.shortcut.WRITE"),
    TASKS("io.github.wboat.mean.shortcut.TASKS");

    companion object {
        fun fromAction(action: String?): QuickEntry? = entries.firstOrNull { it.action == action }
    }
}

/** Navigation only. Never interpret an intent payload, current selection or clipboard as a question. */
internal fun Desk.quickEntry(entry: QuickEntry) {
    if (!ready) return
    cancelPrompt()
    taskId = null
    pending = null
    // The library already saved the outgoing draft and may have deleted or edited it since.
    // Do not save its old editor snapshot over the newer library state.
    val fromLibrary = page == Page.LIBRARY
    if (fromLibrary) switch(Paper())
    when (entry) {
        QuickEntry.CHAT -> {
            openPage(Page.WRITE)
            focusChat = true
            show(1, .94f)
        }
        QuickEntry.TASKS -> {
            focusChat = false
            editor.hideKeyboard()
            openPage(Page.TASKS)
        }
        QuickEntry.WRITE -> {
            focusChat = false
            if (fromLibrary) return
            val last = if (paper.text.isNotBlank() || paper.replies.isNotEmpty() || withAttachments ||
                paper.title.isNotBlank() || paper.book.isNotBlank() || paper.tags.isNotEmpty()) paper.id else previous
            val origin = page
            val command = sheetCommand
            leave {
                // A newer navigation request takes precedence while the encrypted save is pending.
                if (page == origin && sheetCommand == command) {
                    switch(Paper())
                    previous = last
                }
            }
        }
    }
}
