package com.sudopydev.glassreader

import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout

/** Screens one level below Settings. */
private val SUBPAGES = setOf("appearance", "language", "encoding",
    "whatsNew", "helpCenter", "legal")

fun MainActivity.motionEnabled(): Boolean {
    val now = System.currentTimeMillis()
    if (now - motionCacheAt < 2000) return motionCache
    motionCacheAt = now
    motionCache = try {
        Settings.Global.getFloat(contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    } catch (e: Exception) { true }
    return motionCache
}

/** Content that takes another's place in the same spot. */
fun MainActivity.fadeIn(view: View) {
    view.animate().cancel()
    if (!motionEnabled()) { view.alpha = 1f; return }
    view.alpha = 0f
    view.animate().alpha(1f).setDuration(Tokens.Motion.menuMs)
        .setInterpolator(enterInterpolator()).start()
}

fun MainActivity.enterInterpolator() = PathInterpolator(
    Tokens.Motion.enterEasing[0], Tokens.Motion.enterEasing[1],
    Tokens.Motion.enterEasing[2], Tokens.Motion.enterEasing[3])

fun MainActivity.exitInterpolator() = PathInterpolator(
    Tokens.Motion.exitEasing[0], Tokens.Motion.exitEasing[1],
    Tokens.Motion.exitEasing[2], Tokens.Motion.exitEasing[3])

fun MainActivity.screenDepth(screen: String): Int = when (screen) {
    "home" -> 0
    in SUBPAGES -> 2
    else -> 1 // settings, editor, pdf, office, loading
}

fun MainActivity.setScreen(screen: String, view: View, top: View?, bottom: GlassBar?,
              bottomGravity: Int = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL) {
    // Leaving a screen: run its teardown, kill any overlay orphan
    // (its view is about to be removed), invalidate async work.
    if (screen != currentScreen || screenTeardown != null) {
        try { screenTeardown?.invoke() } catch (e: Exception) { }
    }
    screenTeardown = null
    leaveGuard = null
    stateProvider = null
    saveAsHandler = null
    // Overlays live above the content host, so remove them explicitly.
    overlayView?.let { root.removeView(it) }
    overlayView = null
    contentHost.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    contentHost.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
    activeOverlayDismiss = null
    queuedDialog = null
    screenGeneration++
    val prev = currentScreen
    val animate = motionEnabled() && !suppressNextTransition && !firstScreen &&
        prev.isNotEmpty() && prev != screen
    suppressNextTransition = false
    firstScreen = false
    val forward = screenDepth(screen) > screenDepth(prev)
    val back = screenDepth(screen) < screenDepth(prev)
    val subpage = screen in SUBPAGES
    // Capture outgoing views for the close/back slide-down overlay.
    val oldChildren = ArrayList<View>()
    if (animate && back) {
        for (i in 0 until contentHost.childCount) oldChildren.add(contentHost.getChildAt(i))
    }
    currentScreen = screen
    breadcrumb(screen, "show " + screen, "")
    topBar = top; bottomBar = bottom
    contentHost.removeAllViews()
    contentHost.addView(view, matchParent())
    top?.let {
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Sizing.TOP_CIRCLE_DP.toFloat()))
        lp.setMargins(0, dp(Tokens.Space.md), 0, 0)
        contentHost.addView(it, lp)
    }
    bottom?.let {
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, bottomGravity)
        lp.setMargins(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), dp(Sizing.PILL_BOTTOM_MARGIN_DP.toFloat()))
        contentHost.addView(it, lp)
    }

    if (!animate) return
    val incoming = listOfNotNull(view, top, bottom)
    if (back && oldChildren.isNotEmpty()) {
        // Close: outgoing screen slides down + fades over the new one.
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(pal.bg)
            isClickable = true; isFocusable = false
        }
        for (child in oldChildren) {
            val lp = child.layoutParams
            (child.parent as? ViewGroup)?.removeView(child)
            overlay.addView(child, lp)
        }
        contentHost.addView(overlay, matchParent())
        overlay.animate()
            .translationY(dpF(Tokens.Motion.slideDownDp)).alpha(0f)
            .setDuration(Tokens.Motion.exitMs)
            .setInterpolator(exitInterpolator())
            .withEndAction { contentHost.removeView(overlay) }
            .start()
        // New screen settles in quietly underneath (no layout jump:
        // transforms only, layout is already final).
        for (v in incoming) {
            v.alpha = 0.6f
            v.animate().alpha(1f).setDuration(Tokens.Motion.exitMs)
                .setInterpolator(enterInterpolator()).start()
        }
    } else {
        // Open/forward: slide up for subpages, slide from the end
        // side for other screens (mirrored in RTL), fade + scale.
        val dx = if (subpage) 0f else
            dpF(Tokens.Motion.screenSlideDp) * if (Strings.hebrew) -1f else 1f
        val dy = if (subpage) dpF(Tokens.Motion.slideUpDp) else 0f
        val dur = if (subpage) Tokens.Motion.subpageMs else Tokens.Motion.screenMs
        for (v in incoming) {
            v.alpha = 0f; v.translationX = dx; v.translationY = dy
            v.scaleX = Tokens.Motion.enterScale; v.scaleY = Tokens.Motion.enterScale
            v.animate().alpha(1f).translationX(0f).translationY(0f)
                .scaleX(1f).scaleY(1f)
                .setDuration(dur).setInterpolator(enterInterpolator())
                .start()
        }
    }
    // Alpha safeguard (v1.9.0, PDF screenshot: top bar invisible):
    // if the enter animation is interrupted (pause, rapid screen
    // change, animator hiccup) alpha can stick below 1 forever.
    // Force final state once the animation should be done.
    val settleMs = Tokens.Motion.screenMs + Tokens.Motion.exitMs
    contentHost.postDelayed({
        for (v in incoming) {
            if (v.isAttachedToWindow && v.alpha < 1f) {
                v.animate().cancel()
                v.alpha = 1f; v.translationX = 0f; v.translationY = 0f
                v.scaleX = 1f; v.scaleY = 1f
            }
        }
    }, settleMs)
}
