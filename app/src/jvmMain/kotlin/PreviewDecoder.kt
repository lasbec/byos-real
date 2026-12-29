package byosreal

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

internal fun decodePreview(jpeg: ByteArray, maxDimension: Int): ImageBitmap {
    val reader = ImageIO.getImageReadersByFormatName("JPEG").next()
    try {
        return MemoryCacheImageInputStream(jpeg.inputStream()).use { input ->
            reader.input = input
            val largest = maxOf(reader.getWidth(0), reader.getHeight(0))
            val sample = (largest - 1) / maxDimension + 1
            val parameters = reader.defaultReadParam.apply { setSourceSubsampling(sample, sample, 0, 0) }
            reader.read(0, parameters).toComposeImageBitmap()
        }
    } finally {
        reader.dispose()
    }
}
