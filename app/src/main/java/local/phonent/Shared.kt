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
    override fun onCreate() = true.also { runCatching { Backup.recover(context!!) }.onFailure { android.util.Log.w("Phonent", "restore not recovered", it) } }
    private fun find(uri: Uri) = file(context!!, uri.lastPathSegment ?: throw FileNotFoundException())
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(find(uri), ParcelFileDescriptor.parseMode(mode))
    override fun getType(uri: Uri) = Documents.mime(uri.lastPathSegment.orEmpty())
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { find(uri).let { addRow(arrayOf<Any>(title(it.name), it.length())) } }
    override fun insert(uri: Uri, v: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        private fun dir(c: Context) = File(c.filesDir, "shared").apply { mkdirs() }
        /** Only a plain name inside the folder is accepted. */
        fun file(c: Context, name: String) = File(dir(c), File(name).name)
        fun uri(c: Context, name: String): Uri = Uri.Builder().scheme("content").authority(c.packageName + ".files").appendPath(name).build()
        /** Saved names start with a number that keeps them apart. */
        fun fresh(c: Context, name: String) = file(c, System.currentTimeMillis().toString(36) + "_" + name.replace(Regex("[^\\p{L}\\p{N}. -]"), "").trim().take(60).ifEmpty { "file" })
        fun title(name: String) = name.substringAfter('_')

        /** Keeps a copy with the chat, so it is still there tomorrow. */
        fun keep(c: Context, from: Uri): File? = runCatching {
            if (from.authority == c.packageName + ".files") return file(c, from.lastPathSegment!!)
            val name = if (from.scheme == "file") File(from.path!!).name else c.contentResolver.query(from, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)!!.use {
                it.moveToFirst(); if (it.getLong(1) > 80_000_000) return null; it.getString(0) }
            fresh(c, name).also { out -> c.contentResolver.openInputStream(from)!!.use { i -> out.outputStream().use(i::copyTo) } }
        }.getOrNull()

        fun open(c: Context, name: String) = Intent(Intent.ACTION_VIEW).setDataAndType(uri(c, name), Documents.mime(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        fun share(c: Context, name: String): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND).setType(Documents.mime(name)).putExtra(Intent.EXTRA_STREAM, uri(c, name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
        fun download(c: Context, name: String) {
            val at = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, title(name)); put(MediaStore.Downloads.MIME_TYPE, Documents.mime(name)); put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS) }) ?: error("The phone refused the file")
            c.contentResolver.openOutputStream(at)!!.use { o -> file(c, name).inputStream().use { it.copyTo(o) } }
        }
    }
}
