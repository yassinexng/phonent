package local.phonent

import java.text.Normalizer
import java.time.LocalDateTime
import java.time.LocalTime
import org.json.JSONObject

object Instant {
    class Call(val tool: String, internal val fields: Map<String, Any>) {
        // Keep the parser independent of Android's JSON implementation until dispatch.
        val args get() = JSONObject(fields)
    }

    private fun call(tool: String, vararg fields: Pair<String, Any>) =
        Call(tool, mapOf(*fields))

    private val marks = Regex("\\p{M}+")
    private val spaces = Regex("[ \\t\\u00a0\\u202f]+")
    internal fun fold(s: String): String {
        val lower = s.lowercase()
        if (lower.all { it.code < 128 }) return lower
        val plain = Normalizer.normalize(lower, Normalizer.Form.NFD).replace(marks, "")
        return buildString(plain.length) {
            for (c in plain) append(when (c) {
                '’' -> '\''
                'ـ' -> continue
                '٪' -> '%'
                in '٠'..'٩', in '۰'..'۹' -> c.digitToInt().digitToChar()
                else -> c
            })
        }
    }

    private const val polite = "please|plese|pls|plz|s'il te plait|s'il vous plait|svp|stp|por favor|porfa|porfi|من فضلك|لو ?سمحت|رجاء|رجاءا|بليز"
    private val before = Regex("^(?:$polite)[,،]? ")
    private val after = Regex("[,،]? (?:$polite)$")
    internal fun stripPoliteness(s: String) = s.replace(before, "").replace(after, "")

    private val greeting = Regex("^(?:$polite|hi|hey|hello|good (?:morning|evening)|ok(?:ay)?|um+|uh+|well|sorry|kindly|(?:could|would|can) you please|" +
        "bonjour|salut|bonsoir|euh+|bon|desolee?|hola|oye|bueno|eh+|perdon|مرحبا|اهلا|السلام عليكم|اسف[ةه]?|امم+)(?: |$)")
    private val courtesy = Regex("(?:^| )(?:$polite|thanks|thank you|for me|will you|would you|merci|vite fait|pour moi|tu veux|tu peux|" +
        "gracias|para mi|quieres|vale|شكرا|لي)$")
    private val tag = Regex(" (?:¿(?:quieres|vale)|will you|would you|tu veux|d'accord)[?؟]$", RegexOption.IGNORE_CASE)
    private val boundary = Regex("[،؛;—–!]|,(?![0-9])|(?<=[?؟])|(?<![aApP]\\.[mM])\\.(?= |$)| +[-–] +")
    private val aside = Regex("^(?:quick (?:one|check|question|calculation)|petit calcul|question rapide|cuenta rapida|calculo rapido|حساب سريع|شيء سريع) *: *")
    private val reason = Regex(" (?:because|since|so that|parce que|car|puisque|porque|ya que|para que|لانني|لاني|لكي) ")
    private val transition = Regex(" (?:so|therefore|donc|alors|asi que|por eso|لذلك|لذا) ")
    private val context = Regex("^(?:because|since|parce que|car|puisque|porque|ya que|لانني|لاني|" +
        "i (?:am|have|need|keep|want|really|feel)|i'm|i've|we're|my|things are|it is|it's|mornings?|" +
        "je (?:suis|veux|dois|perds|jongle)|j'ai|j'essaie|ma|mon|c'est|les matins|" +
        "(?:hoy )?tengo|estoy|quiero|intento|mi|ultimamente|en casa|las mananas|" +
        "انا|عندي|احاول|اريد|ذهني|ذاكرتي|يومي|الامور|الصباحات)(?: |$)")
    private val location = Regex("(?:near|in the|by the|dans (?:le|la|les)|pres de|en (?:la|el)|cerca de|في|قرب) .+|" +
        ".+ (?:first(?: of all)?|too|d'abord|en premier|aussi|primero(?: de todo)?|tambien|اولا|قبل كل شيء|ايضا)|" +
        "(?:what a|quelle?|vaya|ما هذه) (?:tune|track|song|chanson|piste|cancion|pista|المقطوعة|الاغنية) .+|.+ (?:tune|track|song) this is")
    // A second instruction (even an incomplete one) or another time is never background.
    private val conflict = Regex("(?<!\\p{L})(?:don't|dont|never|no|not|[a-z]+n't|ne|pas|jamais|nunca|لا|لن|لم|ليس|مش|" +
        "if|unless|whether|how|why|would|did|was|were|said|says|told|wrote|asked|shouted|yesterday|story|movie|film|quote|then|instead|or|" +
        "si|comment|pourquoi|hier|histoire|dit|etait|puis|ou|ayer|cuento|dijo|dice|estaba|luego|o|اذا|كيف|لماذا|امس|قالت?|قصة|ثم|او|" +
        "open|launch|set|start|alarm|wake|timer|remind|add|note|remember|send|text|call|delete|cancel|turn|switch|put|flashlight|torch|volume|play|pause|skip|calculate|" +
        "ouvre|lance|mets|regle|reveil|alarme|minuteur|rappelle|ajoute|retiens|envoie|appelle|allume|eteins|calcule|" +
        "abre|inicia|pon|alarma|temporizador|recuerdame|anade|agrega|recuerda|envia|manda|llama|enciende|apaga|volumen|calcula|" +
        "active|activa|desactive|desactiva|prende|quita|و?(?:افتح|اضبط|المنبه|منبه|موقت|ذكرني|اضف|تذكر|ارسل|اتصل|شغل|اطفي|عطل|اضي|الصوت|احسب)|" +
        "minutes?|hours?|seconds?|noon|midnight|am|pm|heures?|midi|minuit|minutos?|horas?|mediodia|medianoche|الساعة|ساعة|دقيقة|دقايق)(?!\\p{L})|[0-9%§?؟«»“”\"]")
    private val forget = Regex("\\b(?:not to forget|ne rien oublier|no olvidar(?:me)?)\\b")
    private fun background(s: String): Boolean {
        val words = s.replace(forget, "").removePrefix("i am ")
        return !conflict.containsMatchIn(words) && words.split(' ').none { (number(it) ?: 0) in 2..59 }
    }

    // Keep original spelling for free text. Only remove whole edge phrases, never search for
    // a command inside arbitrary prose. Two remaining pieces must be adjacent and consumed in full.
    internal fun clauses(input: String): List<String>? {
        val result = mutableListOf<String>()
        var closed = false
        for (piece in boundary.split(input)) {
            var raw = piece.trim().replace(tag, "").removePrefix("¿").trim()
            if (raw.isEmpty()) continue
            val question = raw.endsWith('?') || raw.endsWith('؟')
            raw = raw.trimEnd('?', '؟', ' ')
            var s = fold(raw)
            val link = transition.find(s)
            if (link != null && context.containsMatchIn(s) && background(s.take(link.range.first))) {
                s = s.drop(link.range.last + 1)
                raw = raw.split(' ').takeLast(s.count { it == ' ' } + 1).joinToString(" ")
            }
            while (true) {
                val prefix = greeting.find(s) ?: aside.find(s) ?: break
                s = s.drop(prefix.value.length)
                raw = raw.split(' ').takeLast(if (s.isEmpty()) 0 else s.count { it == ' ' } + 1).joinToString(" ")
            }
            if (s.isEmpty()) continue
            val colon = s.indexOf(": ")
            if (colon >= 0 && location.matches(s.take(colon).trimEnd()) && background(s.take(colon))) {
                raw = raw.substringAfter(": ")
                s = fold(raw)
            }
            val why = reason.find(s)
            val end = why?.range?.first ?: s.indices.firstOrNull { i ->
                s[i] == ' ' && context.containsMatchIn(s.drop(i + 1)) &&
                    (courtesy.containsMatchIn(s.take(i)) || listItem.matches(s.take(i)))
            }
            if (end != null) {
                val rest = if (why == null) s.drop(end + 1) else s.drop(why.range.last + 1)
                if (!background(rest)) return null
                s = s.take(end)
                raw = raw.split(' ').take(s.count { it == ' ' } + 1).joinToString(" ")
            }
            while (true) {
                val suffix = courtesy.find(s) ?: break
                s = s.take(suffix.range.first)
                raw = raw.split(' ').take(if (s.isEmpty()) 0 else s.count { it == ' ' } + 1).joinToString(" ")
            }
            if (s.isEmpty()) continue
            if (!question && (context.containsMatchIn(s) || location.matches(s)) && background(s) &&
                !(result.isEmpty() && fact.containsMatchIn(s) && rememberCue.containsMatchIn(fold(input)))) {
                if (result.isNotEmpty()) closed = true
                continue
            }
            if (closed || result.size == 2 || fold(raw) != s) return null
            result.add(raw + if (question) "?" else "")
        }
        return result.takeIf { it.isNotEmpty() }
    }
    private val fixed = buildMap<String, () -> Call> {
        fun rule(words: String, tool: String, vararg fields: Pair<String, Any>) {
            for (word in words.split('|')) put(fold(word)) { call(tool, *fields) }
        }
        rule("turn on the flashlight|turn on flashlight|turn the flashlight on|flashlight on|turn on the torch|torch on|" +
            "allume la lampe|allume la lampe torche|allume la torche|active la lampe torche|enciende la linterna|activa la linterna|شغل المصباح|شغل الكشاف|شغل الفلاش", "flashlight", "on" to true)
        rule("turn off the flashlight|turn off flashlight|turn the flashlight off|flashlight off|turn off the torch|torch off|" +
            "eteins la lampe|eteins la lampe torche|eteins la torche|desactive la lampe torche|apaga la linterna|desactiva la linterna|اطفي المصباح|اطفي الكشاف|اطفي الفلاش", "flashlight", "on" to false)
        rule("pause|pause music|pause the music|resume music|resume playback|mets en pause|pause la musique|reprends la musique|" +
            "pausa|pausa la musica|reanuda la musica|اوقف الموسيقى موقتا|ايقاف مؤقت|استأنف الموسيقى", "media", "action" to "play_pause")
        rule("next track|next song|skip track|piste suivante|chanson suivante|morceau suivant|siguiente cancion|cancion siguiente|siguiente pista|الاغنية التالية|المقطع التالي", "media", "action" to "next")
        rule("previous track|previous song|piste precedente|chanson precedente|morceau precedent|cancion anterior|pista anterior|الاغنية السابقة|المقطع السابق", "media", "action" to "previous")
        rule("switch on the flashlight|switch the flashlight on|turn the torch on|switch on the torch|turn on torch|" +
            "turn flashlight on|switch on flashlight|switch the torch on|turn my torch on|" +
            "allume le flash|active la torche|enciende el flash|prende la linterna|انر المصباح|شغل ضوء الفلاش|افتح الكشاف|نور الكشاف", "flashlight", "on" to true)
        rule("switch off the flashlight|switch the flashlight off|turn the torch off|switch off the torch|turn off torch|" +
            "turn flashlight off|switch off flashlight|switch the torch off|turn my torch off|" +
            "eteins le flash|desactive la torche|coupe la torche|apaga el flash|apaga la luz de la linterna|اطفي ضوء الفلاش|اغلق الكشاف|طفي الكشاف|اقفل الفلاش", "flashlight", "on" to false)
        rule("pause playback|resume the music|toggle playback|mets la musique en pause|reprends la lecture|" +
            "pausa la reproduccion|reanuda la reproduccion|pon la musica en pausa|اوقف التشغيل موقتا|استيناف التشغيل|استانف التشغيل", "media", "action" to "play_pause")
        rule("skip to the next song|skip to the next track|play the next song|skip song|passe a la chanson suivante|passe au morceau suivant|" +
            "pasa a la siguiente cancion|pon la siguiente cancion|شغل الاغنية التالية|انتقل الى المقطع التالي", "media", "action" to "next")
        rule("go back to the previous song|play the previous song|play the previous track|passe a la chanson precedente|reviens au morceau precedent|" +
            "vuelve a la cancion anterior|pon la cancion anterior|شغل الاغنية السابقة|ارجع الى المقطع السابق", "media", "action" to "previous")
        rule("mute media volume|mute the music|coupe le son de la musique|silencia la musica|اكتم صوت الموسيقى", "set_volume", "percent" to 0)
        for (lamp in listOf("light", "torch", "flashlight")) {
            for (verb in listOf("turn", "switch", "put")) {
                rule("$verb the $lamp on|$verb on the $lamp", "flashlight", "on" to true)
                rule("$verb the $lamp off|$verb off the $lamp", "flashlight", "on" to false)
            }
        }
        rule("allume la lumiere|active la lumiere|activa la luz|enciende la luz|prende la luz|اضي المصباح|شغل النور|شغل المصباح اليدوي", "flashlight", "on" to true)
        rule("eteins la lumiere|coupe la lumiere|desactive la lumiere|apaga la luz|quita la luz|desactiva la luz|اطفي النور|عطل المصباح اليدوي|اطفي المصباح اليدوي", "flashlight", "on" to false)
        rule("read tasks|read my tasks|show my tasks|list my tasks|show tasks|lis mes taches|affiche mes taches|montre mes taches|lee mis tareas|muestra mis tareas|muestrame mis tareas|اقرا مهامي|اعرض مهامي|اعرض المهام", "read_tasks")
        rule("phone status|show phone status|check phone status|battery status|battery level|etat du telephone|affiche l'etat du telephone|niveau de batterie|estado del telefono|muestra el estado del telefono|nivel de bateria|حالة الهاتف|اعرض حالة الهاتف|حالة البطارية", "phone_status")
        rule("open settings|open the settings|ouvre les parametres|ouvre les reglages|abre ajustes|abre los ajustes|abre la configuracion|افتح الاعدادات", "open_settings", "page" to "main")
        fun page(key: String, en: String, fr: String, es: String, ar: String) {
            for (name in en.split('|')) rule("open $name settings|open settings for $name", "open_settings", "page" to key)
            rule("ouvre les parametres $fr|ouvre les reglages $fr|abre los ajustes $es|abre ajustes $es|abre la configuracion $es|افتح اعدادات $ar", "open_settings", "page" to key)
        }
        page("wifi", "wifi|wi-fi", "wifi", "de wifi", "الواي فاي")
        page("bluetooth", "bluetooth", "bluetooth", "de bluetooth", "البلوتوث")
        page("display", "display", "d'affichage", "de pantalla", "الشاشة")
        page("sound", "sound", "du son", "de sonido", "الصوت")
        // Only explicit page requests. There is no brightness or DND switch tool.
        page("display", "brightness|screen brightness", "de luminosite", "de brillo", "السطوع")
        rule("open display settings for brightness|ouvre les reglages d'affichage pour la luminosite|" +
            "abre ajustes de pantalla para el brillo|افتح اعدادات سطوع الشاشة|افتح اعدادات الشاشة للسطوع", "open_settings", "page" to "display")
        rule("open sound settings for do not disturb|open sound settings for dnd|" +
            "ouvre les reglages du son pour ne pas deranger|ouvre les parametres du son pour le mode ne pas deranger|" +
            "abre ajustes de sonido para no molestar|abre los ajustes de sonido para el modo no molestar|" +
            "افتح اعدادات الصوت لعدم الازعاج|افتح اعدادات الصوت لوضع عدم الازعاج", "open_settings", "page" to "sound")
        page("battery", "battery", "de batterie", "de bateria", "البطارية")
        page("storage", "storage", "de stockage", "de almacenamiento", "التخزين")
        page("apps", "app|apps", "des applications", "de aplicaciones", "التطبيقات")
    }

    private val numbers = buildMap<String, Int> {
        fun series(low: String, high: String, join: (String, String) -> String) {
            val units = low.split(' ')
            units.forEachIndexed { n, word -> put(word, n) }
            high.split(' ').forEachIndexed { i, ten ->
                val base = 20 + i * 10
                put(ten, base)
                for (n in 1..9) put(join(ten, units[n]), base + n)
            }
        }
        series("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen",
            "twenty thirty forty fifty sixty seventy eighty ninety") { t, u -> "$t $u" }
        series("zero un deux trois quatre cinq six sept huit neuf dix onze douze treize quatorze quinze seize",
            "vingt trente quarante cinquante soixante") { t, u -> if (u == "un") "$t et un" else "$t $u" }
        put("une", 1); put("dix sept", 17); put("dix huit", 18); put("dix neuf", 19)
        put("vingt et une", 21)
        put("quatre vingts", 80); put("quatre vingt", 80)
        "un deux trois quatre cinq six sept huit neuf dix onze douze treize quatorze quinze seize".split(' ')
            .plus(listOf("dix sept", "dix huit", "dix neuf")).forEachIndexed { i, unit ->
                put("quatre vingt $unit", 81 + i)
                if (i >= 9) put(if (i == 10) "soixante et onze" else "soixante $unit", 61 + i)
            }
        series("cero uno dos tres cuatro cinco seis siete ocho nueve diez once doce trece catorce quince dieciseis diecisiete dieciocho diecinueve",
            "veinte treinta cuarenta cincuenta sesenta setenta ochenta noventa") { t, u -> if (t == "veinte") "veinti$u" else "$t y $u" }
        put("una", 1); put("veintiun", 21); put("veintiuna", 21)
        put("one hundred", 100); put("cent", 100); put("cien", 100); put("ماية", 100); put("مية", 100)
        for (units in listOf("صفر واحد اثنان ثلاثة اربعة خمسة ستة سبعة ثمانية تسعة عشرة", "صفر واحدة اثنتان ثلاث اربع خمس ست سبع ثماني تسع عشر")) {
            for (tens in listOf("عشرون ثلاثون اربعون خمسون ستون سبعون ثمانون تسعون", "عشرين ثلاثين اربعين خمسين ستين سبعين ثمانين تسعين")) {
                series(units, tens) { t, u -> "$u و$t" }
            }
        }
        for (row in listOf("احد اثنا ثلاثة اربعة خمسة ستة سبعة ثمانية تسعة", "احدى اثنتا ثلاث اربع خمس ست سبع ثماني تسع")) {
            row.split(' ').forEachIndexed { i, unit -> put(unit + if (row.startsWith("احدى")) " عشرة" else " عشر", 11 + i) }
        }
        "الواحدة الثانية الثالثة الرابعة الخامسة السادسة السابعة الثامنة التاسعة العاشرة".split(' ').forEachIndexed { i, word -> put(word, i + 1) }
        put("الحادية عشرة", 11); put("الثانية عشرة", 12)
        put("اثنتي عشرة", 12); put("اثني عشر", 12); put("اثنين", 2); put("اثنتين", 2)
    }
    private fun number(s: String) = if (s.length in 1..4 && s.all { it in '0'..'9' }) s.toInt() else numbers[s.replace('-', ' ')]
    internal fun spokenNumber(s: String) = numbers[fold(s).replace('-', ' ')]

    private const val HOURS = "h|hours?|hrs?|heures?|horas?|ساعات|ساعة"
    private const val MINUTES = "minutes?|mins?|minutos?|دقايق|دقيقة"
    private val duration = Regex("(.+?) (seconds?|secs?|secondes?|segundos?|seg|ثواني?|ثانية|ثانيه|$MINUTES|$HOURS)")
    private val compact = Regex("([0-9]{1,4}) ?(h|hrs?|m|mins?|s|secs?|seg)")
    private val hyphenUnit = Regex("-(?=minutes?|hours?|seconds?)")
    private val compound = Regex("([0-9]{1,2}|(?:an|one|une|una)(?= )) ?(?:$HOURS),? (?:and |et |y |و ?)?([0-9]{1,2}) ?(?:$MINUTES)")
    private val shortHours = Regex("([0-9]{1,2})h([0-9]{2})(?: ?min)?")
    private val spokenPair = Regex("(an hour|ساعة|ساعتين|ساعتان|.+? (?:$HOURS)) (?:and |et |y |و ?)?(.+? (?:$MINUTES)|دقيقة|دقيقتين)")
    private val spokenHalf = Regex("(?:an hour and a half|(?:one|1) hour and a half|one and a half hours|(?:une|1) heure et demie|(?:una|1) hora y media|ساعة و(?:النصف|نصف|نص))")
    private fun minutes(s: String, timer: Boolean): Double? {
        when (s) {
            "an hour", "ساعة", "ساعة واحدة" -> return 60.0
            "ساعتين", "ساعتان" -> return 120.0
            "دقيقة", "a minute" -> return 1.0
            "دقيقتين", "دقيقتان" -> return 2.0
            "half an hour", "half hour", "a half hour", "une demi-heure", "une demi heure", "media hora", "نصف ساعة", "نص ساعة" -> return 30.0
            "a quarter of an hour", "un quart d'heure", "un cuarto de hora", "ربع ساعة", "ربع ساعه" -> return 15.0
        }
        if (timer) when (s) {
            "half a minute", "une demi-minute", "medio minuto", "نص دقيقة", "نصف دقيقة" -> return 0.5
            "an hour and a quarter", "une heure et quart", "una hora y cuarto", "ساعة وربع" -> return 75.0
            "hora y media" -> return 90.0
        }
        // Checks.soon would re-read just the first hour of these spoken reminders.
        if (timer && spokenHalf.matches(s)) return 90.0
        val pair = compound.matchEntire(s) ?: shortHours.matchEntire(s)
        if (timer && pair == null) spokenPair.matchEntire(s)?.let {
            val hours = minutes(it.groupValues[1], false) ?: return null
            val rest = minutes(it.groupValues[2], false) ?: return null
            if (hours % 60 != 0.0 || rest >= 60) return null
            return (hours + rest).takeIf { it <= 1440 }
        }
        val value = if (pair != null) {
            val (hours, rest) = pair.destructured
            val h = if (hours == "an") 1 else number(hours) ?: return null
            val m = rest.toInt()
            if (h == 0 || m > 59) return null
            h * 60.0 + m
        } else {
            val (amount, unit) = (duration.matchEntire(s) ?: compact.matchEntire(s))?.destructured ?: return null
            val n = number(amount)?.toDouble() ?: return null
            when (unit.first()) {
                's', 'ث' -> if (timer) n / 60 else return null
                'h', 'س' -> n * 60
                else -> n
            }
        }
        return value.takeIf { it > 0 && it <= if (timer) 1440 else 9999 }
    }

    private val digital = Regex("([0-9]{1,2})(?::| ?h ?)([0-9]{2})")
    private val morning = Regex(" ?(?:a\\.?m\\.?|in the morning|du matin|de la manana|صباحا|الصبح|الفجر|ص)$")
    private val evening = Regex(" ?(?:p\\.?m\\.?|in the evening|in the afternoon|du soir|de la tarde|de la noche|مساءا?|بالليل|م)$")
    private val night = Regex("de la noche|بالليل")
    private val half = Regex(" (?:heures? et demie|y media|والنصف|ونصف|ونص)$")
    private val quarter = Regex(" (?:heures? et quart|y cuarto|والربع|وربع)$")
    private val quarterTo = Regex(" (?:heures? moins le quart|menos cuarto|الا (?:ال)?ربع)$")
    private val hour = Regex("(?: heures?| ?h| o'clock)$")
    private val offset = Regex("(.+?) (?:minutes? )?(past|to) (.+)")
    private val minutePart = Regex("(.+?) (heures? moins|heures?|menos|y|الا|و) ?(.+?)(?: minutes?| minutos?| دقايق| دقيقة)?")
    private val beforeHour = Regex("قبل (.+?) ب(.+)")
    private fun spokenClock(s: String): Pair<String, Int>? {
        offset.matchEntire(s)?.let {
            val (amount, direction, h) = it.destructured
            val n = number(amount)?.takeIf { it in 1..59 } ?: return null
            return h to if (direction == "to") -n else n
        }
        beforeHour.matchEntire(s)?.let {
            val n = minutes(it.groupValues[2], false)?.takeIf { it < 60 } ?: return null
            return it.groupValues[1] to -n.toInt()
        }
        if (number(s) != null) return null
        minutePart.matchEntire(s)?.let {
            val (h, link, rest) = it.destructured
            val n = number(rest)?.takeIf { it in 1..59 } ?: return null
            return h to if (link in setOf("heures moins", "heure moins", "menos", "الا")) -n else n
        }
        val h = s.substringBefore(' ')
        val m = s.substringAfter(' ', "")
        if (h !in numbers || m.firstOrNull()?.isLetter() != true) return null
        return h to (number(m)?.takeIf { it in 10..59 } ?: return null)
    }

    private fun clock(value: String, reminder: Boolean, explicit: Boolean = false): LocalTime? {
        when (value) {
            "noon", "midi", "mediodia", "الظهر", "ظهرا" -> return LocalTime.NOON
            "midnight", "minuit", "medianoche", "منتصف الليل" -> return LocalTime.MIDNIGHT
        }
        val pm = evening.find(value)
        val period = pm ?: morning.find(value)
        val bare = value.dropLast(period?.value?.length ?: 0)
        val digits = digital.matchEntire(bare)
        val past = when {
            bare.startsWith("half past ") -> bare.removePrefix("half past ") to 30
            bare.startsWith("quarter past ") -> bare.removePrefix("quarter past ") to 15
            bare.startsWith("quarter to ") -> bare.removePrefix("quarter to ") to -15
            quarterTo.find(bare) != null -> bare.replace(quarterTo, "") to -15
            half.find(bare) != null -> bare.replace(half, "") to 30
            quarter.find(bare) != null -> bare.replace(quarter, "") to 15
            else -> spokenClock(bare)
        }
        val word = when {
            digits != null -> digits.groupValues[1]
            past != null -> past.first
            else -> bare.replace(hour, "")
        }
        if (word.length > 2 && word.first().isDigit()) return null
        var h = number(word) ?: return null
        val m = digits?.groupValues?.get(2)?.toInt() ?: past?.second ?: 0
        if (h > 23 || m > 59) return null
        if (period != null) {
            if (h !in 1..12) return null
            // "3 at night" is before dawn, "9 at night" is not. Leave the early hours to a question.
            if (h < 6 && night.containsMatchIn(period.value)) return null
            // Only explicit AM/PM disambiguates 12 at the day boundary.
            if (h == 12 && period.value.trim().replace(".", "") !in setOf("am", "pm", "ص", "م")) return null
            h = h % 12 + if (pm != null) 12 else 0
        } else if (!explicit && h in 1..12 && !bare.endsWith('h')) {
            if (digits == null && (reminder || past == null)) return null
            if (reminder && ':' in bare && word.length == 1) return null
        }
        return LocalTime.of(h, 0).plusMinutes(m.toLong())
    }

    private val alarm = Regex("(?:(?:set (?:an |the |my )?)?alarm (?:for |at )?|wake me (?:up )?at |" +
        "(?:(?:mets(?:[- ]moi)?|regle|programme) (?:un |une |le |mon |l')?)?(?:reveil|alarme) (?:a |pour )?|reveille[- ]moi a |" +
        "(?:(?:pon(?:me)?|programa|configura) (?:una |la )?)?alarma (?:para las? |a las? |al |para el |a )?|despiertame (?:a las? |para las? |al |a )|" +
        "(?:(?:(?:اضبط|ضبط|ظبط|ضع|شغل|حط(?:لي)?) )?(?:ال)?منبها?|ايقظني|صحيني|نبهني) (?:للساعة |(?:على |عند |في )?(?:الساعة )?))(.+)")
    private val timer = Regex("(?:(?:(?:set|start) (?:a )?)?timer(?: for)? |(?:(?:mets|lance|demarre|regle) )?(?:un |le |une |la )?(?:minuteur|minuterie)(?: de | pour | d'| a | sur | )|" +
        "(?:(?:pon(?:me)?|inicia|configura|programa) )?(?:un |el )?(?:temporizador|timer)(?: de| por| para)? |" +
        "(?:(?:اضبط(?: لي)?|شغل|ابدا|ضع|حط) )?(?:ال)?(?:موقتا?|تايمر)(?: لمدة | ل| ))(.+)")
    private val timerLast = Regex("(?:(?:set|start) (?:a )?)?(.+) timer")
    private val volume = Regex("(?:(?:le )?volume(?: to| a)?|(?:el )?sonido (?:a|al)|sound (?:at|to)|set (?:the )?(?:media )?volume(?: to)?|media volume(?: to)?|" +
        "set (?:the )?music volume to|(?:mets|regle|fixe) le (?:volume|son)(?: multimedia| de la musique)?(?: a)?|(?:(?:pon|ajusta|fija) el )?volumen(?: multimedia| de la musica)?(?: al| a)?|" +
        "(?:اضبط |اجعل |ضع |خلي )?(?:مستوى )?(?:الصوت|صوت الوسايط|صوت الموسيقى)(?: على| الى| عند)?) (.+?)(?: ?%| percent| pour cent| por ciento| بالمية| في المية| بالماية| في الماية)?")
    private val app = Regex("(?:(?:open(?: up)?|launch|start) (?:(?:the )?app |the |my )?|" +
        "(?:ouvre(?:-moi)?|lance|demarre) (?:l'application |l'appli |la |le |les |mon |mes |l')?|" +
        "(?:abre(?:me)?|inicia) (?:la aplicacion |la app |la |el |los |las |mi |mis )?|افتح(?: ?لي)? (?:تطبيق )?)(.+)")
    // "Start the music" means playing it, not opening an app with that name.
    private val playMusic = Regex("(?:.* )?(?:start|launch|lance|demarre|inicia)(?:[- ](?:moi|me))? (?:the |my |some |la |ma |de la |mi )?(?:music|musique|musica)")
    /** The name in a plain "open …" request, for a caller that knows which apps are installed. */
    internal fun appName(text: String): String? {
        if (text.length > 80) return null
        val input = spaces.replace(text.trim().trimEnd('.', '!', '۔').trim(), " ")
        val s = stripPoliteness(fold(input))
        if (playMusic.matches(s)) return null
        val value = app.matchEntire(s)?.groupValues?.get(1)?.removeSuffix(" app") ?: return null
        // Folding keeps the number of words, so the person's own spelling can be found again.
        val words = input.split(' ')
        val size = value.count { it == ' ' } + 1
        return (0..words.size - size).map { words.subList(it, it + size).joinToString(" ").substringAfter('\'').substringAfter('’') }
            .lastOrNull { fold(it) == value }
    }
    // The launcher can pick a partial match. Don't pass arbitrary words to it.
    private val apps = ("maps|google maps|youtube|youtube music|google photos|google drive|google play store|play store|google calendar|" +
        "whatsapp|telegram|signal|spotify|netflix|chrome|google chrome|firefox|gmail|outlook|instagram|facebook|tiktok|messenger|" +
        "google|drive|calendar|photos|camera|clock|calculator|notes|files|messages|music|gallery|weather|contacts|" +
        "agenda|calendrier|appareil photo|horloge|calculatrice|fichiers|musique|galerie|meteo|plans|" +
        "mapas|calendario|fotos|camara|reloj|calculadora|notas|archivos|mensajes|musica|galeria|tiempo|contactos|" +
        "settings|parametres|ajustes|الاعدادات|جهات الاتصال|تيليجرام|انستغرام|الخرائط|خرائط جوجل|يوتيوب|واتساب|واتس اب|الكاميرا|الصور|المعرض|الساعة|الحاسبة|الآلة الحاسبة|التقويم|الملاحظات|الملفات|الرسائل|الطقس").split('|').map(::fold).toSet()
    private val task = Regex("(?:(?:add (?:a )?task(?: to)?|ajoute (?:une |la )?tache|(?:anade|agrega) (?:una |la )?tarea|(?:اضف|ضيف) مهم[ةه]|" +
        "add a note|note down|write down|ajoute une note|prends note de|(?:anade|agrega) una nota|toma nota de|اضف ملاحظ[ةه])(?: ?: ?| )|" +
        "(?:note|(?:new )?task|to-?do|(?:nouvelle )?tache|a faire|nota|(?:nueva )?tarea|pendiente|ملاحظ[ةه]|مهمة(?: جديدة)?|للمهام) ?: ?)(.+)")
    private val listItem = Regex("(?:(?:add (.+) to|put (.+) on) my (?:list|tasks|task list|to-?do list)|(?:ajoute|mets) (.+) (?:a|sur) ma liste(?: de taches)?|" +
        "(?:anade|agrega|pon|apunta) (.+) (?:a|en) mi lista(?: de tareas)?|(?:اضف|ضيف|حط) (.+) (?:(?:الى|في) (?:قايمتي|قايمة مهامي)|لقايمتي))")
    private const val REMIND = "remind me|rappelle[- ]moi|recuerdame|ذكرني|فكرني"
    private val remind = Regex("(?:$REMIND|set a reminder|mets un rappel|pon un recordatorio|اضبط تذكيرا?) (.+)")
    private val timeFirst = Regex("(.+?) (?:$REMIND) (.+)")
    private val relative = Regex("(?:in|dans|en|dentro de|بعد) (.+)")
    private val absolute = Regex("(?:(today|tomorrow|aujourd'hui|demain|hoy|manana|اليوم|غدا|بكرة) )?(?:at|a las?|a|al|au|في الساعة|الساعة|عند الساعة|عند) (.+)")
    private val tomorrow = setOf("tomorrow", "demain", "manana", "غدا", "بكرة")
    private val join = Regex("^(?:to |de |d'|para |ان |بان )")
    private val content = Regex("\\p{L}+(?:['-]\\p{L}+)*(?: \\p{L}+(?:['-]\\p{L}+)*){0,6}")
    private val missing = ("to de an a the app apps application my me for about do buy call take get make our your task reminder " +
        "un une la le les du des au mon ma mes tache rappel pour acheter appeler prendre faire el una los las mi mis para comprar llamar tomar tarea " +
        "ان بان تطبيق شراء اتصال في ب من عن هذا ذلك شيء مهمة").split(' ').toSet()
    // Free text must not swallow a second command, a qualifier or another time.
    private val unsafe = Regex("cette|cet|ce|ces|esta|este|estos|estas|هذه|هذا|" + "and|or|then|also|if|unless|when|not|don|dont|never|now|later|today|tomorrow|at|in|every|instead|how|why|" +
        "et|ou|puis|si|quand|ne|pas|demain|aujourd|dans|maintenant|chaque|comment|" +
        "y|o|luego|despues|no|cuando|hoy|manana|ahora|cada|como|" +
        "و.*|ثم|او|اذا|لو|لا|عندما|غدا|اليوم|بعد|الان|كل|بكرة|فكرني|" +
        "pls|plz|stp|porfa|porfi|بليز|yesterday|hier|ayer|امس|approximately|around|vers|environ|sobre|حوالي|" +
        "open|set|remind|ouvre|rappelle|abre|recuerdame|افتح|ذكرني|settings|parametres|ajustes|اعدادات|it|something|this|that|" +
        "am|pm|minutes?|hours?|seconds?|heures?|secondes?|horas?|minutos?|segundos?|الساعة|مساءا?|صباحا|please|svp|favor|فضلك|" +
        "tonight|next|before|after|only|except|until|but|without|again|provided|" +
        "mais|sauf|avant|apres|soir|matin|seulement|pero|salvo|antes|tarde|noche|solo|عند|قبل|الا|لكن|فقط|" +
        "can|could|would|should|will|what|where|which|who|is|are|does|did|maybe|daily|weekly|on|noon|midnight|.*n't|" +
        "sans|jamais|peux|pourquoi|est|quel|quelle|que|qui|midi|minuit|en|sin|nunca|tampoco|ni|puedes|cual|donde|mediodia|medianoche|" +
        "هل|كيف|لماذا|متى|لن|لم|ليس|بدون|غير|مش|بكره|ساعة|ساعتين|دقيقة|دقايق|نصف|الظهر|" +
        "remember|souviens|recuerda|تذكر|said|was|were|dit|etait|dijo|قال|story|cuento|قصة|" +
        "add|start|turn|launch|pause|play|alarm|timer|volume|send|delete|cancel|ajoute|mets|allume|eteins|regle|envoie|supprime|" +
        "anade|agrega|pon|enciende|apaga|manda|envia|borra|elimina|اضف|اضبط|شغل|اطفي|ارسل|احذف|اتصل|اشتري")

    private fun validLabel(original: String, note: Boolean = false): Boolean {
        val s = fold(original)
        if (!content.matches(s) || reason.containsMatchIn(s)) return false
        val words = s.split(' ', '-')
        if (words.first() == "do" && words.getOrNull(1) == "you") return false
        // French thé is a complete item, even though it folds to an English article.
        if (words.last() in missing && !original.substringAfterLast(' ').equals("thé", true)) return false
        for ((i, word) in words.withIndex()) {
            if (note && i > 0 && i == words.lastIndex && word in tomorrow) continue
            if (note && word == "عند" && words.getOrNull(i + 1) != null && number(words[i + 1]) == null) continue
            if (unsafe.matches(word) || ('\'' in word && word.split('\'').any(unsafe::matches))) return false
        }
        return true
    }

    private val dated = Regex("(?:(?:on|for|in|le|pour le|el|para el|في|يوم) )?(.+? [0-9]{4}) (?:at|a las?|a|الساعة|عند الساعة) (.+)")
    private fun schedule(s: String, now: LocalDateTime): Pair<String, Any>? {
        dated.matchEntire(s)?.let {
            val date = Exact.fullDate(it.groupValues[1]) ?: return null
            val time = clock(it.groupValues[2], false) ?: return null
            return date.atTime(time).takeIf { at -> at > now }?.let { at -> "time" to at.toString() }
        }
        relative.matchEntire(s)?.let { return "in_minutes" to (minutes(it.groupValues[1], false) ?: return null) }
        val (day, time) = absolute.matchEntire(s)?.destructured ?: return null
        val date = if (day in tomorrow) now.toLocalDate().plusDays(1) else now.toLocalDate()
        val at = date.atTime(clock(time, true) ?: return null)
        return if (at > now) "time" to at.toString() else null
    }

    private fun reminder(body: String, raw: String, now: LocalDateTime): Call? {
        val words = body.split(' ')
        if (words.size !in 3..18) return null
        val original = raw.split(' ').takeLast(words.size)
        for (size in words.size - 1 downTo 2) for (first in listOf(true, false)) {
            val time = if (first) words.take(size) else words.takeLast(size)
            val field = schedule(time.joinToString(" "), now) ?: continue
            val rest = if (first) original.drop(size) else original.dropLast(size)
            return reminderCall(rest.joinToString(" "), field)
        }
        return null
    }

    private fun reminderCall(text: String, field: Pair<String, Any>): Call? {
        val label = when (join.find(fold(text))?.value) {
            null -> text
            "d'" -> text.drop(2)
            else -> text.substringAfter(' ')
        }
        if (!validLabel(label)) return null
        return call("set_reminder", "text" to label, field)
    }

    private val write = Regex("(?:text|sms|send (?:a )?(?:text|sms|text message) to|envoie (?:un )?(?:sms|texto) au|manda (?:un )?(?:sms|mensaje de texto) al|" +
        "ارسل رسالة نصية (?:الى|للرقم)) (\\+?[0-9][0-9 .-]{4,18}[0-9])(?: that| saying| pour dire que| disant que| que| diciendo que| ان| تقول ان|:) (.+)")

    // Only a short, single statement for the existing user-confirmed SMS draft.
    private val statement = Regex("\\p{L}+(?:,? \\p{L}+){0,11}")
    private val draftCommand = Regex("then|also|if|not|never|or|how|why|can|could|call|send|text|buy|delete|turn|set|add|open|pause|start|remind|play|" +
        "puis|si|pas|appelle|envoie|achete|supprime|allume|eteins|ouvre|mets|regle|ajoute|rappelle|" +
        "luego|no|llama|manda|envia|compra|borra|pon|abre|enciende|apaga|anade|recuerdame|ثم|لا|اذا|و.+|اتصل|ارسل|احذف|شغل|افتح|اضبط|ذكرني")

    private val alarmLast = Regex("(?:(?:at|a las?|las?|a|في الساعة|الساعة|عند) )?(.+?) (?:set (?:an |my )?|as (?:an )?|mets |comme |pon |como |اضبط )?" +
        "(?:(?:an |un |une |una )?(?:alarm|alarme|reveil|alarma)|(?:ال|لل)?منبها?)(?: there| ahi| هنا)?")
    private val durationFirst = Regex("(?:(?:for|give me|pour|para|por|لمدة|من اجل) )?(.+?) (?:(?:$polite) )?" +
        "(?:(?:start|set|as|lance|mets|de|comme|inicia|pon|como|شغل|اضبط) )?(?:a |un |une |ال|لل)?(?:timer|minuteur|minuterie|temporizador|موقتا?)")
    private val volumeFirst = Regex("(?:(?:at|a|al|عند|على) )?(.+?) (?:de |en |comme |من )?(?:volume|sound|volumen|sonido|(?:مستوى )?الصوت)")
    private val keep = Regex(" (?:keep (?:it|the volume) there|leave it there|garde (?:ca|le volume)|laisse comme ca|dejalo asi|manten el volumen|ابق(?:ه| الصوت) هكذا)$")
    private val unitPercent = Regex("(?: ?%| percent| pour cent| por ciento| بالمية| في المية| بالماية| في الماية)$")
    private fun level(s: String) = when (s) {
        "half", "half volume", "la moitie", "moitie", "a la moitie", "la mitad", "a la mitad", "النصف", "نصف" -> 50
        "max", "maximum", "the maximum", "au maximum", "full", "maximo", "al maximo", "el maximo", "الحد الاقصى", "اقصى حد" -> 100
        "mute", "silent", "silence", "zero partout", "silencio", "الصمت", "الصمت التام" -> 0
        else -> number(s)
    }

    private fun setting(s: String, now: LocalDateTime): Call? {
        (durationFirst.matchEntire(s) ?: timer.matchEntire(s))?.let {
            val n = minutes(it.groupValues[1].replace(hyphenUnit, " "), true) ?: return null
            return call("set_timer", "minutes" to n)
        }
        val first = alarmLast.matchEntire(s)
        val value = first?.groupValues?.get(1) ?: alarm.matchEntire(s)?.groupValues?.get(1)
        if (value != null) {
            val next = value.substringAfterLast(' ') in tomorrow && !value.endsWith("de la manana")
            val time = if (next) value.substringBeforeLast(' ') else value
            val explicit = first != null && (time.endsWith(" heures") || time.endsWith(" o'clock") || s.startsWith("las "))
            val at = clock(time, next && digital.matches(time), explicit) ?: return null
            // The alarm tool can only ring at the next occurrence, not on a chosen date.
            if (next && at >= now.toLocalTime()) return null
            return call("set_alarm", "time" to at.toString())
        }
        val body = s.replace(keep, "")
        val amount = volumeFirst.matchEntire(body)?.groupValues?.get(1)
            ?: volume.matchEntire(body)?.groupValues?.get(1)
            ?: body.removePrefix("عند ").takeIf { s.endsWith("الصوت هكذا") }
        val n = level(amount?.replace(unitPercent, "") ?: return null) ?: return null
        return if (n in 0..100) call("set_volume", "percent" to n) else null
    }

    private val previous = Regex("(?:(?:go back to|return to|replay|play) (?:that|the) (?:previous|last|earlier) (?:song|track|chorus|tune)|" +
        "(?:retourne|reviens|passe) (?:a la (?:piste|chanson) precedente|au (?:morceau|refrain) precedent)|" +
        "(?:vuelve|regresa|pasa) (?:a la (?:pista|cancion) anterior|al estribillo anterior)|(?:ارجع|عد) الى (?:الاغنية السابقة|المقطع السابق))")
    private val nextTrack = Regex("(?:(?:skip|jump|go|move|fast forward) to (?:the )?next (?:song|track|tune)|" +
        "(?:avance jusqu'|passe )a la (?:piste|chanson) suivante|(?:adelanta hasta|pasa a) la siguiente (?:pista|cancion)|انتقل الى (?:الاغنية التالية|المقطع التالي))")
    private val playback = Regex("(?:(?:pause|resume) (?:this|the) (?:noisy |loud |current )?(?:track|song|music|tune)|play (?:the|this) song again|" +
        "(?:mets en pause|reprends|relance) (?:cette|la) (?:musique|piste|chanson)(?: bruyante)?|" +
        "(?:pausa|reanuda|vuelve a poner) (?:esta|la) (?:musica|cancion|pista)(?: ruidosa)?|" +
        "اوقف موقتا (?:هذه )?(?:المقطوعة|الاغنية|الموسيقى)(?: المزعجة)?|شغل (?:الاغنية|الموسيقى) مرة اخرى)")
    private val launch = Regex("(?:(?:could|can|would) you (?:open|launch)|(?:tu peux|peux-tu|pourrais-tu) (?:ouvrir|lancer)|" +
        "(?:puedes|podrias) (?:abrir|iniciar)|(?:هل )?يمكنك (?:فتح|تشغيل)) (.+?)\\??")
    private val nominalApp = Regex("(?:(.+) app|(?:l'appli|l'application|la app|la aplicacion|تطبيق) (.+))")
    private val request = Regex("(?<!\\p{L})(?:$polite)(?!\\p{L})")
    private val forMe = Regex(" (?:for me|pour moi|para mi|لي) *[?؟]")
    private fun controls(raw: String, input: String): Call? {
        val s = fold(raw)
        // Speech input can omit the comma after a location. Require a complete lamp command.
        for (i in s.indices) if (s[i] == ' ') {
            val control = fixed[s.substring(i + 1)] ?: continue
            val place = s.take(i)
            if (location.matches(place) && background(place)) return control().takeIf { it.tool == "flashlight" }
        }
        val action = when {
            previous.matches(s) -> "previous"
            nextTrack.matches(s) -> "next"
            playback.matches(s) -> "play_pause"
            else -> null
        }
        if (action != null) return call("media", "action" to action)
        val match = launch.matchEntire(s)?.takeIf { !s.endsWith('?') || request.containsMatchIn(fold(input)) || forMe.containsMatchIn(fold(input)) }
            ?: nominalApp.matchEntire(s)?.takeIf { request.containsMatchIn(fold(input)) } ?: return null
        val name = match.groupValues.drop(1).single { it.isNotEmpty() }
        if (name !in apps || playMusic.matches(s.removeSuffix("?").trim())) return null
        val original = raw.removeSuffix("?").removeSuffix(" app").split(' ').takeLast(name.count { it == ' ' } + 1).joinToString(" ")
        return if (fold(original) == name) call("open_app", "name" to original) else null
    }

    private val noteBack = Regex("(?:(?:note|write) (?:it|that|this) down|(?:add|put) (?:it|that|this) (?:to|on) my (?:tasks|list|task list)|" +
        "note[- ](?:le|ca)|ajoute (?:ca|cela) a (?:mes taches|ma liste)|ajoute-le a mes taches|" +
        "(?:anade|agrega)lo a (?:mis tareas|mi lista)|apuntalo|anotalo|دونه|سجله|اضف (?:هذا|ذلك) (?:الى|في) (?:مهامي|قايمتي))")
    private val rememberBack = Regex("remember (?:it|this|that)|keep (?:it|this|that) in mind|retiens (?:ca|cela)|retenez-le|souviens-t'en|recuerdalo|acuerdate|تذكر (?:هذا|ذلك)")
    private val rememberCue = Regex("(?:^| )(?:${rememberBack.pattern})(?: |$)")
    private val remember = Regex("(?:remember(?: that)?|keep (?:this|that) in mind|souviens-toi(?: que)?|retiens(?: que)?|" +
        "recuerda(?: que)?|acuerdate de que|تذكر(?: ان)?|احفظ) *:? (.+)")
    private val fact = Regex("(?:^| )(?:is|are|my|our|prefer|like|est|sont|mon|ma|prefere|es|son|mi|prefiero|هو|هي|افضل|احب|لدي) ")
    private fun memory(value: String): Call? {
        val s = fold(value)
        if (!statement.matches(s.replace("'", " ")) || !fact.containsMatchIn(s) || !background(s.replace(" no ", " "))) return null
        return call("remember", "fact" to value)
    }

    // A quote can fill a data slot but is never itself parsed as a request.
    private val quoted = Regex("«[^«»]+»|“[^“”]+”|\"[^\"]+\"|(?<!\\p{L})'[^']+(?:'\\p{L}+)*'(?!\\p{L})")
    private val recipient = "(?:to |au |a |al |الى |للرقم )?(\\+?[0-9][0-9 .-]{4,18}[0-9])"
    private val send = "(?:send|text|message|envoie|ecris(?:-leur|-lui)?|envia|manda|escribe(?:le)?|ارسل|اكتب له)"
    private val message = Regex("(?:$recipient $send|$send(?: a (?:text|message|note)| un (?:sms|message)| une note| un mensaje| una nota| رسالة| ملاحظة)? $recipient) *:? §")
    private val event = Regex("(?:(.+?) )?(?:add|schedule|book|ajoute|programme|reserve|anade|programa|reserva|اضف|جدول|احجز) §" +
        "(?: to my calendar| a mon calendrier| a mi calendario| الى تقويمي)?(?: (.+?))? (?:for|during|pendant|pour|durante|لمدة) (.+)")
    private fun withValue(s: String, value: String, now: LocalDateTime): Call? {
        val words = fold(value).replace('،', ',').replace("'", " ")
        if (!statement.matches(words) || words.split(' ', ',').any(draftCommand::matches)) return null
        message.matchEntire(s)?.let {
            val phone = it.groupValues.drop(1).single { field -> field.isNotEmpty() }.filter { c -> c.isDigit() || c == '+' }
            if (phone.count(Char::isDigit) !in 6..15) return null
            return call("write_message", "phone" to phone, "text" to value)
        }
        if ((listItem.matchEntire(s) ?: task.matchEntire(s))?.groupValues?.contains("§") == true && validLabel(value)) {
            return call("add_task", "text" to value)
        }
        // Never infer an event's length from its title.
        val (before, after, span) = event.matchEntire(s)?.destructured ?: return null
        val date = listOf(before, after).singleOrNull { it.isNotEmpty() } ?: return null
        val start = schedule(date, now)?.takeIf { it.first == "time" } ?: return null
        val length = minutes(span, true)?.takeIf { it % 1 == 0.0 } ?: return null
        return call("add_event", "title" to value, "start" to start.second, "minutes" to length.toInt())
    }

    fun read(text: String, now: LocalDateTime): Call? {
        if (text.length !in 1..200 || '§' in text) return null
        val input = spaces.replace(text.trim().trimEnd('.', '!', '۔').trim(), " ")
        direct(input, now)?.let { return it }
        val quote = quoted.find(input)
        val masked = if (quote == null) input else input.replaceRange(quote.range, "§")
        val pieces = clauses(masked) ?: return null
        val raw = pieces.joinToString(" ")
        val s = fold(raw)
        if (quote != null) return withValue(s, quote.value.drop(1).dropLast(1).trim(), now)
        if (pieces.size == 2) {
            val (value, command) = pieces
            if (rememberBack.matches(fold(command))) return memory(value)
            if (noteBack.matches(fold(command)) && validLabel(value, note = true)) return call("add_task", "text" to value)
            // Never concatenate an unrecognised neighbour onto an open-ended label.
            if (schedule(fold(value), now) != null && remind.matches(fold(command))) return direct(raw, now)
            if (schedule(fold(command), now) != null && remind.matches(fold(value))) return direct(raw, now)
        } else {
            if (raw != input) direct(raw, now)?.let { return it }
            controls(raw, input)?.let { return it }
            remember.matchEntire(s)?.let {
                val n = it.groupValues[1].count { c -> c == ' ' } + 1
                return memory(raw.split(' ').takeLast(n).joinToString(" "))
            }
        }
        return setting(s, now)
    }

    private fun direct(input: String, now: LocalDateTime): Call? {
        val lower = fold(input)
        val s = stripPoliteness(lower)
        fixed[s]?.let { return it() }
        alarm.matchEntire(s)?.let { return call("set_alarm", "time" to (clock(it.groupValues[1], false) ?: return null).toString()) }
        (timer.matchEntire(s) ?: timerLast.matchEntire(s))?.let {
            val length = it.groupValues[1].replace(hyphenUnit, " ")
            return call("set_timer", "minutes" to (minutes(length, true) ?: return null))
        }
        volume.matchEntire(s)?.let {
            val percent = level(it.groupValues[1]) ?: return null
            return if (percent in 0..100) call("set_volume", "percent" to percent) else null
        }
        val raw = after.find(lower)?.let { match ->
            input.split(' ').dropLast(match.value.count { it == ' ' }).joinToString(" ").trimEnd(',', '،')
        } ?: input
        fun tail(value: String) = if (' ' !in value) raw.substringAfterLast(' ') else
            raw.split(' ').takeLast(value.count { it == ' ' } + 1).joinToString(" ")
        // Only with a number written out. Names need the contacts, and the model asks when several fit.
        write.matchEntire(s)?.let {
            val (phone, value) = it.destructured
            if (!statement.matches(value) || value.split(' ', ',').any(draftCommand::matches)) return null
            if (phone.count(Char::isDigit) !in 6..15) return null
            return call("write_message", "phone" to phone.filter { c -> c in '0'..'9' || c == '+' }, "text" to tail(value))
        }
        remind.matchEntire(s)?.let { return reminder(it.groupValues[1], raw, now) }
        timeFirst.matchEntire(s)?.let {
            return reminderCall(tail(it.groupValues[2]), schedule(it.groupValues[1], now) ?: return null)
        }
        (listItem.matchEntire(s) ?: task.matchEntire(s))?.let {
            val item = it.groups.drop(1).filterNotNull().single()
            // Count words, not characters: folding can remove several marks per word.
            val suffix = s.substring(item.range.last + 1).count { c -> c == ' ' }
            val original = raw.split(' ').dropLast(suffix).takeLast(item.value.count { c -> c == ' ' } + 1)
                .joinToString(" ").substringAfter(':')
            if (fold(original) != item.value || !validLabel(original, note = ':' in s)) return null
            return call("add_task", "text" to original)
        }
        app.matchEntire(s)?.let {
            val value = it.groupValues[1]
            val name = value.removeSuffix(" app")
            if (name !in apps || playMusic.matches(s)) return null
            val original = tail(value).substringAfter('\'').substringAfter('’')
            return call("open_app", "name" to if (value == name) original else original.substringBeforeLast(' '))
        }
        return null
    }
}
