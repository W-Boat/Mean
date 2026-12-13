package io.github.mangi.eta.mean.editor

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.Layout
import android.text.TextWatcher
import android.view.ActionMode
import android.view.DragEvent
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.AnimationUtils
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.TextAttribute
import android.widget.EditText
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.files.AttachmentStore
import io.github.mangi.eta.mean.shell.resolvePaperTypeface
import kotlin.math.roundToInt

internal fun Int.opacity(value: Float) = (this and 0x00ffffff) or ((255 * value.coerceIn(0f, 1f)).roundToInt() shl 24)

/** One native input connection for the source. An answer never enters this Editable. */
@SuppressLint("AppCompatCustomView")
internal class PaperInput(context: Context) : EditText(context) {
    internal var idOfPaper: String? = null
        private set
    internal var style = PaperStyle()
        private set
    internal var editListener: (EditorEdit) -> Unit = {}
    internal var selectionListener: (Int, Int) -> Unit = { _, _ -> }
    internal var askListener: (String, Int, Int) -> Unit = { _, _, _ -> }
    internal var replyListener: (Reply, ReplyGesture) -> Unit = { _, _ -> }
    internal var toolListener: ((Tool, WritingContext) -> Unit)? = null
    internal var pickImage: () -> Unit = {}
    internal var insertLink: () -> Unit = {}
    internal var openChat: () -> Unit = {}
    internal var openWrite: () -> Unit = {}
    internal var openTasks: () -> Unit = {}
    private var invokingTool = false
    internal val replies = AnswerLayer(this)
    private val markup = PaperMarkdown(this)
    private val history = EditHistory()
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val quotePath = android.graphics.Path()
    private val quotePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal var quotedRange: IntRange? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
            if (value != null) post { if (quotedRange == value && !composingNow()) reveal(value.last + 1) }
        }
    private val light = CursorLight()
    private val current get() = Caret(selectionStart.coerceAtLeast(0), selectionEnd.coerceAtLeast(0))
    private var lastCaret = Caret(0)
    private var originalCaret = Caret(0)
    private var compositionStart: Pair<String, Caret>? = null
    private var source = ""
    private var changedAt = Int.MAX_VALUE
    private var batchDepth = 0
    private var muted = false
    private var pasting = false
    private var pasteBatch = false
    private var isHistory = false
    private var changing = false
    private var composing = false
    private var started = false
    private var lastInputTime = SystemClock.uptimeMillis()
    private var inkLayer: View? = null
    private var visible = false
    private var frameDue = Long.MAX_VALUE
    private var requested = Long.MAX_VALUE
    private val inkFrame = Runnable {
        frameDue = Long.MAX_VALUE
        if (canAnimate) {
            replies.advanceScroll()
            (inkLayer ?: this).invalidate()
        }
    }
    private val followCaret = Runnable { if (started && style.typewriter && !composing) reveal(current.end) }
    private var awaiting = false
    private var viewportDirty = true
    private var marker: WakeMarker? = null
    private val landing = PointF()
    private var consumed: WakeMarker? = null
    private var extraBottom = 0
    internal val densityPx get() = resources.displayMetrics.density
    internal val motion get() = !style.reduceMotion && ValueAnimator.areAnimatorsEnabled()
    internal fun landingAt(anchor: Int) = marker?.index == anchor
    internal val canAnimate get() = started && visible && isAttachedToWindow && hasWindowFocus() && isShown
    internal val availableWidth get() = (width - totalPaddingLeft - totalPaddingRight).coerceAtLeast(1)
    internal fun dp(value: Float) = value * densityPx
    private fun composingNow(): Boolean = BaseInputConnection.getComposingSpanStart(editableText) >= 0
    private var composingRequest = false
    private var mayTapCheckbox = false
    private var pressX = 0f
    private var pressY = 0f

    init {
        contentDescription = "Mean 纸面"
        isSaveEnabled = false
        background = null
        gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_NONE
        setSingleLine(false)
        setHorizontallyScrolling(false)
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        textCursorDrawable = ColorDrawable(Color.TRANSPARENT)
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        customSelectionActionModeCallback = object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                selectionActions.forEachIndexed { i, label -> menu.add(0, ACTION_BASE + i, 50 + i, label) }
                return true
            }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                val name = selectionActions.getOrNull(item.itemId - ACTION_BASE) ?: return false
                if (composing || composingRequest || composingNow() || batchDepth > 0) return true
                val range = current
                mode.finish()
                // Android collapses its selection when closing the floating toolbar.
                if (current != range && range.right <= length()) place(range)
                askListener(name, range.left, range.right)
                return true
            }
            override fun onDestroyActionMode(mode: ActionMode) = Unit
        }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                if (muted) return
                if (changedAt == Int.MAX_VALUE) originalCaret = current
                changing = true
                changedAt = minOf(changedAt, start)
                pasteBatch = pasteBatch || pasting
            }
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (muted) return
                changing = false
                finishChange()
            }
        })
        started = true
    }

    internal fun bind(paper: Paper, appearance: PaperStyle) {
        val first = idOfPaper != paper.id
        val restyled = first || style != appearance
        idOfPaper = paper.id
        val external = source != paper.text
        val pos = paper.selection.coerceIn(0, paper.text.length)
        val cursorMoved = pos != lastCaret.end
        silent {
            if (restyled) {
                style = appearance
                setBackgroundColor(style.background)
                setTextColor(style.ink)
                highlightColor = style.accent.opacity(.20f)
                if (first || appearance.accent != lastHandleTint) {
                    textSelectHandle?.mutate()?.let { it.setTint(appearance.accent); setTextSelectHandle(it) }
                    textSelectHandleLeft?.mutate()?.let { it.setTint(appearance.accent); setTextSelectHandleLeft(it) }
                    textSelectHandleRight?.mutate()?.let { it.setTint(appearance.accent); setTextSelectHandleRight(it) }
                    lastHandleTint = appearance.accent
                }
                val font = resolvePaperTypeface(style.fontFamily, style.serif)
                if (typeface != font) typeface = font
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, style.fontSize.coerceIn(11f, 48f))
                setLineSpacing((textSize * style.lineHeight.coerceIn(1.1f, 3f) - paint.fontSpacing).coerceAtLeast(0f), 1f)
                adjustPadding(extraBottom)
            }
            if (first) {
                history.clear()
                setText(paper.text, BufferType.EDITABLE)
                source = paper.text
                place(Caret(pos))
                post { reveal(pos) }
            } else if (external) {
                val op = Splice.between(source, paper.text, current, Caret(pos))
                val inComposition = composingNow()
                if (inComposition) BaseInputConnection.removeComposingSpans(editableText)
                compositionStart = null
                composing = false
                composingRequest = false
                changedAt = Int.MAX_VALUE
                editableText.replace(op.start, op.start + op.removed.length, op.inserted)
                source = paper.text
                history.record(op)
                consumed = consumed?.takeIf {
                    op.start == it.index && op.inserted.isEmpty() && op.removed == it.symbol && pos == op.start
                }
                place(op.to)
                if (inComposition) context.getSystemService(InputMethodManager::class.java)?.restartInput(this)
            } else if (pos != lastCaret.end && !composingNow() && !changing && batchDepth == 0) {
                place(Caret(pos))
            }
            lastCaret = current
        }
        if (first || external || restyled) markup.sourceChanged()
        replies.bind(if (style.showReplies) paper.replies else emptyList(), restyled || external)
        if (first || external || restyled) queueStyle()
        if (first || external || restyled || cursorMoved) refreshInk()
    }

    private var lastHandleTint: Int? = null
    internal fun connect(attachments: AttachmentStore?) { markup.connect(attachments) }

    internal fun adjustPadding(extra: Int, viewportWidth: Int = width, viewportHeight: Int = height) {
        extraBottom = extra
        val inset = minOf(dp(style.margin.coerceIn(4f, 70f)).roundToInt(), if (viewportWidth > 0) viewportWidth / 5 else Int.MAX_VALUE)
        val top = if (style.typewriter) (viewportHeight * .35f).roundToInt() else minOf(dp(24f).roundToInt(), viewportHeight / 8)
        val bottom = (if (style.typewriter) (viewportHeight * .57f).roundToInt() else dp(62f).roundToInt()) + extra
        if (paddingLeft != inset || paddingTop != top || paddingBottom != bottom) setPadding(inset, top, inset, bottom)
    }

    // Changing padding after TextView measures clears its Layout, including during IME motion.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (started && MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            adjustPadding(extraBottom, MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private inline fun silent(block: () -> Unit) {
        val old = muted
        muted = true
        try { block() } finally { muted = old }
    }

    private inline fun <T> batch(block: () -> T): T {
        batchDepth++
        try { return block() } finally {
            batchDepth--
            try { finishChange() } finally { if (batchDepth == 0) isHistory = false }
        }
    }

    private fun finishChange() {
        if (batchDepth > 0 || muted || changing || !started) return
        val live = composingNow() || composingRequest
        val hadComposition = composing
        if (changedAt == Int.MAX_VALUE && live == composing) {
            publishSelection()
            return
        }
        val previous = source
        marker = null
        consumed = null
        val pasted = pasteBatch
        val oldCaret = if (changedAt == Int.MAX_VALUE) lastCaret else originalCaret
        val hint = changedAt
        changedAt = Int.MAX_VALUE
        pasteBatch = false
        composing = live
        if (live && compositionStart == null) compositionStart = previous to oldCaret
        var updated = editableText.toString()
        var op = Splice.between(previous, updated, oldCaret, current, hint)
        if (!live && !hadComposition && !pasted && !isHistory && op.inserted.length == 1 && op.removed.isEmpty() &&
            current.start == current.end && current.end == op.start + 1) {
            WritingRules.completion(updated, current.end, op.inserted.first(), style)?.let { extra ->
                silent { apply(extra) }
                updated = editableText.toString()
                op = Splice.between(previous, updated, oldCaret, current, minOf(hint, extra.start))
            }
        }
        if (!live) {
            val initial = compositionStart
            if (!isHistory) history.record(if (initial == null) op else Splice.between(initial.first, updated, initial.second, current))
            compositionStart = null
        }
        if (!live && !hadComposition && !pasted && !isHistory && !invokingTool && op.removed.isEmpty() &&
            style.shortcuts && !style.privateTyping && toolListener != null) {
            Tool.typed(op.inserted)?.let { tool -> toolListener?.invoke(tool, WritingContext.at(previous, oldCaret)) }
        }
        source = updated
        lastInputTime = SystemClock.uptimeMillis()
        val selection = current
        val beforeCaret = lastCaret
        lastCaret = selection
        markup.sourceChanged()
        replies.sourceChanged()
        if (!live) queueStyle()
        val start = if (op.removed == op.inserted) selection.end else op.start
        editListener(EditorEdit(source, selection.end, start, op.removed.length, op.inserted.length, live, pasted, selection.start, isHistory))
        if (beforeCaret != selection) selectionListener(selection.start, selection.end)
        if (style.typewriter && !live) {
            removeCallbacks(followCaret)
            postOnAnimation(followCaret)
        }
        refreshInk()
    }

    private fun publishSelection() {
        if (!started || muted || changing || batchDepth > 0 || changedAt != Int.MAX_VALUE || selectionStart < 0 || selectionEnd < 0) return
        val now = current
        if (lastCaret == now) return
        consumed = null
        lastCaret = now
        lastInputTime = SystemClock.uptimeMillis()
        if (!composingNow()) queueStyle()
        selectionListener(now.start, now.end)
        refreshInk()
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (started) publishSelection()
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(base, false) {
            private var connectionBatches = 0
            override fun beginBatchEdit(): Boolean {
                val ok = super.beginBatchEdit()
                if (ok) { connectionBatches++; batchDepth++ }
                return ok
            }
            override fun endBatchEdit(): Boolean {
                val result = super.endBatchEdit()
                if (connectionBatches > 0) {
                    connectionBatches--
                    batchDepth--
                    try { finishChange() } finally { if (batchDepth == 0) isHistory = false }
                }
                return result
            }
            override fun closeConnection() {
                try { super.closeConnection() } finally {
                    batchDepth = (batchDepth - connectionBatches).coerceAtLeast(0)
                    connectionBatches = 0
                    composingRequest = false
                    finishChange()
                }
            }
            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean = batch {
                composingRequest = text.isNotEmpty()
                super.setComposingText(text, newCursorPosition)
            }
            override fun setComposingText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean = batch {
                composingRequest = text.isNotEmpty()
                super.setComposingText(text, newCursorPosition, textAttribute)
            }
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean = batch {
                if (text.length == 1 && wakeSelection(text[0])) return@batch true
                composingRequest = false
                super.commitText(text, newCursorPosition)
            }
            override fun commitText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean = batch {
                if (text.length == 1 && wakeSelection(text[0])) return@batch true
                composingRequest = false
                super.commitText(text, newCursorPosition, textAttribute)
            }
            override fun finishComposingText(): Boolean = batch {
                composingRequest = false
                super.finishComposingText()
            }
            override fun replaceText(start: Int, end: Int, text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean = batch {
                composingRequest = false
                super.replaceText(start, end, text, newCursorPosition, textAttribute)
            }
            override fun setComposingRegion(start: Int, end: Int): Boolean = batch { super.setComposingRegion(start, end) }
            override fun setComposingRegion(start: Int, end: Int, textAttribute: TextAttribute?): Boolean = batch {
                super.setComposingRegion(start, end, textAttribute)
            }
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean = batch {
                if (beforeLength == 1 && afterLength == 0 && backspace()) true
                else super.deleteSurroundingText(beforeLength, afterLength)
            }
            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean = batch {
                if (beforeLength == 1 && afterLength == 0 && backspace()) true
                else super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
            }
        }
    }

    private fun backspace(): Boolean {
        val at = current
        val token = consumed
        if (token != null && at.left == at.right && token.index == at.end && !composingNow() &&
            SystemClock.uptimeMillis() - token.at < 2000) {
            marker = null
            consumed = null
            playHistory(false)
            return true
        }
        if (!style.autoPairs || composingNow() || at.start != at.end || !WritingRules.pairedAt(editableText, at.end)) return false
        editableText.delete(at.end - 1, at.end + 1)
        place(Caret(at.end - 1))
        return true
    }

    override fun onTextContextMenuItem(id: Int): Boolean {
        if (id == android.R.id.undo || id == android.R.id.redo) {
            playHistory(id == android.R.id.redo)
            return true
        }
        if (id != android.R.id.paste && id != android.R.id.pasteAsPlainText) return super.onTextContextMenuItem(id)
        pasting = true
        return try { batch { super.onTextContextMenuItem(android.R.id.pasteAsPlainText) } } finally { pasting = false }
    }

    override fun onDragEvent(event: DragEvent): Boolean {
        if (event.action != DragEvent.ACTION_DROP) return super.onDragEvent(event)
        pasting = true
        return try { batch { super.onDragEvent(event) } } finally { pasting = false }
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean =
        shortcut(keyCode, event) || super.onKeyShortcut(keyCode, event)

    private fun shortcut(keyCode: Int, event: KeyEvent): Boolean {
        if (event.isCtrlPressed) when (keyCode) {
            KeyEvent.KEYCODE_B -> { command("粗体"); return true }
            KeyEvent.KEYCODE_I -> { command("斜体"); return true }
            KeyEvent.KEYCODE_ENTER -> { command("唤醒"); return true }
            KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_Y -> { playHistory(event.isShiftPressed || keyCode == KeyEvent.KEYCODE_Y); return true }
        }
        return false
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DEL && batch { backspace() }) return true
        if (shortcut(keyCode, event)) return true
        if (!event.isCtrlPressed && !event.isMetaPressed && event.repeatCount == 0 &&
            event.unicodeChar in 1..0xffff && wakeSelection(event.unicodeChar.toChar())) return true
        return batch { super.onKeyDown(keyCode, event) }
    }

    /** A committed wake over selected prose belongs to the selection, never to its undo history. */
    private fun wakeSelection(symbol: Char): Boolean {
        if (symbol != '@' && symbol != '＠' || selectionStart == selectionEnd || selectionStart < 0 ||
            composing || composingRequest || composingNow() || pasting || pasteBatch || isHistory ||
            changedAt != Int.MAX_VALUE || !started) return false
        val range = current
        askListener("询问", range.left, range.right)
        return true
    }

    internal fun place(caret: Caret) {
        val valid = caret.bounded(length())
        setSelection(valid.start, valid.end)
    }

    private fun apply(op: Splice) {
        editableText.replace(op.start, op.start + op.removed.length, op.inserted)
        place(op.to)
    }

    internal fun playHistory(redo: Boolean) {
        if (composingNow()) return
        marker = null
        val op = history.take(redo, source) ?: return
        isHistory = true
        batch { apply(op) }
    }

    internal fun put(value: String) {
        val caret = current
        replace(caret.left, caret.right, value)
    }

    internal fun replace(start: Int, end: Int, value: String, caret: Caret = Caret(start + value.length)) {
        if (composingNow() || start !in 0..length() || end !in start..length()) return
        batch { editableText.replace(start, end, value); place(caret) }
    }

    internal fun useShortcut(key: Shortcut) {
        if (!key.valid || composingNow() || composingRequest || batchDepth > 0) return
        val tool = key.tool
        when (tool) {
            Tool.IMAGE -> return pickImage()
            Tool.LINK -> return insertLink()
            Tool.CHAT -> return openChat()
            Tool.WRITE -> return openWrite()
            Tool.TASKS -> return openTasks()
            else -> Unit
        }
        if (tool != null && tool.before.isEmpty()) {
            command(tool.title)
            return
        }
        val at = current
        val edit = key.insertion(source, at)
        if (tool != null && tool.learnable && style.shortcuts && !style.privateTyping) {
            toolListener?.invoke(tool, WritingContext.at(source, at))
        }
        // The shell already excludes literal paste transactions from wake, draft and learning rules.
        pasting = true
        try { batch { apply(edit) } } finally { pasting = false }
    }

    internal fun command(name: String) {
        if (composing || composingRequest || composingNow()) return
        if (style.shortcuts && !style.privateTyping && toolListener != null) {
            Tool.entries.firstOrNull { it.title == name && it.learnable }?.let { tool ->
                toolListener?.invoke(tool, WritingContext.at(source, current))
            }
        }
        invokingTool = true
        try { performCommand(name) } finally { invokingTool = false }
    }

    private fun performCommand(name: String) {
        val at = current
        val start = source.lineBegin(at.left)
        fun wrap(left: String, right: String = left) {
            val inner = source.substring(at.left, at.right)
            replace(at.left, at.right, left + inner + right, Caret(at.left + left.length, at.right + left.length))
        }
        fun prefix(value: String) = replace(start, start, value, Caret(at.right + value.length))
        when (name) {
            "撤销" -> playHistory(false)
            "重做" -> playHistory(true)
            "标题" -> prefix("# ")
            "待办" -> prefix("- [ ] ")
            "列表" -> prefix("- ")
            "引用" -> prefix("> ")
            "粗体" -> wrap("**")
            "斜体" -> wrap("*")
            "引号" -> wrap("「", "」")
            "书名号" -> wrap("《", "》")
            "代码" -> wrap("```\n", "\n```")
            "链接" -> wrap("[", "]()")
            "公式" -> wrap("$")
            "脚注" -> wrap("[^", "]")
            "分隔线" -> put("\n---\n")
            "表格" -> put("\n| 项目 | 内容 |\n| --- | --- |\n|  |  |\n")
            "折叠" -> markup.fold(at.end)
            "段落上移", "段落下移" -> if (!composingNow()) WritingRules.moveLine(source, at, name == "段落上移")?.let { batch { apply(it) } }
            else -> askListener(name, at.left, at.right)
        }
    }

    internal fun dissolveSymbol(start: Int, end: Int) {
        if (start !in 0 until length() || end !in (start + 1)..length()) return
        consumed = WakeMarker(start, editableText.subSequence(start, end).toString().take(4), SystemClock.uptimeMillis())
        marker = consumed.takeIf { motion }
        refreshInk()
    }

    internal fun reveal(offset: Int) {
        val lines = layout ?: return
        val index = offset.coerceIn(0, length())
        if (!style.typewriter) { bringPointIntoView(index); return }
        val y = lines.getLineTop(lines.getLineForOffset(index)) + totalPaddingTop - height * .35f
        val limit = (lines.height + paddingTop + paddingBottom - height).coerceAtLeast(0)
        scrollTo(0, y.roundToInt().coerceIn(0, limit))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!started) return
        adjustPadding(extraBottom)
        if (w != oldw) { markup.sourceChanged(); replies.resize() }
        if (h < oldh && !composingNow()) quotedRange?.let { reveal(it.last + 1) }
        queueStyle()
        refreshInk()
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        if (!started) return
        if (focused) lastInputTime = SystemClock.uptimeMillis()
        refreshInk()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!started) return
        if (!hasWindowFocus) pauseInk()
        if (hasWindowFocus) lastInputTime = SystemClock.uptimeMillis()
        refreshInk()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        if (!started) return
        if (isVisible) {
            queueStyle()
            refreshInk()
        } else pauseInk()
    }

    override fun onDetachedFromWindow() {
        visible = false
        pauseInk()
        super.onDetachedFromWindow()
    }

    private fun pauseInk() {
        removeCallbacks(inkFrame)
        removeCallbacks(followCaret)
        frameDue = Long.MAX_VALUE
        marker = null
        light.reset()
        replies.pause()
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (started && !composing && t != oldt) queueStyle()
        if (started) refreshInk()
    }

    internal fun queueStyle() {
        viewportDirty = true
        if (awaiting) return
        awaiting = true
        postOnAnimation {
            awaiting = false
            if (!started || !viewportDirty || width < 1 || composingNow() || composing) return@postOnAnimation
            val lines = layout ?: return@postOnAnimation
            viewportDirty = false
            markup.decorate(editableText, lines, current)
            refreshInk()
        }
    }

    internal fun createInkLayer(): View = object : View(context) {
        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
            isClickable = false
        }

        override fun onDraw(canvas: Canvas) {
            drawInk(canvas, this@PaperInput.scrollX, this@PaperInput.scrollY)
        }
    }.also { inkLayer = it }

    internal fun refreshInk() {
        replies.invalidatePositions()
        (inkLayer ?: this).invalidate()
    }

    /** Draw passes share the same vsync timestamp and choose a single, earliest wake-up. */
    internal fun nextInkFrame(at: Long = 0L) { requested = minOf(requested, at) }

    private fun scheduleInk() {
        val due = if (canAnimate) requested else Long.MAX_VALUE
        if (due == frameDue) return
        if (frameDue != Long.MAX_VALUE) removeCallbacks(inkFrame)
        frameDue = due
        if (due == Long.MAX_VALUE) return
        val delay = due - SystemClock.uptimeMillis()
        if (delay <= 0) postOnAnimation(inkFrame) else postOnAnimationDelayed(inkFrame, delay)
    }

    override fun onDraw(canvas: Canvas) {
        // After focus moves to the question, keep its origin visible without modifying the IME selection.
        val span = quotedRange
        val lines = layout
        if (span != null && lines != null && !span.isEmpty() && span.first >= 0 && span.last < length() &&
            (!isFocused || selectionStart == selectionEnd) && !composingNow()) {
            val save = canvas.save()
            canvas.translate(totalPaddingLeft.toFloat(), totalPaddingTop.toFloat())
            lines.getSelectionPath(span.first, span.last + 1, quotePath)
            quotePaint.color = style.accent.opacity(.11f)
            canvas.drawPath(quotePath, quotePaint)
            canvas.restoreToCount(save)
        }
        super.onDraw(canvas)
        if (inkLayer == null) drawInk(canvas, 0, 0)
    }

    private fun drawInk(canvas: Canvas, dx: Int, dy: Int) {
        if (!started) return
        val lines = layout ?: return
        requested = Long.MAX_VALUE
        val time = AnimationUtils.currentAnimationTimeMillis()
        val saved = canvas.save()
        canvas.translate((totalPaddingLeft - dx).toFloat(), (totalPaddingTop - dy).toFloat())
        val caret = selectionEnd
        if (isFocused && hasWindowFocus() && isCursorVisible && caret == selectionStart && caret in 0..length()) {
            val row = lines.getLineForOffset(caret)
            val baseline = lines.getLineBaseline(row).toFloat()
            val size = (baseline - lines.getLineTop(row)).coerceAtLeast(textSize * .84f)
            val screenTop = scrollY - totalPaddingTop
            if (baseline + textSize * .18f > screenTop && baseline - size < screenTop + height) {
                val rest = time - lastInputTime - 440L
                val breathe = motion && style.breathing && !composing && !composingRequest
                val x = lines.getPrimaryHorizontal(caret)
                val pulse = breathAt(rest, 1900, breathe)
                val bottom = baseline + textSize * .21f
                val top = bottom - maxOf(textSize * 1.25f, size * 1.06f)
                if (breathe && light.follow(x, baseline, textSize, time)) nextInkFrame()
                if (!breathe) light.reset()
                canvas.drawBreathingCaret(brush, x, top, bottom, style.ink, dp(1.05f), pulse, breathe,
                    haloX = if (breathe) light.x else x)
                // No repeated full editor draws during continuous typing or held composition.
                if (breathe) nextInkFrame(if (rest < 0) time - rest else 0L)
            }
        }
        replies.draw(canvas, lines, time)
        marker?.let { m ->
            val t = ((time - m.at) / 180f).coerceIn(0f, 1f)
            val p = m.index.coerceIn(0, length())
            val baseline = lines.getLineBaseline(lines.getLineForOffset(p)).toFloat()
            val screenTop = scrollY - totalPaddingTop
            if (!motion || t >= 1f || baseline + lineHeight < screenTop || baseline - textSize > screenTop + height) {
                marker = null
            } else {
                val start = lines.getPrimaryHorizontal(p)
                landing.set(dp(2f), baseline + lineHeight)
                replies.wakeTarget(p, landing)
                val along = smoothStep((t - .15f) / .85f)
                val x = start + (landing.x - start) * along
                val y = baseline + (landing.y - baseline) * smoothStep(t)
                brush.typeface = typeface
                brush.textSize = textSize
                val thin = smoothStep(t / .66f)
                brush.color = style.partner.opacity(1f - thin)
                val layer = canvas.save()
                canvas.scale(1f - thin * .95f, 1f, x, y)
                canvas.drawText(m.symbol, x, y, brush)
                canvas.restoreToCount(layer)
                val half = dp(.95f)
                brush.color = style.partner.opacity(thin * (1f - smoothStep((t - .76f) / .24f)))
                canvas.drawRoundRect(x - half, y - textSize * (.74f + .18f * along), x + half, y + textSize * .16f, half, half, brush)
                nextInkFrame()
            }
        }
        canvas.restoreToCount(saved)
        scheduleInk()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (replies.handle(event)) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            pressX = event.x; pressY = event.y
            mayTapCheckbox = style.markdown && !composingNow()
        } else if (kotlin.math.abs(event.x - pressX) > dp(6f) || kotlin.math.abs(event.y - pressY) > dp(6f) ||
            event.pointerCount > 1 || event.eventTime - event.downTime >= android.view.ViewConfiguration.getLongPressTimeout()) {
            mayTapCheckbox = false
        }
        if (event.actionMasked == MotionEvent.ACTION_UP && mayTapCheckbox && markup.tap(event.x, event.y)) {
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            super.onTouchEvent(cancel)
            cancel.recycle()
            performClick()
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (!started) return
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_WAKE, "唤醒伙伴"))
        replies.nearest(current.end)?.let { reply ->
            val label = reply.inkPreview().take(50)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_REPLY, if (reply.waiting) "伙伴正在听" else "查看回答 $label"))
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_MENU, "操作这条回答"))
            if (reply.canReplace()) info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_REPLACE, "替换原句"))
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
        when (action) {
            ACTION_WAKE -> { command("唤醒"); return true }
            ACTION_REPLACE -> {
                val reply = replies.nearest(current.end)?.takeIf { it.canReplace() } ?: return false
                replyListener(reply, ReplyGesture.REPLACE)
                return true
            }
            ACTION_REPLY, ACTION_MENU -> {
                val reply = replies.nearest(current.end) ?: return false
                replyListener(reply, if (action == ACTION_MENU) ReplyGesture.MENU else ReplyGesture.OPEN)
                return true
            }
        }
        return super.performAccessibilityAction(action, arguments)
    }

    internal fun release() {
        pauseInk()
        started = false
        markup.dispose()
        replies.dispose()
        editListener = {}
        selectionListener = { _, _ -> }
        askListener = { _, _, _ -> }
        replyListener = { _, _ -> }
        toolListener = null
        pickImage = {}
        insertLink = {}
        openChat = {}
        openWrite = {}
        openTasks = {}
    }

    private data class WakeMarker(val index: Int, val symbol: String, val at: Long)
    private companion object {
        const val ACTION_BASE = 0x01450100
        const val ACTION_WAKE = ACTION_BASE + 100
        const val ACTION_REPLY = ACTION_BASE + 101
        const val ACTION_MENU = ACTION_BASE + 102
        const val ACTION_REPLACE = ACTION_BASE + 103
    }
}
