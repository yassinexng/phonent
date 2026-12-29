package local.phonent

import android.Manifest
import android.content.pm.ActivityInfo
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** A restless person: random taps, typing, back and rotation over the whole app. No crash, and never two pages at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h914dp-420dpi")
class RestlessTest {
    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).all() } } ?: emptyList())
    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(700, TimeUnit.MILLISECONDS)

    private fun wander(seed: Int, steps: Int) {
        val dice = Random(seed)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        // Half of them have already seen the welcome pages.
        Look.prefs(RuntimeEnvironment.getApplication()).edit().putBoolean("welcomed", seed % 2 == 0).commit()
        val control = Robolectric.buildActivity(MainActivity::class.java).setup()
        val field = MainActivity::class.java.getDeclaredField("stage").apply { isAccessible = true }
        val sheet = MainActivity::class.java.getDeclaredField("voice").apply { isAccessible = true }
        val path = ArrayDeque<String>()
        settle()
        repeat(steps) {
            val main = control.get()
            if (main.isFinishing) return
            val dialog = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }
            val seen = (dialog?.window?.decorView ?: main.window.decorView).all().filter { it.isShown }
            val did = try {
                when (dice.nextInt(12)) {
                    0 -> if (dialog != null) { dialog.dismiss(); "close" } else if (field.get(main).let { it as ViewGroup }.childCount > 0) { main.goBack(); "back" } else "nothing"
                    1 -> { main.requestedOrientation = if (dice.nextBoolean()) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; control.configurationChange(); "rotate" }
                    2 -> seen.filterIsInstance<EditText>().randomOrNull(dice)?.let { it.setText("Test ${dice.nextInt(9)}"); "type" } ?: "nothing"
                    3 -> seen.filter { it.isLongClickable }.randomOrNull(dice)?.let { it.performLongClick(); "hold ${it.contentDescription}" } ?: "nothing"
                    else -> seen.filter { it.hasOnClickListeners() }.randomOrNull(dice)?.let { v -> val name = "tap ${v.contentDescription ?: v.all().filterIsInstance<android.widget.TextView>().joinToString(" ") { it.text }.take(40)}"; v.performClick(); name } ?: "nothing"
                }
            } catch (e: Throwable) { throw AssertionError("seed $seed after $path", e) }
            path += did; while (path.size > 8) path.removeFirst()
            settle()
            val stage = field.get(control.get()) as ViewGroup
            if (!control.get().isFinishing) assertEquals("seed $seed, pages after $path", if (sheet.get(control.get()) != null) 2 else 1, stage.childCount)
        }
    }

    @Test fun wanderA() { for (s in 1..6) wander(s, 60) }
}
