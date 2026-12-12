package io.github.mangi.eta.mean.engine

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.ui.components.ChoiceChip
import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Serializable
internal enum class TaskBudget(val title: String, val minutes: Int, val rounds: Int, val calls: Int) {
    SHORT("轻量", 5, 6, 8), STANDARD("标准", 20, 24, 40), LONG("长任务", 90, 96, 160),
}

internal fun EngineOptions.timeoutFor(request: MeanRequest): Long = when {
    request.automatic && !request.scheduled -> 45_000L
    request.fromDesktop || request.scheduled -> 300_000L
    else -> taskBudget.minutes * 60_000L
}

@Composable
internal fun TaskBudgetChoices(options: EngineOptions, busy: Boolean, save: (EngineOptions) -> Unit) {
    val plan = options.taskBudget
    val color = MiuixTheme.colorScheme.onSurface
    Text("纸面主动任务", fontSize = 15.sp, color = color)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TaskBudget.entries.forEach { item ->
            ChoiceChip(item.title, item == plan, onClick = { save(options.copy(taskBudget = item)) }, enabled = !busy)
        }
    }
    Text("最多 ${plan.minutes} 分钟 · ${plan.rounds} 轮 · ${plan.calls} 次工具调用。费用和检索上限仍生效。切换文稿会停止纸面任务。",
        fontSize = 13.sp, color = color.copy(alpha = .76f))
}
