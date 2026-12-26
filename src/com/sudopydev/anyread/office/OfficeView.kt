package com.sudopydev.anyread

import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

fun MainActivity.showOffice(uri: Uri, name: String, result: Detect.Result, bytes: ByteArray) {
    val gen = openGeneration
    setScreen("loading", loadingView(name),
        makeTopBar(name, "${result.kind.label} · ${Strings["readOnly"]}", { cancelOpen(gen) }, emptyList()),
        null)
    onBackAction = { cancelOpen(gen); true }
    io.execute {
        try {
            val doc = Office.parse(bytes, result.kind) { gen != openGeneration }
            ui.post {
                if (gen == openGeneration && !destroyed) {
                    buildOfficeScreen(uri, name, result, doc)
                    addRecent(uri, name, result.kind)
                    openFallbacks = emptyList()
                }
            }
        } catch (e: InterruptedException) {
            // Superseded open: no UI update.
        } catch (e: OutOfMemoryError) {
            ui.post { failOpen(gen, Strings["tooLarge"], Strings["tooLargeBody"]) }
        } catch (e: StackOverflowError) {
            ui.post { failOpen(gen, Strings["tooLarge"], Strings["tooLargeBody"]) }
        } catch (e: Exception) {
            ui.post {
                failOpen(gen, Strings["unsupported"],
                    Strings["unsupportedBody"] + "\n\n" + (e.message ?: ""))
            }
        }
    }
}

/** What the office screen shows: flowing text or sheets. */
internal interface OfficeBody {
    val view: View
    fun setZoom(zoom: Float)
    /** Where a zoom still under way will end. */
    val zoomGoal: Float? get() = null
    /** Texts to search, off the UI thread. */
    fun texts(): Sequence<List<String>>
    fun mark(query: String)
    fun showHit(hit: OfficeLogic.Hit)
    fun save(state: Bundle)
    fun stop() {}
}

/** Note shown above the content (legacy format, left-out rows). */
internal fun MainActivity.officeNote(text: String, icon: String = "lock"): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(Tokens.Space.sm), 0, dp(Tokens.Space.lg))
        addView(IconView(context, icon, pal.text2),
            LinearLayout.LayoutParams(dp(Tokens.Space.huge), dp(Tokens.Space.huge)).apply { marginEnd = dp(Tokens.Space.lg) })
        addView(tv(text, Tokens.Type.smallPlus, pal.text2).apply { setLineSpacing(dpF(Tokens.Space.xs), 1f) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
