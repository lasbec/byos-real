package byosreal

import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal suspend fun checkMemoryExports(owner: ByosClient, friend: ByosClient, memory: Memory) {
    suspend fun download(selection: MemorySelection): ByteArray {
        val output = ByteArrayOutputStream()
        owner.download(MemoryDownload(memory, selection)) { bytes, count -> output.write(bytes, 0, count) }
        return output.toByteArray()
    }
    val prefix = "${memory.date.replace('-', '_')}_${memory.post.id}"
    val front = owner.photo(memory.post.id, Camera.FRONT)
    val rear = owner.photo(memory.post.id, Camera.REAR)
    assertContentEquals(front, download(MemorySelection.FRONT))
    assertContentEquals(rear, download(MemorySelection.REAR))
    for (selection in listOf(MemorySelection.YEAR, MemorySelection.MONTH, MemorySelection.POST)) {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(download(selection).inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                check(entry.name !in entries)
                entries[entry.name] = zip.readBytes()
            }
        }
        val expected = mutableMapOf("${prefix}_front.jpg" to front, "${prefix}_rear.jpg" to rear)
        if (memory.post.title.isNotEmpty()) expected["${prefix}_title.txt"] = memory.post.title.encodeToByteArray()
        assertEquals(expected.keys, entries.keys)
        expected.forEach { (name, data) -> assertContentEquals(data, entries[name]) }
    }
    for (selection in listOf(MemorySelection.POST, MemorySelection.FRONT)) {
        assertEquals(404, assertFailsWith<ApiError> {
            friend.download(MemoryDownload(memory, selection)) { _, _ -> error("Other member's photos") }
        }.status)
    }
}
