package io.github.mangi.eta.mean.editor

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.text.LineBreakConfig
import android.icu.text.BreakIterator
import android.os.PowerManager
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
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.AnimationUtils
import android.view.animation.PathInterpolator
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.TextAttribute
import android.widget.EditText
import io.github.mangi.eta.R
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.files.AttachmentStore
import io.github.mangi.eta.mean.shell.resolvePaperTypeface
import kotlin.math.roundToInt

internal fun Int.opacity(value: Float) = (this and 0x00ffffff) or ((255 * value.coerceIn(0f, 1f)).roundToInt() shl 24)

internal fun paperInsetPx(viewportWidth: Int, textSize: Float, margin: Float, density: Float,
                          windowWidth: Float = viewportWidth / density, small: Boolean = false): Int {
    val sides = when {
        margin != 24f -> margin.coerceIn(4f, 70f)
        windowWidth < 375f -> 18f
        windowWidth >= 730f && !small -> 36f
        else -> 24f
    }
    val preferred = (sides * density).roundToInt()
    if (viewportWidth <= 0) return preferred
    val outside = ((viewportWidth - 720f * density) * .5f).roundToInt().coerceAtLeast(0)
    return minOf(outside + preferred, ((viewportWidth - textSize * 2f) * .5f).roundToInt().coerceAtLeast(0))
}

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
    internal var activityListener: () -> Unit = {}
    internal var hardwareTools: () -> Unit = {}
    internal var openToolbox: () -> Unit = {}
    internal var resumeAt: EditorPosition? = null
    internal var initialPromptBase: String? = null
    private var invokingTool = false
    internal val replies = AnswerLayer(this)
    private val markup = PaperMarkdown(this)
    private var manuscript = EditHistory()
    private var prompt: EditHistory? = null
    private var promptBase: String? = null
    internal val promptActive get() = prompt != null
    private var deferredDiscard: Paper? = null
    private val history get() = prompt ?: manuscript
    private var isRedo = false
    private var committed: String? = null
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val quotePath = android.graphics.Path()
    private val quotePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val activePairs = mutableListOf<WritingRules.PairRange>()
    private val graphemes by lazy { BreakIterator.getCharacterInstance() }
    private var templateEdit = false
    private var wrappedSelection = false
    private var composingBatch = false
    internal var quotedRange: IntRange? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
            if (value != null) post { if (quotedRange == value && !composingNow()) reveal(value.last + 1) }
        }
    private val current get() = Caret(selectionStart.coerceAtLeast(0), selectionEnd.coerceAtLeast(0))
    private var lastCaret = Caret(0)
    private var originalCaret = Caret(0)
    private var compositionStart: Pair<String, Caret>? = null
    private var source = ""
    private var lastBound = ""
    private var unacknowledged = false
    private var changedAt = Int.MAX_VALUE
    private var nativeBefore = -1
    private var nativeCount = -1
    private var batchDepth = 0
    private var muted = false
    private var pasting = false
    private var pasteBatch = false
    private var isHistory = false
    private var changing = false
    private var composing = false
    private var started = false
    private val caretMotion = MeanCaret()
    private var caretLayout: Layout? = null
    private var caretOffset = -1
    private var pairStart = Float.NaN
    private var pairEnd = Float.NaN
    private var caretTargetX = 0f
    private var caretTargetY = 0f
    private var typingUntil = 0L
    private val nativeCaret = GradientDrawable().apply {
        setSize(dp(2f).roundToInt().coerceAtLeast(1), -1)
        setColor(Color.TRANSPARENT)
    }
    private var imeCaret = false

    private fun showImeCaret(live: Boolean) {
        if (live != imeCaret) {
            imeCaret = live
            caretMotion.reset()
            refreshInk()
        }
        val color = if (live) style.ink else Color.TRANSPARENT
        if (nativeCaret.color?.defaultColor != color) nativeCaret.setColor(color)
    }
    private val wakeCurve = PathInterpolator(.33f, .04f, .28f, 1f)
    private val pageFace by lazy(LazyThreadSafetyMode.NONE) {
        runCatching { resources.getFont(R.font.mean_page) }.getOrDefault(Typeface.SERIF)
    }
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
    private val followCaret = Runnable { if (started && !busy && !style.motionSample) reveal(selectionEnd) }
    private fun queueFollow() {
        removeCallbacks(followCaret)
        if (isFocused && !busy && !style.motionSample) postOnAnimation(followCaret)
    }
    private var awaiting = false
    private var viewportDirty = true
    private var marker: WakeMarker? = null
    private val landing = PointF()
    private var consumed: WakeMarker? = null
    private var extraBottom = 0
    internal val densityPx get() = resources.displayMetrics.density
    private val accessibility = context.getSystemService(AccessibilityManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private var savingPower = power?.isPowerSaveMode == true
    private val lowRam = context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
    private var observing = false
    private val powerChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            savingPower = power?.isPowerSaveMode == true
            refreshInk()
        }
    }
    private val explorationChanges = AccessibilityManager.TouchExplorationStateChangeListener { refreshInk() }
    internal val motion get() = !style.reduceMotion && !savingPower && !lowRam &&
        accessibility?.isTouchExplorationEnabled != true && ValueAnimator.areAnimatorsEnabled()
    internal fun landingAt(anchor: Int) = marker?.index == anchor
    internal val canAnimate get() = started && visible && isAttachedToWindow && hasWindowFocus() && isShown
    internal val availableWidth get() = (width - totalPaddingLeft - totalPaddingRight).coerceAtLeast(1)
    internal fun dp(value: Float) = value * densityPx
    private fun composingNow(): Boolean = BaseInputConnection.getComposingSpanStart(editableText) >= 0
    private var composingRequest = false
    internal val busy get() = changing || batchDepth > 0 || composing || composingRequest || composingNow()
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
        includeFontPadding = false
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        textCursorDrawable = nativeCaret
        letterSpacing = .036f
        lineBreakStyle = LineBreakConfig.LINE_BREAK_STYLE_STRICT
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
                if (changedAt == Int.MAX_VALUE) {
                    originalCaret = current
                    nativeBefore = count
                    nativeCount = after
                } else nativeBefore = -1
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

    internal fun setPrompt(active: Boolean) {
        if (active == (prompt != null)) return
        promptBase = if (active) source else null
        prompt = if (active) EditHistory() else null
    }

    internal fun discardPrompt(paper: Paper): Boolean {
        if (!promptActive || paper.id != idOfPaper) return false
        if (batchDepth > 0 || changing) {
            deferredDiscard = paper
            return true
        }
        deferredDiscard = null
        val restart = busy
        silent { BaseInputConnection.removeComposingSpans(editableText) }
        composingRequest = false
        composingBatch = false
        composing = false
        compositionStart = null
        changedAt = Int.MAX_VALUE
        pasteBatch = false
        // Do not diff an interrupted IME batch against an older projection.
        if (restart) source = editableText.toString()
        bind(paper, style, authoritative = true)
        setPrompt(false)
        if (restart) context.getSystemService(InputMethodManager::class.java)?.restartInput(this)
        return true
    }

    internal fun position(): EditorPosition? {
        if (busy || !started) return null
        val lines = layout ?: return EditorPosition(source, current, 0, 0, manuscript, promptBase, prompt)
        val first = lines.getLineForVertical((scrollY - totalPaddingTop).coerceAtLeast(0))
        return EditorPosition(source, current, lines.getLineStart(first), scrollY - lines.getLineTop(first), manuscript,
            promptBase, prompt)
    }

    private fun restorePosition(saved: EditorPosition?, pos: Int) {
        val id = idOfPaper
        val initial = source
        post {
            if (!started || idOfPaper != id || busy || source !== initial || selectionEnd != pos) return@post
            val lines = layout
            if (saved == null || lines == null || style.typewriter) reveal(pos) else {
                val line = lines.getLineForOffset(saved.firstVisible.coerceIn(0, length()))
                val max = (lines.height + paddingTop + paddingBottom - height).coerceAtLeast(0)
                scrollTo(0, (lines.getLineTop(line) + saved.lineOffset).coerceIn(0, max))
            }
        }
    }

    internal fun bind(paper: Paper, appearance: PaperStyle, authoritative: Boolean = false) {
        val first = idOfPaper != paper.id
        val restyled = first || style != appearance
        // An animated IME height or card toggle changes the viewport, not the attributed text.
        val viewportOnly = !first && restyled && style.copy(
            windowHeightDp = appearance.windowHeightDp,
            headInsetDp = appearance.headInsetDp,
            hideLanding = appearance.hideLanding,
        ) == appearance
        idOfPaper = paper.id
        val external = source != paper.text
        // A flow emission, a theme change or a delayed reply may replay the pre-commit snapshot.
        // Never patch an Editable while the IME owns a batch, even when no span is present yet.
        if (!first && external && (busy || !authoritative && unacknowledged && lastBound == paper.text && consumed == null)) return
        lastBound = paper.text
        unacknowledged = false
        val pos = paper.selection.coerceIn(0, paper.text.length)
        val cursorMoved = pos != lastCaret.end
        silent {
            if (viewportOnly) {
                val oldInset = paddingLeft
                style = appearance
                adjustPadding(extraBottom)
                if (paddingLeft != oldInset) replies.resize()
            } else if (restyled) {
                style = appearance
                setBackgroundColor(style.background)
                setTextColor(style.ink)
                highlightColor = 0x7189b8f9
                if (first || appearance.accent != lastHandleTint) {
                    textSelectHandle?.mutate()?.let { it.setTint(appearance.accent); setTextSelectHandle(it) }
                    textSelectHandleLeft?.mutate()?.let { it.setTint(appearance.accent); setTextSelectHandleLeft(it) }
                    textSelectHandleRight?.mutate()?.let { it.setTint(appearance.accent); setTextSelectHandleRight(it) }
                    lastHandleTint = appearance.accent
                }
                val font = if (style.fontFamily.isBlank() && style.serif) pageFace
                    else resolvePaperTypeface(style.fontFamily, style.serif)
                if (typeface != font) typeface = font
                updateType(width)
                adjustPadding(extraBottom)
            }
            if (first) {
                val saved = resumeAt?.takeIf { it.source == paper.text }
                resumeAt = null
                manuscript = saved?.history ?: EditHistory()
                promptBase = initialPromptBase
                prompt = if (initialPromptBase == null) null else saved?.promptHistory ?: EditHistory()
                initialPromptBase = null
                deferredDiscard = null
                committed = null
                activePairs.clear()
                composingBatch = false
                wrappedSelection = false
                composingRequest = false
                composing = false
                compositionStart = null
                pasteBatch = false
                changedAt = Int.MAX_VALUE
                consumed = null
                marker = null
                caretMotion.reset()
                typingUntil = 0L
                setText(paper.text, BufferType.EDITABLE)
                source = paper.text
                val position = saved?.takeIf { it.caret.end == pos }
                place(position?.caret ?: Caret(pos))
                if (!appearance.motionSample) restorePosition(position, pos)
            } else if (external) {
                activePairs.clear()
                composingBatch = false
                wrappedSelection = false
                val op = Splice.between(source, paper.text, current, Caret(pos), consumed?.index ?: Int.MAX_VALUE)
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
            } else if (pos != lastCaret.end && !busy) {
                activePairs.removeAll { pos !in it.left..it.right }
                place(Caret(pos))
            }
            if (first || !busy) lastCaret = current
        }
        if (first || external || cursorMoved) activityListener()
        val reflow = external || (restyled && !viewportOnly)
        if (reflow) markup.sourceChanged()
        replies.bind(if (style.showReplies) paper.replies else emptyList(), reflow)
        if (reflow) queueStyle()
        if (first || external || restyled || cursorMoved) {
            showImeCaret(composing || composingRequest || composingNow())
            if (!first && (external || cursorMoved)) queueFollow()
            refreshInk()
        }
    }

    private var lastHandleTint: Int? = null
    internal fun connect(attachments: AttachmentStore?) { markup.connect(attachments) }

    private fun screenWidth(viewportWidth: Int) = style.windowWidthDp.takeIf { it > 0f } ?: (viewportWidth / densityPx)

    private fun updateType(viewportWidth: Int) {
        val scale = if (!style.motionSample && screenWidth(viewportWidth) >= 730f) 1.23f else 1f
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, style.fontSize.coerceIn(11f, 48f) * scale)
        val leading = textSize * style.lineHeight.coerceIn(1.1f, 3f) - paint.fontSpacing
        if (lineSpacingExtra != leading || lineSpacingMultiplier != 1f) setLineSpacing(leading, 1f)
    }

    internal fun adjustPadding(extra: Int, viewportWidth: Int = width, viewportHeight: Int = height) {
        extraBottom = extra
        val window = style.windowHeightDp.takeIf { it > 0f } ?: (viewportHeight / densityPx)
        val compact = viewportHeight in 1 until dp(280f).roundToInt()
        val small = window < 520f || compact
        val inset = paperInsetPx(viewportWidth, textSize, style.margin, densityPx, screenWidth(viewportWidth), small)
        // TextView puts its extra leading below each line. CSS splits it equally.
        val halfLeading = (lineSpacingExtra * .5f).coerceAtLeast(0f)
        val top = when {
            style.motionSample -> minOf(dp(24f).roundToInt(), viewportHeight / 8)
            compact -> minOf(dp(20f).roundToInt(), viewportHeight / 8)
            else -> (dp(paperTopDp(window, style.headInsetDp)) + halfLeading).roundToInt()
                .coerceAtMost((viewportHeight - textSize * 1.5f).roundToInt().coerceAtLeast(0))
        }
        val bottom = when {
            style.motionSample -> 0
            style.typewriter -> (viewportHeight * .58f + dp(9f)).roundToInt()
            small -> dp(24f).roundToInt()
            else -> maxOf(dp(window * .12f), textSize * 5.4f).roundToInt()
        } + extra
        if (paddingLeft != inset || paddingTop != top || paddingBottom != bottom) setPadding(inset, top, inset, bottom)
    }

    // Changing padding after TextView measures clears its Layout, including during IME motion.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (started && MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            if (style.windowWidthDp <= 0f && w != width) updateType(w)
            adjustPadding(extraBottom, w, MeasureSpec.getSize(heightMeasureSpec))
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
            finishBatch()
        }
    }

    private fun finishBatch() {
        try { finishChange() } finally {
            if (batchDepth == 0) {
                isHistory = false
                isRedo = false
                committed = null
            } else if (started && !imeCaret && (composingRequest || composingNow())) {
                // The outer IME batch can span frames. Keep its provisional text native.
                showImeCaret(true)
            }
        }
    }

    private fun finishChange() {
        if (batchDepth > 0 || muted || changing || !started) return
        deferredDiscard?.let {
            source = editableText.toString()
            if (discardPrompt(it)) return
            deferredDiscard = null
        }
        val live = composingNow() || composingRequest
        if (live != imeCaret) showImeCaret(live)
        val hadComposition = composing || composingBatch
        composingBatch = false
        if (changedAt == Int.MAX_VALUE && live == composing) {
            pasteBatch = false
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
        var op = if (hint == Int.MAX_VALUE) Splice(current.end, "", "", oldCaret, current)
            else Splice.nativeChange(previous, updated, oldCaret, current, hint, nativeBefore, nativeCount)
        var generated = templateEdit || wrappedSelection
        wrappedSelection = false
        if (!live && !hadComposition && !pasted && !isHistory && !invokingTool && !templateEdit &&
            op.inserted.length == 1 && op.removed.isEmpty() &&
            current.start == current.end && current.end == op.start + 1) {
            val pair = activePairs.lastOrNull()
            // An asterisk followed by a space at the start of a line is a list marker.
            val startList = style.markdown && pair != null && pair.open == '*' && pair.width == 1 &&
                pair.left == pair.right && op.start == pair.left && op.inserted == " " &&
                previous.substring(previous.lineBegin(op.start), op.start - 1).isBlank()
            val edit = if (startList) Splice(current.end, "*", "", current, current)
                else WritingRules.completion(updated, current.end, op.inserted.first(), style)
            edit?.let { extra ->
                silent { apply(extra) }
                generated = extra.inserted.isNotEmpty()
                updated = editableText.toString()
                op = Splice.between(previous, updated, oldCaret, current, minOf(hint, extra.start))
            }
        }
        if (op.removed == op.inserted && !live && !hadComposition && compositionStart == null) {
            // Stepping over a closing mark must not retire answers, dirty a document or add undo history.
            publishSelection()
            return
        }
        updatePairs(op, updated, generated && !live && !hadComposition && !isHistory)
        val initial = compositionStart
        val transaction = if (!live && initial != null) Splice.between(initial.first, updated, initial.second, current, initial.second.left) else op
        if (!live) {
            if (!isHistory) history.record(transaction)
            compositionStart = null
        }
        if (!live && !hadComposition && !pasted && !isHistory && !invokingTool && op.removed.isEmpty() &&
            style.shortcuts && !style.privateTyping && prompt == null && toolListener != null) {
            Tool.typed(op.inserted)?.let { tool -> toolListener?.invoke(tool, WritingContext.at(previous, oldCaret)) }
        }
        source = updated
        unacknowledged = true
        typingUntil = SystemClock.uptimeMillis() + 610L
        val selection = current
        val beforeCaret = lastCaret
        lastCaret = selection
        markup.sourceChanged(op.start)
        replies.sourceChanged()
        if (!live) queueStyle()
        val start = if (op.removed == op.inserted) selection.end else op.start
        val raw = if (live || pasted || isHistory) null else committed ?: transaction.inserted
        activityListener()
        editListener(EditorEdit(source, selection.end, start, op.removed.length, op.inserted.length, live, pasted,
            selection.start, isHistory, raw, isRedo))
        // A synchronous shell transaction (notably wake consumption) may already have moved it.
        if (beforeCaret != selection && current == selection && source === updated) selectionListener(selection.start, selection.end)
        if (!live) queueFollow()
        refreshInk()
    }

    private fun updatePairs(op: Splice, updated: String, generated: Boolean) {
        for (index in activePairs.indices.reversed()) {
            val moved = activePairs[index].edited(op)
            if (moved == null || current.left < moved.left || current.right > moved.right) activePairs.removeAt(index)
            else activePairs[index] = moved
        }
        if (!generated) return
        val created = WritingRules.newPair(updated, source.length, op.from, current) ?: return
        val outer = activePairs.lastOrNull()
        if (outer != null && outer.open == created.open && created.open in "*_" &&
            outer.left + 1 == created.left && outer.right - 1 == created.right && outer.width == 1) {
            activePairs[activePairs.lastIndex] = created.copy(width = 2)
        } else activePairs += created
    }

    private fun publishSelection() {
        if (!started || muted || changing || batchDepth > 0 || changedAt != Int.MAX_VALUE || selectionStart < 0 || selectionEnd < 0) return
        val now = current
        if (lastCaret == now) return
        activePairs.removeAll { now.left < it.left || now.right > it.right }
        consumed = null
        lastCaret = now
        if (now.start != now.end) caretMotion.reset()
        if (!composingNow()) queueStyle()
        activityListener()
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
                    finishBatch()
                }
                return result
            }
            override fun closeConnection() {
                try { super.closeConnection() } finally {
                    batchDepth = (batchDepth - connectionBatches).coerceAtLeast(0)
                    connectionBatches = 0
                    composingRequest = false
                    finishBatch()
                }
            }
            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean = batch {
                composingBatch = true
                composingRequest = text.isNotEmpty()
                super.setComposingText(text, newCursorPosition)
            }
            override fun setComposingText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean = batch {
                composingBatch = true
                composingRequest = text.isNotEmpty()
                super.setComposingText(text, newCursorPosition, textAttribute)
            }
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean = batch {
                if (text.length == 1 && newCursorPosition == 1 && typedKey(text[0])) return@batch true
                composingRequest = false
                committed = committed.orEmpty() + text
                super.commitText(text, newCursorPosition)
            }
            override fun commitText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean = batch {
                if (text.length == 1 && newCursorPosition == 1 && typedKey(text[0])) return@batch true
                composingRequest = false
                committed = committed.orEmpty() + text
                super.commitText(text, newCursorPosition, textAttribute)
            }
            override fun finishComposingText(): Boolean = batch {
                composingRequest = false
                super.finishComposingText()
            }
            override fun replaceText(start: Int, end: Int, text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean = batch {
                composingRequest = false
                pasteBatch = true
                super.replaceText(start, end, text, newCursorPosition, textAttribute)
            }
            override fun setComposingRegion(start: Int, end: Int): Boolean = batch {
                composingBatch = true
                super.setComposingRegion(start, end)
            }
            override fun setComposingRegion(start: Int, end: Int, textAttribute: TextAttribute?): Boolean = batch {
                composingBatch = true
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
        if (composing || composingNow() || composingRequest || composingBatch) return false
        val at = current
        val token = consumed
        if (token != null && at.left == at.right && token.index == at.end && !composingNow() &&
            (promptActive || SystemClock.uptimeMillis() - token.at < 2000)) {
            marker = null
            consumed = null
            playHistory(false)
            return true
        }
        if (promptActive && promptBase == source && at.start == at.end) {
            playHistory(false)
            return true
        }
        if (at.start != at.end || !style.autoPairs) return false
        val empty = if (changedAt == Int.MAX_VALUE) activePairs.lastOrNull()?.takeIf {
            it.left == at.end && it.right == at.end &&
                (1..it.width).all { n -> editableText.getOrNull(at.end - n) == it.open && editableText.getOrNull(at.end + n - 1) == it.close }
        } else null
        // Templates can explicitly insert a pair which is never completed on ordinary typing (e.g. ~~).
        if (empty == null && !WritingRules.pairedAt(editableText, at.end, style)) return false
        val width = empty?.width ?: 1
        editableText.delete(at.end - width, at.end + width)
        place(Caret(at.end - width))
        return true
    }

    internal fun deleteBackward() {
        if (composing || composingNow() || composingRequest || batchDepth > 0) return
        val at = current
        if (batch { backspace() } || at.right == 0) return
        val start = if (at.left != at.right) at.left else {
            graphemes.setText(source)
            try { graphemes.preceding(at.left).coerceAtLeast(0) } finally { graphemes.setText("") }
        }
        replace(start, at.right, "")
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
        if (event.hasModifiers(KeyEvent.META_ALT_ON) && !busy) {
            when (keyCode) {
                KeyEvent.KEYCODE_K -> { openToolbox(); return true }
                KeyEvent.KEYCODE_J -> { command("唤醒"); return true }
                else -> if (replies.shortcut(keyCode)) return true
            }
        }
        if (event.isCtrlPressed) when (keyCode) {
            KeyEvent.KEYCODE_SLASH -> { hardwareTools(); return true }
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
        if (!event.isCtrlPressed && !event.isMetaPressed && event.repeatCount == 0) {
            val code = if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) '\n'.code else event.unicodeChar
            if (code in 1..0xffff && batch { typedKey(code.toChar()) }) return true
        }
        return batch { super.onKeyDown(keyCode, event) }
    }

    /** Intercept before the platform replaces a selection or commits a newline. */
    private fun typedKey(symbol: Char): Boolean {
        if (selectionStart < 0 || composing || composingBatch || composingRequest || composingNow() || pasting || pasteBatch || isHistory ||
            changedAt != Int.MAX_VALUE || !started) return false
        val range = current
        if (range.left == range.right) {
            val pair = activePairs.lastOrNull() ?: return false
            if (symbol != '\n' || !style.dialogueEnter || range.end != pair.right || pair.close !in "”’」』\"'") return false
            place(Caret(pair.right + 1))
            return true
        }
        if (symbol == '@' || symbol == '＠') {
            askListener("询问", range.left, range.right)
            return true
        }
        val op = WritingRules.wrapSelection(source, range, symbol, style) ?: return false
        wrappedSelection = true
        apply(op)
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
        if (composingNow() || composing || composingRequest || changedAt != Int.MAX_VALUE) return
        marker = null
        val op = history.take(redo, source) ?: if (prompt != null && !redo && promptBase == source) {
            val wake = manuscript.take(false, source) ?: return
            setPrompt(false)
            wake
        } else return
        isHistory = true
        isRedo = redo
        batch { apply(op) }
    }

    internal fun put(value: String) {
        if (composing || composingRequest || composingNow()) return
        if (value.length == 1 && batch { typedKey(value[0]) }) return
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
        if (tool == Tool.BREAK) {
            // Explicit line break inside an instruction must not be interpreted as Enter-to-send.
            if (promptActive) {
                pasting = true
                try { replace(current.left, current.right, "\n") } finally { pasting = false }
            } else put("\n")
            return
        }
        if (tool != null && tool.before.isEmpty()) {
            command(tool.title)
            return
        }
        val at = current
        val edit = key.insertion(source, at)
        if (tool != null && tool.learnable && style.shortcuts && !style.privateTyping && prompt == null) {
            toolListener?.invoke(tool, WritingContext.at(source, at))
        }
        // The shell already excludes literal paste transactions from wake, draft and learning rules.
        templateEdit = true
        pasting = true
        try { batch { apply(edit) } } finally { pasting = false; templateEdit = false }
    }

    internal fun command(name: String) {
        if (composing || composingRequest || composingNow()) return
        if (style.shortcuts && !style.privateTyping && prompt == null && toolListener != null) {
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
            templateEdit = true
            try { replace(at.left, at.right, left + inner + right, Caret(at.start + left.length, at.end + left.length)) }
            finally { templateEdit = false }
        }
        fun prefix(value: String) = replace(start, start, value, Caret(at.start + value.length, at.end + value.length))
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
        consumed = WakeMarker(start, editableText.subSequence(start, end).toString(), SystemClock.uptimeMillis())
        marker = consumed.takeIf { motion }
        refreshInk()
    }

    internal fun reveal(offset: Int) {
        val lines = layout ?: return
        val index = offset.coerceIn(0, length())
        if (busy || height <= 0 || style.motionSample) return
        val baseline = lines.getLineBaseline(lines.getLineForOffset(index)).toFloat()
        val top = totalPaddingTop + caretTop(baseline, textSize)
        val y = caretScroll(top, textSize * 1.08f, height, scrollY, style.typewriter && isFocused, dp(9f))
        val limit = (lines.height + paddingTop + paddingBottom - height).coerceAtLeast(0)
        val target = y.roundToInt().coerceIn(0, limit)
        if (target != scrollY) scrollTo(0, target)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!started) return
        adjustPadding(extraBottom)
        if (w != oldw) { markup.sourceChanged(); replies.resize() }
        if (h < oldh && !composingNow()) quotedRange?.let { reveal(it.last + 1) } ?: queueFollow()
        queueStyle()
        refreshInk()
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        if (!started) return
        activityListener()
        if (!focused) caretMotion.reset()
        refreshInk()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!started) return
        if (!hasWindowFocus) pauseInk()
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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (started && !observing) {
            savingPower = power?.isPowerSaveMode == true
            context.registerReceiver(powerChanges, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), Context.RECEIVER_NOT_EXPORTED)
            accessibility?.addTouchExplorationStateChangeListener(explorationChanges)
            observing = true
        }
    }

    private fun stopObserving() {
        if (!observing) return
        observing = false
        context.unregisterReceiver(powerChanges)
        accessibility?.removeTouchExplorationStateChangeListener(explorationChanges)
    }

    override fun onDetachedFromWindow() {
        stopObserving()
        visible = false
        pauseInk()
        super.onDetachedFromWindow()
    }

    private fun pauseInk() {
        removeCallbacks(inkFrame)
        removeCallbacks(followCaret)
        frameDue = Long.MAX_VALUE
        marker = null
        caretMotion.reset()
        caretLayout = null
        replies.pause()
    }

    override fun scrollTo(x: Int, y: Int) {
        // Keep the non-editable settings preview aligned with the top of its viewport.
        if (started && style.motionSample) super.scrollTo(0, 0) else super.scrollTo(x, y)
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
        caretLayout = null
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
        if (started && lines != null) markup.drawTints(canvas, lines)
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
        // The first frame can have input focus before the window receives focus. Keep the landing
        // mark visible then. canAnimate still suspends frame callbacks when the window is inactive.
        val landingOnly = length() == 0 && !style.motionSample && !style.hideLanding &&
            !promptActive && replies.accessible() == null
        if ((landingOnly || isFocused && isCursorVisible && !style.motionSample) && !imeCaret &&
            caret == selectionStart && caret in 0..length()) {
            val animate = canAnimate && motion
            if (lines !== caretLayout || caret != caretOffset) {
                caretLayout = lines
                caretOffset = caret
                val row = lines.getLineForOffset(caret)
                caretTargetX = lines.getPrimaryHorizontal(caret).coerceIn(0f, (availableWidth - dp(2f)).coerceAtLeast(0f))
                caretTargetY = caretTop(lines.getLineBaseline(row).toFloat(), textSize)
                val pair = activePairs.lastOrNull()
                if (pair != null && pair.right <= length() &&
                    caret in pair.left..pair.right && pair.right - pair.left <= 96 &&
                    lines.getLineForOffset(pair.left) == row && lines.getLineForOffset(pair.right) == row) {
                    pairStart = lines.getPrimaryHorizontal(pair.left)
                    pairEnd = lines.getPrimaryHorizontal(pair.right)
                } else pairStart = Float.NaN
            }
            val screenTop = scrollY - totalPaddingTop
            val top = caretTargetY
            val bottom = top + textSize * 1.08f
            if (bottom > screenTop && top < screenTop + height) {
                val tx = caretTargetX / densityPx
                val ty = top / densityPx
                val glide = animate && isFocused
                if (glide || !caretMotion.initialized || caretMotion.moving || tx != caretMotion.x || ty != caretMotion.y)
                    caretMotion.seek(tx, ty, glide, time)
                caretMotion.advance(time)
                val breathe = animate && style.breathing
                if (pairStart.isFinite()) {
                    brush.color = style.ink.opacity(.065f)
                    canvas.drawRoundRect(minOf(pairStart, pairEnd) - dp(2f), top - dp(1f),
                        maxOf(pairStart, pairEnd) + dp(2f), bottom + dp(1f), dp(4f), dp(4f), brush)
                }
                val alpha = caretMotion.opacity(time, typingUntil, style.breathMillis, breathe)
                canvas.drawPaperCaret(brush, dp(caretMotion.x), dp(caretMotion.y), textSize, densityPx, style, alpha)
                val delay = caretMotion.nextDelay(time, typingUntil, breathe)
                if (delay != Long.MAX_VALUE) nextInkFrame(if (delay == 0L) 0L else time + delay)
            } else caretMotion.reset()
        } else caretMotion.reset()
        replies.draw(canvas, lines, time)
        marker?.let { m ->
            val t = ((time - m.at) / wakeDuration(style.speed)).coerceIn(0f, 1f)
            val p = m.index.coerceIn(0, length())
            val baseline = lines.getLineBaseline(lines.getLineForOffset(p)).toFloat()
            val screenTop = scrollY - totalPaddingTop
            if (!motion || t >= 1f || baseline + lineHeight < screenTop || baseline - textSize > screenTop + height) {
                marker = null
            } else {
                val start = lines.getPrimaryHorizontal(p)
                landing.set(dp(2f), baseline + lineHeight)
                replies.wakeTarget(p, landing)
                val eased = wakeCurve.getInterpolation(t)
                val a = (eased / .34f).coerceIn(0f, 1f)
                val b = ((eased - .34f) / .35f).coerceIn(0f, 1f)
                val c = ((eased - .69f) / .31f).coerceIn(0f, 1f)
                val x = start - dp(2f) * (a - b) + (landing.x - start - textSize * .46f) * (.73f * b + .27f * c)
                val y = baseline + (landing.y - baseline) * (.24f * b + .76f * c)
                brush.typeface = Typeface.SANS_SERIF
                brush.textSize = textSize
                brush.color = style.accent.opacity(.95f + .03f * a - .03f * b - .83f * c)
                val layer = canvas.save()
                canvas.scale(1f - .89f * a - .025f * b, 1f, x + brush.measureText("@") * .5f, y)
                canvas.drawText("@", x, y, brush)
                canvas.restoreToCount(layer)
                nextInkFrame()
            }
        }
        canvas.restoreToCount(saved)
        scheduleInk()
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (started && !style.motionSample) replies.hover(event)
        return super.onHoverEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (style.motionSample) return false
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
        if (!style.motionSample && !busy) info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_TOOLS, "打开工具箱"))
        replies.accessible()?.let { reply ->
            val label = replies.visibleLabel().orEmpty()
            val primary = when {
                reply.waiting -> "伙伴正在听"
                reply.streaming && label.isEmpty() -> "停止回答"
                else -> "查看回答 $label"
            }
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_REPLY, primary))
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_MENU, if (reply.waiting) "结束静听" else "操作这条回答"))
            if (replies.hasChoices) info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_NEXT_CHOICE, "选择下一句"))
            if (reply.canReplace() && replies.candidateBounds() != null) info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_REPLACE, "替换原句"))
            else if (!reply.waiting && !reply.streaming && replies.candidateBounds() != null) {
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_ACCEPT, "采纳候选"))
            }
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
        when (action) {
            ACTION_WAKE -> { command("唤醒"); return true }
            ACTION_TOOLS -> {
                if (busy || style.motionSample) return false
                openToolbox()
                return true
            }
            ACTION_NEXT_CHOICE -> return !busy && replies.hasChoices && replies.cycleChoice()
            ACTION_ACCEPT -> {
                if (busy || replies.candidateBounds() == null) return false
                val reply = replies.accessible()?.takeUnless { it.canReplace() } ?: return false
                replyListener(reply, ReplyGesture.ACCEPT)
                return true
            }
            ACTION_REPLACE -> {
                if (busy || replies.candidateBounds() == null) return false
                val reply = replies.accessible()?.takeIf { it.canReplace() } ?: return false
                replyListener(reply, ReplyGesture.REPLACE)
                return true
            }
            ACTION_REPLY, ACTION_MENU -> {
                if (busy) return false
                val reply = replies.accessible() ?: return false
                replyListener(reply, when {
                    action == ACTION_MENU && reply.waiting -> ReplyGesture.QUIET_END
                    action == ACTION_MENU -> ReplyGesture.MENU
                    reply.streaming && !reply.waiting && reply.paperPhrase().isNullOrEmpty() -> ReplyGesture.STOP
                    else -> ReplyGesture.OPEN
                })
                return true
            }
        }
        return super.performAccessibilityAction(action, arguments)
    }

    internal fun release() {
        if (!started) return
        stopObserving()
        pauseInk()
        started = false
        markup.dispose()
        replies.dispose()
        editListener = {}
        selectionListener = { _, _ -> }
        askListener = { _, _, _ -> }
        replyListener = { _, _ -> }
        toolListener = null
        activityListener = {}
        hardwareTools = {}
        openToolbox = {}
        setPrompt(false)
        deferredDiscard = null
        resumeAt = null
        initialPromptBase = null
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
        const val ACTION_ACCEPT = ACTION_BASE + 104
        const val ACTION_TOOLS = ACTION_BASE + 105
        const val ACTION_NEXT_CHOICE = ACTION_BASE + 106
    }
}
