package dev.boy.finboy.core.ui.jelly

import android.app.Application
import android.graphics.RuntimeShader
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JellyBackdropShaderTest {
    @Test
    fun glassRefractionCompilesWithTheRimUniforms() {
        RuntimeShader(GlassRimAgsl).apply {
            setFloatUniform("resolution", 360f, 62f)
            setFloatUniform("cornerRadius", 31f)
            setFloatUniform("edgeWidth", 5f)
        }
    }

    @Test
    fun agslCompilesAndAcceptsTheUniformsUsedByTheBackdrop() {
        RuntimeShader(LavaLampAgsl).apply {
            setFloatUniform("resolution", 412f, 892f)
            setFloatUniform("verticalScale", 1.24f)
            for (name in listOf("top", "middle", "bottom")) {
                setFloatUniform(name, 0.1f, 0.04f, 0.2f, 1f)
            }
            repeat(4) { i ->
                setFloatUniform("bulb$i", 42f, 96f, 240f)
                setFloatUniform("tint$i", 0.4f, 0.2f, 0.8f, 0.3f)
            }
        }
    }
}
