package local.phonent

import java.text.Normalizer
import java.time.LocalDateTime
import java.time.LocalTime
import org.json.JSONObject

object Instant {
    class Call(val tool: String, val args: JSONObject)

    private fun call(tool: String, vararg fields: Pair<String, Any>) =
        Call(tool, JSONObject().apply { for ((key, value) in fields) put(key, value) })

    private val marks = Regex("\\p{M}+")
    private val spaces = Regex("[ \\t\\u00a0\\u202f]+")
    internal fun fold(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(marks, "").replace('’', '\'').replace('٪', '%').map {
            when (it) {
                in '٠'..'٩', in '۰'..'۹' -> it.digitToInt().digitToChar()
                else -> it
            }
        }.joinToString("")

    private val polite = "please|s'il te plait|s'il vous plait|svp|por favor|من فضلك|لو سمحت|رجاء|رجاءا"
    private val before = Regex("^(?:$polite)[,،]? ")
    private val after = Regex("[,،]? (?:$polite)$")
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
                if (base < 60) for (n in 1..9) put(join(ten, units[n]), base + n)
            }
        }
        series("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen",
            "twenty thirty forty fifty sixty") { t, u -> "$t $u" }
        series("zero un deux trois quatre cinq six sept huit neuf dix onze douze treize quatorze quinze seize",
            "vingt trente quarante cinquante soixante") { t, u -> if (u == "un") "$t et un" else "$t $u" }
        put("une", 1); put("dix sept", 17); put("dix huit", 18); put("dix neuf", 19)
        series("cero uno dos tres cuatro cinco seis siete ocho nueve diez once doce trece catorce quince dieciseis diecisiete dieciocho diecinueve",
            "veinte treinta cuarenta cincuenta sesenta") { t, u -> if (t == "veinte") "veinti$u" else "$t y $u" }
        put("una", 1); put("veintiun", 21)
        for (units in listOf("صفر واحد اثنان ثلاثة اربعة خمسة ستة سبعة ثمانية تسعة عشرة", "صفر واحدة اثنتان ثلاث اربع خمس ست سبع ثماني تسع عشر")) {
            for (tens in listOf("عشرون ثلاثون اربعون خمسون ستون", "عشرين ثلاثين اربعين خمسين ستين")) {
                series(units, tens) { t, u -> "$u و$t" }
            }
        }
        for (row in listOf("احد اثنا ثلاثة اربعة خمسة ستة سبعة ثمانية تسعة", "احدى اثنتا ثلاث اربع خمس ست سبع ثماني تسع")) {
            row.split(' ').forEachIndexed { i, unit -> put(unit + if (row.startsWith("احدى")) " عشرة" else " عشر", 11 + i) }
        }
        "الواحدة الثانية الثالثة الرابعة الخامسة السادسة السابعة الثامنة التاسعة العاشرة".split(' ').forEachIndexed { i, word -> put(word, i + 1) }
        put("الحادية عشرة", 11); put("الثانية عشرة", 12)
    }
    private fun number(s: String) = if (s.length in 1..4 && s.all { it in '0'..'9' }) s.toInt() else numbers[s.replace('-', ' ')]

    private val duration = Regex("(.+) (seconds?|secs?|secondes?|segundos?|ثواني?|ثانية|minutes?|mins?|minutos?|دقايق|دقيقة|hours?|hrs?|heures?|horas?|ساعات|ساعة)")
    private fun minutes(s: String, timer: Boolean): Double? {
        when (s) {
            "an hour", "ساعة" -> return 60.0
            "ساعتين", "ساعتان" -> return 120.0
            "دقيقة", "a minute" -> return 1.0
            "دقيقتين", "دقيقتان" -> return 2.0
            "half an hour", "une demi-heure", "media hora", "نصف ساعة" -> return 30.0
        }
        val (amount, unit) = duration.matchEntire(s)?.destructured ?: return null
        val n = number(amount)?.toDouble() ?: return null
        val value = when (unit.first()) {
            's', 'ث' -> if (timer) n / 60 else return null
            'h', 'س' -> n * 60
            else -> n
        }
        return value.takeIf { it > 0 && it <= if (timer) 1440 else 9999 }
    }

    private val digital = Regex("([0-9]{1,2})[:h]([0-9]{2})")
    private val morning = Regex(" ?(?:a\\.?m\\.?|in the morning|du matin|de la manana|صباحا|ص)$")
    private val evening = Regex(" ?(?:p\\.?m\\.?|in the evening|in the afternoon|du soir|de la tarde|de la noche|مساءا?|م)$")
    private val half = Regex(" (?:heures? et demie|y media|والنصف|ونصف)$")
    private val hour = Regex("(?: heures?|h| o'clock)$")
    private fun clock(value: String, reminder: Boolean): LocalTime? {
        when (value) {
            "noon", "midi", "mediodia", "الظهر", "ظهرا" -> return LocalTime.NOON
            "midnight", "minuit", "medianoche", "منتصف الليل" -> return LocalTime.MIDNIGHT
        }
        val pm = evening.find(value)
        val period = pm ?: morning.find(value)
        val bare = value.dropLast(period?.value?.length ?: 0)
        val digits = digital.matchEntire(bare)
        val past = bare.startsWith("half past ") || half.containsMatchIn(bare)
        val word = when {
            digits != null -> digits.groupValues[1]
            past -> bare.removePrefix("half past ").replace(half, "")
            else -> bare.replace(hour, "")
        }
        var h = number(word) ?: return null
        val m = digits?.groupValues?.get(2)?.toInt() ?: if (past) 30 else 0
        if (h > 23 || m > 59) return null
        if (period != null) {
            if (h !in 1..12) return null
            h = h % 12 + if (pm != null) 12 else 0
        } else if (reminder && h in 1..12 && !bare.endsWith('h') &&
            (digits == null || (':' in bare && word.length == 1))) return null
        return LocalTime.of(h, m)
    }

    private val alarm = Regex("(?:(?:set (?:an |the )?alarm|alarm) (?:for|at) |" +
        "(?:mets|regle|programme) (?:un |une |le |l')?(?:reveil|alarme) a |" +
        "(?:pon|programa|configura) (?:una |la )?alarma (?:para las?|a las?|al|para el) |" +
        "(?:اضبط|ضبط|ضع) (?:ال)?منبها? (?:للساعة |(?:على )?(?:الساعة )?))(.+)")
    private val timer = Regex("(?:(?:(?:set|start) (?:a )?)?timer(?: for)?|(?:mets|lance|demarre|regle) (?:un |le )?minuteur(?: de| pour)?|(?:pon|inicia|configura) (?:un |el )?temporizador(?: de| por| para)?|(?:اضبط|شغل|ابدا|ضع) (?:ال)?موقتا?(?: لمدة)?) (.+)")
    private val volume = Regex("(?:volume(?: to| a)?|set (?:the )?(?:media )?volume(?: to)?|media volume(?: to)?|" +
        "(?:mets|regle) le volume(?: a)?|(?:(?:pon|ajusta) el )?volumen(?: al| a)?|" +
        "(?:اضبط |اجعل )?(?:مستوى )?الصوت(?: على| الى)?) (.+?)(?: ?%| percent| pour cent| por ciento| بالمية| في المية| بالماية| في الماية)?")
    private val app = Regex("(?:open|launch|ouvre|abre|افتح) (.+)")
    private val plain = Regex("(?:google |microsoft |apple |youtube |amazon |واتس )?[\\p{L}][\\p{L}0-9]*")
    private val task = Regex("(?:add (?:a )?task|ajoute (?:une )?tache|(?:anade|agrega) (?:una )?tarea|اضف مهمة)(?: ?:)? (.+)")
    private val remind = Regex("(?:remind me|rappelle-moi|rappelle moi|recuerdame|ذكرني) (.+)")
    private val relative = Regex("(?:in|dans|en|dentro de|بعد) (.+)")
    private val absolute = Regex("(?:(today|tomorrow|aujourd'hui|demain|hoy|manana|اليوم|غدا) )?(?:at|a las?|a|al|au|في الساعة|الساعة|عند) (.+)")
    private val tomorrow = setOf("tomorrow", "demain", "manana", "غدا")
    private val join = Regex("^(?:to |de |d'|ان |بان )")
    private val content = Regex("\\p{L}+(?:['-]\\p{L}+)*(?: \\p{L}+(?:['-]\\p{L}+)*){0,6}")
    private val missing = setOf("to", "de", "an", "a", "the", "app", "apps", "application", "an app", "ان", "بان", "تطبيق", "una", "un", "une", "la", "le", "el")
    // Free text must not swallow a second command, a qualifier or another time.
    private val unsafe = Regex("(?:^| )(?:and|or|then|also|if|unless|when|not|don't|never|now|later|today|tomorrow|at|in|every|instead|how|why|" +
        "et|ou|puis|si|quand|ne|pas|demain|aujourd'hui|dans|maintenant|chaque|comment|" +
        "y|o|luego|despues|no|cuando|hoy|manana|ahora|cada|como|" +
        "و|ثم|او|اذا|لو|لا|عندما|غدا|اليوم|بعد|الان|كل|وافتح|وشغل|واضبط|وذكرني|واضف|" +
        "open|set|remind|ouvre|rappelle|abre|recuerdame|افتح|ذكرني|settings|parametres|ajustes|اعدادات|it|something|this|that|" +
        "am|pm|minutes?|hours?|heures?|horas?|minutos?|الساعة|مساء|صباحا|please|svp|por favor|من فضلك|" +
        "tonight|next|before|after|only|except|until|but|without|again|provided|" +
        "mais|sauf|avant|apres|soir|matin|seulement|pero|salvo|antes|tarde|noche|solo|عند|قبل|الا|لكن|فقط)(?: |$)")

    private fun schedule(s: String, now: LocalDateTime): Pair<String, Any>? {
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
            val text = rest.joinToString(" ")
            val normalized = fold(text)
            val prefix = join.find(normalized)?.value.orEmpty()
            val payload = normalized.removePrefix(prefix)
            if (payload in missing || !content.matches(payload) || unsafe.containsMatchIn(payload)) return null
            val label = when {
                prefix.isEmpty() -> text
                prefix == "d'" -> text.drop(2)
                else -> text.substringAfter(' ')
            }
            return call("set_reminder", "text" to label, field)
        }
        return null
    }

    private val write = Regex("(?:text|sms|send (?:a )?(?:text|sms|text message) to|envoie (?:un )?(?:sms|texto) au|manda (?:un )?(?:sms|mensaje de texto) al|" +
        "ارسل رسالة نصية (?:الى|للرقم)) (\\+?[0-9][0-9 .-]{4,18}[0-9])(?: that| saying| pour dire que| disant que| que| diciendo que| ان| تقول ان|:) (.+)")

    // A message may say anything, but a second request after it belongs to the model.
    private val another = Regex("(?:^| |,)(?:(?:and|then|et|puis|y|luego|ثم) (?:then |also |puis |luego )?(?:set|remind|open|turn|start|add|call|text|play|make|mets|regle|rappelle|ouvre|ajoute|appelle|allume|envoie|pon|recuerda|abre|anade|llama|enciende|manda|اضبط|ذكرني|افتح|اضف|اتصل|شغل)|و(?:اضبط|ذكرني|افتح|اضف|اتصل|شغل))(?: |$)")

    fun read(text: String, now: LocalDateTime): Call? {
        if (text.length !in 1..200) return null
        val input = spaces.replace(text.trim().trimEnd('.', '!', '۔').trim(), " ")
        val lower = fold(input)
        val s = lower.replace(before, "").replace(after, "")
        val raw = input.split(' ').dropLast(after.find(lower)?.value?.count { it == ' ' } ?: 0).joinToString(" ").trimEnd(',', '،')
        fun tail(value: String) = raw.split(' ').takeLast(value.count { it == ' ' } + 1).joinToString(" ")
        fixed[s]?.let { return it() }
        alarm.matchEntire(s)?.let { return call("set_alarm", "time" to (clock(it.groupValues[1], false) ?: return null).toString()) }
        timer.matchEntire(s)?.let { return call("set_timer", "minutes" to (minutes(it.groupValues[1], true) ?: return null)) }
        volume.matchEntire(s)?.let {
            val percent = number(it.groupValues[1]) ?: return null
            return if (percent in 0..100) call("set_volume", "percent" to percent) else null
        }
        // Only with a number written out. Names need the contacts, and the model asks when several fit.
        write.matchEntire(s)?.let {
            val (phone, value) = it.destructured
            return if (another.containsMatchIn(value)) null else call("write_message", "phone" to phone.filter { c -> c in '0'..'9' || c == '+' }, "text" to tail(value))
        }
        remind.matchEntire(s)?.let { return reminder(it.groupValues[1], raw, now) }
        task.matchEntire(s)?.let {
            val value = it.groupValues[1]
            if (value !in missing && content.matches(value) && !unsafe.containsMatchIn(value)) return call("add_task", "text" to tail(value))
        }
        app.matchEntire(s)?.let {
            val name = it.groupValues[1]
            if (name !in missing && plain.matches(name) && !unsafe.containsMatchIn(name)) return call("open_app", "name" to tail(name))
        }
        return null
    }
}
