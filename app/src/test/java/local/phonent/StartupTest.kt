package local.phonent

import android.os.Build
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

// A missing offline image must not prevent the other SDKs from starting.
@Config(sdk = [29]) class Startup29Test : StartupTest()
@Config(sdk = [31]) class Startup31Test : StartupTest()
@Config(sdk = [33]) class Startup33Test : StartupTest()
@Config(sdk = [36]) class Startup36Test : StartupTest()

@RunWith(RobolectricTestRunner::class)
abstract class StartupTest {
    private fun View.shows(match: (View) -> Boolean): Boolean = isShown &&
        (match(this) || (this is ViewGroup && (0 until childCount).any { getChildAt(it).shows(match) }))

    @Test fun homeSettingsAndChat() {
        Look.prefs(RuntimeEnvironment.getApplication()).edit().putBoolean("welcomed", true).commit()
        val control = Robolectric.buildActivity(MainActivity::class.java).setup()
        val main = control.get()
        fun screen(): View {
            shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
            return main.window.decorView
        }
        assertTrue(screen().shows { it.contentDescription == Words.say("All chats") })
        main.open { Settings.page(main) }
        assertTrue(screen().shows { it is TextView && it.text.toString() == Words.say("Language") })
        if (Build.VERSION.SDK_INT < 33) {
            main.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            main.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        } else main.goBack()
        assertTrue(screen().shows { it.contentDescription == Words.say("All chats") })
        main.chat(draft = "Draft")
        assertTrue(screen().shows { it is EditText && it.text.toString() == "Draft" })
        control.pause().stop().destroy()
    }
}
