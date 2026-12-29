package local.phonent

import android.app.Activity
import android.app.Dialog
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.view.View
import android.view.WindowManager

/** Hide the content and its separate dialog windows before a stopped task can return. */
abstract class PrivateActivity : Activity() {
    private var locked = false
    private var prompt: CancellationSignal? = null
    private val pending = mutableListOf<() -> Unit>()
    private val sheets = java.util.WeakHashMap<Dialog, Unit>()
    private val content get() = requireViewById<View>(android.R.id.content)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        locked = Options.on(this, Options.appLock)
        secure()
        if (locked) { Words.load(this); content.visibility = View.INVISIBLE }
    }

    /** Pages with a password or key on screen now. */
    private var secrets = 0
    /** No screenshots, recordings or recent-apps preview while the lock is on or a secret is on the page. */
    internal fun secure() {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        if (secrets > 0 || Options.on(this, Options.appLock)) window.addFlags(flag) else window.clearFlags(flag)
    }
    internal val guarded: Boolean get() = secrets > 0 || Options.on(this, Options.appLock)
    internal fun hideFromScreenshots(view: View) = view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { secrets++; secure() }
        override fun onViewDetachedFromWindow(v: View) { secrets--; secure() }
    })

    protected fun afterUnlock(action: () -> Unit) {
        if (locked) pending.add(action) else action()
    }

    internal fun showSheet(dialog: Dialog) = afterUnlock {
        sheets[dialog] = Unit
        dialog.show()
    }

    private fun cover() {
        if (Options.on(this, Options.appLock) && !locked) {
            locked = true
            content.visibility = View.INVISIBLE
            for (dialog in sheets.keys.filter { it.isShowing }) {
                dialog.hide()
                pending.add { if (dialog.window?.decorView?.isAttachedToWindow == true) dialog.show() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        secure()
        cover() // The lock may have been enabled from another task.
    }

    override fun onStop() {
        secure()
        cover()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (locked && prompt == null && credential == null && !isFinishing) authenticate("Unlock Phonent") { ok -> if (ok) unlock() else finish() }
    }

    private fun unlock() {
        locked = false
        content.visibility = View.VISIBLE
        pending.toList().also { pending.clear() }.forEach { it() }
    }

    /** Android 10 can only ask for the screen lock on a page of its own. */
    private var credential: ((Boolean) -> Unit)? = null
    protected fun ownerPage(title: String, about: String?, result: (Boolean) -> Unit) {
        if (credential != null) return result(false)
        val page = getSystemService(android.app.KeyguardManager::class.java).createConfirmDeviceCredentialIntent(Words.say(title), about)
        fun failed(why: String) { android.widget.Toast.makeText(this, Words.say(why), android.widget.Toast.LENGTH_LONG).show(); result(false) }
        if (page == null) return failed("Set a screen lock on this phone first")
        credential = result
        try { @Suppress("DEPRECATION") startActivityForResult(page, CREDENTIAL) }
        catch (_: Exception) { credential = null; failed("No app can open that") }
    }

    /** True when this was the answer of that page. The owner has just proved who they are, so the app opens too. */
    protected fun confirmed(request: Int, code: Int): Boolean {
        if (request != CREDENTIAL) return false
        val answer = credential
        credential = null
        answer?.invoke(code == RESULT_OK)
        if (code == RESULT_OK && locked) unlock()
        return true
    }
    private companion object { const val CREDENTIAL = 10 }

    internal fun authenticate(title: String, result: (Boolean) -> Unit) {
        if (android.os.Build.VERSION.SDK_INT < 30) return ownerPage(title, null, result)
        val kinds = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (getSystemService(BiometricManager::class.java).canAuthenticate(kinds) != BiometricManager.BIOMETRIC_SUCCESS) {
            android.widget.Toast.makeText(this, Words.say("Set a screen lock on this phone first"), android.widget.Toast.LENGTH_LONG).show()
            return result(false)
        }
        val signal = CancellationSignal()
        prompt = signal
        BiometricPrompt.Builder(this).setTitle(Words.say(title)).setAllowedAuthenticators(kinds).build()
            .authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                private fun complete(ok: Boolean) {
                    if (signal !== prompt || isFinishing || isDestroyed) return
                    prompt = null
                    result(ok)
                }
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) = complete(true)
                override fun onAuthenticationError(code: Int, why: CharSequence) {
                    // Android itself stops the prompt when the screen turns off. Ask again on return.
                    if (code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED) { if (signal === prompt) prompt = null } else complete(false)
                }
            })
    }

    override fun onDestroy() {
        prompt?.cancel()
        prompt = null
        super.onDestroy()
    }
}
