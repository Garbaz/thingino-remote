package io.github.garbaz.thinginoremote

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Copies recordings from the camera to the phone's Movies, one file at a time. [DownloadService] keeps the
 * app running meanwhile, as gigabytes take a while.
 */
class Downloads(private val app: Application, private val scope: CoroutineScope, private val controller: CameraController) {
    /** One file on the phone, of one or several [clips]. */
    private class File(val api: CameraApi, val prefix: String, val root: String, val clips: List<Clip>) {
        @Volatile
        var cancelled = false
    }

    /** The clips being downloaded or waiting for it, by path, with the share of each that has arrived. */
    val progress = mutableStateMapOf<String, Float>()

    /** All that was asked for since nothing was going on, in bytes, and how much of it has arrived. */
    var totalBytes by mutableLongStateOf(0L); private set
    var doneBytes by mutableLongStateOf(0L); private set

    private val waiting = ArrayDeque<File>()
    private var current: File? = null
    private var saved = 0
    private var only: String? = null

    /** Downloads each list of clips as one file. What is on its way already is left out. */
    fun add(api: CameraApi, prefix: String, root: String, files: List<List<Clip>>) {
        val new = files.filter { clips -> clips.none { it.path in progress } }
        if (new.isEmpty()) return
        for (clips in new) {
            clips.forEach { progress[it.path] = 0f }
            totalBytes += clips.sumOf { it.size }
            waiting += File(api, prefix, root, clips)
        }
        if (current == null) next()
    }

    /** Cancels the download that [clip] is part of. */
    fun cancel(clip: Clip) {
        waiting.filter { clip in it.clips }.forEach { waiting -= it; forget(it) }
        current?.takeIf { clip in it.clips }?.cancelled = true
    }

    fun cancelAll() {
        waiting.toList().forEach { waiting -= it; forget(it) }
        current?.cancelled = true
    }

    private fun forget(file: File) {
        file.clips.forEach { progress.remove(it.path) }
        totalBytes -= file.clips.sumOf { it.size }
    }

    private fun next() {
        val file = waiting.removeFirstOrNull()
        current = file
        if (file == null) {
            if (saved > 0) controller.message = "Saved ${if (saved == 1) only else "$saved files"} to Movies/${CameraController.DOWNLOAD_FOLDER}"
            saved = 0
            totalBytes = 0
            doneBytes = 0
            app.stopService(Intent(app, DownloadService::class.java))
            return
        }
        DownloadService.start(app)
        val before = doneBytes
        scope.launch {
            try {
                withContext(Dispatchers.IO) { if (file.clips.size == 1) copy(file, before) else join(file, before) }
                doneBytes = before + file.clips.sumOf { it.size }
                file.clips.forEach { progress.remove(it.path) }
            } catch (_: CancellationException) {
                forget(file)
                doneBytes = before
            } catch (e: IOException) {
                controller.fail("Download", e)
                forget(file)
                doneBytes = before
                // Without the camera, or without space, the others would fail as well.
                if (e !is AnswerException) cancelAll()
            } catch (e: RuntimeException) {
                // The extractor and muxer throw these for files they cannot handle.
                AppLog.warn("Download", e)
                controller.message = "Download: ${e.message ?: e.javaClass.simpleName}"
                forget(file)
                doneBytes = before
            } finally {
                next()
            }
        }
    }

    /** Tells apart the recordings of all cameras: the camera's name and the path below its recordings folder. */
    private fun name(file: File, clip: Clip) =
        listOf(file.prefix, clip.path.removePrefix(file.root).trim('/')).filter { it.isNotEmpty() }.joinToString("_").replace('/', '_')

    private fun copy(file: File, before: Long) {
        val clip = file.clips.single()
        val media = PendingMedia.video(app, name(file, clip))
        media.write { out ->
            CameraFile(file.api.http, file.api.filePath(clip.path)).copyTo(out) { arrived(file, clip, it, before) }
        }
        saved++
        only = clip.name
    }

    private fun join(file: File, before: Long) {
        var part: PendingMedia? = null
        var index = 0
        var read = 0L
        val passed = LongArray(file.clips.size) { i -> file.clips.take(i).sumOf { it.size } }
        val source = CameraDataSource.Factory(file.api.http, whole = true) { n ->
            read += n
            val clip = file.clips[index]
            arrived(file, clip, minOf(read, clip.size), before + passed[index])
        }
        var names = 0
        try {
            Joiner(source) { i ->
                part?.finish()
                val end = file.clips.last().start?.format(DateTimeFormatter.ofPattern("HH-mm-ss", Locale.ROOT))
                val base = name(file, file.clips[i]).substringBeforeLast('.')
                PendingMedia.video(app, base + (if (end == null) "_joined" else "_to_$end") + ".mp4").also { part = it; names++; only = it.name }.output
            }.join(file.clips.map { Uri.parse("http://${file.api.http.host}${file.api.filePath(it.path)}") }) { i ->
                if (file.cancelled) throw CancellationException()
                if (i != index) {
                    progress[file.clips[index].path] = 1f
                    index = i
                    read = 0
                }
            }
            part?.finish()
            saved += names
        } catch (e: Exception) {
            part?.discard()
            throw e
        }
    }

    private fun arrived(file: File, clip: Clip, bytes: Long, before: Long) {
        if (file.cancelled) throw CancellationException()
        val share = if (clip.size > 0) (bytes.toFloat() / clip.size).coerceAtMost(1f) else 0f
        // In steps one can see: each one redraws the list.
        if (share == 1f || share - (progress[clip.path] ?: 0f) >= 0.01f) {
            progress[clip.path] = share
            doneBytes = before + bytes
        }
    }
}

/** A new file in the phone's shared media, visible to other apps once it is complete. */
class PendingMedia(private val app: Application, collection: Uri, val name: String, type: String, folder: String) {
    private val uri = app.contentResolver.insert(collection, android.content.ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, type)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/${CameraController.DOWNLOAD_FOLDER}")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }) ?: throw IOException("Cannot create the file")

    private val file = app.contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("Cannot create the file")

    /** Can also be written at other places than its end, as MP4 needs. */
    val output = android.os.ParcelFileDescriptor.AutoCloseOutputStream(file)

    fun finish() {
        output.close()
        app.contentResolver.update(uri, android.content.ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    fun discard() {
        runCatching { output.close() }
        app.contentResolver.delete(uri, null, null)
    }

    /** Lets [block] write the whole file; if it fails, there is none. */
    fun write(block: (java.io.OutputStream) -> Unit) {
        try {
            block(output)
            finish()
        } catch (e: Exception) {
            discard()
            throw e
        }
    }

    companion object {
        fun video(app: Application, name: String) =
            PendingMedia(app, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, name, "video/mp4", Environment.DIRECTORY_MOVIES)
    }
}
