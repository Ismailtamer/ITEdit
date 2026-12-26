package dev.itedit.core.project

/**
 * The caption style library: looks gathered from leading editors (CapCut, VN, KineMaster, InShot, Captions,
 * Submagic and others, paid tiers included) plus Arabic-first ones. Every style keeps Arabic letters joined: words
 * animate as whole words, and wipes clip in reading direction. Applying one keeps the track's font and position.
 */
object CaptionPresets {

    data class Preset(val id: String, val name: String, val style: SubtitleStyle, val category: Category)

    enum class Category(val label: String) {
        WORD_SYNC("Word sync"), ANIMATED("Animated"), CLASSIC("Classic"), ARABIC("Arabic"), TEXT_LOOKS("Text styles"), TEXT_FX("Text effects"), KINETIC("Kinetic"), DEPTH("3D"), ECHO("Echo"), TRENDING("Trending")
    }

    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()
    private const val YELLOW = 0xFFFFE14D.toInt()
    private const val GREEN = 0xFF39E58C.toInt()
    private const val CYAN = 0xFF4DD2FF.toInt()
    private const val PINK = 0xFFFF4FA3.toInt()
    private const val PURPLE = 0xFF8B5CF6.toInt()
    private const val ORANGE = 0xFFFF8A3D.toInt()
    private const val RED = 0xFFFF4D4D.toInt()

    private fun p(id: String, name: String, cat: Category, s: SubtitleStyle) = Preset(id, name, s.copy(presetId = id), cat)

    private val base = SubtitleStyle()
    private val bold = base.copy(outlineFraction = 0.007f, shadow = true)

    val ALL: List<Preset> by lazy { main + fromText }

    private val main: List<Preset> = listOf(
        // Word sync: driven by the spoken word timings from auto captions.
        p("cloud", "Cloud", Category.WORD_SYNC, base.copy(wordFx = WordFx.CLOUD, wordsOnScreen = 1, sizeFraction = 0.08f, outlineFraction = 0f, shadow = true)),
        p("cloud-line", "Cloud line", Category.WORD_SYNC, base.copy(wordFx = WordFx.CLOUD, wordsOnScreen = 4, outlineFraction = 0f, shadow = true)),
        p("karaoke", "Karaoke", Category.WORD_SYNC, base.copy(wordFx = WordFx.KARAOKE, highlightColor = YELLOW)),
        p("karaoke-pink", "Sing along", Category.WORD_SYNC, base.copy(wordFx = WordFx.KARAOKE, wordsOnScreen = 5, highlightColor = PINK, outlineFraction = 0f, boxColor = 0xB3000000.toInt())),
        p("punch", "Punch", Category.WORD_SYNC, bold.copy(wordFx = WordFx.POP, wordsOnScreen = 3, uppercase = true, highlightColor = YELLOW, sizeFraction = 0.075f)),
        p("punch-green", "Punch green", Category.WORD_SYNC, bold.copy(wordFx = WordFx.POP, wordsOnScreen = 3, uppercase = true, highlightColor = GREEN, sizeFraction = 0.075f)),
        p("comic", "Comic", Category.WORD_SYNC, bold.copy(wordFx = WordFx.BOUNCE, wordsOnScreen = 2, uppercase = true, outlineFraction = 0.01f, highlightColor = YELLOW, sizeFraction = 0.09f)),
        p("box-word", "Boxed word", Category.WORD_SYNC, base.copy(wordFx = WordFx.BOX, wordsOnScreen = 3, highlightColor = GREEN, outlineFraction = 0f, shadow = true, sizeFraction = 0.065f)),
        p("box-purple", "Purple box", Category.WORD_SYNC, base.copy(wordFx = WordFx.BOX, wordsOnScreen = 4, highlightColor = PURPLE, outlineFraction = 0f, shadow = true)),
        p("highlight", "Highlight", Category.WORD_SYNC, bold.copy(wordFx = WordFx.HIGHLIGHT, highlightColor = CYAN)),
        p("one-word", "One word", Category.WORD_SYNC, bold.copy(wordFx = WordFx.ZOOM, wordsOnScreen = 1, uppercase = true, sizeFraction = 0.1f)),
        p("lyrics", "Lyrics", Category.WORD_SYNC, base.copy(wordFx = WordFx.LYRICS, outlineFraction = 0f, shadow = true, highlightColor = WHITE)),
        p("reveal", "Reveal", Category.WORD_SYNC, base.copy(wordFx = WordFx.REVEAL, outlineFraction = 0f, shadow = true)),
        p("typewriter", "Typewriter", Category.WORD_SYNC, base.copy(wordFx = WordFx.TYPEWRITER, outlineFraction = 0f, boxColor = 0xCC000000.toInt())),
        // Animated looks.
        p("blur-in", "Dream blur", Category.ANIMATED, base.copy(wordFx = WordFx.BLUR_IN, outlineFraction = 0f, shadow = true)),
        p("slide-up", "Rise", Category.ANIMATED, bold.copy(wordFx = WordFx.SLIDE_UP, wordsOnScreen = 4)),
        p("wave", "Wave", Category.ANIMATED, bold.copy(wordFx = WordFx.WAVE, highlightColor = CYAN)),
        p("drop", "Drop", Category.ANIMATED, bold.copy(wordFx = WordFx.DROP, wordsOnScreen = 3)),
        p("elastic", "Elastic", Category.ANIMATED, bold.copy(wordFx = WordFx.ELASTIC, wordsOnScreen = 3, highlightColor = YELLOW)),
        p("swing", "Swing", Category.ANIMATED, bold.copy(wordFx = WordFx.SWING, wordsOnScreen = 3)),
        p("spin-in", "Spin in", Category.ANIMATED, bold.copy(wordFx = WordFx.SPIN_IN, wordsOnScreen = 2, uppercase = true)),
        p("flicker", "Flicker", Category.ANIMATED, base.copy(wordFx = WordFx.FLICKER, outlineFraction = 0f, color = WHITE, glowColor = CYAN, highlightColor = 0xFFD6F6FF.toInt())),
        p("pulse", "Pulse", Category.ANIMATED, bold.copy(wordFx = WordFx.PULSE, highlightColor = PINK)),
        p("stamp", "Stamp", Category.ANIMATED, bold.copy(wordFx = WordFx.STAMP, wordsOnScreen = 2, uppercase = true, highlightColor = YELLOW)),
        p("float", "Float", Category.ANIMATED, base.copy(wordFx = WordFx.FLOAT, outlineFraction = 0f, shadow = true)),
        p("slide-side", "Side slide", Category.ANIMATED, bold.copy(wordFx = WordFx.SLIDE_SIDE, wordsOnScreen = 4)),
        p("glitch", "Glitch", Category.ANIMATED, bold.copy(wordFx = WordFx.GLITCH, wordsOnScreen = 3, uppercase = true, highlightColor = CYAN)),
        p("neon", "Neon", Category.ANIMATED, base.copy(wordFx = WordFx.GLOW, outlineFraction = 0f, color = WHITE, glowColor = PINK, highlightColor = 0xFFFFD1EC.toInt())),
        p("neon-blue", "Neon blue", Category.ANIMATED, base.copy(wordFx = WordFx.GLOW, outlineFraction = 0f, color = WHITE, glowColor = CYAN, highlightColor = 0xFFD6F6FF.toInt())),
        p("shake", "Shake", Category.ANIMATED, bold.copy(wordFx = WordFx.SHAKE, wordsOnScreen = 3, uppercase = true, highlightColor = RED)),
        // Static classics.
        p("classic", "Classic", Category.CLASSIC, base),
        p("minimal", "Minimal", Category.CLASSIC, base.copy(outlineFraction = 0f, shadow = true, sizeFraction = 0.045f)),
        p("news", "News bar", Category.CLASSIC, base.copy(outlineFraction = 0f, boxColor = 0xCC000000.toInt())),
        p("sticker", "Sticker", Category.CLASSIC, base.copy(color = BLACK, outlineFraction = 0f, boxColor = YELLOW)),
        p("film", "Film", Category.CLASSIC, base.copy(color = YELLOW, outlineFraction = 0f, shadow = true, sizeFraction = 0.045f)),
        p("sunset", "Sunset", Category.CLASSIC, bold.copy(color = YELLOW, gradientColor = ORANGE, outlineFraction = 0.005f)),
        p("ocean", "Ocean", Category.CLASSIC, bold.copy(color = WHITE, gradientColor = CYAN, outlineFraction = 0.005f)),
        // Arabic-first: kashida stretch and right-to-left fills.
        p("kashida", "Kashida", Category.ARABIC, bold.copy(wordFx = WordFx.KASHIDA, highlightColor = YELLOW, sizeFraction = 0.07f)),
        p("kashida-gold", "Gold kashida", Category.ARABIC, base.copy(wordFx = WordFx.KASHIDA, color = 0xFFFFF4D6.toInt(), highlightColor = 0xFFE8B04A.toInt(), outlineFraction = 0f, shadow = true, glowColor = 0xFF8A5A00.toInt(), sizeFraction = 0.07f)),
        p("arabic-karaoke", "Nasheed", Category.ARABIC, base.copy(wordFx = WordFx.KARAOKE, highlightColor = GREEN, outlineFraction = 0f, boxColor = 0x99000000.toInt(), sizeFraction = 0.065f)),
        p("arabic-cloud", "Smoke", Category.ARABIC, base.copy(wordFx = WordFx.CLOUD, wordsOnScreen = 2, outlineFraction = 0f, glowColor = 0xFF9FB4FF.toInt(), sizeFraction = 0.075f)),
    )

    /** A text-panel look (colors, outline, shadow, box, glow, gradient, caps) as a caption style. */
    fun fromTitleLook(look: TitleStyle): SubtitleStyle = base.copy(
        color = look.color, outlineColor = look.outlineColor, outlineFraction = look.outlineFraction,
        shadow = look.shadow, boxColor = look.boxColor, glowColor = look.glowColor, gradientColor = look.gradientColor,
        uppercase = look.uppercase, shadowColor = look.shadowColor,
        // A text look sizes shadow in frame heights, captions in text sizes.
        shadowBlur = look.shadowBlur / base.sizeFraction, shadowDx = look.shadowDx / base.sizeFraction, shadowDy = look.shadowDy / base.sizeFraction,
        boxRadius = look.boxRadius, boxPadX = look.boxPadX, boxPadY = look.boxPadY,
    )

    /** Every text-panel look and effect preset, so captions offer what titles do. */
    private val fromText: List<Preset> =
        TitleStyle.LOOKS.map { (name, look) -> p("text-look-" + name.lowercase().replace(' ', '-'), name, Category.TEXT_LOOKS, fromTitleLook(look)) } +
            TextFx.PRESETS.map { (name, fx) -> p("text-fx-" + name.lowercase().replace(' ', '-'), name, Category.TEXT_FX, base.copy(fx = fx, shadow = true)) } +
            KineticFx.PRESETS.map { (name, k) -> p("kinetic-" + name.lowercase().replace(' ', '-'), name, Category.KINETIC, base.copy(fx = TextFx(kinetic = k), shadow = true)) } +
            Depth3D.PRESETS.map { (name, d) -> p("depth-" + name.lowercase().replace(' ', '-'), name, Category.DEPTH, base.copy(fx = TextFx(depth = d), shadow = true)) } +
            Echo.PRESETS.map { (name, e) -> p("echo-" + name.lowercase().replace(' ', '-'), name, Category.ECHO, base.copy(fx = TextFx(echo = e), shadow = true)) }

    /** "No style": plain text with no stroke, shadow, box or word animation. Shown first in every row of the picker. */
    val NONE: Preset = Preset("none", "None", base.copy(outlineFraction = 0f, presetId = "none"), Category.CLASSIC)

    /** [preset]'s look on top of [current], keeping the track's font, position and speaker setting. */
    fun apply(current: SubtitleStyle, preset: Preset): SubtitleStyle =
        // Styles and effects combine: an effect preset changes only the effect, a style keeps the chosen effect.
        when (preset.category) {
            Category.TEXT_FX -> current.copy(fx = (current.fx ?: TextFx()).withBase(preset.style.fx ?: TextFx()))
            Category.DEPTH -> current.copy(fx = (current.fx ?: TextFx()).copy(depth = preset.style.fx?.depth ?: Depth3D()).takeIf { it.isOn })
            Category.ECHO -> current.copy(fx = (current.fx ?: TextFx()).copy(echo = preset.style.fx?.echo ?: Echo()).takeIf { it.isOn })
            Category.KINETIC -> current.copy(fx = (current.fx ?: TextFx()).copy(kinetic = preset.style.fx?.kinetic ?: KineticFx()).takeIf { it.isOn })
            else -> applyStyle(current, preset)
        }

    private fun applyStyle(current: SubtitleStyle, preset: Preset): SubtitleStyle = preset.style.copy(
            fx = current.fx, behind = current.behind,
            fontKey = current.fontKey, positionY = current.positionY, showSpeakers = current.showSpeakers,
            bold = current.bold, italic = current.italic, underline = current.underline,
            letterSpacing = current.letterSpacing, lineSpacing = current.lineSpacing,
        )
}
