package io.github.ankur17nith.fling

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Saves files from the laptop where the phone's own apps show them. */
object Received {
    private const val FOLDER = "Fling"

    /**
     * Photos and videos go to the gallery, everything else to Downloads. The
     * file only shows up once it is complete.
     */
    fun save(context: Context, name: String, input: InputStream): Uri {
        val safe = safeName(name)
        val type = typeOf(safe)
        return if (Build.VERSION.SDK_INT >= 29) saveToStore(context, safe, type, input)
        else saveToFolder(context, safe, type, input)
    }

    fun typeOf(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

    /** The laptop is trusted, but its file names can hold what Android does not allow. */
    fun safeName(name: String): String {
        val clean = name.map { if (it < ' ' || it in "\\/:*?\"<>|\u007f") '_' else it }.joinToString("").trim().trimStart('.')
        val dot = clean.lastIndexOf('.').takeIf { it > 0 && clean.length - it <= 20 } ?: clean.length
        // Android allows 255 bytes, and a letter can take up to four.
        var stem = clean.substring(0, dot)
        while (stem.encodeToByteArray().size > 200) stem = stem.dropLast(1)
        return (stem + clean.substring(dot)).ifEmpty { "file" }
    }

    private fun folderFor(type: String) = when {
        type.startsWith("image/") -> Environment.DIRECTORY_PICTURES
        type.startsWith("video/") -> Environment.DIRECTORY_MOVIES
        else -> Environment.DIRECTORY_DOWNLOADS
    }

    @RequiresApi(29)
    private fun saveToStore(context: Context, name: String, type: String, input: InputStream): Uri {
        val folder = folderFor(type)
        val collection = when (folder) {
            Environment.DIRECTORY_PICTURES -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            Environment.DIRECTORY_MOVIES -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val store = context.contentResolver
        val uri = attempt {
            store.insert(collection, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, type)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/$FOLDER")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })
        }
        try {
            copy(input, attempt { store.openOutputStream(uri) })
            attempt { store.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) }
        } catch (e: IOException) {
            discard(store, uri)
            throw e
        }
        return uri
    }

    private fun discard(store: ContentResolver, uri: Uri) = try {
        store.delete(uri, null, null)
    } catch (_: RuntimeException) {
        0 // Android removes unfinished files itself after some days.
    }

    /** Before Android 10 apps write to the shared folders themselves. */
    @Suppress("DEPRECATION")
    private fun saveToFolder(context: Context, name: String, type: String, input: InputStream): Uri {
        val folder = File(Environment.getExternalStoragePublicDirectory(folderFor(type)), FOLDER)
        val part = attempt {
            folder.mkdirs()
            File.createTempFile(".fling-", ".part", folder)
        }
        try {
            copy(input, attempt { part.outputStream() })
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            val target = generateSequence(0) { it + 1 }
                .map { File(folder, if (it == 0) name else name.substring(0, dot) + " ($it)" + name.substring(dot)) }
                // Creates the file only if the name is free.
                .first { file -> attempt { file.createNewFile() } }
            if (!part.renameTo(target)) {
                target.delete()
                throw NotSavedException()
            }
            return scan(context, target, type) ?: throw NotSavedException()
        } finally {
            part.delete()
        }
    }

    /** Tells the gallery about a new file, and returns the address it gave it. */
    private fun scan(context: Context, file: File, type: String): Uri? {
        val done = CountDownLatch(1)
        var found: Uri? = null
        MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf(type)) { _, uri ->
            found = uri
            done.countDown()
        }
        done.await(10, TimeUnit.SECONDS)
        return found
    }

    /** A failure here is the phone's, for example a full disk, and not the connection's. */
    private fun <T : Any> attempt(action: () -> T?): T = try {
        action() ?: throw NotSavedException()
    } catch (e: Exception) {
        throw e as? NotSavedException ?: NotSavedException(e)
    }

    private fun copy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        var complete = false
        try {
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                attempt { output.write(buffer, 0, n) }
            }
            complete = true
        } finally {
            try {
                output.close()
            } catch (e: IOException) {
                if (complete) throw NotSavedException(e)
            }
        }
    }
}
