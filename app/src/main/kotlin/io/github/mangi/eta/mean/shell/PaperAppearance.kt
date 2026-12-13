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
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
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

private val paperNames = listOf("跟随系统", "纸白", "雾白", "墨黑", "纯黑", "茶夜", "青纸", "暖纸")
internal fun paperName(theme: Int) = paperNames.getOrNull(theme) ?: paperNames[1]

private fun PaperOptions.faceName() = when {
    family == KAI -> if (kaiFace == null) "楷体 · 衬线替代" else "楷体"
    family.isNotBlank() -> namedFaces[family] ?: family
    serif -> "系统衬线"
    else -> "系统无衬线"
}

private enum class AppearancePage(val title: String) {
    PAPER("纸张与排版"), FONT("正文字体"), PARAGRAPH("页边距与段落"), READ("全屏预览"),
}

@Composable
internal fun PaperAppearance(desk: Desk, close: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(AppearancePage.PAPER) }
    var previous by rememberSaveable { mutableStateOf(AppearancePage.PAPER) }
    val holder = rememberSaveableStateHolder()
    val focus = LocalFocusManager.current
    val saved = desk.options
    // The local draft only lives for the current drag. Never queue vault writes on every tick.
    var draft by remember(saved) { mutableStateOf(saved) }
    fun commit() {
        if (saved == desk.options && draft != saved) desk.configure(draft)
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
    if (page == AppearancePage.READ) {
        ReadingSample(draft, ::back)
        return
    }
    holder.SaveableStateProvider(page.name) {
        SettingsFrame(page.title, ::back) {
            AppearanceControls(draft, ::preview) {
                if (page == AppearancePage.PAPER) {
                    SettingsGroup("纸色") {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                            Palette(draft.theme) { id ->
                                if (draft.theme != id) desk.configure(desk.options.copy(theme = id))
                            }
                            MorePapers(draft.theme) { id ->
                                if (draft.theme != id) desk.configure(desk.options.copy(theme = id))
                            }
                        }
                    }
                }
                when (page) {
                    AppearancePage.PAPER -> {
                        SettingsGroup("正文") {
                            SettingRow("正文字体", draft.faceName()) { page = AppearancePage.FONT }
                            MeasureSlider("字号", draft.font, 13f..36f, 1f, "${draft.font.roundToInt()} sp", ::commit) {
                                draft = draft.copy(font = it)
                            }
                            MeasureSlider("行高", draft.spacing, 1.1f..2.5f, .05f, "%.2f".format(draft.spacing), ::commit) {
                                draft = draft.copy(spacing = it)
                            }
                            SettingRow("页边距与段落", "${draft.margins.toInt()} dp") { page = AppearancePage.PARAGRAPH }
                        }
                        SettingsGroup("纸面") {
                            Flag("显示文稿栏", draft.paperHeader) { desk.configure(desk.options.copy(paperHeader = it)) }
                        }
                    }
                    AppearancePage.PARAGRAPH -> SettingsGroup("段落") {
                        MeasureSlider("页边距", draft.margins, 12f..54f, 2f, "${draft.margins.toInt()} dp", ::commit) {
                            draft = draft.copy(margins = it)
                        }
                        MeasureSlider("段间距", draft.gap, 0f..36f, 2f, "${draft.gap.toInt()} dp", ::commit) {
                            draft = draft.copy(gap = it)
                        }
                        MeasureSlider("首行缩进", draft.indent.toFloat(), 0f..4f, 1f, "${draft.indent} 字", ::commit) {
                            draft = draft.copy(indent = it.roundToInt())
                        }
                    }
                    AppearancePage.FONT -> FontChoices(desk)
                    AppearancePage.READ -> Unit
                }
                Action("全屏预览", Modifier.fillMaxWidth().padding(top = 12.dp), chosen = true, click = ::preview)
            }
        }
    }
}

/** Keep the text near the sliders. In landscape or under the IME it scrolls with the controls. */
@Composable
private fun AppearanceControls(draft: PaperOptions, preview: () -> Unit, controls: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 13.dp).padding(top = 8.dp)) {
        val pinSample = maxHeight >= 460.dp
        Column(Modifier.fillMaxSize()) {
            if (pinSample) {
                SampleCard(draft, preview)
                Spacer(Modifier.height(8.dp))
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                if (!pinSample) SampleCard(draft, preview)
                controls()
            }
        }
    }
}

@Composable
private fun MeasureSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float,
                          display: String, commit: () -> Unit, change: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 9.dp)) {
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
    fun apply(family: String, serif: Boolean) {
        focus.clearFocus()
        if (p.family != family || p.serif != serif) desk.configure(desk.options.copy(family = family, serif = serif))
    }
    SettingsGroup("本机字体") {
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            FontRow("系统衬线", Typeface.SERIF, p.family.isBlank() && p.serif) { apply("", true) }
            FontRow("系统无衬线", Typeface.SANS_SERIF, p.family.isBlank() && !p.serif) { apply("", false) }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Palette(selected: Int, choose: (Int) -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val colors = Ink.current
    val shape = RoundedCornerShape(13.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val minimum = maxOf(48.dp, 26.dp * LocalDensity.current.fontScale)
        val columns = when {
            maxWidth >= minimum * 6 + 20.dp -> 6
            maxWidth >= minimum * 3 + 8.dp -> 3
            else -> 2
        }
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = columns, horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (id in listOf(1, 7, 2, 6, 5, 3)) {
                val sample = inks(id, systemDark)
                val active = id == selected
                Column(Modifier.widthIn(min = 48.dp).clip(shape)
                    .selectable(active, role = Role.RadioButton) { choose(id) }.padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(48.dp).background(sample.paper, shape)
                        .border(if (active) 1.6.dp else .8.dp, if (active) sample.accent else colors.line, shape),
                        contentAlignment = Alignment.Center) {
                        if (active) CheckMark(sample.accent)
                        else BasicText("文", modifier = Modifier.clearAndSetSemantics { },
                            style = TextStyle(color = if (sample.dark) sample.ink else sample.muted,
                                fontSize = 18.sp, fontFamily = FontFamily.Serif))
                    }
                    Label(paperName(id), Modifier.padding(top = 6.dp), size = 13,
                        color = if (active) colors.accent else colors.muted, strong = active)
                }
            }
        }
    }
}

@Composable
private fun MorePapers(selected: Int, choose: (Int) -> Unit) {
    var extra by rememberSaveable { mutableStateOf(false) }
    if (selected == 0 || selected == 4 || extra) {
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceEvenly) {
            PaperChoice("跟随系统", selected == 0) { choose(0) }
            PaperChoice("纯黑", selected == 4) { choose(4) }
        }
    } else {
        Action("更多纸色", Modifier.fillMaxWidth()) { extra = true }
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
private fun SampleCard(p: PaperOptions, preview: () -> Unit) {
    val colors = Ink.current
    val shape = RoundedCornerShape(19.dp)
    // Only show complete lines in the pinned swatch. The expanded preview keeps all paragraphs.
    val line = with(LocalDensity.current) { p.font.sp.toDp() * maxOf(1.5f, p.spacing) }
    val titleHeight = with(LocalDensity.current) { (p.font + 4f).sp.toDp() * 1.6f + 8.dp }
    val pair = line * 2 + p.gap.dp
    Column(Modifier.fillMaxWidth().height(maxOf(188.dp, line + 38.dp)).clip(shape).background(colors.paper)
        .border(1.dp, colors.line, shape).clickable(role = Role.Button, onClickLabel = "全屏预览", onClick = preview)
        .padding(horizontal = p.margins.dp, vertical = 14.dp), verticalArrangement = Arrangement.Center) {
        if (titleHeight + pair <= 150.dp) {
            SampleText("渡口", p, title = true, compact = true)
            Spacer(Modifier.height(8.dp))
        }
        SampleText(ferry[0], p, compact = true)
        if (pair <= 150.dp) {
            Spacer(Modifier.height(p.gap.dp))
            SampleText("父亲站在栈桥尽头。", p, compact = true)
        }
    }
}

@Composable
private fun ReadingSample(p: PaperOptions, back: () -> Unit) {
    val colors = Ink.current
    Column(Modifier.fillMaxSize().background(colors.paper)) {
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
            .clickable(role = Role.Button, onClickLabel = "返回排版", onClick = back)
            .padding(horizontal = p.margins.dp).padding(top = 30.dp, bottom = 24.dp)) {
            SampleText("渡口", p, title = true)
            Spacer(Modifier.height(22.dp))
            ferry.forEachIndexed { i, text ->
                if (i > 0) Spacer(Modifier.height(p.gap.dp))
                SampleText(text, p)
            }
        }
        Box(Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = "返回排版" }
            .clickable(role = Role.Button, onClick = back), Alignment.Center) {
            Spacer(Modifier.width(40.dp).height(3.5.dp).background(colors.muted, CircleShape))
        }
    }
}

/** Use the same Android text metrics as PaperInput, including the user's named system face. */
@Composable
private fun SampleText(value: String, p: PaperOptions, title: Boolean = false, compact: Boolean = false) {
    val colors = Ink.current
    val face = remember(p.family, p.serif, title) {
        val normal = resolvePaperTypeface(p.family, p.serif)
        if (title) Typeface.create(normal, 600, false) else normal
    }
    val size = p.font + if (title) (if (compact) 4f else 6f) else 0f
    val px = with(LocalDensity.current) { size.sp.toPx() }
    val indent = if (title) 0 else (px * p.indent).roundToInt()
    val text = remember(value, indent) {
        SpannableString(value).apply {
            if (indent > 0) setSpan(LeadingMarginSpan.Standard(indent, 0), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    AndroidView(
        factory = { context -> TextView(context).apply {
            includeFontPadding = false
            if (compact) {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        } },
        modifier = Modifier.fillMaxWidth(),
        update = { view ->
            view.gravity = if (title) android.view.Gravity.CENTER_HORIZONTAL else android.view.Gravity.START
            view.typeface = face
            view.setTextColor(colors.ink.toArgb())
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
            val extra = (px * (if (title) 1.5f else p.spacing) - view.paint.fontSpacing).coerceAtLeast(0f)
            view.setLineSpacing(extra, 1f)
            val inset = (extra / 2).roundToInt()
            view.setPadding(0, inset, 0, inset)
            if (view.tag !== text) {
                view.text = text
                view.tag = text
            }
        },
    )
}
