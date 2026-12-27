package tr.kitapocr.core

import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/** PDF yerleşiminin gözle denetimi: gerçek Tesseract kutularından sayfa çizer. KITAPOCR_BOOK ile çalışır. */
class LayoutRenderTest {
    @Test fun render() {
        val dir = System.getenv("KITAPOCR_BOOK").orEmpty(); if (dir.isEmpty()) return
        val sheet = BufferedImage(3 * 600, 860, BufferedImage.TYPE_INT_RGB); val g = sheet.createGraphics(); g.color = Color.WHITE; g.fillRect(0, 0, 1800, 860); g.color = Color.BLACK
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON); g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        val f = Font("Serif", Font.PLAIN, 100)
        for ((k, n) in listOf("k02", "k04", "k05").withIndex()) {
            val r = TesseractTsv.parse(File(dir, "$n.tsv").readText(), 1600, 2300, "T", 0)
            for (p in PageLayoutText.place(r.words, 598f, 860f) { f.getStringBounds(it, g.fontRenderContext).width.toFloat() / 100f }) {
                g.font = f.deriveFont(p.size).deriveFont(AffineTransform.getScaleInstance(p.scaleX.toDouble(), 1.0)); g.drawString(p.text, k * 600 + p.x, p.baseline)
            }
        }
        ImageIO.write(sheet, "png", File(dir, "yerlesim.png"))
    }
}
