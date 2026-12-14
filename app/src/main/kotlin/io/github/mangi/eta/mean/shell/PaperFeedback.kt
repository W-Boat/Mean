package io.github.mangi.eta.mean.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Shared pointer, keyboard and switch feedback, scoped to the active control. */
internal data class PaperPress(val ink: Color, val motion: Boolean, val haptic: Boolean = true) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource, this)
}

private class PressNode(private val source: InteractionSource, private val style: PaperPress) :
    Modifier.Node(), DrawModifierNode {
    private val amount = Animatable(0f)
    private val alphaPaint by lazy(LazyThreadSafetyMode.NONE) { Paint() }
    private var focused by mutableStateOf(false)
    private var hovered by mutableStateOf(false)
    override fun onAttach() {
        coroutineScope.launch {
            amount.snapTo(0f)
            focused = false
            hovered = false
            val active = mutableSetOf<Interaction>()
            source.interactions.collectLatest { event ->
                when (event) {
                    is PressInteraction.Press, is FocusInteraction.Focus, is HoverInteraction.Enter -> active.add(event)
                    is PressInteraction.Release -> active.remove(event.press)
                    is PressInteraction.Cancel -> active.remove(event.press)
                    is FocusInteraction.Unfocus -> active.remove(event.focus)
                    is HoverInteraction.Exit -> active.remove(event.enter)
                }
                focused = active.any { it is FocusInteraction.Focus }
                hovered = active.any { it is HoverInteraction.Enter }
                val target = if (active.any { it is PressInteraction.Press }) 1f else 0f
                if (!style.motion || event is PressInteraction.Cancel) amount.snapTo(target)
                else {
                    // A quick tap may produce down and up on the very same frame.
                    if (event is PressInteraction.Release && amount.value < .58f) amount.snapTo(.58f)
                    amount.animateTo(target, tween(if (target > 0f) PaperRhythm.press else PaperRhythm.release))
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val value = amount.value
        if (value == 0f) drawContent()
        else if (size.height <= 160.dp.toPx()) {
            alphaPaint.alpha = 1f - .35f * value
            drawContext.canvas.saveLayer(Rect(Offset.Zero, size), alphaPaint)
            try { drawContent() } finally { drawContext.canvas.restore() }
        } else {
            // Avoid allocating a full-size offscreen layer for large selectable surfaces.
            drawContent()
            drawRect(style.ink, alpha = .07f * value)
        }
        if (hovered) drawRoundRect(style.ink, cornerRadius = CornerRadius(10.dp.toPx()), alpha = .06f)
        if (focused) {
            val inset = 1.dp.toPx()
            drawRoundRect(style.ink, Offset(inset, inset),
                Size((size.width - 2 * inset).coerceAtLeast(0f), (size.height - 2 * inset).coerceAtLeast(0f)),
                cornerRadius = CornerRadius(9.dp.toPx()), style = Stroke(2 * inset))
        }
    }
}

@Composable
internal fun PaperNotice(desk: Desk, message: Undo, motion: Boolean, modifier: Modifier = Modifier) {
    val ink = Ink.current
    val accessible = LocalAccessibilityManager.current
    val timeout = if (message.button == null) 3300L else 6000L
    val appear = remember(message) { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(message, desk.failure, motion) {
        if (motion) appear.animateTo(1f, tween(155)) else appear.snapTo(1f)
        if (!desk.failure) {
            delay(accessible?.calculateRecommendedTimeoutMillis(timeout, containsText = true,
                containsControls = message.button != null) ?: timeout)
            if (motion) appear.animateTo(0f, tween(125))
            if (desk.message === message) desk.message = null
        }
    }
    Row(modifier.widthIn(max = 480.dp).padding(horizontal = 13.dp).graphicsLayer {
        alpha = appear.value
        translationY = (1f - appear.value) * 6.dp.toPx()
    }.clip(RoundedCornerShape(20.dp)).background(ink.ink)
        .semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 18.dp, end = if (message.button == null) 18.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Label(message.title, Modifier.weight(1f, fill = false).padding(vertical = 10.dp), size = 14, color = ink.paper)
        if (message.button != null) {
            Spacer(Modifier.width(2.dp))
            CompositionLocalProvider(androidx.compose.foundation.LocalIndication provides PaperPress(ink.paper, motion)) {
                Box(Modifier.widthIn(min = 56.dp, max = 122.dp).heightIn(min = 48.dp)
                    .clickable(role = Role.Button) {
                        if (desk.message === message) { desk.message = null; message.action() }
                    }.padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    Label(message.button, size = 14, strong = true, color = ink.paper)
                }
            }
        }
    }
}
