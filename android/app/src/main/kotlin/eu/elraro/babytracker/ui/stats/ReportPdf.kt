package eu.elraro.babytracker.ui.stats

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.ContextCompat
import androidx.core.graphics.withTranslation
import eu.elraro.babytracker.R
import java.io.IOException
import java.io.OutputStream

/**
 * Lays [ReportLine]s out on A4 pages with Android's own [PdfDocument]: no library, and the
 * file is made on the phone. Printed matter, so its colours are the print colours in
 * `colors.xml`, not the screen theme.
 */
object ReportPdf {
    // A4 in PostScript points (1/72 inch).
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 56f
    private const val TITLE_SIZE = 18f
    private const val HEADING_SIZE = 13f
    private const val BODY_SIZE = 10.5f
    private const val HEADING_GAP = 14f
    private const val LINE_GAP = 5f
    private const val RULE_WIDTH = 0.5f
    private const val VALUE_SHARE = 0.55f

    /** Where pages are drawn: a [PdfDocument], or bitmaps in tests (Robolectric has no PdfDocument). */
    interface Pages {
        fun start(
            number: Int,
            width: Int,
            height: Int,
        ): Canvas

        fun finish()
    }

    /** Writes the PDF to [out]; false if it could not be written. */
    fun write(
        context: Context,
        lines: List<ReportLine>,
        out: OutputStream,
    ): Boolean {
        val document = PdfDocument()
        return try {
            draw(context, lines, DocumentPages(document))
            document.writeTo(out)
            true
        } catch (_: IOException) {
            false
        } finally {
            document.close()
        }
    }

    /** Lays [lines] out on [pages]. */
    fun draw(
        context: Context,
        lines: List<ReportLine>,
        pages: Pages,
    ) {
        Writer(context, pages).apply { lines.forEach(::draw) }.finish()
    }

    private class DocumentPages(
        private val document: PdfDocument,
    ) : Pages {
        private var page: PdfDocument.Page? = null

        override fun start(
            number: Int,
            width: Int,
            height: Int,
        ): Canvas {
            val started = document.startPage(PdfDocument.PageInfo.Builder(width, height, number).create())
            page = started
            return started.canvas
        }

        override fun finish() {
            page?.let(document::finishPage)
            page = null
        }
    }

    private class Writer(
        context: Context,
        private val pages: Pages,
    ) {
        private val textColor = ContextCompat.getColor(context, R.color.report_text)
        private val mutedColor = ContextCompat.getColor(context, R.color.report_muted)
        private val body = paint(BODY_SIZE, textColor)
        private val muted = paint(BODY_SIZE, mutedColor)
        private val heading = paint(HEADING_SIZE, textColor, bold = true)
        private val title = paint(TITLE_SIZE, textColor, bold = true)
        private val rule =
            Paint().apply {
                color = mutedColor
                strokeWidth = RULE_WIDTH
            }
        private val width = PAGE_WIDTH - 2 * MARGIN
        private var pageNumber = 0
        private var page: Canvas? = null
        private var y = 0f

        private val canvas: Canvas
            get() = page ?: newPage()

        fun draw(line: ReportLine) {
            when (line) {
                is ReportLine.Title -> block(line.text, title, gapBefore = 0f)
                is ReportLine.Heading -> {
                    block(line.text, heading, gapBefore = HEADING_GAP)
                    canvas.drawLine(MARGIN, y, MARGIN + width, y, rule)
                    y += LINE_GAP
                }
                is ReportLine.Row -> row(line)
                is ReportLine.Paragraph -> block(line.text, muted, gapBefore = HEADING_GAP)
            }
        }

        fun finish() {
            if (page != null) pages.finish()
            page = null
        }

        private fun row(line: ReportLine.Row) {
            val valueWidth = (width * VALUE_SHARE).toInt()
            val label = layout(line.label, muted, (width - valueWidth).toInt(), Layout.Alignment.ALIGN_NORMAL)
            val value = layout(line.value, body, valueWidth, Layout.Alignment.ALIGN_OPPOSITE)
            val height = maxOf(label.height, value.height).toFloat()
            room(height)
            drawAt(label, MARGIN)
            drawAt(value, MARGIN + width - valueWidth)
            y += height + LINE_GAP
        }

        private fun block(
            text: String,
            paint: TextPaint,
            gapBefore: Float,
        ) {
            val layout = layout(text, paint, width.toInt(), Layout.Alignment.ALIGN_NORMAL)
            y += gapBefore
            room(layout.height.toFloat())
            drawAt(layout, MARGIN)
            y += layout.height + LINE_GAP
        }

        private fun drawAt(
            layout: StaticLayout,
            x: Float,
        ) {
            canvas.withTranslation(x, y) { layout.draw(this) }
        }

        /** Starts a new page when [height] does not fit on this one. */
        private fun room(height: Float) {
            if (page == null || y + height > PAGE_HEIGHT - MARGIN) {
                finish()
                newPage()
            }
        }

        private fun newPage(): Canvas {
            pageNumber++
            val started = pages.start(pageNumber, PAGE_WIDTH, PAGE_HEIGHT)
            page = started
            y = MARGIN
            return started
        }

        private fun layout(
            text: String,
            paint: TextPaint,
            width: Int,
            alignment: Layout.Alignment,
        ): StaticLayout =
            StaticLayout.Builder
                .obtain(text, 0, text.length, paint, width)
                .setAlignment(alignment)
                .build()

        private fun paint(
            size: Float,
            color: Int,
            bold: Boolean = false,
        ) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
    }
}
