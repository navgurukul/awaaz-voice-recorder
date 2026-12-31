package org.navgurukul.awaaz.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.data.Recording
import java.io.File

/**
 * Writes a recording's text as an A4 PDF. Android's own text layout shapes Devanagari correctly,
 * so Hindi comes out readable with no bundled fonts.
 */
object Pdf {
    private const val W = 595; private const val H = 842; private const val M = 50 // A4 in points, margin

    fun write(ctx: Context, r: Recording): File {
        val doc = PdfDocument()
        val titlePaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 18f; typeface = Typeface.DEFAULT_BOLD }
        val metaPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 10f; color = 0xFF666666.toInt() }
        val body = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 12f }
        val width = W - 2 * M
        fun layout(text: CharSequence, p: TextPaint) =
            StaticLayout.Builder.obtain(text, 0, text.length, p, width).setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.25f).build()

        val header = layout(r.title, titlePaint)
        val meta = layout(formatDate(r.createdAt) + if (r.durationMs > 0) " · " + formatDuration(r.durationMs) else "", metaPaint)
        val text = layout(r.text.ifBlank { " " }, body)
        val footer = ctx.getString(R.string.pdf_footer)

        var line = 0
        var pageNo = 1
        while (line < text.lineCount || pageNo == 1) {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create())
            val c = page.canvas
            var y = M.toFloat()
            if (pageNo == 1) {
                c.save(); c.translate(M.toFloat(), y); header.draw(c); c.restore(); y += header.height + 6
                c.save(); c.translate(M.toFloat(), y); meta.draw(c); c.restore(); y += meta.height + 18
            }
            // Draw as many whole lines as fit on this page.
            val top = text.getLineTop(line)
            var last = line
            while (last < text.lineCount && text.getLineBottom(last) - top <= H - M - 30 - y) last++
            if (last == line && line < text.lineCount) last = line + 1
            c.save()
            c.translate(M.toFloat(), y - top)
            c.clipRect(0f, top.toFloat(), width.toFloat(), if (last > 0) text.getLineBottom(last - 1).toFloat() else top.toFloat())
            text.draw(c)
            c.restore()
            c.drawText(footer, M.toFloat(), (H - M / 2).toFloat(), metaPaint)
            doc.finishPage(page)
            line = last; pageNo++
            if (line >= text.lineCount) break
        }
        val dir = File(ctx.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, fileNameFor(r.title, "pdf"))
        out.outputStream().use { doc.writeTo(it) }
        doc.close()
        return out
    }
}
