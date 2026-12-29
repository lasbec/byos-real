package byosreal

enum class MemorySelection { YEAR, MONTH, POST, FRONT, REAR }

class MemoryDownload(memory: Memory, selection: MemorySelection) {
    private val date = memory.date.also { require(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(it)) }
    private val id = resourceId(memory.post.id)
    private val period = when (selection) {
        MemorySelection.YEAR -> date.take(4)
        MemorySelection.MONTH -> date.take(7)
        else -> null
    }
    private val camera = when (selection) {
        MemorySelection.FRONT, MemorySelection.REAR -> selection.name.lowercase()
        else -> null
    }
    internal val path = period ?: id + (camera?.let { "?camera=$it" } ?: "")
    val type = if (camera == null) "application/zip" else "image/jpeg"
    val name = if (period != null) "memories_${period.replace('-', '_')}.zip"
        else "${date.replace('-', '_')}_$id" + (camera?.let { "_$it.jpg" } ?: ".zip")
}

typealias MemoryTransfer = suspend (write: (ByteArray, Int) -> Unit) -> Unit
