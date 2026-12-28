package com.julianwohlleber.betterreader.eink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.julianwohlleber.betterreader.eink.R

// MARK: - Electronic paper
//
// This is not the phone reader's design language with the colour taken out. The
// phone page carries four strengths at once — body grey, the sentence coming
// next in a mid-tone, the sentence being read in full ink, and a translucent
// orange band over the words being spoken. Three of those four are grey values,
// and the owner's instruction for this device is black and white with no
// grey-scale at all. So the page here has exactly **two** tones and says
// everything else with **stroke weight, rule length and inversion**.
//
// (The owner's own e-ink app, proAction, does allow one grey — #666 for
// secondary text. It is deliberately not taken here: his instruction for this
// build was black and white only, and a reading page is mostly text, where a
// grey body on a 213 ppi panel is exactly the thing that reads as washed out.)
//
// Everything that follows from the panel rather than from taste:
//
//  * **No animation.** Every frame is a panel refresh. No crossfade, no
//    AnimatedVisibility, no ripple, no overscroll glow, no scroll inertia.
//  * **No hairlines.** A 1 dp rule at this density is a grey row of pixels
//    after dithering. Rules are 2 dp or 3 dp.
//  * **Large, explicit targets.** 48 dp minimum, and no swipe anywhere.

/** Two tones. There is no third. */
@Immutable
data class Paper(val paper: Color, val ink: Color) {
    /** Reversed, for an inverted block. */
    val flipped: Paper get() = Paper(paper = ink, ink = paper)
}

val PaperWhite = Paper(paper = Color.White, ink = Color.Black)
val PaperBlack = Paper(paper = Color.Black, ink = Color.White)

val LocalPaper = staticCompositionLocalOf { PaperWhite }

@Composable
fun paper(): Paper = LocalPaper.current

/**
 * IBM Plex, as in the owner's other e-ink app.
 *
 * Chosen over the platform grotesque for one reason that is about the panel:
 * Plex has unusually even stroke weights, and a face with thick-thin contrast
 * loses its thin strokes to dithering at 213 ppi. Regular and SemiBold only —
 * the page needs one text weight and one emphasis weight, and a light cut would
 * be the first thing to smear.
 */
val PlexSans = FontFamily(
    Font(R.font.plex_sans_regular, FontWeight.Normal),
    Font(R.font.plex_sans_semibold, FontWeight.SemiBold),
)

/** For articles only, as in proAction's reports. The books keep the sans. */
val PlexSerif = FontFamily(
    Font(R.font.plex_serif_regular, FontWeight.Normal),
    Font(R.font.plex_serif_semibold, FontWeight.SemiBold),
)

/** Numbers that must not shift as they change: positions, counters, RTF. */
val PlexMono = FontFamily(Font(R.font.plex_mono_regular, FontWeight.Normal))

object PaperType {

    /**
     * The running text.
     *
     * Line height is 1.5 rather than the phone's 1.46: the marker here is a
     * whole line's worth of inversion or a rule under the line, and both want
     * the line to own a little more vertical room than the glyphs need.
     */
    fun body(size: Float) = TextStyle(
        fontFamily = PlexSans,
        fontSize = size.sp,
        lineHeight = (size * 1.5f).sp,
        textAlign = TextAlign.Start,
    )

    fun title(size: Float = 20f) = TextStyle(
        fontFamily = PlexSans,
        fontSize = size.sp,
        lineHeight = (size * 1.3f).sp,
        fontWeight = FontWeight.SemiBold,
    )

    val label = TextStyle(fontFamily = PlexSans, fontSize = 15f.sp, lineHeight = 20.sp)

    val mono = TextStyle(fontFamily = PlexMono, fontSize = 13f.sp, lineHeight = 18.sp)

    val button = TextStyle(
        fontFamily = PlexSans,
        fontSize = 17f.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
    )
}

/** Spacing. Coarser than the phone's 8 dp, because the targets are bigger. */
object Measure {
    val unit = 8.dp
    fun x(n: Float): Dp = unit * n

    /** Side margin of the reading page. */
    val margin = 18.dp

    /** The narrowest rule that still reads as solid black on this panel. */
    val rule = 2.dp
    val ruleStrong = 3.dp

    /** Minimum tap target. */
    val target = 48.dp

    /**
     * Width of the page-turn zone down each side of the reading page.
     *
     * It was the side margin, 18 dp, which on this panel is 24 px — five per
     * cent of the width, and missed with a thumb every time. It now overlaps
     * the outer end of each line of type: a tap there turns the page instead
     * of sending the voice to that sentence. That is the right way round. A
     * page turn is the commonest thing anyone does in a book, and nobody aims
     * at the last two characters of a line to pick a sentence.
     */
    val edge = 44.dp

    /** Height of the reading page's one line of controls, at its foot. */
    val foot = target + unit
}

/**
 * Nothing moves by itself.
 *
 * `performFling` returning the velocity it was handed means "not consumed", and
 * the list therefore stops dead when the finger lifts. Inertia on electronic
 * paper is a sequence of partial refreshes the reader did not ask for.
 */
object NoFling : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float) = initialVelocity
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun PaperTheme(inverted: Boolean, content: @Composable () -> Unit) {
    val tones = if (inverted) PaperBlack else PaperWhite
    CompositionLocalProvider(
        LocalPaper provides tones,
        // No glow and no stretch at the end of a list.
        LocalOverscrollConfiguration provides null,
        LocalTextSelectionColors provides
            TextSelectionColors(handleColor = tones.ink, backgroundColor = tones.ink),
        content = content,
    )
}

/** Clickable with no ripple, no highlight, no animation. */
@Composable
fun Modifier.tap(enabled: Boolean = true, label: String? = null, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return this
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .clickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
        )
}

/**
 * A control with a border, not a fill.
 *
 * Disabled is said with a thinner border and no text weight rather than with a
 * grey, because there is no grey. [filled] inverts it: black box, white label.
 */
@Composable
fun PaperButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    onClick: () -> Unit,
) {
    val p = paper()
    Box(
        modifier
            .defaultMinSize(minWidth = 64.dp, minHeight = Measure.target)
            .background(if (filled && enabled) p.ink else p.paper)
            .border(if (enabled) Measure.ruleStrong else 1.dp, p.ink)
            .tap(enabled, text, onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text,
            style = PaperType.button.copy(
                color = if (filled && enabled) p.paper else p.ink,
                fontWeight = if (enabled) FontWeight.SemiBold else FontWeight.Normal,
            ),
        )
    }
}

/**
 * The handful of glyphs the reader needs, drawn rather than imported.
 *
 * Carbon's icons are 2 px strokes on a 32 grid, which is the right idea here,
 * but importing them as vector drawables would hand the stroke width to the
 * renderer. Drawing them means the weight is stated in dp and can be made
 * heavier for this panel without redrawing an asset — and the whole set is six
 * shapes, so there is nothing to gain from a library.
 */
enum class Glyph { PLAY, PAUSE, PREVIOUS, NEXT, OPEN, CONTENTS, SETTINGS, BACK, FLASH, MENU, VOICE, HIDE, REMOVE }

@Composable
fun PaperGlyph(glyph: Glyph, tint: Color, size: Dp = 26.dp, behind: Color = paper().paper) {
    Canvas(Modifier.size(size)) {
        val w = size.toPx()
        val s = w * 0.11f            // stroke weight, ~3 px at 26 dp
        val cap = StrokeCap.Butt     // square ends: a round cap loses pixels
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
            color = tint,
            start = Offset(x1 * w, y1 * w),
            end = Offset(x2 * w, y2 * w),
            strokeWidth = s,
            cap = cap,
        )
        when (glyph) {
            Glyph.PLAY -> drawPath(
                androidx.compose.ui.graphics.Path().apply {
                    moveTo(0.22f * w, 0.12f * w)
                    lineTo(0.88f * w, 0.50f * w)
                    lineTo(0.22f * w, 0.88f * w)
                    close()
                },
                tint,
            )
            Glyph.PAUSE -> {
                drawRect(tint, Offset(0.22f * w, 0.13f * w), Size(0.17f * w, 0.74f * w))
                drawRect(tint, Offset(0.61f * w, 0.13f * w), Size(0.17f * w, 0.74f * w))
            }
            // A page turn, not a seek: a bar at the edge the page moves towards.
            Glyph.PREVIOUS -> {
                line(0.74f, 0.16f, 0.38f, 0.50f); line(0.38f, 0.50f, 0.74f, 0.84f)
                drawRect(tint, Offset(0.16f * w, 0.13f * w), Size(s, 0.74f * w))
            }
            Glyph.NEXT -> {
                line(0.26f, 0.16f, 0.62f, 0.50f); line(0.62f, 0.50f, 0.26f, 0.84f)
                drawRect(tint, Offset(0.80f * w, 0.13f * w), Size(s, 0.74f * w))
            }
            // The same chevron without the edge bar: "opens something", not
            // "turns a page".
            Glyph.OPEN -> {
                line(0.34f, 0.16f, 0.70f, 0.50f); line(0.70f, 0.50f, 0.34f, 0.84f)
            }
            Glyph.CONTENTS -> for (i in 0..2) {
                val y = 0.24f + i * 0.26f
                drawRect(tint, Offset(0.14f * w, y * w - s / 2), Size(0.10f * w, s))
                drawRect(tint, Offset(0.32f * w, y * w - s / 2), Size(0.54f * w, s))
            }
            // Three sliders, Carbon's own idea of "settings".
            Glyph.SETTINGS -> {
                for ((i, x) in listOf(0.30f, 0.52f, 0.74f).withIndex()) {
                    drawRect(tint, Offset(0.14f * w, x * w - s / 2), Size(0.72f * w, s))
                    val knob = listOf(0.68f, 0.32f, 0.54f)[i]
                    drawRect(
                        tint,
                        Offset(knob * w - s, x * w - 0.11f * w),
                        Size(s * 2, 0.22f * w),
                    )
                }
            }
            // Three equal bars. Carbon's overflow menu, and deliberately not
            // the CONTENTS glyph: that one has bullets, because it is a list of
            // chapters, and these two sit a thumb's width apart.
            Glyph.MENU -> for (i in 0..2) {
                val y = 0.24f + i * 0.26f
                drawRect(tint, Offset(0.14f * w, y * w - s / 2), Size(0.72f * w, s))
            }
            // Fold the line away: a chevron pointing at the top edge, with
            // the edge drawn, so it reads as "up and out of sight" rather
            // than as one of the page-turn chevrons lying on its side.
            Glyph.HIDE -> {
                drawRect(tint, Offset(0.14f * w, 0.18f * w), Size(0.72f * w, s))
                line(0.22f, 0.76f, 0.50f, 0.46f); line(0.50f, 0.46f, 0.78f, 0.76f)
            }
            // Back to where the voice is: an arrow turning back on itself.
            Glyph.VOICE -> {
                drawRect(tint, Offset(0.22f * w, 0.30f * w), Size(0.56f * w, s))
                drawRect(tint, Offset(0.78f * w - s, 0.30f * w), Size(s, 0.32f * w))
                line(0.38f, 0.16f, 0.22f, 0.32f); line(0.22f, 0.32f, 0.38f, 0.48f)
                drawRect(tint, Offset(0.22f * w, 0.62f * w), Size(0.56f * w, s))
            }
            Glyph.REMOVE -> {
                line(0.20f, 0.20f, 0.80f, 0.80f); line(0.80f, 0.20f, 0.20f, 0.80f)
            }
            Glyph.BACK -> {
                line(0.52f, 0.18f, 0.18f, 0.50f); line(0.18f, 0.50f, 0.52f, 0.82f)
                drawRect(tint, Offset(0.18f * w, 0.50f * w - s / 2), Size(0.66f * w, s))
            }
            // A filled square with a gap: the whole panel, cleared.
            Glyph.FLASH -> {
                drawRect(tint, Offset(0.14f * w, 0.14f * w), Size(0.72f * w, 0.72f * w))
                drawRect(behind, Offset(0.36f * w, 0.36f * w), Size(0.28f * w, 0.28f * w))
            }
        }
    }
}

/**
 * A glyph that is a tap target and nothing else: no border, no fill.
 *
 * The reading page has one line for all of its controls, and a bordered button
 * inside a 48 dp line leaves the glyph no room. Without a border the target is
 * invisible, which is why it is given the full height of the line — the thumb
 * finds it by the glyph, and misses land on the glyph's own padding.
 */
@Composable
fun PaperGlyphTap(
    glyph: Glyph,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 22.dp,
    onClick: () -> Unit,
) {
    val p = paper()
    Box(
        modifier
            .defaultMinSize(minWidth = Measure.target, minHeight = Measure.target)
            .fillMaxHeight()
            .tap(enabled, label, onClick),
        contentAlignment = Alignment.Center,
    ) {
        PaperGlyph(glyph, tint = p.ink, size = size)
    }
}

/**
 * The rule under the status line, carrying how far into the chapter the page is.
 *
 * It is the same boundary the page always had, drawn in two weights rather
 * than two colours: solid through the part already read, a hairline through
 * the rest. There is no second element to refresh — the line was there anyway,
 * and it only changes when the page does, which is a full redraw regardless.
 */
@Composable
fun ProgressRule(fraction: Float) {
    val p = paper()
    Box(Modifier.fillMaxWidth().height(Measure.ruleStrong)) {
        // The remainder, thin but never absent: the page still needs its edge.
        Box(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(1.dp)
                .background(p.ink),
        )
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(Measure.ruleStrong)
                .background(p.ink),
        )
    }
}

/** A square control holding one [Glyph]. */
@Composable
fun PaperGlyphButton(
    glyph: Glyph,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    onClick: () -> Unit,
) {
    val p = paper()
    Box(
        modifier
            .defaultMinSize(minWidth = Measure.target, minHeight = Measure.target)
            .background(if (filled && enabled) p.ink else p.paper)
            .border(if (enabled) Measure.ruleStrong else 1.dp, p.ink)
            .tap(enabled, label, onClick),
        contentAlignment = Alignment.Center,
    ) {
        val reversed = filled && enabled
        PaperGlyph(
            glyph,
            tint = if (reversed) p.paper else p.ink,
            behind = if (reversed) p.ink else p.paper,
        )
    }
}

/** A full-width rule. */
@Composable
fun Rule(strong: Boolean = false, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(if (strong) Measure.ruleStrong else Measure.rule)
            .background(paper().ink)
    )
}

/** A small all-caps label, the only tracked type in the app. */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier) {
    BasicText(
        text.uppercase(),
        style = PaperType.mono.copy(color = paper().ink, letterSpacing = 1.2.sp),
        modifier = modifier,
    )
}
