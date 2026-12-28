package app.orchard.tv.ui.phone

import kotlin.math.roundToInt

/**
 * Turns the captured screen into the quick panel's frosted-glass backdrop.
 *
 * Like OriginOS, the large backdrop is the heavily blurred wallpaper itself, so its colors stay
 * visible through the glass. The blur is done at a small size so icons melt into soft color
 * clouds; a gentle contrast compression lifts dark areas and tames bright ones for white text,
 * and a light desaturation plus a subtle adaptive glass tint (picked from the wallpaper's average
 * color, with a faint top-to-bottom fade) give the frosted finish without flattening the scene.
 */
internal object PhoneQuickPanelBackdrop {
    /** The screenshot is downscaled this wide before blurring; the result is stretched back. */
    const val SMALL_WIDTH = 56
    const val BOX_BLUR_PASSES = 4
    const val BOX_BLUR_RADIUS = 4

    private const val LOCAL_DESATURATION = 0.15f
    private const val LOCAL_CONTRAST = 0.82f
    private const val LOCAL_LIFT = 14f
    private const val GLASS_TINT_BLEND = 0.18f
    private const val HUE_KEEP = 0.30f
    private const val MAX_HUE_SHIFT = 18f
    private const val MIN_BASE_LUMA = 116f
    private const val MAX_BASE_LUMA = 156f
    private const val TOP_SHADE = 0.96f
    private const val BOTTOM_SHADE = 1.045f

    internal data class AdaptiveTint(
        val topRed: Float,
        val topGreen: Float,
        val topBlue: Float,
        val bottomRed: Float,
        val bottomGreen: Float,
        val bottomBlue: Float,
    )

    private fun luma(red: Float, green: Float, blue: Float): Float =
        0.299f * red + 0.587f * green + 0.114f * blue

    /** Picks the adaptive top/bottom glass colors from the wallpaper's average RGB (0..255). */
    fun adaptiveTint(averageRgb: FloatArray): AdaptiveTint {
        require(averageRgb.size == 3) { "averageRgb must contain red, green and blue" }
        val red = averageRgb[0].coerceIn(0f, 255f)
        val green = averageRgb[1].coerceIn(0f, 255f)
        val blue = averageRgb[2].coerceIn(0f, 255f)
        val averageLuma = luma(red, green, blue)
        val baseLuma = (102f + 0.30f * averageLuma).coerceIn(MIN_BASE_LUMA, MAX_BASE_LUMA)
        fun tinted(channel: Float): Float =
            (baseLuma + ((channel - averageLuma) * HUE_KEEP).coerceIn(-MAX_HUE_SHIFT, MAX_HUE_SHIFT))
                .coerceIn(0f, 255f)
        val tintRed = tinted(red)
        val tintGreen = tinted(green)
        val tintBlue = tinted(blue)
        return AdaptiveTint(
            topRed = tintRed * TOP_SHADE,
            topGreen = tintGreen * TOP_SHADE,
            topBlue = tintBlue * TOP_SHADE,
            bottomRed = tintRed * BOTTOM_SHADE,
            bottomGreen = tintGreen * BOTTOM_SHADE,
            bottomBlue = tintBlue * BOTTOM_SHADE,
        )
    }

    /**
     * Grades the blurred [pixels] (ARGB, row-major, already box-blurred at a small size) in place.
     * Returns the adaptive tint used, which is also logged by the caller for diagnostics.
     */
    fun grade(pixels: IntArray, width: Int, height: Int): AdaptiveTint {
        if (pixels.isEmpty() || width <= 0 || height <= 0) {
            return adaptiveTint(floatArrayOf(136f, 136f, 136f))
        }
        var sumRed = 0L
        var sumGreen = 0L
        var sumBlue = 0L
        for (pixel in pixels) {
            sumRed += (pixel shr 16) and 0xFF
            sumGreen += (pixel shr 8) and 0xFF
            sumBlue += pixel and 0xFF
        }
        val count = pixels.size.toFloat()
        val tint = adaptiveTint(
            floatArrayOf(sumRed / count, sumGreen / count, sumBlue / count),
        )
        val rowDenominator = (height - 1).coerceAtLeast(1).toFloat()
        for (y in 0 until height) {
            val t = if (height == 1) 0.5f else y / rowDenominator
            val gradientRed = tint.topRed + (tint.bottomRed - tint.topRed) * t
            val gradientGreen = tint.topGreen + (tint.bottomGreen - tint.topGreen) * t
            val gradientBlue = tint.topBlue + (tint.bottomBlue - tint.topBlue) * t
            val row = y * width
            for (x in 0 until width) {
                val index = row + x
                val pixel = pixels[index]
                val red = ((pixel shr 16) and 0xFF).toFloat()
                val green = ((pixel shr 8) and 0xFF).toFloat()
                val blue = (pixel and 0xFF).toFloat()
                val localLuma = luma(red, green, blue)
                val localRed = (red + (localLuma - red) * LOCAL_DESATURATION) * LOCAL_CONTRAST + LOCAL_LIFT
                val localGreen = (green + (localLuma - green) * LOCAL_DESATURATION) * LOCAL_CONTRAST + LOCAL_LIFT
                val localBlue = (blue + (localLuma - blue) * LOCAL_DESATURATION) * LOCAL_CONTRAST + LOCAL_LIFT
                val outRed = (localRed * (1f - GLASS_TINT_BLEND) + gradientRed * GLASS_TINT_BLEND)
                    .roundToInt().coerceIn(0, 255)
                val outGreen = (localGreen * (1f - GLASS_TINT_BLEND) + gradientGreen * GLASS_TINT_BLEND)
                    .roundToInt().coerceIn(0, 255)
                val outBlue = (localBlue * (1f - GLASS_TINT_BLEND) + gradientBlue * GLASS_TINT_BLEND)
                    .roundToInt().coerceIn(0, 255)
                pixels[index] = (0xFF shl 24) or (outRed shl 16) or (outGreen shl 8) or outBlue
            }
        }
        return tint
    }
}
