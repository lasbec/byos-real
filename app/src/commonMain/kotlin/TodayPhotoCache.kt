package byosreal

import androidx.compose.ui.graphics.ImageBitmap

internal class TodayPhotoCache(private val maxPixels: Long = 8L * 1024 * 1024) {
    class Key(val postId: String, val camera: Camera)

    private val keys = mutableMapOf<Pair<String, Camera>, Key>()
    private val images = linkedMapOf<Key, ImageBitmap>()
    private var prompt: Long? = null
    private var visible = emptySet<String>()

    fun update(today: Updates?) {
        val start = today?.current?.start
        visible = if (today?.unlocked == true) today.posts.mapTo(mutableSetOf()) { it.id } else emptySet()
        keys.values.removeAll { start != prompt || it.postId !in visible }
        images.keys.removeAll { start != prompt || it.postId !in visible }
        prompt = start
    }

    fun key(postId: String, camera: Camera): Key? {
        if (postId !in visible) return null
        return keys.getOrPut(postId to camera) { Key(postId, camera) }
    }

    operator fun get(key: Key): ImageBitmap? {
        val image = images.remove(key) ?: return null
        images[key] = image
        return image
    }

    operator fun set(key: Key, image: ImageBitmap) {
        if (keys[key.postId to key.camera] !== key || image.pixels > maxPixels) return
        images.remove(key)
        images[key] = image
        var pixels = images.values.sumOf { it.pixels }
        while (pixels > maxPixels || images.size > 64) {
            pixels -= images.remove(images.keys.first())!!.pixels
        }
    }

    private val ImageBitmap.pixels get() = width.toLong() * height
}
