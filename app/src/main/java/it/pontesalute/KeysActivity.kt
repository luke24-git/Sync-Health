package it.pontesalute

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject

/**
 * Accesso dalla pagina del servizio, dentro l'app. Apre la pagina sviluppatore (Strava, Oura,
 * Polar, Withings): l'utente accede con il suo account e, se non l'ha ancora, crea la sua app
 * sviluppatore. L'app legge Client ID e Client Secret dalla pagina, poi apre nella stessa finestra
 * l'autorizzazione e ne raccoglie il codice. Password e login restano nella pagina del servizio:
 * l'app non li vede.
 */
class KeysActivity : ComponentActivity() {

    /** Cosa serve per un servizio. */
    private class Service(
        val label: String,
        val devUrl: String,
        /** Da scrivere nell'app sviluppatore come indirizzo di ritorno. */
        val callback: String,
        val callbackLabel: String,
        val extra: String,
        /** Gli indirizzi di ritorno da intercettare. */
        val redirect: String,
    )

    companion object {
        const val EXTRA_SERVICE = "service"
        /** Indirizzo di ritorno con il codice di autorizzazione (risultato). */
        const val EXTRA_REDIRECT = "redirect"

        fun intent(context: Context, service: String) =
            Intent(context, KeysActivity::class.java).putExtra(EXTRA_SERVICE, service)

        /**
         * Cerca nella pagina Client ID e Client Secret: prima nei campi di testo con un'etichetta
         * adatta, poi nel testo visibile subito dopo le scritte "Client ID" e "Client Secret".
         * Un secret nascosto con dei pallini non viene letto finché non lo si mostra.
         */
        private const val FIND_JS = """
(function(){
  var out = {};
  function ok(v, min){ return v && v.length >= min && /[0-9]/.test(v) && !/[•*●]/.test(v); }
  var fields = document.querySelectorAll('input, textarea');
  for (var i = 0; i < fields.length; i++) {
    var e = fields[i]; var v = (e.value || '').trim();
    if (e.type === 'password' && !v) continue;
    var k = [e.name, e.id, e.getAttribute('aria-label'), e.placeholder,
             e.labels && e.labels[0] ? e.labels[0].innerText : ''].join(' ');
    if (/secret/i.test(k)) { if (!out.secret && ok(v, 16)) out.secret = v; }
    else if (/client.?id/i.test(k)) { if (!out.id && ok(v, 4)) out.id = v; }
  }
  var t = (document.body && document.body.innerText) || '';
  var m = t.match(/client\s*id\s*:?\s*([A-Za-z0-9._\-]{4,})/i);
  if (!out.id && m && ok(m[1], 4)) out.id = m[1];
  var s = t.match(/client\s*secret\s*:?\s*([A-Za-z0-9._\-]{16,})/i);
  if (!out.secret && s && ok(s[1], 16)) out.secret = s[1];
  return JSON.stringify(out);
})()
"""
    }

    private lateinit var service: Service
    private lateinit var key: String
    private lateinit var web: WebView
    private lateinit var found: TextView
    private lateinit var connect: Button
    private var id: String? = null
    private var secret: String? = null
    private var authorizing = false
    private val prefs by lazy { Prefs(this) }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        key = intent.getStringExtra(EXTRA_SERVICE) ?: return finish()
        service = when (key) {
            "STRAVA" -> Service(
                "Strava", "https://www.strava.com/settings/api", "localhost",
                "Authorization Callback Domain",
                "Se non hai ancora un'app API, creala: nome a piacere, Website http://localhost. " +
                    "Se il Client Secret è nascosto, tocca \"mostra\".",
                StravaApi.REDIRECT_URI,
            )
            else -> {
                val c = Cloud.valueOf(key)
                Service(
                    c.label, "https://" + c.devSite, Cloud.REDIRECT_URI, "Redirect URI / Callback URL",
                    "Se non hai ancora un'app sviluppatore, creala (nome a piacere), poi apri la sua " +
                        "pagina, dove si vedono Client ID e Client Secret. Se il secret è nascosto, mostralo.",
                    Cloud.REDIRECT_URI,
                )
            }
        }

        val pad = (12 * resources.displayMetrics.density).toInt()
        val banner = TextView(this).apply {
            text = "Accedi a ${service.label} con il tuo account. ${service.extra}\n" +
                "Come ${service.callbackLabel} scrivi: ${service.callback}"
            textSize = 13f
            setPadding(pad, pad, pad, pad / 2)
            setBackgroundColor(Color.parseColor("#E8EEF9"))
        }
        val copy = Button(this).apply {
            text = "Copia \"${service.callback}\""
            isAllCaps = false
            setOnClickListener {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("callback", service.callback))
                Toast.makeText(this@KeysActivity, "Copiato", Toast.LENGTH_SHORT).show()
            }
        }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (url.startsWith(service.redirect) || url.startsWith("pontesalute:")) {
                        finishWith(url)
                        return true
                    }
                    return false
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (url.startsWith(service.redirect)) finishWith(url) else scan()
                }
            }
        }
        found = TextView(this).apply {
            textSize = 13f
            setPadding(pad, pad / 2, pad, 0)
            text = "Sto cercando Client ID e Client Secret nella pagina…"
        }
        connect = Button(this).apply {
            text = "Collega ${service.label}"
            isEnabled = false
            setOnClickListener { authorize() }
        }
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, pad / 2)
            setBackgroundColor(Color.parseColor("#F3F3F7"))
            addView(found)
            addView(connect, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.END; marginEnd = pad })
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(banner, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(copy, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = pad })
            addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(bottom, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })
        web.loadUrl(service.devUrl)
        // La pagina può cambiare senza ricaricarsi (un clic su "mostra"): si ricontrolla ogni 2 secondi
        web.postDelayed(object : Runnable {
            override fun run() {
                if (isFinishing || authorizing) return
                scan()
                web.postDelayed(this, 2000)
            }
        }, 2000)
    }

    private fun scan() {
        if (authorizing) return
        web.evaluateJavascript(FIND_JS) { raw ->
            val o = runCatching { JSONObject(JSONObject("{\"v\":$raw}").getString("v")) }.getOrNull() ?: return@evaluateJavascript
            o.str("id")?.let { id = it }
            o.str("secret")?.let { secret = it }
            val i = id
            val s = secret
            found.text = when {
                i != null && s != null -> "Trovati: Client ID $i · Client Secret ••••${s.takeLast(4)}"
                i != null -> "Trovato il Client ID $i. Manca il Client Secret: mostralo nella pagina."
                else -> "Sto cercando Client ID e Client Secret nella pagina…"
            }
            connect.isEnabled = i != null && s != null
        }
    }

    /** Salva le chiavi e apre l'autorizzazione nella stessa finestra (l'accesso è già fatto). */
    private fun authorize() {
        val i = id ?: return
        val s = secret ?: return
        authorizing = true
        val uri: Uri = if (key == "STRAVA") {
            prefs.clientId = i
            prefs.clientSecret = s
            StravaApi(prefs).authorizeUri(inApp = true)
        } else {
            val auth = CloudAuth(prefs, Cloud.valueOf(key))
            auth.clientId = i
            auth.clientSecret = s
            auth.authorizeUri()
        }
        found.text = "Chiavi salvate. Ora consenti l'accesso a Sync-Health."
        connect.isEnabled = false
        web.loadUrl(uri.toString())
    }

    private fun finishWith(url: String) {
        if (isFinishing) return
        setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_REDIRECT, url))
        finish()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
