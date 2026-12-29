// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import android.view.HapticFeedbackConstants
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.get
import de.volcanoproject.encircle.R
import de.volcanoproject.encircle.actions.SystemActions
import de.volcanoproject.encircle.actions.WebBrowsers
import de.volcanoproject.encircle.analysis.CodeContent
import de.volcanoproject.encircle.analysis.DetectedCode
import de.volcanoproject.encircle.analysis.EntityFinder
import de.volcanoproject.encircle.analysis.EntityKind
import de.volcanoproject.encircle.analysis.EntityMatch
import de.volcanoproject.encircle.analysis.FediverseDirectory
import de.volcanoproject.encircle.analysis.FediverseHandle
import de.volcanoproject.encircle.analysis.LayoutBuilder
import de.volcanoproject.encircle.analysis.RawLine
import de.volcanoproject.encircle.analysis.ScanMerge
import de.volcanoproject.encircle.analysis.ScanSource
import de.volcanoproject.encircle.analysis.ScreenAnalyzer
import de.volcanoproject.encircle.analysis.TextEntity
import de.volcanoproject.encircle.analysis.TextLayout
import de.volcanoproject.encircle.analysis.TextSelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import android.os.SystemClock
import de.volcanoproject.encircle.Diagnostics
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

sealed interface Selection {
    data object None : Selection

    /** [adjusted] by a handle: the words were already selected before, so they do not fade in again. */
    class Words(val text: TextSelection, val adjusted: Boolean = false) : Selection

    class Code(val code: DetectedCode, val touch: Offset? = null) : Selection
}

enum class Handle { Start, End }

/** What a closer look added, revealed from [center] outwards. */
class Reveal(val words: Set<Int>, val entities: Set<Int>, val codes: Set<Int>, val center: Offset, val reach: Float)

class OverlayAction(
    val label: String,
    @param:DrawableRes val icon: Int,
    val primary: Boolean = false,
    val run: () -> Unit,
)

/**
 * State and interaction logic of one overlay session.
 * Pointer input arrives in view coordinates; everything else lives in screenshot pixels.
 */
@Stable
class OverlayController(context: Context, private val finish: () -> Unit) {
    var context by mutableStateOf(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var analysis: Job? = null
    private var timeout: Job? = null
    private var feedbackJob: Job? = null
    private var rescan: Job? = null
    private var pixels: Bitmap? = null
    private var rawLines: List<RawLine> = emptyList()

    private class ScannedArea(val area: Rect, val zoom: Float)
    private val scanned = ArrayList<ScannedArea>()

    var sessionId by mutableIntStateOf(0); private set
    var image by mutableStateOf<ImageBitmap?>(null); private set
    var screenshotMissing by mutableStateOf(false); private set
    var layout by mutableStateOf(TextLayout.EMPTY); private set
    var textReady by mutableStateOf(false); private set
    var codes by mutableStateOf<List<DetectedCode>>(emptyList()); private set
    /** Links, addresses, numbers found in the text; shown underlined and selected as one unit. */
    var entities by mutableStateOf<List<TextEntity>>(emptyList()); private set
    var codesReady by mutableStateOf(false); private set

    /** Null while there are only the results of the first scan. */
    var reveal by mutableStateOf<Reveal?>(null); private set
    var selection by mutableStateOf<Selection>(Selection.None); private set
    var feedback by mutableStateOf<String?>(null); private set
    var exiting by mutableStateOf(false); private set

    /** Finger trail of the current or last stroke, in screenshot pixels. */
    val trail = mutableStateListOf<Offset>()
    var strokeActive by mutableStateOf(false); private set

    // Mapping between view and screenshot coordinates at zoom 1, kept current by the UI.
    var baseOrigin by mutableStateOf(Offset.Zero)
    var baseScale by mutableFloatStateOf(1f)
    var density = 1f

    internal var viewport by mutableStateOf(Viewport()); private set

    /** Set when a pinch ends close to the original size or the overlay closes; the UI then animates [snapHome]. */
    var snapping by mutableStateOf(false); private set
    private var snapFrom = Viewport()

    /** A finger is drawing or moving a handle, so word indices must stay as they are. */
    private var dragging by mutableStateOf(false)
    private var selectionBeforeDrag: Selection = Selection.None

    val scale get() = baseScale * viewport.zoom
    val origin get() = baseOrigin + viewport.pan
    private val frame get() = image?.let { Size(it.width * baseScale, it.height * baseScale) } ?: Size.Zero
    var haptics: (Int) -> Unit = {}

    val analyzing get() = image != null && !(textReady && codesReady)

    private fun dp(v: Float) = v * density / scale
    fun toImage(p: Offset) = (p - origin) / scale
    fun toView(p: Offset) = p * scale + origin

    // ---------------------------------------------------------------- session lifecycle

    fun begin(showFlags: Int, screenshotExpected: Boolean) {
        sessionId++
        exiting = false
        scope.launch(Dispatchers.IO) { SystemActions.pruneShared(context) }
        Diagnostics.start(context, showFlags, screenshotExpected)
        if (!screenshotExpected) {
            screenshotMissing = image == null
            Diagnostics.put(context, Diagnostics.Key.Screenshot, Diagnostics.Event.ScreenshotNotRequested)
            return
        }
        timeout?.cancel()
        timeout = scope.launch {
            delay(2000)
            if (image == null) {
                screenshotMissing = true
                Diagnostics.put(context, Diagnostics.Key.Screenshot, Diagnostics.Event.ScreenshotNotArrived)
            }
        }
    }

    fun onScreenshot(bitmap: Bitmap?) {
        timeout?.cancel()
        if (bitmap == null) {
            screenshotMissing = true
            Diagnostics.put(context, Diagnostics.Key.Screenshot, Diagnostics.Event.ScreenshotEmpty)
            return
        }
        Diagnostics.put(
            context,
            Diagnostics.Key.Screenshot,
            Diagnostics.Event.ScreenshotReceived,
            "${bitmap.width}×${bitmap.height} ${bitmap.config}",
        )
        screenshotMissing = false
        clearAnalysis()
        image = bitmap.asImageBitmap()
        haptics(HapticFeedbackConstants.VIRTUAL_KEY)
        analysis = scope.launch {
            val soft = withContext(Dispatchers.Default) { ScreenAnalyzer.softwareCopy(bitmap) }
            pixels = soft
            val source = ScanSource(soft)
            launch {
                val t0 = SystemClock.elapsedRealtime()
                codes = try {
                    ScreenAnalyzer.scanCodes(source, context.resources).also {
                        val ms = SystemClock.elapsedRealtime() - t0
                        Diagnostics.put(context, Diagnostics.Key.Codes, Diagnostics.Event.CodesFound, it.size, ms)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "scan failed", e)
                    Diagnostics.putError(context, Diagnostics.Key.Codes, e)
                    emptyList()
                }
                codesReady = true
            }
            launch {
                val t0 = SystemClock.elapsedRealtime()
                try {
                    val result = withTimeoutOrNull(OCR_TIMEOUT_MS) { ScreenAnalyzer.recognizeText(source) }?.let { lines ->
                        val checked = attempt { ScreenAnalyzer.recheckAddresses(source, lines) } ?: lines
                        withContext(Dispatchers.Default) { readText(checked) }
                    }
                    val ms = SystemClock.elapsedRealtime() - t0
                    if (result == null) {
                        Diagnostics.put(context, Diagnostics.Key.TextRecognition, Diagnostics.Event.TimedOut, ms)
                    } else {
                        Diagnostics.put(context, Diagnostics.Key.TextRecognition, Diagnostics.Event.WordsFound, result.layout.words.size, ms)
                        show(result)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "ocr failed", e)
                    Diagnostics.putError(context, Diagnostics.Key.TextRecognition, e)
                }
                textReady = true
            }
        }
    }

    private class ReadText(val lines: List<RawLine>, val layout: TextLayout, val entities: List<TextEntity>)

    private fun readText(lines: List<RawLine>): ReadText {
        val built = LayoutBuilder.build(lines)
        return ReadText(lines, built, EntityFinder.find(built))
    }

    private fun show(text: ReadText) {
        rawLines = text.lines
        layout = text.layout
        entities = text.entities
    }

    private fun clearAnalysis() {
        analysis?.cancel(); rescan?.cancel()
        pixels = null
        rawLines = emptyList()
        scanned.clear()
        reveal = null
        viewport = Viewport(); snapping = false
        dragging = false; selectionBeforeDrag = Selection.None
        layout = TextLayout.EMPTY; textReady = false
        codes = emptyList(); codesReady = false
        entities = emptyList()
        selection = Selection.None
    }

    fun reset() {
        clearAnalysis()
        timeout?.cancel(); feedbackJob?.cancel()
        image = null
        screenshotMissing = false
        feedback = null
        trail.clear(); strokeActive = false
        exiting = false
    }

    fun dispose() {
        reset()
        scope.cancel()
    }

    /** Animated close, back at the original size first; the UI calls [finishNow] when the exit animation is done. */
    fun dismiss() {
        rescan?.cancel()
        if (!snapping && viewport != Viewport()) startSnap()
        exiting = true
    }

    fun finishNow() = finish()

    // ---------------------------------------------------------------- zoom

    fun onZoomStart() {
        if (exiting) return
        rescan?.cancel()
        snapping = false
    }

    fun onZoom(from: Offset, to: Offset, factor: Float) {
        if (exiting) return
        viewport = viewport.transform(from - baseOrigin, to - baseOrigin, factor, frame)
    }

    fun onZoomEnd() {
        if (exiting) return
        if (!viewport.isNearHome) {
            lookCloser()
        } else if (viewport != Viewport()) {
            startSnap()
            haptics(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    private fun startSnap() {
        snapFrom = viewport
        snapping = true
    }

    fun snapHome(t: Float) {
        if (!snapping) return
        viewport = Viewport.between(snapFrom, Viewport(), t)
        if (t >= 1f) {
            viewport = Viewport()
            snapping = false
        }
    }

    private fun lookCloser() {
        val zoom = viewport.zoom
        if (zoom < RESCAN_ZOOM) return
        val visible = viewport.visible(frame)
        val area = Rect(visible.topLeft / baseScale, visible.bottomRight / baseScale)
        val tolerance = area.minDimension * SCANNED_TOLERANCE
        if (scanned.any { it.zoom * SAME_ZOOM >= zoom && it.area.inflate(tolerance).run { contains(area.topLeft) && contains(area.bottomRight) } }) return
        rescan = scope.launch {
            delay(RESCAN_DELAY_MS)
            analysis?.join()
            val whole = pixels ?: return@launch
            val source = withContext(Dispatchers.Default) { ScreenAnalyzer.enlarge(whole, area) }
            val foundCodes = async { attempt { ScreenAnalyzer.scanCodes(source, context.resources) } }
            val foundLines = attempt { withTimeoutOrNull(OCR_TIMEOUT_MS) { ScreenAnalyzer.recognizeText(source) } }
            val newCodes = foundCodes.await()

            val oldLayout = layout
            val oldLines = rawLines
            val (text, fresh) = withContext(Dispatchers.Default) {
                val screen = Rect(0f, 0f, whole.width.toFloat(), whole.height.toFloat())
                val merged = readText(ScanMerge.text(oldLines, foundLines.orEmpty(), area, screen))
                merged to ScanMerge.freshWords(oldLayout, merged.layout)
            }
            snapshotFlow { dragging }.first { !it }
            // Only now, so that an area whose results were dropped by a new pinch is scanned again.
            if (foundLines != null && newCodes != null) scanned += ScannedArea(area, zoom)
            publish(text, fresh, ScanMerge.codes(codes, newCodes.orEmpty()), area)
        }
    }

    private fun publish(text: ReadText, fresh: Set<Int>, allCodes: List<DetectedCode>, area: Rect) {
        val freshCodes = allCodes.drop(codes.size).mapTo(HashSet()) { it.id }
        if (fresh.isEmpty() && freshCodes.isEmpty()) return
        if (fresh.isNotEmpty()) {
            (selection as? Selection.Words)?.let { s ->
                selection = ScanMerge.carryOver(s.text, layout, text.layout, fresh)?.let(Selection::Words) ?: Selection.None
            }
            show(text)
        }
        if (freshCodes.isNotEmpty()) codes = allCodes
        val freshEntities = entities.indices.filterTo(HashSet()) { n -> entities[n].words.any { it in fresh } }
        reveal = Reveal(fresh, freshEntities, freshCodes, area.center, (area.bottomRight - area.center).getDistance())
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "rescan failed", e)
        null
    }

    // ---------------------------------------------------------------- gestures

    private fun beginDrag() {
        selectionBeforeDrag = selection
        dragging = true
    }

    /** A second finger turned the stroke or handle drag into a pinch. */
    fun cancelDrag() {
        if (!dragging) return
        strokeActive = false
        handleDrag = null
        selection = selectionBeforeDrag
        dragging = false
    }

    fun onTap(view: Offset) {
        val p = toImage(view)
        codeAt(p)?.let { selectCode(it, p); return }
        val w = layout.wordAt(p, dp(10f))
        if (w == null) {
            dismissSelection()
            return
        }
        val cur = (selection as? Selection.Words)?.text
        // A link, address or number is one unit, like a single word.
        val unit = entityAt(w)?.let { it.first..it.last } ?: w..w
        // Tapping inside the current selection grows it: word, sentence, paragraph, then back to the word.
        val next = if (cur != null && w in cur && cur.isRange && cur.isWhole) {
            val now = cur.first..cur.last
            val sentence = layout.sentenceRange(unit.first).first..layout.sentenceRange(unit.last).last
            val block = layout.blockRange(w)
            when {
                now == unit && sentence != unit -> sentence
                (now == unit || now == sentence) && block != now -> block
                else -> unit
            }
        } else {
            unit
        }
        selectRange(next, if (unit.first != unit.last && next == unit) confirm() else HapticFeedbackConstants.CLOCK_TICK)
    }

    fun onLongPress(view: Offset) {
        val p = toImage(view)
        codeAt(p)?.let { selectCode(it, p); return }
        val w = layout.wordAt(p, dp(14f)) ?: return
        selectRange(layout.blockRange(w), HapticFeedbackConstants.LONG_PRESS)
    }

    private var strokeAnchor: Int? = null

    fun onStrokeStart(view: Offset) {
        beginDrag()
        val p = toImage(view)
        trail.clear()
        trail.add(p)
        strokeActive = true
        strokeAnchor = layout.wordAt(p, dp(6f))
        lastStrokePoint = view
        tickDistance = 0f
        haptics(gestureStart())
    }

    fun onStrokeMove(view: Offset) {
        val p = toImage(view)
        trail.add(p)
        strokeTexture(view)
        // Starting on a word means "highlight": follow the finger live, like a text marker.
        val anchor = strokeAnchor ?: return
        val end = layout.nearestWord(p, dp(40f)) ?: return
        val range = min(anchor, end)..max(anchor, end)
        if ((selection as? Selection.Words)?.text?.matches(range) != true) {
            selectRange(range, HapticFeedbackConstants.TEXT_HANDLE_MOVE)
        }
    }

    fun onStrokeEnd() {
        strokeActive = false
        selectAlongTrail()
        dragging = false
    }

    private fun selectAlongTrail() {
        val pts = trail.toList()
        if (pts.size < 2) return
        val shape = StrokeShape(pts, density / scale)
        if (shape.isLasso) {
            lassoSelect(pts)
            return
        }
        val s = pts.first()
        val e = pts.last()
        // A diagonal swipe across most of one paragraph selects the whole paragraph.
        layout.blockContaining(s, e, dp(28f))?.let { b ->
            if (b.lastLine > b.firstLine && abs(e.x - s.x) >= 0.6f * b.box.width && abs(e.y - s.y) >= 0.5f * b.box.height) {
                selectRange(b.first..b.last, gestureEnd())
                return
            }
        }
        var lo = Int.MAX_VALUE
        var hi = Int.MIN_VALUE
        fun take(i: Int?) { if (i != null) { lo = min(lo, i); hi = max(hi, i) } }
        take(strokeAnchor)
        if (strokeAnchor != null) take(layout.nearestWord(e, dp(40f)))
        wordsAlong(pts, dp(8f)).forEach { take(it) }
        if (lo <= hi) {
            selectRange(lo..hi, gestureEnd())
        } else if (strokeAnchor == null) {
            // Swiping over a code highlights it as well.
            codes.firstOrNull { c -> pts.any { c.bounds.inflate(dp(8f)).contains(it) } }?.let { selectCode(it) }
        }
    }

    private fun lassoSelect(poly: List<Offset>) {
        val words = layout.words.filter { pointInPolygon(it.box.center, poly) }.map { it.index }
        val codesInside = codes.filter { pointInPolygon(it.center, poly) }
        when {
            codesInside.size == 1 && words.size < 4 -> selectCode(codesInside.first())
            words.isNotEmpty() -> {
                selection = Selection.Words(TextSelection(words.toIntArray()))
                haptics(gestureEnd())
            }
            codesInside.isNotEmpty() -> selectCode(codesInside.first())
            else -> dismissSelection()
        }
    }

    /** Clears the selection after a gesture that hit nothing, with a tick when there was one. */
    private fun dismissSelection() {
        if (selection == Selection.None) return
        selection = Selection.None
        haptics(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun wordsAlong(pts: List<Offset>, tolerance: Float): List<Int> {
        val samples = resample(pts, dp(4f))
        val minX = samples.minOf { it.x } - tolerance
        val maxX = samples.maxOf { it.x } + tolerance
        val minY = samples.minOf { it.y } - tolerance
        val maxY = samples.maxOf { it.y } + tolerance
        return layout.words.filter { w ->
            val b = w.box
            if (b.right < minX || b.left > maxX || b.bottom < minY || b.top > maxY) return@filter false
            val r = b.inflate(tolerance)
            samples.any { r.contains(it) }
        }.map { it.index }
    }

    // ---------------------------------------------------------------- selection handles

    /** Handle circle centres in view coordinates. */
    fun handleCenters(): Pair<Offset, Offset>? {
        val sel = (selection as? Selection.Words)?.text ?: return null
        val a = layout.words.getOrNull(sel.first) ?: return null
        val b = layout.words.getOrNull(sel.last) ?: return null
        val r = 9f * density
        val start = toView(Offset(layout.startX(sel), a.box.bottom)) + Offset(-r, r)
        val end = toView(Offset(layout.endX(sel), b.box.bottom)) + Offset(r, r)
        return start to end
    }

    fun handleAt(view: Offset): Handle? {
        val (s, e) = handleCenters() ?: return null
        val ds = (view - s).getDistance()
        val de = (view - e).getDistance()
        val reach = 30f * density
        return when {
            ds > reach && de > reach -> null
            ds <= de -> Handle.Start
            else -> Handle.End
        }
    }

    /** [grab] leads from the finger to the edge being moved, so that the edge does not jump when it is picked up. */
    private class HandleDrag(val handle: Handle, val from: TextSelection, val grab: Offset)
    private var handleDrag: HandleDrag? = null

    fun onHandleDragStart(handle: Handle, view: Offset) {
        val sel = (selection as? Selection.Words)?.text ?: return
        beginDrag()
        val edge = when (handle) {
            Handle.Start -> Offset(layout.startX(sel), layout.words[sel.first].box.center.y)
            Handle.End -> Offset(layout.endX(sel), layout.words[sel.last].box.center.y)
        }
        handleDrag = HandleDrag(handle, sel, toView(edge) - view)
        haptics(gestureStart())
    }

    fun onHandleDrag(view: Offset) {
        val drag = handleDrag ?: return
        val p = layout.nearestPosition(toImage(view + drag.grab), dp(80f)) ?: return
        val next = when (drag.handle) {
            Handle.Start -> layout.moveStart(drag.from, p)
            Handle.End -> layout.moveEnd(drag.from, p)
        }
        if ((selection as? Selection.Words)?.text?.sameAs(next) == true) return
        selection = Selection.Words(next, adjusted = true)
        tick(HapticFeedbackConstants.TEXT_HANDLE_MOVE)
    }

    fun onHandleDragEnd() {
        handleDrag = null
        dragging = false
    }

    // ---------------------------------------------------------------- selection helpers

    fun entityAt(word: Int): TextEntity? = entities.firstOrNull { word in it }

    /** The entity the current selection consists of exactly, if any. */
    fun selectedEntity(): TextEntity? {
        val s = (selection as? Selection.Words)?.text ?: return null
        return entities.firstOrNull { s.matches(it.first..it.last) }
    }

    fun selectEntity(e: TextEntity) = selectRange(e.first..e.last, confirm())

    /**
     * Whether the screen right around [outline] (screenshot pixels) is light, sampled on a ring [margin] dp
     * outside its corners; null while the screenshot's pixels are not ready yet.
     */
    fun isOnLight(outline: List<Offset>, margin: Float): Boolean? {
        val bmp = pixels ?: return null
        val ring = expandPolygon(outline, margin * density / baseScale)
        val samples = 32
        var light = 0f
        for (k in 0 until samples) {
            val f = k * ring.size / samples.toFloat()
            val a = ring[f.toInt() % ring.size]
            val b = ring[(f.toInt() + 1) % ring.size]
            val p = a + (b - a) * (f - f.toInt())
            val argb = bmp[p.x.roundToInt().coerceIn(0, bmp.width - 1), p.y.roundToInt().coerceIn(0, bmp.height - 1)]
            light += (0.2126f * ((argb shr 16) and 255) + 0.7152f * ((argb shr 8) and 255) + 0.0722f * (argb and 255)) / 255f
        }
        return light / samples > 0.5f
    }

    private fun codeAt(p: Offset): DetectedCode? =
        codes.filter { c -> pointInPolygon(p, expandPolygon(c.corners, dp(12f))) }.minByOrNull { it.bounds.width * it.bounds.height }

    // ---------------------------------------------------------------- stroke texture

    private var lastStrokePoint: Offset? = null
    private var tickDistance = 0f
    private var lastTickAt = 0L

    /**
     * A fine tick every few millimetres of the finger's path, so drawing feels like a pen on paper.
     * Rate-limited for fast strokes, and skipped right after a selection tick so they never double up.
     */
    private fun strokeTexture(view: Offset) {
        val last = lastStrokePoint
        lastStrokePoint = view
        if (last == null) return
        tickDistance += (view - last).getDistance()
        if (tickDistance < STROKE_TICK_DP * density) return
        tickDistance = 0f
        val now = SystemClock.uptimeMillis()
        if (now - lastTickAt < MIN_TICK_INTERVAL_MS) return
        lastTickAt = now
        haptics(strokeTick())
    }

    private fun selectRange(r: IntRange, haptic: Int = HapticFeedbackConstants.CLOCK_TICK) {
        if (r.isEmpty()) return
        selection = Selection.Words(TextSelection(r))
        tick(haptic)
    }

    private fun tick(haptic: Int) {
        haptics(haptic)
        lastTickAt = SystemClock.uptimeMillis()
    }

    fun selectCode(c: DetectedCode, touch: Offset? = null) {
        selection = Selection.Code(c, touch)
        haptics(confirm())
    }

    fun selectAllText() {
        if (!layout.isEmpty) selectRange(0..layout.words.lastIndex, confirm())
    }

    fun clearSelection() {
        selection = Selection.None
    }

    fun selectedText(): String? = when (val s = selection) {
        is Selection.Words -> layout.textOf(s.text)
        is Selection.Code -> s.code.raw
        else -> null
    }

    // ---------------------------------------------------------------- actions

    fun actions(): List<OverlayAction> = when (val s = selection) {
        Selection.None -> idleActions()
        is Selection.Words -> textActions(layout.textOf(s.text), allSelected = s.text.matches(layout.words.indices))
        is Selection.Code -> codeActions(s.code)
    }

    /** Offered once the whole screen has been read, so the buttons appear together instead of one by one. */
    private fun idleActions(): List<OverlayAction> = if (analyzing) emptyList() else buildList {
        if (codes.size == 1) {
            val c = codes.first()
            add(OverlayAction(str(R.string.action_show_code, c.formatName), R.drawable.ic_qr, primary = true) { selectCode(c) })
        }
        if (!layout.isEmpty) add(OverlayAction(str(R.string.action_all_text), R.drawable.ic_select_all, primary = isEmpty()) { selectAllText() })
        if (image != null) add(OverlayAction(str(R.string.action_share_screenshot), R.drawable.ic_image) { shareScreenshot() })
    }

    private fun textActions(text: String, allSelected: Boolean): List<OverlayAction> = buildList {
        val matches = EntityFinder.findIn(text)
        // The selection is the entity itself, ignoring punctuation around it.
        val exact = matches.singleOrNull()?.takeIf { text.length - (it.end - it.start) <= 3 }
        if (exact != null) {
            addAll(entityActions(exact, primary = true))
            if (exact.kind != EntityKind.Iban && text.trim() != exact.value) {
                add(OverlayAction(str(R.string.action_copy), R.drawable.ic_copy) { copy(text) })
            }
            add(OverlayAction(str(R.string.action_share), R.drawable.ic_share) { launchExternal { SystemActions.shareText(context, exact.value) } })
            return@buildList
        }
        // Any other text: searching comes first, then copying and the first link or address inside.
        add(OverlayAction(str(R.string.action_web_search), R.drawable.ic_search, primary = true) { launchExternal { WebBrowsers.search(context, text) } })
        add(OverlayAction(str(R.string.action_copy), R.drawable.ic_copy) { copy(text) })
        (matches.firstOrNull { it.kind == EntityKind.Link } ?: matches.firstOrNull())?.let { add(entityActions(it, primary = false).first()) }
        add(OverlayAction(str(R.string.action_share), R.drawable.ic_share) { launchExternal { SystemActions.shareText(context, text) } })
        if (!allSelected) add(OverlayAction(str(R.string.action_select_all), R.drawable.ic_select_all) { selectAllText() })
    }

    private fun entityActions(m: EntityMatch, primary: Boolean): List<OverlayAction> = when (m.kind) {
        EntityKind.Link -> listOf(
            OverlayAction(str(R.string.action_open_link), R.drawable.ic_open, primary) { launchExternal { SystemActions.openUri(context, m.value) } },
            OverlayAction(str(R.string.action_copy_link), R.drawable.ic_link) { copy(m.value) },
        )
        EntityKind.Email -> listOf(
            OverlayAction(str(R.string.action_write_email), R.drawable.ic_mail, primary) { launchExternal { SystemActions.email(context, m.value) } },
            OverlayAction(str(R.string.action_copy_address), R.drawable.ic_copy) { copy(m.value) },
        )
        EntityKind.Fediverse -> fediverseActions(m.value, primary)
        EntityKind.Phone -> listOf(
            OverlayAction(str(R.string.action_call), R.drawable.ic_call, primary) { launchExternal { SystemActions.dial(context, m.value) } },
            OverlayAction(str(R.string.action_sms), R.drawable.ic_sms) { launchExternal { SystemActions.sms(context, m.value, null) } },
            OverlayAction(str(R.string.action_copy_number), R.drawable.ic_copy) { copy(m.value) },
        )
        EntityKind.Iban -> listOf(
            OverlayAction(str(R.string.action_copy_iban), R.drawable.ic_copy, primary) { copy(m.value) },
        )
    }

    private fun fediverseActions(value: String, primary: Boolean): List<OverlayAction> = buildList {
        val handle = FediverseHandle.parse(value)
        if (handle != null) {
            val directory = FediverseDirectory.get(context)
            val software = directory.softwareOf(handle.instance)
            val url = handle.url(software)
            val clients = software?.let(directory::clientsFor).orEmpty()
            val apps = SystemActions.fediverseApps(context, url, clients, preferMastodon = software?.family == "mastodon")
            apps.take(MAX_FEDIVERSE_APPS).forEachIndexed { i, app ->
                add(OverlayAction(str(R.string.action_open_in, app.label), R.drawable.ic_open, primary && i == 0) {
                    launchExternal { SystemActions.launch(context, app.intent) || SystemActions.openUri(context, url) }
                })
            }
            add(OverlayAction(str(R.string.action_open_link), R.drawable.ic_link, primary && apps.isEmpty()) {
                launchExternal { SystemActions.openUri(context, url) }
            })
            if (!handle.isCommunity) {
                SystemActions.mentionApps(context, value, url, clients).take(MAX_FEDIVERSE_APPS - minOf(apps.size, MAX_FEDIVERSE_APPS)).forEach { app ->
                    add(OverlayAction(str(R.string.action_mention_in, app.label), R.drawable.ic_edit) {
                        launchExternal { SystemActions.launch(context, app.intent) }
                    })
                }
            }
            if (software == null) {
                add(OverlayAction(str(R.string.action_add_instance), R.drawable.ic_add) {
                    launchExternal { SystemActions.openUri(context, ADD_INSTANCE_URL + handle.instance) }
                })
            }
        }
        add(OverlayAction(str(R.string.action_copy_address), R.drawable.ic_copy) { copy(value) })
    }

    private fun codeActions(c: DetectedCode): List<OverlayAction> = buildList {
        when (val k = c.content) {
            is CodeContent.Link -> {
                add(OverlayAction(str(R.string.action_open), R.drawable.ic_open, true) { launchExternal { SystemActions.openUri(context, k.url) } })
                add(OverlayAction(str(R.string.action_copy_link), R.drawable.ic_copy) { copy(k.url) })
            }
            is CodeContent.Wifi -> {
                if (Build.VERSION.SDK_INT >= 30) {
                    add(OverlayAction(str(R.string.action_connect), R.drawable.ic_wifi, true) {
                        launchExternal {
                            SystemActions.connectWifi(context, k) || run {
                                k.password?.let { SystemActions.copyText(context, it, str(R.string.clip_wifi_password), sensitive = true) }
                                SystemActions.openWifiSettings(context)
                            }
                        }
                    })
                }
                k.password?.let { pw ->
                    add(OverlayAction(str(R.string.action_copy_password), R.drawable.ic_key, isEmpty()) { copy(pw, sensitive = true) })
                }
                add(OverlayAction(str(R.string.action_copy_network), R.drawable.ic_copy) { copy(k.ssid) })
            }
            is CodeContent.Contact -> {
                add(OverlayAction(str(R.string.action_save_contact), R.drawable.ic_person_add, true) { launchExternal { SystemActions.addContact(context, k.vcard) } })
                add(OverlayAction(str(R.string.action_copy), R.drawable.ic_copy) { copy(c.raw) })
            }
            is CodeContent.Email -> {
                add(OverlayAction(str(R.string.action_write_email), R.drawable.ic_mail, true) { launchExternal { SystemActions.email(context, k.to, k.subject, k.body) } })
                add(OverlayAction(str(R.string.action_copy_address), R.drawable.ic_copy) { copy(k.to) })
            }
            is CodeContent.Phone -> {
                add(OverlayAction(str(R.string.action_call), R.drawable.ic_call, true) { launchExternal { SystemActions.dial(context, k.number) } })
                add(OverlayAction(str(R.string.action_copy_number), R.drawable.ic_copy) { copy(k.number) })
            }
            is CodeContent.Sms -> {
                add(OverlayAction(str(R.string.action_write_sms), R.drawable.ic_sms, true) { launchExternal { SystemActions.sms(context, k.number, k.body) } })
                add(OverlayAction(str(R.string.action_copy), R.drawable.ic_copy) { copy(c.raw) })
            }
            is CodeContent.Geo -> {
                add(OverlayAction(str(R.string.action_open_maps), R.drawable.ic_place, true) { launchExternal { SystemActions.openUri(context, k.uri) } })
                add(OverlayAction(str(R.string.action_copy), R.drawable.ic_copy) { copy(c.raw) })
            }
            is CodeContent.Event -> {
                add(OverlayAction(str(R.string.action_add_calendar), R.drawable.ic_event, true) { launchExternal { SystemActions.addEvent(context, k) } })
                add(OverlayAction(str(R.string.action_copy), R.drawable.ic_copy) { copy(c.raw) })
            }
            is CodeContent.OtherUri -> {
                add(OverlayAction(str(R.string.action_open), R.drawable.ic_open, true) { launchExternal { SystemActions.openUri(context, k.uri) } })
                add(OverlayAction(str(R.string.action_copy), R.drawable.ic_copy) { copy(c.raw) })
            }
            is CodeContent.Product -> add(OverlayAction(str(R.string.action_copy_number), R.drawable.ic_copy, true) { copy(k.code) })
            is CodeContent.Text -> {
                EntityFinder.findIn(k.text).firstOrNull()?.let { addAll(entityActions(it, primary = true)) }
                add(OverlayAction(str(R.string.action_copy), R.drawable.ic_copy, isEmpty()) { copy(k.text) })
            }
        }
        add(OverlayAction(str(R.string.action_share), R.drawable.ic_share) { launchExternal { SystemActions.shareText(context, c.raw) } })
    }

    private fun copy(text: String, sensitive: Boolean = false) {
        SystemActions.copyText(context, text, sensitive = sensitive)
        showFeedback(str(R.string.feedback_copied))
        haptics(confirm())
    }

    /** Starts something in another app, then closes the overlay right away. */
    private fun launchExternal(block: () -> Boolean) {
        if (block()) finish() else showFeedback(str(R.string.feedback_no_app))
    }

    private fun shareScreenshot() = scope.launch {
        val uri = withContext(Dispatchers.IO) { pixels?.let { SystemActions.saveImage(context, it) } }
        if (uri != null) launchExternal { SystemActions.shareImage(context, uri) } else showFeedback(str(R.string.feedback_image_unavailable))
    }

    private fun showFeedback(msg: String) {
        feedback = msg
        feedbackJob?.cancel()
        feedbackJob = scope.launch {
            delay(1800)
            feedback = null
        }
    }

    private fun str(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun confirm() = if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
    private fun strokeTick() =
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.TEXT_HANDLE_MOVE

    private fun gestureStart() = if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.CLOCK_TICK
    private fun gestureEnd() = if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CLOCK_TICK

    companion object {
        private const val TAG = "Overlay"
        private const val OCR_TIMEOUT_MS = 6000L
        private const val MAX_FEDIVERSE_APPS = 3

        /** The issue form in .github/ISSUE_TEMPLATE, filled in with the instance that follows. */
        private const val ADD_INSTANCE_URL =
            "https://github.com/Maxi2555/encircle/issues/new?template=fediverse_instance.yml&instance="

        /** Below this zoom, enlarging shows the engines nothing the first scan did not. */
        private const val RESCAN_ZOOM = 1.3f

        /** Zooming in several steps scans once. */
        private const val RESCAN_DELAY_MS = 250L

        private const val SAME_ZOOM = 1.2f
        private const val SCANNED_TOLERANCE = 0.05f

        /** Finger travel between two texture ticks while drawing. */
        private const val STROKE_TICK_DP = 12f

        /** Fast strokes still tick at most this often. */
        private const val MIN_TICK_INTERVAL_MS = 25L
    }
}
