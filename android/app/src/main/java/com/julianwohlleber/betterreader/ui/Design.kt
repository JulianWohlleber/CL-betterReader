package com.julianwohlleber.betterreader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

// MARK: - Dieter Rams design language
//
// "Weniger, aber besser."
//
// Braun housings were warm off-white; the ET66 calculator was matte near-black.
// Both carry exactly one signal colour — orange — reserved for the thing that is
// happening right now. Everything else is a grotesque on a strict 8dp grid,
// separated by hairlines rather than boxes, shadows or gradients.
//
// In this app the orange marks one thing only: the words being spoken.
//
// Every value below is the value in `BetterReader/Design.swift`, not a new one, so
// the two platforms are the same object in two materials. The one substitution
// is the typeface: Helvetica Neue is not on Android and is not ours to bundle,
// so the platform grotesque stands in for it — Roboto, which is what
// `FontFamily.SansSerif` resolves to here.

/** The palette. Two housings, one signal colour. */
data class RamsTheme(val isDark: Boolean) {

    /** The housing itself. */
    val paper = if (isDark) Color(0xFF1B1B1B) else Color(0xFFF4F3F0)

    /** Recessed areas: the control strip, settings rows. */
    val surface = if (isDark) Color(0xFF242424) else Color(0xFFEAE7E1)

    /** Printed text. */
    val ink = if (isDark) Color(0xFFE9E6E0) else Color(0xFF1A1A1A)

    /** Text that is not being read right now. */
    val inkMuted = if (isDark) Color(0xFF737069) else Color(0xFF97938B)

    /**
     * The sentence that comes next: already leaning in, but not yet speaking.
     * Sits halfway between [inkMuted] and [ink], so the eye can find where it is
     * about to go without being pulled off the line being read. At #5C5952 it
     * was so close to ink that the sentence coming next looked like the one
     * being read, which defeats the point of having it.
     */
    val inkNext = if (isDark) Color(0xFF9A958C) else Color(0xFF7A766E)

    /** Engraved labels on a Braun front panel. */
    val label = if (isDark) Color(0xFF8A8780) else Color(0xFF7C7971)

    /** Hairline rules. Never a border, never a shadow. */
    val hairline = if (isDark) Color(0xFF343230) else Color(0xFFD6D3CC)

    /** The one signal colour. */
    val accent = if (isDark) Color(0xFFF2652A) else Color(0xFFDE4E0A)

    /**
     * The marker laid over the words being spoken: the accent at low strength, a
     * wash you read the ink straight through. At full strength it stops being a
     * marker and becomes a block of colour — the text has to be knocked out
     * white to survive it, and the page then reads as if something were selected
     * rather than being read aloud.
     */
    val marker = accent.copy(alpha = if (isDark) 0.34f else 0.25f)

    /** The faint tint behind the sentence currently being spoken. */
    val mark = if (isDark) Color(0xFF2B2825) else Color(0xFFE8E4DA)
}

val LocalRamsTheme: ProvidableCompositionLocal<RamsTheme> =
    staticCompositionLocalOf { RamsTheme(isDark = false) }

/** The 8dp grid. */
object Grid {
    val unit = 8.dp
    fun x(n: Float) = unit * n

    /** Reading measure: generous side margins, as in Vitsœ's printed matter. */
    val margin = 24.dp
}

/** Helvetica's stand-in: whatever grotesque the platform draws text in. */
object RamsType {

    private val family = FontFamily.SansSerif

    fun body(size: Float) = TextStyle(
        fontFamily = family,
        fontSize = size.sp,
        // The iOS build sets lineSpacing to 0.46 of the size on top of the
        // natural leading; expressed as a line height that is about 1.46.
        lineHeight = (size * 1.46f).sp,
        textAlign = TextAlign.Start,
    )

    fun medium(size: Float) = TextStyle(
        fontFamily = family,
        fontSize = size.sp,
        fontWeight = FontWeight.Medium,
    )

    fun bold(size: Float) = TextStyle(
        fontFamily = family,
        fontSize = size.sp,
        fontWeight = FontWeight.Bold,
    )

    /** An engraved panel label: small, uppercase, widely tracked. */
    val panel = TextStyle(
        fontFamily = family,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.14.em,
    )
}

@Composable
fun theme(): RamsTheme = LocalRamsTheme.current
