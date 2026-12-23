package com.sudopydev.glassreader

/**
 * DESIGN TOKENS — the single source of truth (v1.4.1).
 *
 * Every color is defined ONCE here (Palette per theme + Tokens
 * constants); every spacing / radius / type / icon / size / motion
 * value comes from Tokens. Screens and components reference tokens
 * only — no raw hex, no magic dp/sp/ms elsewhere. Enforced by grep
 * tests in tests/TestMain.kt (raw hex allowed only in this file).
 *
 * Palette values are EXACT sampled hex (qa/sample_palette.py,
 * qa/palette-sampled.md — region medians, no eyeballing):
 * bg #1E1E1E (grey dark) / #000000 (black dark), card #2C2C2E,
 * hairline #38383A, secondary #96959A, toggles #5C5C5E/#3F3F41 off,
 * #9A999E/#000000 on. Light mirrors the same greys.
 */
object Tokens {
    // Fixed colors (theme-independent)
    const val transparent = 0x00000000
    const val white = 0xFFFFFFFF.toInt()
    const val black = 0xFF000000.toInt()
    const val pageWhite = 0xFFFFFFFF.toInt() // PDF page paper
    const val pageNote = 0xFF606065.toInt() // message on paper; 6:1, also inverted
    // Search hits on PDF paper: see-through over white and inverted pages
    const val mark = 0x66FFC400
    const val markCurrent = 0x80FF8A00.toInt()
    const val markLine = 0xFFD35400.toInt()
    // Appearance Grey-option color wheel (reference icon)
    val wheel = intArrayOf(
        0xFF7D3C98.toInt(), 0xFFC0392B.toInt(), 0xFFD35400.toInt(),
        0xFFB7950B.toInt(), 0xFF229954.toInt(), 0xFF2471A3.toInt())

    /** Spacing scale (dp). */
    object Space {
        const val hairline = 1f
        const val micro = 3f
        const val fine = 5f
        const val xxs = 2f
        const val xs = 4f
        const val sm = 6f
        const val md = 8f
        const val lg = 10f
        const val xl = 12f
        const val xxl = 14f
        const val xxxl = 16f
        const val huge = 18f
        const val page = 20f
        const val section = 24f
        const val block = 28f
        const val gap = 30f
        const val hero = 40f
    }

    /** Corner radii (dp). */
    object Radius {
        const val tile = 10f
        const val chip = 14f
        const val toggle = 16f
        const val tab = 18f
        const val card = 20f
        const val panel = 22f
        const val menu = 32f // large rounded menu card (user example)
        const val sheet = 24f
        const val segmentedCell = 24f
        const val pill = 28f
        const val dialog = 28f
    }

    /** Type sizes (sp). */
    object Type {
        const val caption = 12.5f
        const val small = 13f
        const val smallPlus = 13.5f
        const val bodySmall = 14.5f
        const val pageLabel = 14f
        const val body = 15f
        const val bodyPlus = 15.5f
        const val label = 16f
        const val labelPlus = 16.5f
        const val title = 17f
        const val titlePlus = 17.5f
        const val dialogTitle = 19f
        const val headline = 20f
        const val display = 22f
        const val docH1 = 25f
        const val docH2 = 21f
        const val docH3 = 18.5f
    }

    /** Icon sizes (dp). */
    object Icon {
        const val small = 20f
        const val menu = 21f
        const val top = 22f
        const val pill = 24f
        const val chevron = 26f
        const val fileRow = 28f // one icon per recent row, no tile behind it
        const val option = 38f
        const val hero = 40f
    }

    /** Component sizes (dp). */
    object Size {
        const val touchMin = 48
        const val topCircle = 48
        const val markerWidth = 14f // pointed tag under the text cursor
        const val markerHeight = 20f
        const val pillHeight = 56
        const val menuRow = 60 // generous menu rows, no dividers
        const val pillItem = 48 // M3 minimum target
        const val saveCircle = 48 // filled icon button, M3 target
        const val pillBottomMargin = 12
        const val pillContentGap = 8
        const val readingMax = 720
        const val tile = 40f
        const val optionCardHeight = 100f
        const val languageRowMin = 64f
        const val toggleWidth = 52f
        const val toggleHeight = 30f
        const val dialogMaxWidth = 380f
        const val menuMaxWidth = 280
        const val menuMinWidth = 200
        const val spinner = 36f
        const val topInsetExtra = 68f
        const val rowIndent = 56f // row pad + file icon + gap (hairline to text)
        const val segmentedOffset = 64f
        const val findOffset = 44f
        const val sheetTabMinWidth = 84f
        const val cellMaxWidth = 260f
        const val cellMinWidth = 56f
        const val sheetHeadHeight = 28f // column letters
        const val dialogPadTop = 30f
        const val scrollThumbWidth = 28f // drawn; the touch area is touchMin
        const val scrollThumbHeight = 44f
        const val pillPadH = 26f
    }

    object Elevation {
        const val menu = 12f
        const val dialog = 16f
    }

    object Alpha {
        const val disabled = 0.32f
    }

    /**
     * Standard motion (Material): durations 180-320ms, enter
     * decelerate cubic-bezier(0.2,0,0,1), exit accelerate
     * cubic-bezier(0.3,0,1,1), press spring overshoot.
     * Subpages/menus/dialogs open sliding up + fade + subtle scale,
     * close sliding down; screens slide/fade, back reverses.
     * Animator duration scale 0 (reduced motion) disables transforms.
     */
    object Motion {
        const val screenMs = 300L
        const val subpageMs = 320L
        const val menuMs = 220L
        const val dialogMs = 260L
        const val exitMs = 240L
        const val segmentedMs = 250L
        const val pressInMs = 110L
        const val pressOutMs = 320L
        const val swipeReturnMs = 180L
        const val swipeRemoveDp = 110f
        const val swipeFadeDp = 220f
        const val zoomMs = 260L
        const val scrollMs = 320
        const val thumbLingerMs = 1400L
        const val settleMs = 140L // still this long: sharpen what is shown
        const val spinnerDelayMs = 300L // faster loads show no spinner
        const val slideUpDp = 28f
        const val slideDownDp = 36f
        const val screenSlideDp = 32f
        const val menuSlideDp = 20f
        const val dialogSlideDp = 24f
        const val enterScale = 0.98f
        const val menuScale = 0.92f
        const val dialogScale = 0.94f
        const val pressScale = 0.035f
        const val pressOvershoot = 2.2f
        // Cubic-bezier control points (x1,y1,x2,y2)
        val enterEasing = floatArrayOf(0.2f, 0f, 0f, 1f)
        val exitEasing = floatArrayOf(0.3f, 0f, 1f, 1f)
    }
}

/**
 * Clean monochrome palette, matched to the user's reference:
 * true black / true white, one grey for body text, white pill primary.
 */
class Palette(val dark: Boolean, val blackBg: Boolean = false) {
    // v1.4.0 grey language, sampled programmatically from the user's
    // reference image: bg #1E1E1E, card/button #2C2C2E, hairline
    // #38383A, secondary text #96959A, toggle off #5C5C5E/#3F3F41,
    // toggle on #9A999E/#000000. Light mode mirrors the same greys.
    // v1.4.1 dark style: "grey" = sampled #1E1E1E bg (default),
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
    // Overlays / material (v1.4.1 tokens: defined once, used everywhere)
    val scrimMenu = 0x33000000
    val scrimDialog = 0x66000000
    val onDanger = 0xFFFFFFFF.toInt()
    val shadow = if (dark) 0x40000000 else 0x14000000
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
