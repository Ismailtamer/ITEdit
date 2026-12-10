package dev.itedit.core.project

/**
 * Elements (P3-06c): emoji, stickers, shapes and callout badges, added as title clips on a text lane so they move,
 * scale, rotate, keyframe and animate like any title. Our own catalog; emoji are drawn by the phone's emoji font.
 */
object Elements {
    enum class Category(val label: String) { EMOJI("Emoji"), STICKERS("Stickers"), SHAPES("Shapes"), CALLOUTS("Callouts") }

    data class Element(val name: String, val category: Category, val style: TitleStyle)

    private fun emoji(e: String, c: Category) = Element(e, c, TitleStyle(text = e, sizeFraction = 0.14f, shadow = false, animIn = TitleAnim.POP, animOut = TitleAnim.FADE))

    private fun shape(name: String, shape: TitleShape, color: Int, size: Float) = Element(
        name, Category.SHAPES,
        TitleStyle(text = "", shadow = false, animIn = TitleAnim.POP, animOut = TitleAnim.FADE, blocks = listOf(TitleBlock(shape = shape, color = color, sizeFraction = size, offsetY = 0f))),
    )

    private fun callout(text: String, color: Int, box: Int) = Element(
        text, Category.CALLOUTS,
        TitleStyle(
            text = text, sizeFraction = 0.055f, color = color, boxColor = box, boxRadius = 1f, boxPadX = 0.6f, boxPadY = 0.3f,
            bold = true, uppercase = true, letterSpacing = 0.06f, shadow = false, animIn = TitleAnim.POP, animOut = TitleAnim.ZOOM,
        ),
    )

    val ALL: List<Element> = buildList {
        "😀 😂 🤣 😍 🥰 😎 🤩 🥳 😮 😱 😭 😡 🤔 🙄 😴 🤯 😇 🤗 🙏 👍 👎 👏 🙌 💪 👀 👋 ✌️ 🤝".split(' ').forEach { add(emoji(it, Category.EMOJI)) }
        "❤️ 💔 🔥 ✨ ⭐ 🌟 💯 ✅ ❌ ⚠️ ❗ ❓ 👉 👈 👆 👇 ➡️ ⬅️ ⬆️ ⬇️ 📍 🎉 🎁 🎵 📢 💡 🚀 💰 📌 🔔 ⏰ 📷 🎬 🌙 ☀️ 🌈 🕌 ☪️".split(' ')
            .forEach { add(emoji(it, Category.STICKERS)) }
        val black = 0x99000000.toInt()
        add(shape("Bar", TitleShape.BAR, 0xFFFFE14D.toInt(), 0.012f))
        add(shape("Dark bar", TitleShape.BAR, black, 0.05f))
        add(shape("Box", TitleShape.BOX, black, 0.3f))
        add(shape("White box", TitleShape.BOX, 0xCCFFFFFF.toInt(), 0.3f))
        add(shape("Circle", TitleShape.CIRCLE, 0xFFFF3B30.toInt(), 0.2f))
        add(shape("Dot", TitleShape.CIRCLE, 0xFFFFE14D.toInt(), 0.05f))
        val white = 0xFFFFFFFF.toInt()
        add(callout("New", white, 0xFFFF3B30.toInt()))
        add(callout("Sale", 0xFF000000.toInt(), 0xFFFFE14D.toInt()))
        add(callout("Live", white, 0xFFFF2D55.toInt()))
        add(callout("Subscribe", white, 0xFFE00000.toInt()))
        add(callout("Follow", white, 0xFF0A84FF.toInt()))
        add(callout("Breaking", white, 0xFF3D3D3D.toInt()))
        add(callout("Tip", 0xFF000000.toInt(), 0xFF7CF29C.toInt()))
        add(callout("Wait for it", white, 0xFF5E5CE6.toInt()))
    }

    fun of(category: Category): List<Element> = ALL.filter { it.category == category }
}
