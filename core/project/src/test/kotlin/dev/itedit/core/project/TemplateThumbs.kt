package dev.itedit.core.project

import dev.itedit.core.project.font.FontFiles
import dev.itedit.core.project.font.FontScript
import dev.itedit.core.project.font.GoogleFamily
import dev.itedit.core.project.font.GoogleFonts
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.font.TextLayout
import java.awt.geom.AffineTransform
import java.awt.geom.Ellipse2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import java.net.URL
import javax.imageio.ImageIO

/** Draws a still of what a template's titles look like, for the catalog thumbnails (generator only, not shipped). */
internal object TemplateThumbs {
    const val W = 480
    const val H = 270

    private val fonts = HashMap<String, Font?>()

    private fun fetch(url: String): ByteArray = URL(url).openConnection().apply { connectTimeout = 20000; readTimeout = 20000 }
        .getInputStream().use { it.readBytes() }

    /** The template's Google font with just the glyphs it needs (cached by family and text), or null offline. */
    internal fun font(family: String?, text: String, cache: File): Font? {
        if (family == null) return null
        val chars = text.toSet().joinToString("")
        return fonts.getOrPut(family + chars) {
            runCatching {
                val file = File(cache, (family + chars).hashCode().toString() + ".ttf")
                if (!file.exists()) {
                    val fam = GoogleFamily(family, "", FontScript.LATIN, emptyList(), listOf(400), emptyList(), 0)
                    val css = fetch(GoogleFonts.cssUrl(fam, text = chars)).decodeToString()
                    file.writeBytes(FontFiles.faces(fetch(GoogleFonts.fontUrl(css) ?: error("no font"))).first())
                }
                Font.createFont(Font.TRUETYPE_FONT, file)
            }.getOrNull()
        }
    }

    private fun color(argb: Int) = Color(argb, true)

    private fun backdrop(id: String, light: Boolean): Pair<Color, Color> {
        if (light) return Color(0xF2, 0xEE, 0xE6) to Color(0xD9, 0xD2, 0xC5)
        val palette = listOf(0x1B1F3B to 0x3D2C5E, 0x0F2A3F to 0x1F5F6B, 0x2B1B1B to 0x6B2D3A, 0x1A2B1F to 0x2F5D44, 0x1C1C1C to 0x3A3A44, 0x2A1F3D to 0x14506B)
        val p = palette[(id.hashCode() and 0x7fffffff) % palette.size]
        return Color(p.first) to Color(p.second)
    }

    private fun luminance(argb: Int): Double {
        val c = color(argb)
        return (0.2126 * c.red + 0.7152 * c.green + 0.0722 * c.blue) / 255
    }

    /** One titled still of [titles] (several are tiled); each is (style, Google font family or null). */
    fun render(id: String, titles: List<Pair<TitleStyle, String?>>, cache: File, out: File) {
        val image = BufferedImage(W, H, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        val cols = if (titles.size <= 1) 1 else if (titles.size <= 4) 2 else 3
        val rows = (titles.size + cols - 1) / cols
        g.color = Color(0x14, 0x14, 0x18)
        g.fillRect(0, 0, W, H)
        val tw = W / cols
        val th = H / rows
        for ((i, t) in titles.withIndex()) {
            val (style, family) = t
            val light = luminance(style.color) < 0.35 && style.boxColor == null
            val (top, bottom) = backdrop(id + i, light)
            val x = (i % cols) * tw
            val y = (i / cols) * th
            g.paint = GradientPaint(0f, y.toFloat(), top, 0f, (y + th).toFloat(), bottom)
            g.fillRect(x, y, tw, th)
            val scale = tw.toFloat() / W
            val tile = g.create(x, y, tw, th) as java.awt.Graphics2D
            tile.scale(scale.toDouble(), scale.toDouble())
            draw(tile, style, font(family, (listOf(style.shownText) + style.blocks.map { it.text }).joinToString(""), cache))
            tile.dispose()
            if (titles.size > 1) { g.color = Color(0, 0, 0, 90); g.drawRect(x, y, tw - 1, th - 1) }
        }
        g.dispose()
        ImageIO.write(image, "jpg", out)
    }

    private fun draw(g: java.awt.Graphics2D, s: TitleStyle, face: Font?) {
        val base = (face ?: Font(Font.SANS_SERIF, Font.BOLD, 12)).let {
            if (s.bold && face != null) it.deriveFont(Font.BOLD) else it
        }
        fun layout(text: String, size: Float): TextLayout {
            var f = base.deriveFont(size)
            if (s.letterSpacing > 0f) f = f.deriveFont(mapOf(java.awt.font.TextAttribute.TRACKING to s.letterSpacing))
            return TextLayout(text.ifEmpty { " " }, f, g.fontRenderContext)
        }
        val size = (s.sizeFraction * H).coerceAtLeast(8f)
        val lines = s.shownText.split("\n")
        val layouts = lines.map { layout(it, size) }
        val lineH = size * 1.15f * s.lineSpacing
        val widest = layouts.maxOf { it.advance }.toDouble()
        val total = (lineH * layouts.size).toDouble()
        val left = when (s.align) {
            TitleAlign.LEFT -> W * 0.08
            TitleAlign.RIGHT -> W * 0.92 - widest
            TitleAlign.CENTER -> (W - widest) / 2
        }
        val top = H / 2.0 - total / 2 + (if (s.blocks.isNotEmpty()) -H * 0.02 else 0.0)
        // Extra layers sit behind the main text.
        for (b in s.blocks) {
            val cx = W / 2.0 + b.offsetX * W
            val cy = H / 2.0 + b.offsetY * H
            val bs = (b.sizeFraction * H).toDouble()
            g.color = color(b.color)
            when (b.shape) {
                TitleShape.BAR -> g.fill(RoundRectangle2D.Double(left, cy - bs / 2, widest, bs, 4.0, 4.0))
                TitleShape.BOX -> g.fill(RoundRectangle2D.Double(cx - 60, cy - bs, 120.0, bs * 2, 8.0, 8.0))
                TitleShape.CIRCLE -> g.fill(Ellipse2D.Double(cx - bs, cy - bs, bs * 2, bs * 2))
                TitleShape.LINE, TitleShape.FRAME -> Unit
                TitleShape.NONE -> {
                    val l = layout(b.text, bs.toFloat().coerceAtLeast(7f))
                    val bx = if (s.align == TitleAlign.CENTER) cx - l.advance / 2 else left
                    g.fill(l.getOutline(AffineTransform.getTranslateInstance(bx, cy + l.ascent / 2)))
                }
            }
        }
        s.boxColor?.let { box ->
            val px = s.boxPadX * size
            val py = s.boxPadY * size
            g.color = color(box)
            g.fill(RoundRectangle2D.Double(left - px, top - py, widest + 2 * px, total + 2 * py, (s.boxRadius * size * 2).toDouble(), (s.boxRadius * size * 2).toDouble()))
        }
        for ((i, l) in layouts.withIndex()) {
            val lx = when (s.align) {
                TitleAlign.CENTER -> left + (widest - l.advance) / 2
                TitleAlign.RIGHT -> left + (widest - l.advance)
                TitleAlign.LEFT -> left
            }
            val baseline = top + lineH * i + l.ascent
            val shape = l.getOutline(AffineTransform.getTranslateInstance(lx, baseline))
            s.glowColor?.let { glow ->
                for (w in listOf(14f, 9f, 5f)) {
                    g.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.14f)
                    g.color = color(glow or 0xFF000000.toInt())
                    g.stroke = BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    g.draw(shape)
                }
                g.composite = AlphaComposite.SrcOver
            }
            if (s.shadow) {
                g.color = color(s.shadowColor)
                g.fill(AffineTransform.getTranslateInstance(2.0, 3.0).createTransformedShape(shape))
            }
            if (s.outlineFraction > 0f) {
                g.color = color(s.outlineColor)
                g.stroke = BasicStroke((s.outlineFraction * H * 2).coerceAtLeast(1.5f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.draw(shape)
            }
            val b = shape.bounds2D
            g.paint = s.gradientColor?.let { GradientPaint(0f, b.minY.toFloat(), color(s.color), 0f, b.maxY.toFloat(), color(it)) } ?: color(s.color)
            g.fill(shape)
        }
    }
}
