package byosreal

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

class PreviewDecoderTest {
    @Test
    fun samplesLargeJpegsForReactionsWithoutUpscalingSmallImages() {
        val jpeg = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(400, 800, BufferedImage.TYPE_INT_RGB), "jpeg", this)
        }.toByteArray()
        val thumbnail = decodePreview(jpeg, 384)
        assertEquals(134, thumbnail.width)
        assertEquals(267, thumbnail.height)
        val post = decodePreview(jpeg, 1536)
        assertEquals(400, post.width)
        assertEquals(800, post.height)
    }
}
