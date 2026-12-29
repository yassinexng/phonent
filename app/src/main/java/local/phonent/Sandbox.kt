package local.phonent

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** A blocked network load alone doesn't stop a link from opening another app. */
@SuppressLint("SetJavaScriptEnabled")
@Suppress("DEPRECATION")
internal fun WebView.offline(crashed: (() -> Unit)? = null) {
    settings.javaScriptEnabled = true
    settings.blockNetworkLoads = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.allowFileAccessFromFileURLs = false
    settings.allowUniversalAccessFromFileURLs = false
    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
    importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, request: android.webkit.WebResourceRequest) = true
        override fun shouldOverrideUrlLoading(v: WebView, url: String) = true
        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
            crashed?.invoke() ?: return super.onRenderProcessGone(v, d)
            return true
        }
    }
}

/** Runs JavaScript in a worker without internet, files or anything else from the phone, for at most five seconds. */
object Sandbox {
    private const val MARK = "phonent-result:"

    fun run(c: Context, code: String): String {
        val done = CompletableFuture<String>()
        val main = Handler(Looper.getMainLooper())
        var view: WebView? = null
        val source = JSONObject.quote(code).replace("</", "<\\/")
        val page = """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval' blob:; worker-src blob:"><script>
            const inside = 'const out=[];const show=v=>typeof v==="string"?v:(JSON.stringify(v)??String(v));console.log=(...a)=>out.push(a.map(show).join(" "));' +
              'onmessage=async e=>{let r;try{const v=await (0,eval)(e.data);if(v!==undefined&&!out.length)out.push(show(v));r=out.join("\\n")||"(no output)"}catch(x){r="Failed: "+x}postMessage(r)}';
            const w = new Worker(URL.createObjectURL(new Blob([inside], {type: 'text/javascript'})));
            const end = r => { w.terminate(); console.log('$MARK' + String(r).slice(0, 4000)) };
            w.onmessage = e => end(e.data); w.onerror = e => end('Failed: ' + e.message);
            setTimeout(() => end('Failed: the code took too long'), 5000);
            w.postMessage($source);</script>"""
        main.post {
            view = WebView(c).apply {
                offline { done.complete("Failed: the code used too much memory") }
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                        if (m.message().startsWith(MARK)) done.complete(m.message().removePrefix(MARK))
                        else if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) done.complete("Failed: ${m.message().take(300)}")
                        return true
                    }
                }
                loadDataWithBaseURL("https://sandbox.invalid/", page, "text/html", "utf-8", null)
            }
        }
        val result = runCatching { done.get(8, TimeUnit.SECONDS) }.getOrDefault("Failed: the code took too long")
        main.post { view?.destroy() }
        return result
    }
}
