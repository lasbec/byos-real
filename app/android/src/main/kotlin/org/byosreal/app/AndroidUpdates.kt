package org.byosreal.app

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import byosreal.AppRelease
import byosreal.AppUpdates
import java.io.File
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal class AndroidUpdates(private val activity: MainActivity) : AppUpdates {
    private val preferences = activity.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val current = activity.packageManager.getPackageInfo(activity.packageName, 0)
    private val build = PackageInfoCompat.getLongVersionCode(current)
    override val installedVersion = "${current.versionName} ($build)"

    private suspend fun <T> fetch(url: String, read: suspend (HttpsURLConnection) -> T): T =
        withContext(Dispatchers.IO) {
            val request = URL(url).openConnection() as HttpsURLConnection
            try {
                request.connectTimeout = 10_000
                request.readTimeout = 30_000
                request.useCaches = false
                check(request.responseCode == 200 && request.url.protocol == "https")
                read(request)
            } finally {
                request.disconnect()
            }
        }

    override suspend fun available(manual: Boolean): AppRelease? {
        val now = System.currentTimeMillis()
        val previous = preferences.getLong("checked", 0)
        if (manual || now - previous !in 0L until 6 * 60 * 60 * 1000L) {
            preferences.edit().putLong("checked", now).apply()
            try {
                val latest = fetch(AppRelease.metadata) { connection ->
                    connection.inputStream.bufferedReader().use { reader ->
                        val buffer = CharArray(4096)
                        var size = 0
                        while (size < buffer.size) {
                            val count = reader.read(buffer, size, buffer.size - size)
                            if (count < 0) break
                            size += count
                        }
                        check(size < buffer.size)
                        json.decodeFromString<AppRelease>(String(buffer, 0, size))
                    }
                }
                preferences.edit().putString("latest", json.encodeToString(latest)).apply()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                preferences.edit().remove("checked").apply()
                throw cancelled
            } catch (error: Exception) {
                preferences.edit().putLong("checked", now - 5 * 60 * 60 * 1000L).apply()
                if (manual) throw error
            }
        }
        val release = json.decodeFromString<AppRelease>(preferences.getString("latest", null) ?: return null)
        return release.takeIf {
            it.versionCode > build && (manual || it.versionCode != preferences.getInt("dismissed", 0))
        }
    }

    override fun dismiss(release: AppRelease) {
        preferences.edit().putInt("dismissed", release.versionCode).apply()
    }

    override suspend fun install(release: AppRelease, progress: (Int) -> Unit) {
        val file = File(activity.cacheDir, "updates/byos-real.apk")
        fetch(release.apk) { connection ->
            val total = connection.contentLengthLong
            check(total in 1..256L * 1024 * 1024)
            file.parentFile?.mkdirs()
            var bytes = 0L
            var percent = 0
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val size = input.read(buffer)
                        if (size < 0) break
                        bytes += size
                        check(bytes <= total)
                        output.write(buffer, 0, size)
                        val next = (100 * bytes / total).toInt()
                        if (next != percent) {
                            percent = next
                            withContext(Dispatchers.Main) { progress(next) }
                        }
                    }
                }
            }
            check(bytes == total)
            val apk = checkNotNull(activity.packageManager.getPackageArchiveInfo(file.path, 0))
            check(apk.packageName == activity.packageName && apk.versionName == release.version &&
                PackageInfoCompat.getLongVersionCode(apk) == release.versionCode.toLong())
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", file)
        activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }
}
