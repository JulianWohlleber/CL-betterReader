package com.julianwohlleber.betterreader.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** An engraved panel label: small, uppercase, widely tracked. */
@Composable
fun PanelLabel(text: String, color: Color? = null) {
    val t = theme()
    BasicText(
        text = text.uppercase(),
        style = RamsType.panel.copy(color = color ?: t.label),
        maxLines = 1,
    )
}

/**
 * A hairline rule. Rams separates with a line, not a box — never a border,
 * never a shadow.
 */
fun Modifier.hairline(t: RamsTheme, top: Boolean): Modifier = drawBehind {
    val thickness = 0.5.dp.toPx()
    drawRect(
        color = t.hairline,
        topLeft = Offset(0f, if (top) 0f else size.height - thickness),
        size = Size(size.width, thickness),
    )
}

/**
 * A control that owns its whole box.
 *
 * A tap handler on a bare text label owns only its glyphs: a tap a few points
 * above, below or past the last letter falls through and nothing happens. This
 * is why the chapter browser "did not always open" on iOS. There is also no
 * ripple — a Braun front panel does not light up when you touch it.
 */
@Composable
fun Modifier.tappable(onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return clickable(
        interactionSource = interaction,
        indication = null,
        onClick = onClick,
    )
}

/**
 * The mark that says a heading opens something.
 *
 * A downward triangle, small and in the signal colour, because it is the only
 * thing on the page asking to be pressed.
 */
@Composable
fun DisclosureMark() {
    val t = theme()
    Canvas(Modifier.size(10.dp, 6.dp)) {
        val path = Path().apply {
            moveTo(0f, 0f)
            lineTo(size.width, 0f)
            lineTo(size.width / 2, size.height)
            close()
        }
        drawPath(path, t.accent)
    }
}

/** Play, pause, or a ring while there is nothing to hear yet. */
@Composable
fun TransportMark(isPlaying: Boolean, isWaiting: Boolean, tint: Color) {
    if (isWaiting) {
        val spin = rememberInfiniteTransition(label = "wait")
        val angle by spin.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = LinearEasing),
            ),
            label = "angle",
        )
        Canvas(Modifier.size(18.dp)) {
            drawArc(
                color = tint,
                startAngle = angle,
                sweepAngle = 90f,
                useCenter = false,
                style = Stroke(width = 2.dp.toPx()),
            )
        }
        return
    }

    Canvas(Modifier.size(18.dp)) {
        if (isPlaying) {
            val barWidth = size.width * 0.28f
            drawRect(tint, Offset(size.width * 0.1f, 0f), Size(barWidth, size.height))
            drawRect(tint, Offset(size.width * 0.62f, 0f), Size(barWidth, size.height))
        } else {
            val path = Path().apply {
                moveTo(size.width * 0.15f, 0f)
                lineTo(size.width * 0.95f, size.height / 2)
                lineTo(size.width * 0.15f, size.height)
                close()
            }
            drawPath(path, tint)
        }
    }
}

/** A row that reads as a pressed key on a Braun panel. */
@Composable
fun PanelRow(
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val t = theme()
    Box(
        Modifier
            .background(if (selected) t.mark else Color.Transparent)
            .hairline(t, top = false)
            .tappable(onClick),
    ) {
        content()
    }
}
