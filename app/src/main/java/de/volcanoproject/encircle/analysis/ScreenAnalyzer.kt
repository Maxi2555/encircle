// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.analysis

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.google.android.gms.tasks.Task
import de.volcanoproject.encircle.R
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import zxingcpp.BarcodeReader
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import android.graphics.Rect as AndroidRect

/** An image to scan: the screenshot, or a part of it at [offset] enlarged by [factor]. */
class ScanSource(val bitmap: Bitmap, private val offset: Offset = Offset.Zero, private val factor: Float = 1f) {
    fun toScreenshot(p: Offset) = p / factor + offset
}

/**
 * On-device screen understanding: ML Kit for text, zxing-cpp for every barcode symbology.
 * Both engines are created once per process and kept warm.
 */
object ScreenAnalyzer {
    private const val TAG = "ScreenAnalyzer"

    // Each recheck costs time before any text shows up, so a screen full of garbled text must not add up.
    private const val MAX_RECHECKS = 4
    private const val RECHECK_TIMEOUT_MS = 1000L
    private const val RECHECK_FACTOR = 3f

    private val textRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    private val barcodeReader by lazy {
        BarcodeReader(
            BarcodeReader.Options().apply {
                // An empty format set means "all formats".
                formats = emptySet()
                tryHarder = true
                tryRotate = true
                tryInvert = true
                tryDownscale = true
                maxNumberOfSymbols = 32
            },
        )
    }
    private val barcodeLock = Mutex()

    private val productFormats = setOf(
        BarcodeReader.Format.EAN_13, BarcodeReader.Format.EAN_8, BarcodeReader.Format.UPC_A,
        BarcodeReader.Format.UPC_E, BarcodeReader.Format.ISBN, BarcodeReader.Format.EAN_UPC,
    )
    private val matrixFormats = setOf(
        BarcodeReader.Format.QR_CODE, BarcodeReader.Format.QR_CODE_MODEL_1, BarcodeReader.Format.QR_CODE_MODEL_2,
        BarcodeReader.Format.MICRO_QR_CODE, BarcodeReader.Format.RMQR_CODE, BarcodeReader.Format.DATA_MATRIX,
        BarcodeReader.Format.AZTEC, BarcodeReader.Format.AZTEC_CODE, BarcodeReader.Format.AZTEC_RUNE,
        BarcodeReader.Format.MAXI_CODE, BarcodeReader.Format.PDF_417, BarcodeReader.Format.COMPACT_PDF_417,
        BarcodeReader.Format.MICRO_PDF_417,
    )

    fun warmUp() {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            val tiny = ScanSource(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888))
            runCatching { recognizeText(tiny) }.onFailure { Log.w(TAG, "OCR warm-up failed", it) }
            runCatching { scanCodes(tiny) }.onFailure { Log.w(TAG, "Barcode warm-up failed", it) }
            tiny.bitmap.recycle()
        }
    }

    /** Both engines need CPU-readable pixels; screenshots usually arrive as hardware bitmaps. */
    fun softwareCopy(bitmap: Bitmap): Bitmap =
        if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)

    /** Both engines miss small print and codes that they do read once enlarged, even though no detail is added. */
    fun enlarge(bitmap: Bitmap, area: Rect, maxFactor: Float = Float.MAX_VALUE): ScanSource {
        val x = area.left.toInt().coerceIn(0, bitmap.width - 1)
        val y = area.top.toInt().coerceIn(0, bitmap.height - 1)
        val w = ceil(area.right).toInt().coerceIn(x + 1, bitmap.width) - x
        val h = ceil(area.bottom).toInt().coerceIn(y + 1, bitmap.height) - y
        val factor = minOf(bitmap.width / w.toFloat(), bitmap.height / h.toFloat(), maxFactor)
        val matrix = Matrix().apply { setScale(factor, factor) }
        return ScanSource(Bitmap.createBitmap(bitmap, x, y, w, h, matrix, true), Offset(x.toFloat(), y.toFloat()), factor)
    }

    suspend fun recognizeText(source: ScanSource): List<RawLine> {
        val text = textRecognizer.process(InputImage.fromBitmap(source.bitmap, 0)).await()
        return withContext(Dispatchers.Default) { text.toLines(source) }
    }

    suspend fun recheckAddresses(source: ScanSource, lines: List<RawLine>): List<RawLine> {
        var result = lines
        withTimeoutOrNull(RECHECK_TIMEOUT_MS) {
            for (spot in withContext(Dispatchers.Default) { CloserLook.spots(lines) }.take(MAX_RECHECKS)) {
                val closer = withContext(Dispatchers.Default) { enlarge(source.bitmap, spot.area, RECHECK_FACTOR) }
                result = CloserLook.correct(result, spot, recognizeText(closer))
            }
        }
        return result
    }

    /** [res] translates format names such as "QR code"; the warm-up passes none and gets English. */
    suspend fun scanCodes(source: ScanSource, res: Resources? = null): List<DetectedCode> = withContext(Dispatchers.Default) {
        val results = barcodeLock.withLock { barcodeReader.read(source.bitmap, AndroidRect(), 0) }
        results.mapIndexedNotNull { i, r ->
            val pos = r.position
            val corners = listOf(pos.topLeft, pos.topRight, pos.bottomRight, pos.bottomLeft)
                .map { source.toScreenshot(Offset(it.x.toFloat(), it.y.toFloat())) }
            val raw = r.text?.takeIf { it.isNotBlank() }
                ?: r.bytes?.takeIf { it.isNotEmpty() }?.joinToString(" ") { "%02X".format(it) }
                ?: return@mapIndexedNotNull null
            val matrix = r.format in matrixFormats
            DetectedCode(
                id = i,
                formatName = formatName(r.format, res),
                isMatrix = matrix,
                raw = raw,
                corners = if (matrix) corners else padLinear(corners),
                content = CodeParser.parse(raw, r.format in productFormats),
            )
        }.distinctBy { Triple(it.raw, (it.center.x / 48).toInt(), (it.center.y / 48).toInt()) }
    }

    /** Linear barcodes are reported as a thin scan line; give them a usable height. */
    private fun padLinear(c: List<Offset>): List<Offset> {
        val h = maxOf(c[3].y - c[0].y, c[2].y - c[1].y)
        val w = maxOf(c[1].x - c[0].x, c[2].x - c[3].x)
        if (h >= w * 0.25f) return c
        val grow = (w * 0.25f - h) / 2f
        return listOf(
            c[0].copy(y = c[0].y - grow), c[1].copy(y = c[1].y - grow),
            c[2].copy(y = c[2].y + grow), c[3].copy(y = c[3].y + grow),
        )
    }

    private fun label(res: Resources?, @StringRes id: Int, fallback: String) = res?.getString(id) ?: fallback

    private fun formatName(f: BarcodeReader.Format, res: Resources?): String = when (f) {
        BarcodeReader.Format.QR_CODE, BarcodeReader.Format.QR_CODE_MODEL_1, BarcodeReader.Format.QR_CODE_MODEL_2 -> label(res, R.string.format_qr, "QR code")
        BarcodeReader.Format.MICRO_QR_CODE -> label(res, R.string.format_micro_qr, "Micro QR")
        BarcodeReader.Format.RMQR_CODE -> label(res, R.string.format_rmqr, "rMQR code")
        BarcodeReader.Format.DATA_MATRIX -> "Data Matrix"
        BarcodeReader.Format.AZTEC, BarcodeReader.Format.AZTEC_CODE, BarcodeReader.Format.AZTEC_RUNE -> label(res, R.string.format_aztec, "Aztec code")
        BarcodeReader.Format.PDF_417, BarcodeReader.Format.COMPACT_PDF_417 -> "PDF417"
        BarcodeReader.Format.MICRO_PDF_417 -> "MicroPDF417"
        BarcodeReader.Format.MAXI_CODE -> "MaxiCode"
        BarcodeReader.Format.EAN_13 -> "EAN-13"
        BarcodeReader.Format.EAN_8 -> "EAN-8"
        BarcodeReader.Format.UPC_A -> "UPC-A"
        BarcodeReader.Format.UPC_E -> "UPC-E"
        BarcodeReader.Format.ISBN -> "ISBN"
        BarcodeReader.Format.CODE_128 -> "Code 128"
        BarcodeReader.Format.CODE_39, BarcodeReader.Format.CODE_39_STD, BarcodeReader.Format.CODE_39_EXT -> "Code 39"
        BarcodeReader.Format.CODE_93 -> "Code 93"
        BarcodeReader.Format.ITF, BarcodeReader.Format.ITF_14 -> "ITF"
        BarcodeReader.Format.CODABAR -> "Codabar"
        else -> if (f.name.startsWith("DATA_BAR")) "GS1 DataBar" else label(res, R.string.format_barcode, "Barcode")
    }

    private fun Text.toLines(source: ScanSource): List<RawLine> = textBlocks.flatMapIndexed { bi, b ->
        b.lines.map { l ->
            RawLine(l.elements.mapNotNull { it.toRaw(source) }, bi)
        }
    }

    private fun Text.Element.toRaw(source: ScanSource): RawElement? {
        val bounds = boundingBox ?: return null
        val restored = source.bitmap.withSigil(text, bounds)
        val box = bounds.toScreenshot(source)
        val reported = symbols.mapNotNull { s -> s.boundingBox?.let { RawSymbol(s.text, it.toScreenshot(source)) } }
        val drawn = if (CharacterEdges.needInk(restored, reported)) source.inkSymbols(restored, bounds) else null
        return RawElement(restored, box, confidence, CharacterEdges.of(restored, box, drawn ?: reported))
    }

    private fun ScanSource.inkSymbols(text: String, bounds: AndroidRect): List<RawSymbol>? {
        val area = AndroidRect(bounds)
        if (!area.intersect(0, 0, bitmap.width, bitmap.height)) return null
        val columns = Ink.columns(bitmap.luminance(area), area.width())
        return CharacterEdges.match(text, columns)?.map { (character, x) ->
            RawSymbol(character, AndroidRect(area.left + x.first, area.top, area.left + x.last + 1, area.bottom).toScreenshot(this))
        }
    }

    private fun Bitmap.withSigil(text: String, box: AndroidRect): String {
        if (!CommunitySigil.mayBeMissing(text)) return text
        val left = box.left - box.height() / 12
        val area = AndroidRect(left, box.top, left + (box.height() * CommunitySigil.WIDTH).toInt(), box.bottom)
        if (!area.intersect(0, 0, width, height)) return text
        return CommunitySigil.restore(text, luminance(area), area.width())
    }

    private fun Bitmap.luminance(area: AndroidRect): IntArray {
        val pixels = IntArray(area.width() * area.height())
        getPixels(pixels, 0, area.width(), area.left, area.top, area.width(), area.height())
        for (i in pixels.indices) pixels[i] = pixels[i].let { (Color.red(it) * 77 + Color.green(it) * 150 + Color.blue(it) * 29) shr 8 }
        return pixels
    }

    private fun AndroidRect.toScreenshot(source: ScanSource) = Rect(
        source.toScreenshot(Offset(left.toFloat(), top.toFloat())),
        source.toScreenshot(Offset(right.toFloat(), bottom.toFloat())),
    )

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnCompleteListener(Runnable::run) { task ->
            if (task.isSuccessful) cont.resume(task.result)
            else cont.resumeWithException(task.exception ?: IllegalStateException("Task failed"))
        }
    }
}
