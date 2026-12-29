package local.phonent

import java.time.LocalDateTime
import kotlin.system.measureNanoTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class InstantTest {
    private val now = LocalDateTime.parse("2026-12-31T10:15:45")

    private fun expect(phrase: String, tool: String, vararg fields: Pair<String, Any>) {
        val result = Instant.read(phrase, now)
        assertEquals(phrase, tool, result?.tool)
        val args = result!!.args
        assertEquals(phrase, fields.size, args.length())
        for ((key, value) in fields) assertEquals("$phrase: $key", value, args.opt(key))
    }

    private fun four(tool: String, field: Pair<String, Any>?, en: String, fr: String, ar: String, es: String) {
        for (phrase in listOf(en, fr, ar, es)) {
            if (field == null) expect(phrase, tool) else expect(phrase, tool, field)
        }
    }

    @Test fun alarms() {
        fun at(time: String, en: String, fr: String, ar: String, es: String) = four("set_alarm", "time" to time, en, fr, ar, es)
        at("07:30", "Please, set an alarm for half past seven!", "Mets un réveil à 7h30.", "اضبط المنبه على الساعة ٧:٣٠", "Pon una alarma a las siete y media")
        at("19:30", "Set alarm at 7:30 PM", "Règle une alarme à 19h30", "اضبط منبها للساعة السابعة والنصف مساءً", "Programa la alarma para las 7:30 de la tarde")
        at("12:00", "Alarm at noon", "Mets une alarme à midi", "اضبط المنبه على ۱۲:۰۰", "Pon una alarma al mediodía")
        at("00:00", "Set an alarm for 12 am", "Programme un reveil a minuit", "اضبط المنبه على منتصف الليل", "Pon la alarma a las 00:00")
        at("06:00", "Set the alarm for six am", "Mets le réveil à six heures du matin", "اضبط المنبه على السادسة صباحا", "Pon una alarma a las seis de la mañana")
        at("21:45", "Alarm for 21:45", "Regle un reveil a 21:45", "ضع منبه الساعة ٢١:٤٥", "Configura una alarma para las 21:45")
    }

    @Test fun durationsAndVolume() {
        fun timer(n: Double, en: String, fr: String, ar: String, es: String) = four("set_timer", "minutes" to n, en, fr, ar, es)
        timer(5.0, "Start a timer for five minutes", "Lance un minuteur de cinq minutes", "شغل مؤقت لمدة خمس دقائق", "Inicia un temporizador de cinco minutos")
        timer(0.5, "Timer for thirty seconds", "Mets un minuteur de trente secondes", "اضبط المؤقت لمدة ثلاثين ثانية", "Pon un temporizador de treinta segundos")
        timer(120.0, "Set a timer for two hours", "Règle le minuteur pour deux heures", "اضبط مؤقت لمدة ساعتين", "Pon el temporizador por dos horas")
        timer(25.0, "Timer twenty-five minutes", "Demarre un minuteur de vingt-cinq minutes", "ابدأ مؤقتا لمدة خمس وعشرين دقيقة", "Configura un temporizador de veinticinco minutos")
        timer(15.0, "Set timer for fifteen minutes", "Lance le minuteur pour quinze minutes", "شغل المؤقت لمدة خمس عشرة دقيقة", "Pon un temporizador para quince minutos")
        timer(60.0, "Start timer for sixty minutes", "Mets un minuteur de soixante minutes", "شغل المؤقت لمدة ستين دقيقة", "Inicia un temporizador de sesenta minutos")
        four("set_volume", "percent" to 40, "Set the media volume to 40%", "Règle le volume à quarante pour cent", "اضبط مستوى الصوت على ٤٠٪", "Ajusta el volumen al cuarenta por ciento")
        four("set_volume", "percent" to 55, "Volume fifty five percent", "Mets le volume à 55 %", "اجعل الصوت ۵۵٪", "Pon el volumen al cincuenta y cinco por ciento")
        four("set_volume", "percent" to 0, "Set volume to zero", "Volume à zéro", "الصوت صفر", "Volumen al cero")
    }

    @Test fun controls() {
        four("flashlight", "on" to true, "Turn on the flashlight, please.", "Allume la lampe torche, s’il te plaît !", "من فضلك، شغل المصباح", "Por favor, enciende la linterna")
        four("flashlight", "on" to false, "Turn the flashlight off", "Éteins la torche", "أطفئ الكشاف", "Apaga la linterna")
        four("flashlight", "on" to true, "Flashlight on!", "Allume la lampe", "شغّل الفلاش", "Activa la linterna")
        four("media", "action" to "play_pause", "Pause the music", "Mets en pause", "إيقاف مؤقت", "Pausa la música")
        four("media", "action" to "next", "Next song", "Piste suivante", "الأغنية التالية", "Siguiente cancion")
        four("media", "action" to "previous", "Previous track", "Chanson précédente", "المقطع السابق", "Pista anterior")
        four("read_tasks", null, "Read my tasks", "Lis mes tâches", "اقرأ مهامي", "Lee mis tareas")
        four("read_tasks", null, "Show my tasks", "Affiche mes taches", "اعرض المهام", "Muéstrame mis tareas")
        four("phone_status", null, "Phone status", "État du téléphone", "حالة الهاتف", "Estado del teléfono")
        four("phone_status", null, "Battery level", "Niveau de batterie", "حالة البطارية", "Nivel de bateria")
        four("open_settings", "page" to "main", "Open settings", "Ouvre les paramètres", "افتح الإعدادات", "Abre los ajustes")
        four("open_settings", "page" to "wifi", "Open Wi-Fi settings", "Ouvre les parametres WiFi", "افتح إعدادات الواي فاي", "Abre ajustes de wifi")
        four("open_settings", "page" to "bluetooth", "Open Bluetooth settings", "Ouvre les réglages Bluetooth", "افتح إعدادات البلوتوث", "Abre los ajustes de Bluetooth")
        four("open_app", "name" to "YouTube", "Open YouTube", "Ouvre YouTube", "افتح YouTube", "Abre YouTube")
        four("open_app", "name" to "Google Maps", "Launch Google Maps", "Ouvre Google Maps", "افتح Google Maps لو سمحت", "Abre Google Maps, por favor")
    }

    @Test fun tasksAndReminders() {
        expect("Add a task: Buy tea", "add_task", "text" to "Buy tea")
        expect("Ajoute une tâche : acheter du thé", "add_task", "text" to "acheter du thé")
        expect("أضف مهمة شراء الحليب", "add_task", "text" to "شراء الحليب")
        expect("Añade una tarea comprar café", "add_task", "text" to "comprar café")
        fun later(s: String, label: String, minutes: Double) = expect(s, "set_reminder", "text" to label, "in_minutes" to minutes)
        later("Remind me in ten minutes to drink water", "drink water", 10.0)
        later("Rappelle-moi de boire dans dix minutes", "boire", 10.0)
        later("ذكرني بعد عشر دقائق بشرب الماء", "بشرب الماء", 10.0)
        later("Recuérdame beber agua en diez minutos", "beber agua", 10.0)
        later("Remind me to stretch in an hour", "stretch", 60.0)
        later("Rappelle-moi dans une heure d'étudier", "étudier", 60.0)
        later("ذكّرني أن أدرس بعد ساعة", "أدرس", 60.0)
        later("Recuerdame dentro de una hora estudiar", "estudiar", 60.0)
        fun at(s: String, label: String, time: String) = expect(s, "set_reminder", "text" to label, "time" to time)
        at("Remind me today at 7 pm to walk", "walk", "2026-12-31T19:00")
        at("Rappelle-moi à midi de marcher", "marcher", "2026-12-31T12:00")
        at("ذكرني بالمشي اليوم الساعة ١٩:٠٠", "بالمشي", "2026-12-31T19:00")
        at("Recuérdame caminar al mediodía", "caminar", "2026-12-31T12:00")
        at("Remind me to run tomorrow at 07:30", "run", "2027-01-01T07:30")
        at("Rappelle-moi demain à 7h30 de courir", "courir", "2027-01-01T07:30")
        at("ذكرني غدًا الساعة السابعة صباحًا أن أقرأ", "أقرأ", "2027-01-01T07:00")
        at("Recuérdame mañana a las siete de la mañana correr", "correr", "2027-01-01T07:00")
    }

    private fun refuse(vararg phrases: String) {
        val accepted = phrases.filter { Instant.read(it, now) != null }
        assertTrue(accepted.toString(), accepted.isEmpty())
    }

    @Test fun refusalsEnglish() = refuse(
        "don't set an alarm", "how do I set an alarm?", "set an alarm", "alarm at 25:00", "alarm at 7:62", "set timer for minutes",
        "open Maps?", "open Maps and pause", "open Maps if online", "open it", "set volume to 101%", "pause when ready",
        "remind me at 7 to run", "remind me to run today at 09:00", "remind me in five minutes", "remind me in five minutes to run if sunny",
        "add task buy tea and open Maps", "timer for zero seconds", "set alarm for 7 am every day", "open Maps in private mode",
        "remind me tomorrow at 7:30 to run", "remind me in ten minutes to", "open app")

    @Test fun refusalsFrench() = refuse(
        "ne mets pas de réveil", "comment mettre un réveil ?", "mets une alarme", "mets un réveil à 24h00", "lance un minuteur",
        "ouvre Maps ?", "ouvre Maps puis YouTube", "ouvre Maps si possible", "ouvre", "volume à 101%", "éteins la torche demain",
        "rappelle-moi à 7 de lire", "rappelle-moi de lire à 09:00", "rappelle-moi dans cinq minutes", "rappelle-moi de lire si possible dans une heure",
        "ajoute une tâche acheter du pain et ouvre Maps", "mets un réveil à midi sauf lundi")

    @Test fun refusalsArabic() = refuse(
        "لا تضبط المنبه", "كيف اضبط المنبه؟", "اضبط المنبه", "اضبط المنبه على ٢٦:٠٠", "شغل مؤقت",
        "افتح الخرائط؟", "افتح الخرائط وشغل المصباح", "افتح الخرائط اذا امكن", "افتح", "الصوت ١٠١٪", "شغل المصباح غدا",
        "ذكرني الساعة ٧ بالمشي", "ذكرني اليوم الساعة ٠٩:٠٠ بالمشي", "ذكرني بعد ساعة", "ذكرني بعد ساعة بالمشي إذا أمكن",
        "أضف مهمة شراء الحليب ثم افتح الخرائط", "اضبط المنبه على ٧:٠٠ كل يوم")

    @Test fun refusalsSpanish() = refuse(
        "no pongas una alarma", "¿cómo pongo una alarma?", "pon una alarma", "pon una alarma a las 25:00", "inicia un temporizador",
        "abre Maps?", "abre Maps y pausa", "abre Maps si puedes", "abre", "volumen al 101%", "apaga la linterna mañana",
        "recuérdame a las 7 correr", "recuérdame correr hoy a las 09:00", "recuérdame en dos horas", "recuérdame en una hora correr si puedo",
        "agrega tarea comprar pan y abre Maps", "pon una alarma a las 8:00 cada día")

    @Test fun textsToANumber() {
        fun text(phrase: String, phone: String, words: String) = expect(phrase, "write_message", "phone" to phone, "text" to words)
        text("Text 0600000000 that I am running ten minutes late", "0600000000", "I am running ten minutes late")
        text("Please send a text to +33 6 00 00 00 00: Happy birthday, Lea", "+33600000000", "Happy birthday, Lea")
        text("Envoie un SMS au 0600000000 pour dire que je suis en retard", "0600000000", "je suis en retard")
        text("Manda un SMS al 600000000 diciendo que llego tarde", "600000000", "llego tarde")
        text("أرسل رسالة نصية إلى 0600000000: سأتأخر قليلا", "0600000000", "سأتأخر قليلا")
        refuse("Text Sam that I am late", "Text 0600000000", "Text 0600000000 I am late", "Text me the number 0600000000", "Text 12 that I am late",
            "Text 0600000000 that I am late and set an alarm for 6", "Envoie un SMS au 0600000000 pour dire que je suis en retard puis allume la lampe")
        text("Text 0600000000 that bread and milk are at home", "0600000000", "bread and milk are at home")
    }

    @Test fun thousandReads() {
        val phrases = listOf("Set an alarm for 7:30 pm", "Rappelle-moi demain à 7h30 de courir", "شغل مؤقت لمدة خمس دقائق", "Abre YouTube")
        val elapsed = measureNanoTime { repeat(1000) { assertNotNull(Instant.read(phrases[it % phrases.size], now)) } }
        assertTrue("$elapsed ns", elapsed < 1_000_000_000L)
    }
}
