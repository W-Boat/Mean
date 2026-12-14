package io.github.mangi.eta.mean.shell

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.util.TypedValue
import android.widget.TextView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.mangi.eta.R
import io.github.mangi.eta.mean.editor.paperInsetPx
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Slider

private const val KAI = "KaiTi"
private val namedFaces = linkedMapOf("monospace" to "系统等宽", "sans-serif-medium" to "中黑体",
    "sans-serif-light" to "细黑体", "sans-serif-condensed" to "紧凑黑体", "serif-monospace" to "等宽衬线")

// Unknown names resolve to Android's default face. A missing Kai family should instead
// fall back to the same serif used for the white sheet, both here and in PaperInput.
private val kaiFace: Typeface? by lazy {
    listOf("LXGW WenKai", "Kaiti SC", "STKaiti", KAI, "kaiti")
        .map { Typeface.create(it, Typeface.NORMAL) }.firstOrNull { it != Typeface.DEFAULT }
}

internal fun resolvePaperTypeface(family: String, serif: Boolean): Typeface = when {
    family == KAI -> kaiFace ?: Typeface.SERIF
    family.isNotBlank() -> Typeface.create(family.trim(), Typeface.NORMAL)
    serif -> Typeface.SERIF
    else -> Typeface.SANS_SERIF
}

private val paperNames = listOf("跟随系统", "白纸", "雾白", "墨黑", "纯黑", "茶夜", "青灰", "暖纸")
internal val paperSamples = listOf(1, 2, 3, 4, 5, 6, 7, 0)
internal fun paperName(theme: Int) = paperNames.getOrNull(theme) ?: paperNames[1]

private fun PaperOptions.faceName() = when {
    family == KAI -> if (kaiFace == null) "楷体 · 衬线替代" else "楷体"
    family.isNotBlank() -> namedFaces[family] ?: family
    serif -> "宋体"
    else -> "系统黑体"
}

private enum class AppearancePage(val title: String) {
    PAPER("纸面"), FONT("正文字体"), PARAGRAPH("页边距与段落"), READ("全屏试读"),
}

// Save only the slider values, never a stale copy of privacy, network or other settings.
internal fun PaperOptions.measurements() = listOf(font, spacing, margins, gap, indent.toFloat())

internal fun PaperOptions.withMeasurements(values: List<Float>): PaperOptions {
    if (values.size != 5 || values.any { !it.isFinite() }) return this
    return copy(font = values[0].coerceIn(13f, 36f), spacing = values[1].coerceIn(1.1f, 2.5f),
        margins = values[2].coerceIn(12f, 54f), gap = values[3].coerceIn(0f, 36f),
        indent = values[4].roundToInt().coerceIn(0, 4))
}

@Composable
internal fun PaperAppearance(desk: Desk, close: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(AppearancePage.PAPER) }
    var previous by rememberSaveable { mutableStateOf(AppearancePage.PAPER) }
    val holder = rememberSaveableStateHolder()
    val focus = LocalFocusManager.current
    val saved = desk.options
    var pending by rememberSaveable { mutableStateOf<FloatArray?>(null) }
    val draft = pending?.let { saved.withMeasurements(it.asList()) } ?: saved
    val haptic = LocalHapticFeedback.current
    fun adjust(next: PaperOptions) {
        pending = next.takeUnless { it == saved }?.measurements()?.toFloatArray()
    }
    fun commit() {
        val values = pending ?: return
        val current = desk.options
        val next = current.withMeasurements(values.asList())
        pending = null
        if (current != next) desk.configure(next)
    }
    fun back() {
        focus.clearFocus()
        when (page) {
            AppearancePage.READ -> page = previous
            AppearancePage.PAPER -> close()
            else -> page = AppearancePage.PAPER
        }
    }
    fun preview() {
        focus.clearFocus()
        previous = page
        page = AppearancePage.READ
    }
    BackHandler(page != AppearancePage.PAPER, ::back)
    holder.SaveableStateProvider(page.name) {
        if (page == AppearancePage.READ) {
            ReadingSample(draft, ::back)
            return@SaveableStateProvider
        }
        SettingsFrame(page.title, ::back) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                if (page == AppearancePage.PAPER) {
                    Palette(draft) { id ->
                        if (desk.options.theme != id) {
                            if (draft.haptic) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            desk.configure(desk.options.copy(theme = id))
                        }
                    }
                }
                SampleCard(draft, ::preview)
                when (page) {
                    AppearancePage.PAPER -> {
                        SettingsSegments(listOf("宋体", "系统黑体"), when {
                            draft.family.isNotBlank() -> -1
                            draft.serif -> 0
                            else -> 1
                        }) { desk.configure(desk.options.copy(serif = it == 0, family = "")) }
                        MeasureSlider("字号", draft.font, 13f..36f, 1f, "${draft.font.roundToInt()} sp", ::commit) {
                            adjust(draft.copy(font = it))
                        }
                        MeasureSlider("行高", draft.spacing, 1.1f..2.5f, .05f, "%.2f".format(draft.spacing), ::commit) {
                            adjust(draft.copy(spacing = it))
                        }
                        LeafGroup {
                            LeafSwitch("首行缩进", draft.indent > 0) { enabled ->
                                adjust(draft.copy(indent = if (enabled) 2 else 0)); commit()
                            }
                            LeafSwitch("呼吸光标", draft.breathing, enabled = draft.motion) { desk.configure(desk.options.copy(breathing = it)) }
                            LeafSwitch("面板材质", draft.glass) { desk.configure(desk.options.copy(glass = it)) }
                        }
                        LeafGroup {
                            SettingRow("正文字体", draft.faceName()) { page = AppearancePage.FONT }
                            SettingRow("页边距与段落", "${draft.margins.toInt()} dp") { page = AppearancePage.PARAGRAPH }
                            LeafSwitch("显示文稿栏", draft.paperHeader, "显示文稿名与字数。关闭后，提起纸边仍可查看。") {
                                desk.configure(desk.options.copy(paperHeader = it))
                            }
                        }
                    }
                    AppearancePage.PARAGRAPH -> SettingsGroup("段落") {
                        MeasureSlider("页边距", draft.margins, 12f..54f, 2f, "${draft.margins.toInt()} dp", ::commit) {
                            adjust(draft.copy(margins = it))
                        }
                        MeasureSlider("段间距", draft.gap, 0f..36f, 2f, "${draft.gap.toInt()} dp", ::commit) {
                            adjust(draft.copy(gap = it))
                        }
                        MeasureSlider("首行缩进", draft.indent.toFloat(), 0f..4f, 1f, "${draft.indent} 字", ::commit) {
                            adjust(draft.copy(indent = it.roundToInt()))
                        }
                    }
                    AppearancePage.FONT -> FontChoices(desk)
                    AppearancePage.READ -> Unit
                }
                if (draft != saved) {
                    Action("应用排版", Modifier.fillMaxWidth(), chosen = true, click = ::commit)
                    Action("还原未应用的调整", Modifier.fillMaxWidth()) { pending = null }
                }
                LeafButton("全屏试读", Modifier.fillMaxWidth().padding(top = 12.dp), click = ::preview)
            }
        }
    }
}

@Composable
private fun MeasureSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float,
                          display: String, commit: () -> Unit, change: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 9.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(label, Modifier.weight(1f), size = 16)
            Label(display, size = 16)
        }
        Slider(
            value = value.coerceIn(range), valueRange = range,
            onValueChange = { raw ->
                val snapped = (range.start + ((raw - range.start) / step).roundToInt() * step).coerceIn(range)
                if (snapped != value) change(snapped)
            },
            onValueChangeFinished = { commit() },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                contentDescription = label
                stateDescription = display
            },
        )
    }
}

@Composable
private fun FontChoices(desk: Desk) {
    val p = desk.options
    val available = remember { namedFaces.filterKeys { resolvePaperTypeface(it, false) != Typeface.DEFAULT } }
    val custom = p.family.takeUnless { it == KAI || it in available }.orEmpty()
    var extra by rememberSaveable { mutableStateOf(custom.isNotEmpty()) }
    var name by rememberSaveable(p.family) { mutableStateOf(custom) }
    val focus = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    fun apply(family: String, serif: Boolean) {
        focus.clearFocus()
        if (p.family != family || p.serif != serif) {
            if (p.haptic) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            desk.configure(desk.options.copy(family = family, serif = serif))
        }
    }
    SettingsGroup("本机字体") {
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            FontRow("宋体", pageTypeface(), p.family.isBlank() && p.serif) { apply("", true) }
            FontRow("系统黑体", Typeface.SANS_SERIF, p.family.isBlank() && !p.serif) { apply("", false) }
            if (kaiFace != null || p.family == KAI) {
                FontRow(if (kaiFace == null) "楷体 · 已回退" else "楷体", kaiFace ?: Typeface.SERIF, p.family == KAI) {
                    apply(KAI, true)
                }
            }
            for ((family, title) in available) {
                FontRow(title, resolvePaperTypeface(family, false), p.family == family) { apply(family, false) }
            }
            if (custom.isNotEmpty()) FontRow(custom, resolvePaperTypeface(custom, p.serif), true) { extra = true }
        }
    }
    SettingsHint(if (kaiFace == null) "未找到楷体。缺少的中文字形由系统替代。" else "缺少的中文字形由系统替代。")
    SettingsGroup {
        SettingRow("指定系统字体", if (extra) "收起" else "高级") { extra = !extra }
        if (extra) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Entry(name, "输入字体族名称", Modifier.fillMaxWidth()) { name = it.substringBefore('\n').take(80) }
            val family = name.trim()
            val face = remember(family, p.serif) { resolvePaperTypeface(family, p.serif) }
            if (family.isNotEmpty()) {
                FontSample(face)
                if (face == Typeface.DEFAULT || family == KAI && kaiFace == null) {
                    Label("当前使用系统字形。请检查字体名称。", size = 13, color = Ink.current.muted)
                }
            }
            Action("应用字体", Modifier.align(Alignment.End), chosen = true, enabled = family != p.family) {
                apply(family, p.serif)
            }
        }
    }
}

@Composable
private fun FontSample(face: Typeface) {
    val ink = Ink.current.ink.toArgb()
    AndroidView(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).clearAndSetSemantics { },
        factory = { context -> TextView(context).apply {
            text = "渡口的灯，还亮着。  Aa 12"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            includeFontPadding = false
        } }, update = { view ->
            if (view.typeface != face) view.typeface = face
            if (view.currentTextColor != ink) view.setTextColor(ink)
        })
}

@Composable
private fun FontRow(title: String, face: Typeface, active: Boolean, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
        .selectable(active, role = Role.RadioButton, onClick = pick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(title, size = 14, strong = active, color = if (active) Ink.current.accent else Ink.current.muted)
            FontSample(face)
        }
        if (active) CheckMark(Ink.current.accent)
        else Spacer(Modifier.width(22.dp))
    }
}

@Composable
private fun CheckMark(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val center = Offset(size.width * .4f, size.height * .72f)
        drawLine(color, Offset(size.width * .18f, size.height * .5f), center, 2.dp.toPx(), StrokeCap.Round)
        drawLine(color, center, Offset(size.width * .84f, size.height * .27f), 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun Palette(p: PaperOptions, choose: (Int) -> Unit) {
    val systemDark = isSystemInDarkTheme()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        val minimum = maxOf(48.dp, 32.dp * LocalDensity.current.fontScale)
        val columns = when { maxWidth >= minimum * 6 -> 6; maxWidth >= minimum * 3 -> 3; else -> 2 }
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in paperSamples.take(6).chunked(columns)) {
                Row(Modifier.fillMaxWidth()) {
                    for (id in row) key(id) {
                        val sample = inks(id, systemDark)
                        val active = id == p.theme
                        Column(Modifier.weight(1f).testTag("mean_paper_sample_$id")
                            .selectable(active, role = Role.RadioButton) { choose(id) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(48.dp).then(if (active) Modifier.border(2.dp, Ink.current.blue, CircleShape) else Modifier)
                                .padding(4.dp).border(1.dp, Ink.current.line, CircleShape).background(sample.paper, CircleShape),
                                contentAlignment = Alignment.Center) { if (active) CheckMark(sample.ink) }
                            Label(paperName(id), size = 13, color = Ink.current.muted, strong = active)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                for (id in paperSamples.drop(6)) Box(Modifier.testTag("mean_paper_sample_$id")) {
                    PaperChoice(paperName(id), p.theme == id) { choose(id) }
                }
            }
        }
    }
}

private val ferry = listOf(
    "到对岸时，天还没亮。",
    "父亲站在栈桥尽头，手里拎着一盏灯。雾气把灯光晕开，照亮了他半边肩膀。",
    "我从船舱里走出来。他没有喊我的名字，只是把灯举高了一点。",
    "我突然有点想哭。",
    "那条围巾是去年冬天他寄来的。包裹里还装了两罐茶叶，一罐给我，一罐让我带给隔壁那位常来借书的老人。",
    "我在电话里问他，为什么寄这么多。他说，茶叶放久了就不香了。",
    "船在身后轻轻碰了一下木桩。我踩上湿漉漉的栈桥，听见他问我，",
    "「饿了吧？」",
)

@Composable
private fun SampleColumn(p: PaperOptions, modifier: Modifier, content: @Composable ColumnScope.(Int) -> Unit) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val size = with(density) { p.font.sp.toPx() }
        val edge = paperInsetPx(constraints.maxWidth, size, p.margins, density.density)
        val indent = minOf(size * p.indent, (constraints.maxWidth - 2 * edge) * .36f).roundToInt()
        Column(Modifier.fillMaxWidth().padding(horizontal = with(density) { edge.toDp() }),
            verticalArrangement = Arrangement.Center) { content(indent) }
    }
}

@Composable
private fun SampleCard(p: PaperOptions, preview: () -> Unit) {
    val colors = Ink.current
    SampleColumn(p, Modifier.fillMaxWidth().padding(vertical = 12.dp).background(colors.mist, RoundedCornerShape(18.dp))
        .testTag("mean_reading_sample").clickable(role = Role.Button, onClickLabel = "全屏试读", onClick = preview)
        .padding(vertical = 18.dp)) { indent ->
        SampleText("“这个给月亮。”", p, indent = indent)
        SampleText("她又把小的那个擦大了一点。", p)
    }
}

@Composable
private fun ReadingSample(p: PaperOptions, back: () -> Unit) {
    val colors = Ink.current
    Column(Modifier.fillMaxSize().background(colors.paper)) {
        SampleColumn(p, Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
            .padding(top = 24.dp, bottom = 24.dp)) { indent ->
            SampleText("渡口", p, title = true)
            Spacer(Modifier.height(22.dp))
            ferry.forEachIndexed { i, text ->
                if (i > 0) Spacer(Modifier.height(p.gap.dp))
                SampleText(text, p, indent = indent)
            }
        }
        Box(Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = "返回排版" }
            .clickable(role = Role.Button, onClick = back), Alignment.Center) {
            Spacer(Modifier.width(40.dp).height(3.5.dp).background(colors.muted, CircleShape))
        }
    }
}

@Composable
private fun pageTypeface(): Typeface {
    val context = LocalContext.current
    return remember(context) { runCatching { context.resources.getFont(R.font.mean_page) }.getOrDefault(Typeface.SERIF) }
}

/** Use the same Android text metrics as PaperInput, including the user's named system face. */
@Composable
private fun SampleText(value: String, p: PaperOptions, title: Boolean = false, indent: Int = 0) {
    val colors = Ink.current
    val page = if (p.serif && p.family.isBlank()) pageTypeface() else null
    val face = remember(p.family, p.serif, title, page) {
        val normal = page ?: resolvePaperTypeface(p.family, p.serif)
        if (title) Typeface.create(normal, 600, false) else normal
    }
    val size = p.font + if (title) 6f else 0f
    val px = with(LocalDensity.current) { size.sp.toPx() }
    val text = remember(value, indent) {
        SpannableString(value).apply {
            if (indent > 0) setSpan(LeadingMarginSpan.Standard(indent, 0), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    AndroidView(
        factory = { context -> TextView(context).apply {
            includeFontPadding = false
        } },
        modifier = Modifier.fillMaxWidth(),
        update = { view ->
            val gravity = if (title) android.view.Gravity.CENTER_HORIZONTAL else android.view.Gravity.START
            if (view.gravity != gravity) view.gravity = gravity
            if (view.letterSpacing != .036f) view.letterSpacing = .036f
            if (view.typeface != face) view.typeface = face
            if (view.currentTextColor != colors.ink.toArgb()) view.setTextColor(colors.ink.toArgb())
            if (view.textSize != px) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
            val extra = (px * (if (title) 1.5f else p.spacing) - view.paint.fontSpacing).coerceAtLeast(0f)
            if (view.lineSpacingExtra != extra) view.setLineSpacing(extra, 1f)
            val inset = (extra / 2).roundToInt()
            if (view.paddingTop != inset || view.paddingBottom != inset) view.setPadding(0, inset, 0, inset)
            if (view.tag !== text) {
                view.text = text
                view.tag = text
            }
        },
    )
}
