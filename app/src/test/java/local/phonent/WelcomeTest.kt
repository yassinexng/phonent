package local.phonent

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WelcomeTest {
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun top(v: View, root: View): Int { var y = 0; var x = v; while (x !== root) { y += x.top; x = x.parent as View }; return y }

    /** The title of every page must be above the buttons, standing and lying down, without scrolling. */
    @Test fun titleIsVisible() {
        for (shape in listOf("w360dp-h720dp", "w360dp-h400dp", "w720dp-h330dp-land", "w800dp-h330dp-land")) {
            RuntimeEnvironment.setQualifiers("$shape-xhdpi")
            val control = Robolectric.buildActivity(MainActivity::class.java).create()
            val m = control.get()
            val screen = m.resources.displayMetrics
            for (n in 0..4) {
                val page = Welcome.page(m, n)
                page.measure(View.MeasureSpec.makeMeasureSpec(screen.widthPixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(screen.heightPixels, View.MeasureSpec.EXACTLY))
                page.layout(0, 0, screen.widthPixels, screen.heightPixels)
                val words = all(page).filterIsInstance<TextView>()
                val title = words.first()
                val next = words.last()
                assertTrue("$shape page $n", title.height > 0 && top(title, page) >= 0 && top(title, page) + title.height <= top(next, page))
            }
            control.destroy()
        }
    }
}
