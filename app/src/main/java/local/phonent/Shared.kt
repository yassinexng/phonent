package local.phonent

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** Files made in chats: attachments, camera pictures and documents. Another app sees one only after the person opens or shares it. */
class Shared : ContentProvider() {
    /** Android creates this before any other part of the app, so an unfinished restore is put right first. */
    override fun onCreate() = true.also {
        runCatching { Backup.recover(context!!) }.onFailure { android.util.Log.w("Phonent", "restore not recovered") }
        clean(context!!)
    }
    private fun find(uri: Uri) = file(context!!, uri.lastPathSegment ?: throw FileNotFoundException())
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(find(uri), ParcelFileDescriptor.parseMode(mode))
    override fun getType(uri: Uri) = Documents.mime(uri.lastPathSegment.orEmpty())
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { find(uri).let { addRow(arrayOf<Any>(title(it.name), it.length())) } }
    override fun insert(uri: Uri, v: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        private fun dir(c: Context) = File(c.filesDir, "shared").apply { mkdirs() }
        private fun temp(c: Context) = File(c.cacheDir, "sharing").apply { mkdirs() }
        fun temporary(c: Context, name: String) = File.createTempFile("temp-", "_$name", temp(c))
        fun clean(c: Context) {
            val cutoff = System.currentTimeMillis() - 86_400_000L
            temp(c).listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
        }

        // Never lend Phonent's own contacts/media permissions to an app sending an intent.
        fun granted(c: Context, uri: Uri, write: Boolean = false): Boolean {
            val authority = uri.authority ?: return false
            if (uri.scheme != "content" || authority.substringAfterLast('@') == c.packageName + ".files") return false
            val flag = if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else Intent.FLAG_GRANT_READ_URI_PERMISSION
            return c.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(), flag) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }

        /** Only a plain name inside the folder is accepted. */
        fun file(c: Context, name: String): File {
            if (name.isBlank() || name == "." || name == ".." || name != File(name).name) throw FileNotFoundException()
            return File(if (name.startsWith("temp-")) temp(c) else dir(c), name)
        }
        fun discard(c: Context, uri: Uri?) {
            if (uri?.authority == c.packageName + ".files" && uri.lastPathSegment?.startsWith("temp-") == true)
                file(c, uri.lastPathSegment!!).delete()
        }
        fun uri(c: Context, name: String): Uri = Uri.Builder().scheme("content").authority(c.packageName + ".files").appendPath(name).build()
        /** Saved names start with a number that keeps them apart. */
        fun fresh(c: Context, name: String): File {
            val clean = name.replace(Regex("[^\\p{L}\\p{N}. -]"), "").trim()
            // A long name keeps its ending, which says what kind of file it is.
            val ending = clean.substringAfterLast('.', "").let { if (it.length in 1..8 && it.length < clean.length - 1) ".$it" else "" }
            return file(c, System.currentTimeMillis().toString(36) + "_" + (clean.removeSuffix(ending).take(60 - ending.length) + ending).ifEmpty { "file" })
        }
        fun title(name: String) = name.substringAfter('_')

        /** Keeps a copy with the chat, so it is still there tomorrow. */
        fun keep(c: Context, from: Uri): File? = runCatching {
            if (from.authority == c.packageName + ".files" && from.lastPathSegment?.startsWith("temp-") != true) return file(c, from.lastPathSegment!!)
            val name = if (from.scheme == "file") File(from.path!!).name else c.contentResolver.query(from, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)!!.use {
                it.moveToFirst(); if (it.getLong(1) > 80_000_000) return null; it.getString(0) }
            val part = temporary(c, "part")
            try {
                c.contentResolver.openInputStream(from)!!.use { input -> part.outputStream().use { output ->
                    val buffer = ByteArray(32768)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= 80_000_000)
                        output.write(buffer, 0, count)
                    }
                } }
                fresh(c, name).also { check(part.renameTo(it)); discard(c, from) }
            } finally { part.delete() }
        }.getOrNull()

        fun open(c: Context, name: String) = Intent(Intent.ACTION_VIEW).setDataAndType(uri(c, name), Documents.mime(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        fun share(c: Context, name: String): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND).setType(Documents.mime(name)).putExtra(Intent.EXTRA_STREAM, uri(c, name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
        fun download(c: Context, name: String) {
            val at = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, title(name)); put(MediaStore.Downloads.MIME_TYPE, Documents.mime(name)); put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS) }) ?: error("The phone refused the file")
            try { c.contentResolver.openOutputStream(at)!!.use { o -> file(c, name).inputStream().use { it.copyTo(o) } } }
            catch (e: Exception) { c.contentResolver.delete(at, null, null); throw e } // No half file in Downloads.
        }
    }
}
