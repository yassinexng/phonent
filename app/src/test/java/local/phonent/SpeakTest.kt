package local.phonent

import android.Manifest
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SpeakTest {
    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).all() } } ?: emptyList())

    /** Speaking on the home page used to leave that page visible under the new chat. */
    @Test fun speakingFromHomeLeavesOnePage() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        val stage = MainActivity::class.java.getDeclaredField("stage").apply { isAccessible = true }.get(main) as ViewGroup
        assertEquals(1, stage.childCount)
        main.speak()
        val sheet = stage.getChildAt(stage.childCount - 1)
        sheet.all().filterIsInstance<EditText>().single().setText("Can you understand what I'm saying?")
        sheet.all().single { it.contentDescription == "Send what I said" }.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertEquals(1, stage.childCount)
    }

    /** Changing one permission used to jump the long list back to its top. */
    @Test fun changingAPageKeepsItsPlace() {
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        main.open { main.ui.scroll(View(main).apply { minimumHeight = 9000 }) }
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        fun page() = main.window.decorView.all().filterIsInstance<android.widget.ScrollView>().last()
        page().scrollTo(0, 700)
        assertEquals(700, page().scrollY)
        main.refresh()
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertEquals(700, page().scrollY)
    }

    @Test fun answersShowBoldWordsInsteadOfStars() {
        val ui = Robolectric.buildActivity(MainActivity::class.java).setup().get().ui
        val shown = ui.answer("## Ideas\n1. **Egg rice** - quick\n2 ** 3 is 8, 4 # 5")
        assertEquals("Ideas\n1. Egg rice - quick\n2 ** 3 is 8, 4 # 5", shown.toString())
        val bold = (shown as android.text.Spanned).getSpans(0, shown.length, android.text.style.StyleSpan::class.java)
        assertEquals(listOf("Ideas", "Egg rice"), bold.map { shown.substring(shown.getSpanStart(it), shown.getSpanEnd(it)) }.sorted().reversed())
    }
}
