package local.phonent

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import java.io.File

/** Test build only: uses the test runner's model from the start, also when the app is opened by hand. */
class TestModel : ContentProvider() {
    override fun onCreate(): Boolean {
        val file = File("/data/local/tmp/phonent/model.litertlm")
        if (file.canRead()) { Brain.get(context!!.applicationContext).testModel = file; Computer.tunnel = true }
        return true
    }
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(u: Uri) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
