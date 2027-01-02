package dev.itedit.core.project

import dev.itedit.core.timeline.Animated
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.EffectKind
import dev.itedit.core.timeline.Fit
import dev.itedit.core.timeline.Mask
import dev.itedit.core.timeline.MaskShape
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.font.TextLayout
import java.awt.geom.Ellipse2D
import java.awt.geom.Point2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.max

/**
 * "Look" templates: a portrait photo placeholder with its grade, mask and effects, a particle layer and text, all in
 * one 9:16 project. The user replaces the photo (clip menu, Replace) and types their own words. Built by
 * [TemplateCatalogTest.generateLookPacks]; the timeline here is the single source of truth for what each look is.
 */
object LookTemplates {
    const val LENGTH_US = 8_000_000L
    const val PHOTO_ID = "photo"

    class Text(val style: TitleStyle, val y: Float)

    class Look(
        val id: String,
        val name: String,
        val tags: List<String>,
        val effects: List<ClipEffect>,
        val color: ColorAdjust,
        val mask: Mask?,
        val particles: Triple<String, Particles, Int>,
        /** Thumbnail: photo tint at the centre. */
        val tint: Int,
        val texts: List<Text>,
    )

    private fun gold(text: String, family: String, size: Float, anim: Long = 1_200_000) = TitleStyle(
        text = text, fontFamily = family, sizeFraction = size, color = 0xFFFFE08A.toInt(), gradientColor = 0xFFC98A1B.toInt(),
        glowColor = 0x99FFC94D.toInt(), shadow = false, animIn = TitleAnim.FADE, animOut = TitleAnim.FADE, animDurationUs = anim,
        fx = TextFx(sparkle = TextSparkle.SHIMMER),
    )

    private fun plain(text: String, family: String, size: Float, color: Int = Color.WHITE.rgb, bold: Boolean = false) = TitleStyle(
        text = text, fontFamily = family, sizeFraction = size, color = color, bold = bold, shadowColor = 0xB0000000.toInt(), shadowBlur = 0.008f,
        animIn = TitleAnim.SLIDE_UP, animOut = TitleAnim.FADE, animDurationUs = 800_000,
    )

    private fun fx(kind: EffectKind, intensity: Float = 1f) = ClipEffect(kind, intensity)

    val ALL: List<Look> = listOf(
        Look(
            "look-gold-tribute", "Gold tribute", listOf("tribute", "gold", "portrait", "arabic", "عربي", "memorial", "تأبين"),
            listOf(fx(EffectKind.BLACK_WHITE), fx(EffectKind.VIGNETTE, 0.9f), fx(EffectKind.GRAIN, 0.25f)),
            ColorAdjust(contrast = 0.15f, brightness = -0.05f),
            Mask(MaskShape.CIRCLE, centerX = 0.5f, centerY = 0.42f, width = 0.8f, height = 0.8f, feather = 0.6f),
            Particles.PRESETS[0], 0xFF9A9A9A.toInt(),
            listOf(
                Text(gold("رحمه الله", "Amiri", 0.07f), -0.66f),
                Text(plain("اللهم اغفر له وارحمه وعافه واعف عنه", "Amiri", 0.036f), 0.52f),
                Text(plain("Forgive him, have mercy on him, pardon him.", "Montserrat", 0.02f, 0xFFD9D9D9.toInt()), 0.68f),
            ),
        ),
        Look(
            "look-ramadan-night", "Ramadan night", listOf("ramadan", "رمضان", "arabic", "عربي", "night", "greeting"),
            listOf(fx(EffectKind.COOL, 0.7f), fx(EffectKind.VIGNETTE, 0.85f), fx(EffectKind.SOFT_GLOW, 0.4f)),
            ColorAdjust(contrast = 0.1f, saturation = -0.15f),
            Mask(MaskShape.CIRCLE, centerX = 0.5f, centerY = 0.45f, width = 0.85f, height = 0.85f, feather = 0.55f),
            Particles.PRESETS[1], 0xFF5A7090.toInt(),
            listOf(
                Text(gold("رمضان كريم", "Aref Ruqaa", 0.08f), -0.62f),
                Text(plain("تقبل الله طاعاتكم", "Amiri", 0.04f), 0.52f),
                Text(plain("May Allah accept your worship.", "Montserrat", 0.02f, 0xFFD9D9D9.toInt()), 0.68f),
            ),
        ),
        Look(
            "look-neon-spotlight", "Neon spotlight", listOf("neon", "portrait", "gaming", "english", "arabic", "عربي", "intro"),
            listOf(fx(EffectKind.TEAL_ORANGE, 0.8f), fx(EffectKind.VIGNETTE, 0.8f), fx(EffectKind.SOFT_GLOW, 0.5f)),
            ColorAdjust(contrast = 0.2f, saturation = 0.2f),
            Mask(MaskShape.RECT, centerX = 0.5f, centerY = 0.45f, width = 0.95f, height = 0.95f, feather = 0.35f, roundness = 0.5f),
            Particles.PRESETS[3], 0xFF3A5A8A.toInt(),
            listOf(
                Text(TitleStyle(
                    text = "MAIN CHARACTER", fontFamily = "Righteous", sizeFraction = 0.06f, color = 0xFFFF9DF2.toInt(), glowColor = 0xFFFF2FD0.toInt(),
                    shadow = false, animIn = TitleAnim.POP, animOut = TitleAnim.FADE,
                ), -0.66f),
                Text(plain("الشخصية الرئيسية", "Cairo", 0.036f, bold = true), 0.58f),
            ),
        ),
        Look(
            "look-cinematic-quote", "Cinematic quote", listOf("quote", "cinematic", "english", "arabic", "عربي", "sepia"),
            listOf(fx(EffectKind.SEPIA, 0.7f), fx(EffectKind.VIGNETTE, 0.8f), fx(EffectKind.GRAIN, 0.35f)),
            ColorAdjust(contrast = 0.15f, brightness = -0.08f),
            null,
            Particles.PRESETS[2], 0xFF8A6A4A.toInt(),
            listOf(
                Text(plain("The best is yet to come.", "Playfair Display", 0.05f).copy(italic = true), 0.5f),
                Text(plain("— Your name", "Montserrat", 0.02f, 0xFFE0C9A0.toInt()), 0.62f),
                Text(plain("الأفضل لم يأتِ بعد", "Amiri", 0.032f, 0xFFE0C9A0.toInt()), 0.7f),
            ),
        ),
        Look(
            "look-spiritual-dawn", "Spiritual dawn", listOf("popular", "spiritual", "religious", "reminder", "dua", "arabic", "عربي", "دعاء", "تذكير"),
            listOf(fx(EffectKind.WARM, 0.6f), fx(EffectKind.SOFT_GLOW, 0.55f), fx(EffectKind.VIGNETTE, 0.5f)),
            ColorAdjust(temperature = 0.2f, brightness = 0.03f, highlights = -0.1f),
            null,
            Particles.PRESETS[0], 0xFFC8A070.toInt(),
            listOf(
                // Placeholder only: verses come from the Quran captions feature (trusted text), never typed or generated here.
                Text(gold("﴿ الآية هنا ﴾", "Amiri", 0.05f), -0.1f),
                Text(plain("اكتب الدعاء أو التذكير هنا", "Amiri", 0.036f), 0.5f),
                Text(plain("Write your reminder or dua here.", "Montserrat", 0.02f, 0xFFE8D8C0.toInt()), 0.66f),
            ),
        ),
        Look(
            "look-speech-quote", "Speech quote", listOf("popular", "speech", "quote", "motivation", "inspirational", "english", "arabic", "عربي", "اقتباس"),
            listOf(fx(EffectKind.VIGNETTE, 0.7f), fx(EffectKind.RELIGHT_FILL, 0.3f)),
            ColorAdjust(contrast = 0.25f, brightness = -0.1f, saturation = -0.1f),
            null,
            Particles.PRESETS[2], 0xFF6A6A7A.toInt(),
            listOf(
                Text(plain("Every word you say is a seed.", "Montserrat", 0.05f, bold = true), 0.02f),
                Text(plain("— Speaker name", "Montserrat", 0.02f, 0xFFD0D0D0.toInt()), 0.2f),
                Text(plain("كل كلمة تقولها بذرة", "Cairo", 0.036f, bold = true), 0.32f),
            ),
        ),
        Look(
            "look-memories-film", "Memories film", listOf("popular", "memories", "memory", "nostalgia", "family", "english", "arabic", "عربي", "ذكريات"),
            listOf(fx(EffectKind.SEPIA, 0.45f), fx(EffectKind.GRAIN, 0.4f), fx(EffectKind.VIGNETTE, 0.55f), fx(EffectKind.SOFT_GLOW, 0.2f)),
            ColorAdjust(saturation = -0.15f, temperature = 0.22f, contrast = -0.05f),
            Mask(MaskShape.RECT, centerX = 0.5f, centerY = 0.45f, width = 0.92f, height = 0.92f, feather = 0.3f, roundness = 0.25f),
            Particles.PRESETS[1], 0xFF9A7A5A.toInt(),
            listOf(
                Text(plain("Remember when…", "Playfair Display", 0.05f).copy(italic = true), 0.55f),
                Text(plain("ذكريات لا تُنسى", "Amiri", 0.036f, 0xFFE8D0A8.toInt()), 0.68f),
            ),
        ),
        Look(
            "look-inspirational-rise", "Inspirational rise", listOf("popular", "inspirational", "motivation", "speech", "english", "arabic", "عربي", "تحفيز"),
            listOf(fx(EffectKind.TEAL_ORANGE, 0.55f), fx(EffectKind.SOFT_GLOW, 0.35f), fx(EffectKind.VIGNETTE, 0.5f)),
            ColorAdjust(contrast = 0.22f, saturation = 0.12f, vibrance = 0.2f),
            null,
            Particles.PRESETS[3], 0xFF7A8AAA.toInt(),
            listOf(
                Text(gold("RISE AGAIN", "Montserrat", 0.06f), -0.3f),
                Text(plain("انهض من جديد", "Cairo", 0.04f, bold = true), 0.5f),
            ),
        ),
    )

    /** The project of [look]: the photo placeholder on the main track, particles and texts above it. */
    fun document(look: Look, photo: MediaRef): ProjectDocument {
        var doc = ProjectDocument(
            id = "tpl-${look.id}", name = look.name, createdAtMs = 0, modifiedAtMs = 0, outputAspect = "PORTRAIT_9_16",
            media = listOf(photo),
            timeline = Timeline(
                tracks = listOf(
                    Track("v1", TrackKind.VIDEO, listOf(Clip(
                        "photo-clip", PHOTO_ID, 0, 0, LENGTH_US, props = ClipProps(fit = Fit.FILL),
                        color = look.color, effects = look.effects, mask = look.mask,
                    ))),
                    Track("a1", TrackKind.AUDIO), Track("s1", TrackKind.SUBTITLE),
                ),
            ),
        )
        var n = 0
        val (_, p, color) = look.particles
        doc = Titles.add(doc, 0, TitleStyle(text = "", color = color, shadow = false, animDurationUs = 800_000, particles = p), { "${look.id}-${n++}" }, durationUs = LENGTH_US).first
        for ((i, t) in look.texts.withIndex()) {
            doc = Titles.add(doc, 400_000L * (i + 1), t.style, { "${look.id}-${n++}" }, durationUs = LENGTH_US - 400_000L * (i + 1),
                props = ClipProps(y = Animated(t.y))).first
        }
        return doc
    }

    /** A stand-in portrait (head and shoulders, flat grey) so the look shows before the user's photo replaces it. */
    fun placeholderJpg(): ByteArray {
        val w = 720
        val h = 1280
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.paint = GradientPaint(0f, 0f, Color(0x6A, 0x6A, 0x6A), 0f, h.toFloat(), Color(0x30, 0x30, 0x30))
        g.fillRect(0, 0, w, h)
        g.color = Color(0xB4, 0xB4, 0xB4)
        g.fill(Ellipse2D.Float(w / 2f - 130, 300f, 260f, 330f))
        g.fill(Ellipse2D.Float(w / 2f - 290, 660f, 580f, 700f))
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "jpg", it) }.toByteArray()
    }

    fun photoRef(bytes: Int) = MediaRef(
        PHOTO_ID, MediaKind.IMAGE, "Your photo.jpg", originalUri = "", bundledPath = "media/your-photo.jpg",
        sizeBytes = bytes.toLong(), durationUs = 0, width = 720, height = 1280,
    )

    /** 360 x 640 preview of the look: faded photo, gold dots and the texts, drawn with the same fonts. */
    fun thumbnail(look: Look, cache: File, out: File) {
        val w = 360
        val h = 640
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = Color.BLACK
        g.fillRect(0, 0, w, h)
        val cx = w / 2f
        val cy = h * (look.mask?.centerY ?: 0.5f)
        val r = h * (look.mask?.width ?: 0.9f) / 2f
        g.paint = RadialGradientPaint(Point2D.Float(cx, cy), r, floatArrayOf(0f, 0.55f, 1f), arrayOf(Color(look.tint), Color(look.tint).darker().darker(), Color.BLACK))
        g.fillRect(0, 0, w, h)
        g.color = Color(look.tint).brighter()
        g.fill(Ellipse2D.Float(cx - 45, cy - 120, 90f, 115f))
        g.fill(Ellipse2D.Float(cx - 100, cy - 10, 200f, 240f))
        g.paint = RadialGradientPaint(Point2D.Float(cx, cy), r, floatArrayOf(0.45f, 1f), arrayOf(Color(0, 0, 0, 0), Color.BLACK))
        g.fillRect(0, 0, w, h)
        val (_, p, dotColor) = look.particles
        for (d in ParticleMath.dots(p, 3_000_000, w.toFloat() / h)) {
            val rad = max(1.2f, d.radius * h * 1.6f)
            g.color = Color((dotColor and 0xFFFFFF) or ((d.alpha * 230).toInt().coerceIn(0, 255) shl 24), true)
            g.fill(Ellipse2D.Float(d.x * w - rad, d.y * h - rad, rad * 2, rad * 2))
        }
        for (t in look.texts) {
            val face = TemplateThumbs.font(t.style.fontFamily, t.style.text, cache) ?: Font(Font.SANS_SERIF, Font.BOLD, 12)
            val size = t.style.sizeFraction * h
            val layout = TextLayout(t.style.text, face.deriveFont(if (t.style.italic) Font.ITALIC else face.style, size), g.fontRenderContext)
            val x = cx - layout.advance / 2f
            val y = h / 2f + t.y * h / 2f + layout.ascent / 2f
            val top = Color(t.style.color)
            val bottom = t.style.gradientColor?.let { Color(it) } ?: top
            t.style.glowColor?.let { glow ->
                for (k in 3 downTo 1) {
                    g.color = Color((glow and 0xFFFFFF) or (0x1C shl 24), true)
                    g.stroke = java.awt.BasicStroke(k * 2.5f)
                    g.draw(layout.getOutline(java.awt.geom.AffineTransform.getTranslateInstance(x.toDouble(), y.toDouble())))
                }
            }
            g.paint = GradientPaint(0f, y - layout.ascent, top, 0f, y + layout.descent, bottom)
            layout.draw(g, x, y)
        }
        g.dispose()
        ImageIO.write(img, "jpg", out)
    }
}
