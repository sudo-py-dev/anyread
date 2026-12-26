package com.sudopydev.anyread

/**
 * DESIGN TOKENS: the single source of truth.
 *
 * Every color is defined ONCE here (Palette per theme + Tokens
 * constants); every spacing / radius / type / icon / size / motion
 * value comes from Tokens. Screens and components reference tokens
 * only: no raw hex, no magic dp/sp/ms elsewhere. Enforced by grep
 * tests in tests/TestMain.kt (raw hex allowed only in this file).
 *
 * Palette values are EXACT sampled hex (qa/sample_palette.py,
 * qa/palette-sampled.md: region medians, no eyeballing):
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
        const val homeAction = 30f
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
        const val thumbLingerMs = 1400L
        const val settleMs = 140L // still this long: sharpen what is shown
        const val spinnerDelayMs = 300L // faster loads show no spinner
        const val recentsSearchDelayMs = 150L
        const val officeSearchDelayMs = 200L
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
