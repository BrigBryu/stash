package io.github.brigbryu.stash

import android.graphics.Typeface

/** Every color and size in one place. Sizes are dp unless noted. */
object Theme {
    val bg = 0xFF282828.toInt()
    val bgAlt = 0xFF3C3836.toInt()
    val border = 0xFF504945.toInt()
    val fg = 0xFFEBDBB2.toInt()
    val fgDim = 0xFFA89984.toInt()
    val accent = 0xFFFABD2F.toInt()

    const val borderPx = 2      // px, not dp
    const val pad = 12
    const val textSize = 16f    // sp
    const val smallText = 13f   // sp
    const val bigText = 24f     // sp, song title on the player screen
    const val controlText = 28f // sp, player screen buttons
    const val playBox = 72      // play/pause square on the player screen
    const val swipeClose = 80   // drag this far down to close the player screen
    val font: Typeface = Typeface.MONOSPACE
    const val coverSize = 48
    const val bigCover = 240    // cover at the top of an open playlist

    // Bottom bar labels. \uFE0E asks for the plain text form, not a color emoji.
    const val shuffle = "\u21C4"           // ⇄
    const val prev = "\u23EE\uFE0E"       // ⏮
    // Play/pause are drawn shapes (PlayIcon); no font glyph pair looks right. Size is a fraction of the text size.
    const val playIconScale = 0.57f
    const val next = "\u23ED\uFE0E"       // ⏭
    const val repeat = "\u21BB"            // ↻
    const val repeatOne = "\u21BB1"        // ↻1
}
