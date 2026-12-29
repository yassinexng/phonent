package local.phonent

import java.text.Normalizer
import java.time.LocalDateTime

/** Small offline apps. Only match a whole description, not a tool mentioned in passing. */
object Parts {
    private const val PLAIN = "(?:simple|small|little|tiny|new|nice|good|fun|basic|quick|mini)"
    // After one of these words the sentence is about something else than the app to make.
    private const val JOINING = "about|of|for|with|without|on|in|at|to|from|by|per|before|after|during|and|or|that|which|who|what|when|where|how|if|the|an?|my|this|these|every|each|is|was|like"
    private class Language(val code: String, lead: String, app: String, units: String, val water: String, other: String, middle: String, kinds: String, start: String) {
        val prefix = Regex("^(?:(?:$lead) )?$app")
        val duration = Regex("(?:for |de |pour |لمدة |por )?([0-9]{1,4}) ($units)")
        // A wider match can offer the catalogue, never create anything. Only a few words may stand between the verb and the app.
        val request = Regex("^(?:(?:$lead|$other) (?:$middle)(?:$kinds)(?: |$)|(?:$start))")
    }
    private val languages = listOf(
        Language("en", "(?:(?:can|could) you )?(?:make|build|create|give)(?: me)?|i (?:want|need)",
            "(?:a |an )?(?:simple |small )?(?:(?:app|application) (?:(?:that|to|for|which) )?(?:a |an )?)?", "minutes?|mins?|seconds?|secs?", "Glasses of water",
            "change|edit|update|design|code|write(?= an? (?:$PLAIN )*(?:app|application|game)(?: (?:that|to|for|which) |$))|i want (?:you )?to (?:make|build|create)(?: me)?",
            "(?:an?|my|one|some|another) (?:(?!(?:$JOINING) )\\S+ ){0,2}|(?:$PLAIN ){0,2}",
            "(?:app|application|game|tracker|calculator|counter|timer|converter)(?! (?:plans?|ideas?|names?|nights?|reviews?|scores?|results?|store)(?: |$))",
            "(?:an? )?(?:$PLAIN )*(?:app|application|game) (?:to|for) "),
        Language("fr", "(?:fais|cree|fabrique)(?: moi)?|je (?:veux|voudrais)",
            "(?:un |une )?(?:petit |petite )?(?:(?:appli|application) (?:(?:qui|pour|de) )?)?", "minutes?|min|secondes?|sec", "Verres d’eau",
            "modifie|change|je (?:veux|voudrais) (?:creer|faire|fabriquer)|je (?:veux|voudrais) que tu (?:me )?(?:crees|fasses|fabriques)",
            "(?:(?:une?|mon|ma) )?(?:(?:petite?|simple|nouvel|nouvelle|nouveau|autre|bonne?|jolie?|super|mini) ){0,2}",
            "appli|application|jeu|compteur|minuteur|convertisseur", "(?:une? )?(?:(?:petite?|simple) )*(?:appli|application|jeu) pour "),
        Language("ar", "(?:انشي|اصنع|اعمل|صمم|ابني)(?: لي)?|اريد",
            "(?:تطبيقا? |برنامجا? )?(?:بسيطا? )?(?:يمكنه )?", "دقايق|دقيقة|ثواني?|ثانية", "أكواب الماء",
            "عدل|غير|اريد (?:انشاء|عمل|صنع)|اريد (?:منك )?ان (?:تنشي|تصنع|تعمل|تصمم)(?: لي)?", "",
            "تطبيق[اي]?|برنامجا?|لعبة|عدادا?|موقتا?", "(?:تطبيقا?|برنامجا?|لعبة) ل"),
        Language("es", "(?:crea|haz|construye)(?:me)?|quiero|necesito",
            "(?:un |una )?(?:(?:app|aplicacion) (?:(?:que|para|de) )?)?", "minutos?|min|segundos?|seg", "Vasos de agua",
            "cambia|modifica|quiero (?:crear|hacer)|quiero que (?:me )?(?:crees|hagas)",
            "(?:(?:una?|mi) )?(?:(?:pequen[oa]|simple|sencill[oa]|nuev[oa]|otr[oa]|buen|buena|bonit[oa]|mini) ){0,2}",
            "app|aplicacion|juego|contador|temporizador|conversor", "(?:una? )?(?:(?:pequen[oa]|simple|sencill[oa]) )*(?:app|aplicacion|juego) para ")
    )

    // The columns follow the language order above, after accent and punctuation folding.
    private val patterns = mapOf(
        "bill" to listOf(
            "bill splitter|split(?:s|ting)? (?:a |the |my )?(?:bills?|check|expenses)",
            "(?:partag(?:e|er)|divis(?:e|er)|repart(?:it|ir)) (?:l addition|la facture|les depenses)|partage (?:de l addition|de facture)",
            "(?:ل?تقسيم|يقسم|ل?تقاسم|ل?توزيع) (?:الفاتورة|فاتورة|الحساب|المصاريف)",
            "(?:divid(?:e|a|ir)|repart(?:e|a|ir)) (?:la cuenta|la factura|los gastos)|divisor de cuentas?"),
        "tip" to listOf(
            "tips? calculator|calculat(?:e|es|ing) (?:a |the )?tips?",
            "calcul(?:ateur|atrice)? (?:de |du )?pourboires?|calculer? (?:le |un |les )?pourboires?",
            "(?:حاسبة|ل?حساب|يحسب) (?:ال)?(?:بقشيش|اكرامية)",
            "calculadora de propinas?|calcul(?:a|e|ar) (?:la |una |las )?propinas?"),
        "counter" to listOf("(?:tap |click |tally )?counter", "compteur(?: manuel| simple)?", "عدادا?(?: يدويا?| بسيطا?)?", "contador(?: manual| simple)?"),
        "water" to listOf(
            "(?:count(?:s|ing)?|track(?:s|ing)?) (?:my )?(?:glasses|cups) of water|water (?:glass )?counter|water tracker",
            "(?:compte|compter|compteur de) (?:mes |les |des )?verres d eau|suivre l eau que je bois",
            "(?:ل?عد|يعد|عداد|يحسب|ل?حساب) (?:عدد )?(?:اكواب|كاسات) (?:ال)?ماء|ل?تتبع شرب الماء",
            "(?:contar|cuenta|cuente|contador de) (?:mis |los )?vasos de agua|registrar el agua que bebo"),
        "tally" to listOf(
            "tally(?: of (?:several|different) things)?|(?:multi|multiple|several) counters?|(?:count|counts|tally) (?:several|different|multiple) things",
            "(?:plusieurs|des) compteurs|compteur multiple|compter? plusieurs choses",
            "عدادات(?: متعددة)?|عداد متعدد|(?:يعد|ل?عد) (?:عدة اشياء|اشياء مختلفة)",
            "(?:varios|multiples) contadores|contador multiple|(?:contar|cuenta|cuente) varias cosas"),
        "timer" to listOf("(?:countdown )?timer|countdown", "minuteur|compte a rebours", "موقتا?(?: تنازليا?)?|عد تنازلي|عداد تنازلي", "temporizador|cuenta (?:atras|regresiva)"),
        "stopwatch" to listOf("stopwatch|stop watch", "chronometre|chrono", "ساعة (?:ال)?(?:ايقاف|توقف)|كرونومتر", "cronometro"),
        "checklist" to listOf(
            "check ?list|to ?do list|task list|shopping list|grocery list",
            "liste (?:de taches|des taches|de courses|a cocher|de controle|de choses a faire)|check ?list",
            "قايمة (?:ال)?(?:مهام|تسوق|مشتريات|تحقق)",
            "lista (?:de tareas|de compras|de la compra|de verificacion|de pendientes)"),
        "converter" to listOf(
            "units? converter|convert(?:s|ing)? units", "convertisseur d unites|convertir des unites|convertit les unites",
            "(?:محول|ل?تحويل|يحول) (?:ال)?وحدات", "conver(?:sor|tidor) de unidades|(?:convertir|convierte|convierta) unidades"),
        "dice" to listOf(
            "dice(?: roller)?|roll(?:s|ing)? (?:a die|(?:the )?dice)|random (?:(?:name |number )?picker|number generator)|pick(?:s)? at random",
            "(?:lance|lancer|lanceur de) (?:un |des |les )?des?|tirage au sort|choix aleatoire",
            "(?:رمي |لرمي |يرمي |حجر )?(?:ال)?نرد|(?:ل?اختيار|يختار) عشوايي(?:ا)?|قرعة",
            "(?:tirar |tira |lanzar |lanza |lanzador de )?(?:un )?dados?|(?:selector|sorteo) aleatorio|(?:elige|elegir) al azar"),
        "habit" to listOf(
            "(?:daily )?habits? tracker|track(?:s|ing)? (?:my )?(?:daily )?habits?",
            "suivi (?:d |des |de mes )habitudes|(?:suivre|suit) (?:mes |les )habitudes",
            "(?:متتبع|ل?تتبع|يتتبع|ل?متابعة|يتابع) (?:ال)?عادات(?:ي| اليومية)?",
            "(?:seguimiento|registro|rastreador) de habitos|(?:seguir|registrar) (?:mis )?habitos")
    ).mapValues { (_, words) -> words.map { Regex("(?:$it)(?: app)?") } }

    private fun fold(request: String) = Normalizer.normalize(request.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("[\\p{M}ـ]"), "").replace(Regex("[^\\p{L}\\p{Nd}]+"), " ").trim()
        .replace(Regex("[٠-٩۰-۹]")) { it.value.first().digitToInt().toString() }
        .removePrefix("please ").removeSuffix(" please").removeSuffix(" por favor").removeSuffix(" من فضلك")

    internal fun requestedLanguage(request: String): String? {
        val text = fold(request.substringBefore(':'))
        return languages.firstOrNull { it.request.containsMatchIn(text) }?.code
    }

    private val app = Regex("(?:^| )(?:app|application|appli|aplicacion|تطبيقا?|برنامجا?)(?: |$)")

    /** With a length and without the word app, "I need a 10 minute timer" means a real timer. */
    fun timer(request: String, now: LocalDateTime): Instant.Call? {
        val text = fold(request)
        if (app.containsMatchIn(text)) return null
        for (language in languages) {
            val body = text.replaceFirst(language.prefix, "").replace(" d ", " d'")
            Instant.read(body, now)?.takeIf { it.tool == "set_timer" }?.let { return it }
        }
        val length = pick(request)?.second ?: return null
        val minutes = (length["minutes"] ?: return null).toInt() + length.getValue("seconds").toInt() / 60.0
        return if (minutes <= 1440) Instant.Call("set_timer", mapOf("minutes" to minutes)) else null
    }

    fun pick(request: String): Pair<String, Map<String, String>>? {
        val text = fold(request)
        for ((i, language) in languages.withIndex()) {
            val body = text.replaceFirst(language.prefix, "")
            val settings = mutableMapOf("lang" to language.code)
            for ((kind, rules) in patterns) {
                if (!rules[i].matches(body)) continue
                if (kind != "water") return kind to settings
                settings["label"] = language.water
                return "counter" to settings
            }
            val time = language.duration.find(body) ?: continue
            if (time.range.first != 0 && time.range.last != body.lastIndex) continue
            if (!patterns.getValue("timer")[i].matches(body.removeRange(time.range).trim())) continue
            val (n, unit) = time.destructured
            if (n.toInt() == 0) return null
            val seconds = unit.first() == 's' || unit.first() == 'ث'
            settings["minutes"] = if (seconds) (n.toInt() / 60).toString() else n
            settings["seconds"] = if (seconds) (n.toInt() % 60).toString() else "0"
            return "timer" to settings
        }
        return null
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    /** Settings are defaults, never code. Saved values take precedence within the app's own origin. */
    fun make(kind: String, title: String, settings: Map<String, String>): String? {
        val lang = languages.firstOrNull { it.code == settings["lang"] }?.code
            ?: if (title.any { it in '\u0600'..'\u06ff' }) "ar" else "en"
        val page = Page(lang)
        val script = when (kind) {
            "bill", "tip" -> page.money(kind == "bill")
            "counter" -> page.counter()
            "checklist", "tally", "habit" -> page.list(kind)
            "timer", "stopwatch" -> page.clock(kind == "timer")
            "converter" -> page.converter()
            "dice" -> page.dice()
            else -> return null
        }
        val defaults = listOf("label", "items", "people", "tip", "start", "minutes", "seconds", "sides").joinToString("") { key ->
            settings[key]?.let { " data-$key=\"${escape(it)}\"" }.orEmpty()
        }
        val name = escape(title)
        return MiniApps.styled("""<!DOCTYPE html>
<html lang="$lang" dir="${if (lang == "ar") "rtl" else "ltr"}"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>$name</title>
<style>$fallback</style></head><body>
<h1 dir="auto">$name</h1><p id="warning" role="alert" hidden></p><main id="app"$defaults></main>
<script>
(() => {
${page.shared(kind)}
$script
})();
</script></body></html>""")
    }

    // MiniApps replaces base selectors with app.css; keep the file usable on its own too.
    private const val fallback = """
*{box-sizing:border-box;min-width:0}
html{color-scheme:dark;background:radial-gradient(ellipse at top left,#444,#101010) fixed;color:#f5f5f5}
body{font:16px/1.5 system-ui,sans-serif;max-width:560px;margin:auto;padding:24px 16px;overflow-wrap:anywhere}
h1{font-size:28px;margin:0 0 24px}p{margin:0}
main,.card,label{display:flex;flex-direction:column;gap:16px}
.card{padding:16px;background:#ffffff17;border:1px solid #ffffff2e;border-radius:24px}
.big{font-size:32px;font-weight:600;font-variant-numeric:tabular-nums}
.row{display:flex;align-items:center;flex-wrap:wrap;gap:12px}.row>*{flex:1 1 96px}
input,button,select,textarea{font:inherit;font-size:16px;min-width:48px;min-height:48px;max-width:100%;padding:8px 12px;border-radius:16px;border:1px solid #ffffff40;color:inherit;background:#0004}
button{background:#dbdbdb;color:#1a1a1a;border-radius:24px;font-weight:600}
button.quiet{background:#ffffff17;color:inherit}input[type=checkbox]{align-self:start}
"""

    // Each title is also a request the person can use directly.
    internal fun titles(lang: String) = Page(lang).titles()

    private class Page(val lang: String) {
        private fun t(en: String, fr: String, ar: String, es: String) = when (lang) {
            "fr" -> fr
            "ar" -> ar
            "es" -> es
            else -> en
        }

        fun titles() = mapOf(
            "bill" to t("Bill splitter", "Partage de l’addition", "تقسيم الفاتورة", "Divisor de cuentas"),
            "tip" to t("Tip calculator", "Calculateur de pourboire", "حاسبة الإكرامية", "Calculadora de propinas"),
            "counter" to t("Counter", "Compteur", "عداد", "Contador"),
            "tally" to t("Multiple counters", "Compteur multiple", "عدادات متعددة", "Contador múltiple"),
            "timer" to t("Timer", "Minuteur", "مؤقت", "Temporizador"),
            "stopwatch" to t("Stopwatch", "Chronomètre", "ساعة إيقاف", "Cronómetro"),
            "checklist" to t("Checklist", "Liste de tâches", "قائمة المهام", "Lista de tareas"),
            "converter" to t("Unit converter", "Convertisseur d’unités", "محول الوحدات", "Conversor de unidades"),
            "dice" to t("Dice roller", "Lanceur de dés", "رمي النرد", "Lanzador de dados"),
            "habit" to t("Habit tracker", "Suivi des habitudes", "تتبع العادات", "Seguimiento de hábitos"))

        fun shared(kind: String) = """
const app = document.getElementById('app'), defaults = app.dataset, key = 'parts:$kind';
function warn() {
    const w = document.getElementById('warning');
    w.hidden = false;
    w.textContent = "${t("Storage unavailable. Copy your changes before closing.", "Stockage indisponible. Copiez vos changements avant de fermer.", "التخزين غير متاح. انسخ التغييرات قبل الإغلاق.", "Almacenamiento no disponible. Copia los cambios antes de cerrar.")}";
}
let s = {}, writable = true;
try { s = JSON.parse(localStorage.getItem(key)) || {}; } catch { writable = false; warn(); }
function save() {
    if (writable) try { localStorage.setItem(key, JSON.stringify(s)); } catch { warn(); }
}
function add(parent, tag, text = '', cls = '') {
    const el = document.createElement(tag);
    el.className = cls; el.textContent = text; parent.append(el);
    return el;
}
const first = (...values) => values.find(v => v !== undefined && v !== null);
const card = () => add(app, 'section', '', 'card');
const row = parent => add(parent, 'div', '', 'row');
function button(parent, text, action, primary = false) {
    const b = add(parent, 'button', text, primary ? '' : 'quiet');
    b.onclick = action; return b;
}
function field(parent, text, tag = 'input') {
    const label = add(parent, 'label', text);
    label.style.fontSize = '16px'; label.style.color = 'inherit';
    return add(label, tag);
}
function number(parent, text, name, initial, min = 0, max = 999999999, step = 1) {
    const el = field(parent, text);
    Object.assign(el, {type:'number', inputMode:step === 1 ? 'numeric' : 'decimal', min, max, step, required:true});
    el.value = first(s[name], defaults[name], initial);
    if (!el.validity.valid) el.value = initial;
    el.oninput = () => { if (el.validity.valid) { s[name] = +el.value; save(); } };
    return el;
}
function valid(...fields) {
    const bad = fields.find(el => !el.validity.valid);
    error.textContent = bad ? bad.validationMessage : ''; error.hidden = !bad;
    return !bad;
}
const panel = card(), error = add(app, 'p');
error.hidden = true; error.setAttribute('role','alert');
"""

        fun money(split: Boolean) = """
const amount = number(panel, "${t("Bill", "Addition", "الفاتورة", "Cuenta")}", 'amount', 0, 0, 999999999, 0.01);
const rate = number(panel, "${t("Tip (%)", "Pourboire (%)", "الإكرامية (%)", "Propina (%)")}", 'tip', ${if (split) 0 else 15}, 0, 1000, 'any');
const people = $split ? number(panel, "${t("People", "Personnes", "الأشخاص", "Personas")}", 'people', 2, 1) : null;
const result = card(); result.setAttribute('aria-live','polite');
app.prepend(result);
add(result, 'p', $split ? "${t("Per person", "Par personne", "لكل شخص", "Por persona")}" : "${t("Tip", "Pourboire", "الإكرامية", "Propina")}");
const main = add(result, 'output', '', 'big'), total = add(result, 'p');
function update() {
    if (!valid(amount, rate, ...(people ? [people] : []))) { main.textContent = '—'; total.textContent = ''; return; }
    const cents = Math.round(+amount.value * 100), tip = Math.round(cents * rate.value / 100);
    const share = people ? Math.floor((cents + tip) / people.value) : tip;
    const extra = people ? (cents + tip) % people.value : 0;
    const price = n => (n / 100).toFixed(2);
    main.dir = 'ltr';
    main.textContent = extra ? (people.value - extra)+' × '+price(share)+' + '+extra+' × '+price(share+1) : price(share);
    total.textContent = "${t("Total", "Total", "المجموع", "Total")}: " + ((cents + tip) / 100).toFixed(2);
}
panel.oninput = update; update();
"""

        private val reset = t("Reset", "Réinitialiser", "إعادة الضبط", "Reiniciar")

        fun counter() = """
if (defaults.label) add(panel, 'p', defaults.label).dir = 'auto';
const count = add(panel, 'output', '', 'big');
const initial = Number.isSafeInteger(+defaults.start) ? +defaults.start : 0;
function set(n) { if (Number.isSafeInteger(n)) { count.textContent = s.count = n; save(); } }
count.textContent = s.count = first(s.count, initial);
const actions = row(panel);
button(actions, '+1', () => set(s.count + 1), true);
button(actions, '−1', () => set(s.count - 1));
button(actions, "$reset", () => set(initial));
"""

        fun list(kind: String) = """
const tally = ${kind == "tally"}, habit = ${kind == "habit"};
const date = habit ? field(panel, "${t("Date", "Date", "التاريخ", "Fecha")}") : null;
if (date) {
    const now = new Date(); date.type = 'date'; date.required = true;
    date.value = new Date(now - now.getTimezoneOffset()*60000).toISOString().slice(0,10);
    date.onchange = draw;
}
const input = field(panel, "${t("New item", "Nouvel élément", "عنصر جديد", "Nuevo elemento")}"); input.dir = 'auto';
const entry = name => ({name, count:0, done:{}});
if (!s.items) s.items = (defaults.items || '').split(/[,،\n]/).map(x=>x.trim()).filter(Boolean).map(entry);
function insert() {
    if (!input.value.trim()) { input.focus(); return; }
    s.items.push(entry(input.value.trim())); input.value = ''; save(); draw(); input.focus();
}
button(panel, "${t("Add", "Ajouter", "إضافة", "Añadir")}", insert, true);
input.onkeydown = e => { if (e.key === 'Enter') insert(); };
const undo = button(panel, "${t("Undo removal", "Annuler la suppression", "تراجع عن الحذف", "Deshacer eliminación")}", () => {
    s.items.splice(s.removed.index, 0, s.removed.item); delete s.removed; save(); draw();
});
const items = add(app, 'div');
function draw() {
    undo.hidden = !s.removed; items.textContent = '';
    if (date && !valid(date)) return;
    if (!s.items.length) add(items, 'p', "${t("Add your first item above.", "Ajoutez un premier élément ci-dessus.", "أضف أول عنصر أعلاه.", "Añade tu primer elemento arriba.")}");
    s.items.forEach((item, index) => {
        const group = add(items, 'section', '', 'card');
        group.setAttribute('aria-label', item.name);
        if (tally) {
            add(group, 'h2', item.name).dir = 'auto';
            const actions = row(group), count = add(actions, 'output', item.count, 'big');
            function change(n) { item.count += n; count.textContent = item.count; save(); }
            button(actions, '+1', () => change(1)); button(actions, '−1', () => change(-1));
        } else {
            const day = date ? date.value : 'checked';
            const box = field(group, item.name); box.type = 'checkbox'; box.checked = !!item.done[day];
            box.onchange = () => { item.done[day] = box.checked; save(); };
        }
        const remove = button(group, "${t("Remove", "Retirer", "إزالة", "Eliminar")}", () => {
            s.removed = {index, item}; s.items.splice(index, 1); save(); draw(); undo.focus();
        });
        remove.setAttribute('aria-label', remove.textContent + ' ' + item.name);
    });
}
draw();
"""

        fun clock(down: Boolean) = """
const countdown = $down, clock = add(panel, 'div', '', 'big');
clock.dir = 'ltr'; clock.setAttribute('role','timer');
const status = add(panel, 'p'); status.setAttribute('role','status');
const fields = countdown ? row(panel) : null;
const minutes = countdown ? number(fields, "${t("Minutes", "Minutes", "دقائق", "Minutos")}", 'minutes', defaults.seconds ? 0 : 5, 0, 9999) : null;
const seconds = countdown ? number(fields, "${t("Seconds", "Secondes", "ثوانٍ", "Segundos")}", 'seconds', 0, 0, 59) : null;
const actions = row(panel);
const start = "${t("Start", "Démarrer", "ابدأ", "Iniciar")}";
const toggle = button(actions, start, () => {
    if (s.since) { s.elapsed = elapsed(); s.since = 0; }
    else { if (finished()) s.elapsed = 0; s.since = Date.now(); }
    save(); refresh();
}, true);
button(actions, "$reset", () => { s.since = s.elapsed = 0; save(); refresh(); });
const duration = () => (+minutes.value * 60 + +seconds.value) * 1000;
const elapsed = () => (s.elapsed || 0) + (s.since ? Math.max(0, Date.now()-s.since) : 0);
const finished = () => countdown && elapsed() >= duration();
const pad = n => String(n).padStart(2,'0');
let interval;
function refresh() {
    if (countdown && !s.since && !s.elapsed) {
        minutes.disabled = seconds.disabled = false;
        seconds.setCustomValidity(duration() === 0 ? "${t("Enter a positive duration.", "Saisissez une durée positive.", "أدخل مدة أكبر من صفر.", "Introduce una duración positiva.")}" : '');
        toggle.disabled = !valid(minutes, seconds);
        if (toggle.disabled) { clock.textContent = '—'; return; }
    }
    if (s.since && finished()) { s.elapsed = duration(); s.since = 0; save(); }
    const ms = countdown ? Math.max(0, duration()-elapsed()) : elapsed();
    const n = countdown ? Math.ceil(ms/1000) : Math.floor(ms/1000);
    const text = [Math.floor(n/3600), Math.floor(n/60)%60, n%60].map(pad).join(':') + (countdown ? '' : '.' + Math.floor(ms/100)%10);
    if (text !== clock.textContent) clock.textContent = text;
    if (s.since && interval) return;
    if (countdown) minutes.disabled = seconds.disabled = !!(s.since || s.elapsed);
    status.textContent = finished() ? "${t("Time’s up", "Temps écoulé", "انتهى الوقت", "Tiempo agotado")}" : '';
    toggle.textContent = s.since ? "${t("Pause", "Pause", "إيقاف مؤقت", "Pausar")}" : start;
    clearInterval(interval); interval = s.since ? setInterval(refresh, countdown ? 250 : 100) : null;
}
if (fields) fields.oninput = refresh;
refresh();
"""

        fun converter() = """
const output = add(panel, 'output', '', 'big'); output.dir = 'ltr';
const value = number(panel, "${t("Value", "Valeur", "القيمة", "Valor")}", 'value', 1, -1e15, 1e15, 'any');
const units = field(panel, "${t("Units", "Unités", "الوحدات", "Unidades")}", 'select'); units.dir = 'ltr';
const pairs = [['mi','km',1.609344],['ft','m',0.3048],['in','cm',2.54],['lb','kg',0.45359237],['L','mL',1000],['°C','°F',1.8,32]];
const conversions = [];
for (const [a,b,k,d=0] of pairs) {
    add(units, 'option', a+' → '+b); conversions.push(x=>[x*k+d,b]);
    add(units, 'option', b+' → '+a); conversions.push(x=>[(x-d)/k,a]);
}
units.selectedIndex = s.units || 0;
function convert() {
    if (!valid(value)) { output.textContent = '—'; return; }
    const [n,unit] = conversions[units.selectedIndex](+value.value);
    output.textContent = Number(n.toPrecision(10)) + ' ' + unit;
}
units.onchange = () => { s.units = units.selectedIndex; save(); convert(); };
value.addEventListener('input', convert); convert();
"""

        fun dice() = """
const result = add(panel, 'output', '—', 'big'); result.dir = 'auto';
const sides = number(panel, "${t("Sides", "Faces", "عدد الأوجه", "Caras")}", 'sides', 6, 2);
const input = field(panel, "${t("Or choices, one per line", "Ou choix, un par ligne", "أو خيارات، خيار في كل سطر", "O bien opciones, una por línea")}", 'textarea');
input.dir = 'auto'; input.value = first(s.choices, defaults.items, '');
const choices = () => input.value.split(/[,،\n]/).map(x=>x.trim()).filter(Boolean);
const roll = button(panel, '', () => {
    const list = choices();
    if (!list.length && !valid(sides)) return;
    const i = Math.floor(Math.random() * (list.length || +sides.value));
    result.textContent = list.length ? list[i] : i+1;
}, true);
function update() {
    sides.disabled = choices().length > 0;
    roll.textContent = sides.disabled ? "${t("Pick", "Tirer au sort", "اختر", "Elegir")}" : "${t("Roll", "Lancer", "ارم النرد", "Lanzar")}";
    result.textContent = '—'; error.hidden = true;
}
input.oninput = () => { s.choices = input.value; save(); update(); };
sides.addEventListener('input', update); update();
"""
    }
}
