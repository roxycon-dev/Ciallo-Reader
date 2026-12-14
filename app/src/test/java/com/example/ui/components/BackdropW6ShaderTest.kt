package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A corner must match that same corner rendered with its radius set on all four sides.
 * This exercises the packaged AGSL (including the padded refraction pass), not a second
 * Kotlin implementation of radiusAt. Four different radii catch both offset and quadrant errors.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackdropW6ShaderTest {
    @Test fun refraction() = checkCorners("RoundedRectRefractionShaderString", lens = true)
    @Test fun dispersion() = checkCorners("RoundedRectRefractionWithDispersionShaderString", lens = true)
    @Test fun highlight() = checkCorners("DefaultHighlightShaderString", lens = false)
    @Test fun ambient() = checkCorners("AmbientHighlightShaderString", lens = false)

    private fun checkCorners(program: String, lens: Boolean) {
        // Constants are emitted as fields; the non-constant dispersion string has a getter.
        // Accessing the compiled dependency keeps its implementation details internal.
        val shaders = Class.forName("com.kashif_e.backdrop.ShadersKt")
        val source = if (program.contains("Dispersion")) {
            shaders.getMethod("get$program").invoke(null)
        } else {
            shaders.getField(program).get(null)
        } as String
        val width = 96
        val height = 80
        val pad = if (lens) 5 else 0
        val stride = height + pad * 2
        val outWidth = width + pad * 2
        val corner = floatArrayOf(4f, 12f, 21f, 30f)
        val rows = listOf(corner) + corner.map { r -> FloatArray(4) { r } }
        val outHeight = stride * rows.size
        val node = RenderNode("asymmetric-sheet").apply { setPosition(0, 0, outWidth, outHeight) }
        val canvas = node.beginRecording(outWidth, outHeight)
        for (radii in rows) {
            val shader = RuntimeShader(source).apply {
                setFloatUniform("size", width.toFloat(), height.toFloat())
                setFloatUniform("cornerRadii", radii)
                if (lens) {
                    setFloatUniform("offset", -pad.toFloat(), -pad.toFloat())
                    setFloatUniform("refractionHeight", 10f)
                    setFloatUniform("refractionAmount", -14f)
                    setFloatUniform("depthEffect", 0f)
                    if (program.contains("Dispersion")) setFloatUniform("chromaticAberration", 1f)
                    setInputShader("content", LinearGradient(
                        0f, 0f, width.toFloat(), 17f, Color.BLACK, Color.WHITE, Shader.TileMode.CLAMP
                    ))
                } else {
                    setFloatUniform("angle", .31f)
                    setFloatUniform("falloff", 1.8f)
                    if (program.startsWith("Default")) setColorUniform("color", Color.WHITE)
                }
            }
            canvas.drawRect(0f, 0f, outWidth.toFloat(), stride.toFloat(), Paint().apply { this.shader = shader })
            canvas.translate(0f, stride.toFloat())
        }
        node.endRecording()
        val hardware = HardwareRenderer::class.java.getDeclaredMethod(
            "createHardwareBitmap", RenderNode::class.java,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
        ).invoke(null, node, outWidth, outHeight) as Bitmap
        val image = requireNotNull(hardware.copy(Bitmap.Config.ARGB_8888, false))
        try {
            for (i in corner.indices) {
                var error = 0
                var discriminatingPixels = 0
                for (dx in 0 until 30) for (dy in 0 until 30) {
                    val x = pad + if (i == 0 || i == 3) dx else width - 1 - dx
                    val y = pad + if (i < 2) dy else height - 1 - dy
                    // Refraction distorts the input color. Highlights encode intensity in
                    // alpha: their unpremultiplied RGB can be entirely black or white.
                    fun sample(row: Int): Int {
                        val color = image.getPixel(x, y + stride * row)
                        return if (lens) Color.red(color) else Color.alpha(color)
                    }
                    error = maxOf(error, abs(sample(0) - sample(i + 1)))
                    if (abs(sample(1) - sample(4)) > 4) discriminatingPixels++
                }
                assertTrue("$program corner $i: blank or radius-insensitive reference", discriminatingPixels > 20)
                assertTrue("$program corner $i: wrong radius (maximum channel error $error)", error <= 2)
            }
        } finally {
            image.recycle()
            hardware.recycle()
        }
    }
}
