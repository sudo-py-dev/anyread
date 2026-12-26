package com.sudopydev.anyread

/**
 * Clean monochrome palette, matched to the user's reference:
 * true black / true white, one grey for body text, white pill primary.
 */
class Palette(val dark: Boolean, val blackBg: Boolean = false) {
    // Grey language, sampled programmatically from the user's
    // reference image: bg #1E1E1E, card/button #2C2C2E, hairline
    // #38383A, secondary text #96959A, toggle off #5C5C5E/#3F3F41,
    // toggle on #9A999E/#000000. Light mode mirrors the same greys.
    // Dark style: "grey" = sampled #1E1E1E bg (default),
    // "black" = true-black #000000 bg; cards/buttons stay sampled grey
    // in both so controls read the same on either background.
    val bg = when {
        dark && blackBg -> 0xFF000000.toInt()
        dark -> 0xFF1E1E1E.toInt()
        else -> 0xFFF5F5F7.toInt()
    }
    val surface = if (dark) 0xFF2C2C2E.toInt() else 0xFFE8E8EA.toInt() // circles, cards, panels
    val surfaceHi = if (dark) 0xFF343436.toInt() else 0xFFD8D8DC.toInt() // sampled edge grey (search/menu dominant)
    val text = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    val text2 = if (dark) 0xFF98989C.toInt() else 0xFF606065.toInt() // sampled secondary-text bucket (settings)
    // Text a user has to read (hints, line numbers, comments) keeps
    // 4.5:1 on every surface it sits on; the sampled #66656A reached
    // 2.4:1, so it is left for decorative glyphs only (ADR 0003).
    val text3 = text2
    val glyphDim = if (dark) 0xFF66656A.toInt() else 0xFFAEAEB2.toInt()
    val accent = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() // primary pill (home Open)
    val onAccent = if (dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    val selectedFill = if (dark) 0xFF4B4B4D.toInt() else 0xFFC7C7CC.toInt() // segmented/tabs grey // sampled stroke grey (search/menu)
    val toggleOffTrack = if (dark) 0xFF5C5C5E.toInt() else 0xFFAEAEB2.toInt()
    val toggleOffKnob = if (dark) 0xFF3F3F41.toInt() else 0xFFFFFFFF.toInt()
    val toggleOnTrack = if (dark) 0xFF9A999E.toInt() else 0xFF3A3A3C.toInt()
    val toggleOnKnob = if (dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    val gutter = text2
    val danger = if (dark) 0xFFFF6B70.toInt() else 0xFFB3262D.toInt() // red text
    val dangerFill = 0xFFD13438.toInt() // destructive button, white label
    val divider = if (dark) 0xFF343436.toInt() else 0xFFC6C6C8.toInt() // sampled hairline // sampled edge grey
    val selection = if (dark) 0xFF9A999E.toInt() else 0xFFC6C6C8.toInt() // sampled toggle-on grey
    val codeKeyword = if (dark) 0xFFA09FA4.toInt() else 0xFF3A3A3C.toInt() // sampled menu-icon grey
    val codeString = if (dark) 0xFF98989C.toInt() else 0xFF5F5F64.toInt() // sampled secondary grey
    val codeNumber = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() // sampled white/black
    val codeComment = if (dark) 0xFF8A8A8F.toInt() else 0xFF6E6E73.toInt()
    val codeKey = if (dark) 0xFF9A999E.toInt() else 0xFF48484A.toInt() // sampled toggle-on grey
    // Overlays / material (tokens: defined once, used everywhere)
    val scrimMenu = 0x33000000
    val scrimDialog = 0x66000000
    val onDanger = 0xFFFFFFFF.toInt()
    // M3 pressed/focused state layer (10% of on-surface)
    val stateLayer = if (dark) 0x1AFFFFFF else 0x1A000000
    // Search pill sampled from user screenshot: fill #2C2C2E (=surface),
    // stroke #4B4B4D.
    val searchStroke = if (dark) 0xFF4B4B4D.toInt() else 0xFFC6C6C8.toInt()
    val placeholder = text2
}

/** Pure sizing rules, unit-tested; values come from Tokens.Size. */
object Sizing {
    const val READING_MAX_DP = Tokens.Size.readingMax
    const val TOUCH_MIN_DP = Tokens.Size.touchMin
    const val TOP_CIRCLE_DP = Tokens.Size.topCircle
    const val PILL_HEIGHT_DP = Tokens.Size.pillHeight
    const val PILL_ITEM_DP = Tokens.Size.pillItem
    val PILL_ICON_DP = Tokens.Icon.pill.toInt()
    const val SAVE_CIRCLE_DP = Tokens.Size.saveCircle
    const val PILL_BOTTOM_MARGIN_DP = Tokens.Size.pillBottomMargin
    const val PILL_CONTENT_GAP_DP = Tokens.Size.pillContentGap

    /** Content bottom clearance so nothing renders under the pill. */
    fun contentBottomClearanceDp(navDp: Int): Int =
        navDp + PILL_BOTTOM_MARGIN_DP + PILL_HEIGHT_DP + PILL_CONTENT_GAP_DP

    /** Find pill bottom margin: above the bottom pill with a 10dp gap. */
    fun findBottomMarginDp(navDp: Int): Int =
        navDp + PILL_BOTTOM_MARGIN_DP + PILL_HEIGHT_DP + Tokens.Space.lg.toInt()

    /** Horizontal page margin for a given screen width in dp. */
    fun pageMarginDp(screenWidthDp: Int): Int = when {
        screenWidthDp < 360 -> Tokens.Space.xxxl.toInt()
        screenWidthDp < 600 -> Tokens.Space.section.toInt()
        else -> 32
    }

    /** Reading column width: full width minus margins, capped at 720dp. */
    fun readingWidthDp(screenWidthDp: Int): Int =
        minOf(READING_MAX_DP, maxOf(0, screenWidthDp - 2 * pageMarginDp(screenWidthDp)))

    /** Menu/dialog width: capped, always inset from screen edges. */
    fun panelWidthDp(screenWidthDp: Int, capDp: Int): Int =
        minOf(capDp, maxOf(0, screenWidthDp - 32))

    /** Editor horizontal padding: tighter than reading, never cramped. */
    fun editorPaddingDp(screenWidthDp: Int): Int = when {
        screenWidthDp < 360 -> Tokens.Space.xxl.toInt()
        screenWidthDp < 600 -> Tokens.Space.page.toInt()
        else -> Tokens.Space.block.toInt()
    }
}
