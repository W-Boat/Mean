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
    family.isNotBlank() -> family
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
    Column(Modifier.fillMaxSize()) {
        SettingsTitle(page.title, ::back)
        holder.SaveableStateProvider(page.name) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 24.dp)) {
                SampleCard(draft, ::preview)
                Spacer(Modifier.height(32.dp))
                if (page == AppearancePage.PAPER) {
                    Palette(draft.theme) { id ->
                        if (draft.theme != id) desk.configure(desk.options.copy(theme = id))
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                    when (page) {
                        AppearancePage.PAPER -> {
                            SettingRow("正文字体", draft.faceName()) { page = AppearancePage.FONT }
                            MeasureSlider("字号", draft.font, 13f..36f, 1f, draft.font.roundToInt().toString(), ::commit) {
                                draft = draft.copy(font = it)
                            }
                            MeasureSlider("行高", draft.spacing, 1.1f..2.5f, .05f, "%.2f".format(draft.spacing), ::commit) {
                                draft = draft.copy(spacing = it)
                            }
                            SettingRow("页边距与段落", "${draft.margins.toInt()} dp") { page = AppearancePage.PARAGRAPH }
                        }
                        AppearancePage.PARAGRAPH -> {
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
                    Action("全屏预览", Modifier.fillMaxWidth(), chosen = true, click = ::preview)
                    if (page == AppearancePage.PAPER) MorePapers(draft.theme) { id ->
                        if (draft.theme != id) desk.configure(desk.options.copy(theme = id))
                    }
                }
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
private fun ColumnScope.FontChoices(desk: Desk) {
    val p = desk.options
    var name by rememberSaveable(p.family) { mutableStateOf(p.family.takeUnless { it == KAI }.orEmpty()) }
    val focus = LocalFocusManager.current
    fun apply(family: String, serif: Boolean) {
        focus.clearFocus()
        desk.configure(p.copy(family = family, serif = serif))
    }
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        FontRow("系统衬线", p.family.isBlank() && p.serif) { apply("", true) }
        FontRow("楷体", p.family == KAI) { apply(KAI, true) }
        if (kaiFace == null) Label("这台设备没有可用的楷体，将使用系统衬线字体。",
            Modifier.padding(bottom = 8.dp), size = 13, color = Ink.current.muted)
        FontRow("系统无衬线", p.family.isBlank() && !p.serif) { apply("", false) }
    }
    PaperSection("指定系统字体")
    Entry(name, "字体族名称，留空使用系统字体", Modifier.fillMaxWidth()) {
        name = it.substringBefore('\n').take(80)
    }
    Action("应用字体", Modifier.align(Alignment.End), chosen = true, enabled = name.trim() != p.family) {
        apply(name.trim(), p.serif)
    }
}

@Composable
private fun FontRow(title: String, active: Boolean, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .selectable(active, role = Role.RadioButton, onClick = pick), verticalAlignment = Alignment.CenterVertically) {
        Label(title, Modifier.weight(1f), size = 16)
        if (active) CheckMark(Ink.current.accent)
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
    Column(Modifier.fillMaxWidth().height(217.dp).clip(shape).background(colors.paper)
        .border(1.dp, colors.line, shape).clickable(role = Role.Button, onClickLabel = "全屏预览", onClick = preview)
        .padding(horizontal = p.margins.dp, vertical = 14.dp)) {
        SampleText("渡口", p, title = true, compact = true)
        Spacer(Modifier.height(12.dp))
        SampleText(ferry[0], p, compact = true)
        Spacer(Modifier.height(p.gap.dp))
        SampleText(ferry[1], p, compact = true)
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
        factory = { context -> TextView(context).apply { includeFontPadding = false } },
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
