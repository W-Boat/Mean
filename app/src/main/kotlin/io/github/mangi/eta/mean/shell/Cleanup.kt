package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/** Both the native undo stack and the immediate action undo the same scoped learning change. */
internal fun Desk.confirmCleanup(plan: CleanupPlan, selected: Set<String>) {
    if (!cleanupAllowed || editor.promptActive) {
        notice("请先完成组词或指令输入")
        return
    }
    val inline = transient?.takeIf { !it.waiting }
    val result = plan.takeIf { it.inlineId == inline?.id }?.applyTo(paper, selected) ?: run {
        notice("文稿已变化，请重新预览")
        return
    }
    if (!mind.state.value.ready) {
        notice("记忆未就绪，尚未清理 · 重试读取") { mind.retry() }
        return
    }
    val contributions = buildSet {
        result.before.replies.forEach {
            add(it.id)
            if (it.decisionId.isNotBlank()) add(it.decisionId)
        }
        plan.items.filter { it.key in selected && it.mark.adoptionId.isNotBlank() }.forEach { add(it.mark.source) }
        inline?.let { add(it.id) }
    }
    prepareCleanup()
    // Stopping active streams may have committed their final statuses and advanced the revision.
    val changedDocument = result.before.text != result.after.text || result.before.replies.isNotEmpty()
    val edit = if (changedDocument) result.copy(after = result.after.copy(revision = paper.revision + 1))
        else CleanupEdit(paper, paper)
    val document = paper.id
    var restore = mind.clearContributions(document, contributions)
    val undoLearning = { restore() }
    val redoLearning = { restore = mind.clearContributions(document, contributions) }
    paper = edit.after
    provenance.record(edit.before, edit.after, undoLearning, redoLearning)
    editor.sync(paper)
    if (changedDocument) flush(force = true, checkpoint = edit.before)
    notice("已清理本稿 AI · 撤销") {
        if (paper.id != document) return@notice
        val restored = edit.undo(paper)
        if (!cleanupAllowed || editor.promptActive || restored == null) {
            notice("文稿已变化，已保留后续编辑")
            return@notice
        }
        if (changedDocument) paper = restored
        if (!options.quiet && transient == null && inline?.streaming == false) transient = inline
        provenance.record(edit.after, restored, redoLearning, undoLearning)
        undoLearning()
        editor.sync(paper)
        if (changedDocument) flush(force = true)
    }
}

@Composable
internal fun CleanupPreview(desk: Desk, onDismiss: () -> Unit) {
    // Freeze one preview until dismissal. Streaming deltas must not reset per-item choices.
    val plan = remember(desk, desk.paper.id) { desk.paper.cleanupPlan(desk.transient) }
    val memory by desk.mind.state.collectAsState()
    Dialog(onDismissRequest = onDismiss) {
        if (memory.ready) CleanupContent(plan, onDismiss) { selected ->
            onDismiss()
            desk.confirmCleanup(plan, selected)
        } else Column(Modifier.fillMaxWidth().background(Ink.current.sheet, RoundedCornerShape(24.dp))
            .verticalScroll(rememberScrollState()).padding(18.dp)) {
            Label(memory.error.ifEmpty { "正在读取本稿的学习记录…" })
            if (memory.error.isNotBlank()) Action("重试读取", enabled = !memory.saving) { desk.mind.retry() }
            Action("取消", click = onDismiss)
        }
    }
}

@Composable
internal fun CleanupContent(plan: CleanupPlan, onDismiss: () -> Unit, onConfirm: (Set<String>) -> Unit) {
    val colors = Ink.current
    var checked by remember(plan) { mutableStateOf<Set<String>>(plan.defaults) }
    LazyColumn(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(colors.sheet),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "summary", contentType = "summary") {
            Label("清理本稿 AI", Modifier.semantics { heading() }, size = 19, strong = true)
            val count = plan.replyCount
            val text = when {
                count > 0 -> "将停止生成，移除本稿的 $count 条回答（含共读）和相关学习记录。附件与其他稿件不变。"
                plan.items.isEmpty() -> "这篇文稿没有可清理的回答或采纳片段。"
                else -> "清理已选片段和本稿相关的学习记录，保留附件与其他稿件。"
            }
            Label(text, Modifier.padding(top = 6.dp), size = 14, color = colors.muted)
            if (plan.items.isNotEmpty()) Label("仅处理勾选的正文。改写过的片段和旧稿默认保留。",
                Modifier.padding(top = 8.dp), size = 14)
        }
        items(plan.items, key = { it.key }, contentType = { "range" }) { row ->
            CleanupRow(row, checked = row.key in checked) { include ->
                checked = if (include) checked + row.key else checked - row.key
            }
        }
        item(key = "actions", contentType = "actions") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("取消", Modifier.weight(1f), click = onDismiss)
                Action("确认清理", Modifier.weight(1f).background(colors.tint, RoundedCornerShape(12.dp)),
                    chosen = true, enabled = checked.isNotEmpty() || plan.replyCount > 0) { onConfirm(checked) }
            }
        }
    }
}

@Composable
private fun CleanupRow(item: CleanupItem, checked: Boolean, toggle: (Boolean) -> Unit) {
    val colors = Ink.current
    val action = when {
        !item.selectable -> item.reason
        item.restore.isNotEmpty() -> "恢复原句"
        else -> "移除这段"
    }
    val reason = if (item.selectable && item.reason.isNotEmpty()) " · ${item.reason}" else ""
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(checked, enabled = item.selectable, role = Role.Checkbox, onValueChange = toggle)
        .padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val position = if (item.selectable) "第 ${item.paragraph} 段 · " else ""
        Label((if (checked) "☑ " else "☐ ") + position + action + reason, strong = true, size = 15)
        if (item.current.isNotEmpty()) Label(item.current, color = colors.ink)
        if (item.restore.isNotEmpty()) Label("原句　${item.restore}", size = 14, color = colors.muted)
    }
}
