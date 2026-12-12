package io.github.mangi.eta.mean.shell

import io.github.mangi.eta.mean.Paper

// Use a neutral alt label. A file name may contain private information or Markdown delimiters.
internal fun imageLine(paper: Paper, id: String): String = buildString {
    if (paper.selection > 0 && paper.text.getOrNull(paper.selection - 1) != '\n') append('\n')
    append("![图片](mean://").append(id).append(")\n")
}

internal fun Paper.describeImage(id: String, caption: String): Paper {
    val key = "![图片](mean://$id)"
    val at = text.lastIndexOf(key)
    if (at < 0 || selection in (at + 1) until at + key.length) return this
    val from = at + 2
    val cursor = if (selection <= at) selection else selection + caption.length - 2
    return splice(from, 2, text.replaceRange(from, from + 2, caption), cursor, "attachment")
}
