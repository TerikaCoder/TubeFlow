package com.tubeflow.app.data.settings

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException

/**
 * Stores user-imported cookies.txt in the app's private files directory. The contents
 * are never logged anywhere.
 */
class CookieStore(context: Context) {
    private val filesDir: File = context.applicationContext.filesDir

    fun cookieFile(): File = File(filesDir, "cookies.txt")

    fun exists(): Boolean = cookieFile().isFile && cookieFile().length() > 0L

    /**
     * Copies a document chosen through the Storage Access Framework into a private
     * temporary file for validation. Throws [IOException] on failure.
     */
    fun copyToTemp(uri: Uri, resolver: (Uri) -> java.io.InputStream?): File {
        val temp = File(filesDir, "cookies_import.tmp")
        if (temp.exists()) temp.delete()
        val input = resolver(uri) ?: throw IOException("Could not open the selected file.")
        input.use { source ->
            temp.outputStream().use { target ->
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > 2L * 1024L * 1024L) {
                        throw IOException("The cookie file is too large (limit 2 MB).")
                    }
                    target.write(buffer, 0, read)
                }
            }
        }
        return temp
    }

    /** Promotes a validated temp file to the real cookies.txt location. */
    fun commit(temp: File): File {
        val finalFile = cookieFile()
        if (finalFile.exists()) finalFile.delete()
        if (!temp.renameTo(finalFile)) {
            temp.copyTo(finalFile, overwrite = true)
            temp.delete()
        }
        return finalFile
    }

    fun delete() {
        val file = cookieFile()
        if (file.exists()) file.delete()
        val temp = File(filesDir, "cookies_import.tmp")
        if (temp.exists()) temp.delete()
    }
}
