package local.phonent

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.DateTimeException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

object Exact {
    data class Result(val text: String, val working: String)

    fun answer(text: String, now: LocalDateTime, locale: Locale): Result? {
        val query = Query(locale)
        query.run(text, now.toLocalDate())?.let { return it }
        if (text.length !in 1..200) return null
        val clause = Instant.clauses(text.trim().replace(Regex("[\\p{Zs}\\t]+"), " "))?.singleOrNull() ?: return null
        val body = Instant.fold(clause.removeSuffix("?")).replaceFirst(ask, "")
        if (add.matches(body)) return Query(locale).run(body, now.toLocalDate())
        val (left, op, right) = spoken.matchEntire(body)?.destructured ?: return null
        fun operand(s: String) = Instant.spokenNumber(s)?.toString() ?: s.takeIf { it.matches(Regex(N)) }
        val sign = when (op) {
            "plus", "mas", "زايد", "+" -> "+"
            "minus", "take away", "moins", "menos", "ناقص", "-" -> "-"
            "times", "multiplied by", "fois", "multiplie par", "por", "multiplicado por", "في", "ضرب", "×", "*" -> "*"
            else -> "/"
        }
        return Query(locale).run("${operand(left) ?: return null} $sign ${operand(right) ?: return null}", now.toLocalDate())
    }

    /** Tool expressions always use a decimal point, independent of the phone language. */
    fun sum(expression: String): String? = Query(Locale.ROOT, true).run(expression, null)?.text

    private const val N = "[+-]?(?:[0-9]+(?:[.,٫٬][0-9]+)*|[.,٫][0-9]+)"
    private val percentWords = Regex(" (?:percent|per cent|pour cent|por ciento|بالمئة|بالمائة|في المئة|في المائة)(?= |$)")
    private val ask = Regex("^(?:what is|what'?s|how much is|calculate|compute|combien font|combien fait|combien vaut|[cç]a fait combien|c'est combien|calcule|(?:a )?cu[aá]nto (?:es|son|da|sale)(?: el)?|calcula(?: el)?|كم يساوي|كم تساوي|احسب|ما ناتج|ما هو|كم|كام) ")
    private val spoken = Regex("(.+?) (plus|mas|زايد|minus|take away|moins|menos|ناقص|times|multiplied by|fois|multiplie par|por|multiplicado por|في|ضرب|" +
        "divided by|divise par|dividido (?:por|entre)|مقسوما? على|على|[+*/×÷-]) (.+)")
    private const val AMOUNT = "([€$£]?)($N) ?([€$£]?)"
    private const val RATE = "($N) ?%"
    private const val TIP = "tip|de pourboire|de propina|إكرامية|اكرامية|بقشيش"
    private val tipFirst = Regex("(?:(?:a |un |una )?$RATE (?:$TIP)|(?:tip(?: of)?|pourboire(?: de)?|propina(?: de| del)?|إكرامية|اكرامية|بقشيش) $RATE) (?:on|for|sur|de|sobre|على|من) $AMOUNT")
    private val total = Regex("(?:total (?:on |de )?)?$AMOUNT (?:with|plus|avec|con|más|مع|زائد|\\+) (?:a |un |una )?$RATE (?:$TIP)")
    private val add = Regex("(?:add|(?:the )?sum of|sum|additionne|(?:la )?somme de|(?:la )?suma de|suma|اجمع|مجموع) (.+?) (?:and |to |et |y |و ?)(.+)")
    private val plus = Regex("(.+?) (?:plus|más|mas|زائد|\\+) (.+)")
    private fun String.parts(pattern: String) = Regex(pattern).matchEntire(this)?.groupValues

    private data class Measure(val family: String, val factor: BigDecimal, val symbol: String)
    private val units = buildMap {
        fun add(family: String, factor: String, names: String) {
            val measure = Measure(family, factor.toBigDecimal(), names.substringBefore('|'))
            names.split('|').forEach { put(it.lowercase(Locale.ROOT), measure) }
        }
        add("m", "1", "m|meter|meters|metre|metres|mètre|mètres|metro|metros|متر|أمتار|م")
        add("m", "1000", "km|kilometer|kilometers|kilometre|kilometres|kilomètre|kilomètres|kilómetro|kilómetros|كيلومتر|كم")
        add("m", ".01", "cm|centimeter|centimeters|centimetres|centimètres|centímetros|سم")
        add("m", ".001", "mm|millimeters|millimetres|ملم")
        add("m", "1609.344", "mi|mile|miles|milla|millas|ميل|أميال")
        add("m", ".3048", "ft|feet|foot|pied|pieds|pie|pies|قدم|أقدام")
        add("m", ".0254", "in|inch|inches|pouce|pouces|pulgada|pulgadas|بوصة")
        add("m", ".9144", "yd|yard|yards")
        add("g", "1", "g|gram|grams|gramme|grammes|gramo|gramos|غرام|غ|جرام")
        add("g", "1000", "kg|kilogram|kilograms|kilogramme|kilogrammes|kilo|kilos|kilogramo|kilogramos|كغ|كجم|كيلوغرام|كيلو")
        add("g", ".001", "mg|milligrams|ملغ")
        add("g", "1000000", "t|tonne|tonnes|tonelada|طن")
        add("g", "453.59237", "lb|lbs|pound|pounds|livre|livres|libra|libras|رطل|أرطال")
        add("g", "28.349523125", "oz|ounce|ounces|onzas|أونصة")
        add("L", "1", "L|liter|liters|litre|litres|litro|litros|لتر|لترات|ل")
        add("L", ".001", "mL|milliliter|milliliters|millilitre|millilitres|mililitros|مل|cm³")
        add("L", ".01", "cL")
        add("L", "1000", "m³|m3")
        add("L", "3.785411784", "US gal|us gallon|us gallons")
        add("L", "4.54609", "imp gal|imperial gallon|imperial gallons")
        add("L", ".0295735295625", "US fl oz|us fluid ounces")
        add("speed", "1", "km/h|kph|kmh|kmph|كم/س")
        add("speed", "1.609344", "mph|mi/h|miles per hour|ميل/س")
        add("speed", "3.6", "m/s|mps|م/ث")
        add("speed", "1.852", "kn|knot|knots")
        add("temp", "1", "°C|c|° c|celsius|مئوية")
        add("temp", "1", "°F|f|° f|fahrenheit|فهرنهايت")
        add("temp", "1", "K|kelvin|كلفن")
        add("data", "1", "bit|bits|بت")
        add("data", "8", "byte|bytes|octet|octets|بايت")
        for ((i, prefix) in listOf("kilo", "mega", "giga", "tera").withIndex()) {
            val symbol = "kMGT"[i]
            val bits = 8L * BigDecimal(1000).pow(i + 1).toLong()
            add("data", bits.toString(), "${symbol}B|${symbol}o|${prefix}byte|${prefix}bytes|${prefix}octets")
            add("data", (bits / 8).toString(), "${symbol}bit|${prefix}bit|${prefix}bits")
            add("data", (8L shl (10 * (i + 1))).toString(), "${symbol.uppercaseChar()}iB|${symbol}io")
        }
    }

    private val months by lazy {
        buildMap {
            for (lang in listOf("en", "fr", "ar", "es")) for (month in Month.values()) {
                for (style in listOf(TextStyle.FULL, TextStyle.SHORT)) {
                    put(month.getDisplayName(style, Locale.forLanguageTag(lang)).lowercase(Locale.ROOT).trimEnd('.'), month)
                }
            }
        }
    }

    internal fun fullDate(s: String): LocalDate? {
        val parts = s.replace(" de ", " ").split(' ')
        if (parts.size != 3 || parts[2].length != 4) return null
        val year = parts[2].toIntOrNull() ?: return null
        val day = parts[0].toIntOrNull() ?: Instant.spokenNumber(parts[0]) ?: return null
        val month = months.entries.firstOrNull { Instant.fold(it.key) == parts[1] }?.value ?: return null
        return try { LocalDate.of(year, month, day) } catch (_: DateTimeException) { null }
    }

    private class Query(val locale: Locale, val tool: Boolean = false) {
        private fun words(en: String, fr: String, ar: String, es: String) = when (locale.language) {
            "fr" -> fr
            "ar" -> ar
            "es" -> es
            else -> en
        }

        private val comma = locale.language == "fr" || (locale.language == "es" && locale.country !in setOf("MX", "US", "PE", "DO"))
        private fun number(s: String): BigDecimal {
            val group = if ('٬' in s || '٫' in s) '٬' else if (comma) '.' else ','
            val point = if (group == '٬') '٫' else if (comma) ',' else '.'
            val pieces = s.removePrefix("-").removePrefix("+").split(point)
            require(pieces.size == 1 || (pieces.size == 2 && pieces.last().isNotEmpty() && pieces.last().all { it.isDigit() }))
            val groups = pieces.first().split(group)
            if (groups.size > 1) {
                require(locale != Locale.ROOT && !(locale.language == "fr" && group == '.'))
                require(groups.first().length in 1..3 && !groups.first().startsWith('0'))
                require(groups.drop(1).all { it.length == 3 })
            }
            require(groups.all { g -> g.all { it.isDigit() } })
            return s.replace(group.toString(), "").replace(point, '.').toBigDecimal()
        }

        private fun fmt(n: BigDecimal) = n.stripTrailingZeros().toPlainString().replace('.', if (comma) ',' else '.')
        private var error: String? = null
        private var approximate = false

        // Defer errors until the entire input has matched, including any trailing words.
        private fun limit(): BigDecimal {
            error = words("Calculation too large. Use smaller numbers.", "Calcul trop grand. Utilisez des nombres plus petits.",
                "الحساب كبير جدًا. استخدم أعدادًا أصغر.", "Cálculo demasiado grande. Usa números menores.")
            return BigDecimal.ZERO
        }

        private fun bounded(x: BigDecimal) = if (x.precision() > 512 || x.scale() !in -512..512) limit() else x

        private fun divide(a: BigDecimal, b: BigDecimal): BigDecimal {
            if (b.signum() == 0) {
                error = words("Cannot divide by zero. Use a nonzero divisor.", "Division par zéro impossible. Utilisez un diviseur non nul.",
                    "لا يمكن القسمة على صفر. استخدم مقسومًا عليه غير صفري.", "No se puede dividir por cero. Usa un divisor distinto de cero.")
                return BigDecimal.ZERO
            }
            return try {
                bounded(a.divide(b))
            } catch (_: ArithmeticException) {
                approximate = true
                bounded(a.divide(b, MathContext.DECIMAL128))
            }
        }

        private fun result(work: String, value: BigDecimal, unit: String = "", label: String = words("Result", "Résultat", "النتيجة", "Resultado")): Result {
            error?.let { return Result(it, "") }
            val output = fmt(if (approximate) value.round(MathContext(12, RoundingMode.HALF_UP)) else value) + unit
            val mark = if (approximate) "≈ " else ""
            if (tool) return Result("$mark$output", work)
            return Result("$label: $mark$output", "$work ${mark.ifEmpty { "= " }}$output")
        }

        fun run(raw: String, today: LocalDate?): Result? {
            if (raw.length !in 1..256) return null
            return try {
                val clean = raw.map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
                    .replace('−', '-').replace('٪', '%').replace(Regex("[\\s\\p{Zs}]+"), " ").trim()
                if (today == null) return arithmetic(clean)
                val question = clean.removePrefix("¿").trimEnd('?', '؟', ' ')
                val s = question.lowercase(Locale.ROOT).replace('’', '\'')
                calendar(s, today) ?: bill(s.replace(percentWords, "%")) ?: conversion(question) ?: arithmetic(s)
            } catch (_: IllegalArgumentException) { null }
            catch (_: DateTimeException) { null }
            catch (_: ArithmeticException) { null }
        }

        private fun bill(s: String): Result? {
            val start = "(?:split|share|partager|partage|dividir|divide|reparte|اقسم|قسم) (?:(?:a |the |la |l')?(?:bill|addition|cuenta|فاتورة|الفاتورة)(?: of| de| بقيمة)? )?"
            val people = "(?:between|among|for|entre|على|بين) ([0-9]+)(?: people| persons| ways| personnes| personas| أشخاص)?"
            val tip = "(?:with|plus|avec|con|مع) (?:a |un |una |إكرامية )?$RATE(?: (?:$TIP))?"
            val m = s.parts("$start$AMOUNT $people $tip")
            val fields = m ?: s.parts("$start$AMOUNT $tip $people") ?: return null
            val count = fields[if (m == null) 5 else 4]
            val rate = fields[if (m == null) 4 else 5]
            val currency = fields[1] + fields[3]
            require(currency.length <= 1 && number(fields[2]).signum() >= 0 && number(rate).signum() >= 0)
            val billTotal = number(fields[2]) * (BigDecimal.ONE + number(rate).movePointLeft(2))
            val share = divide(billTotal, number(count))
            val cents = share.setScale(2, RoundingMode.HALF_UP)
            if (share.compareTo(cents) != 0) approximate = true
            return result("${fields[2]} × (1 + $rate%) ÷ $count = ${fmt(billTotal)} ÷ $count", cents, currency,
                words("Per person", "Par personne", "لكل شخص", "Por persona"))
        }

        // A tip on a bill asks for the extra amount; a bill with a tip asks for the total.
        private fun tip(s: String): Result? {
            val withTip = total.matchEntire(s)
            val f = (withTip ?: tipFirst.matchEntire(s))?.groupValues ?: return null
            val offset = if (withTip == null) 2 else 0
            val amount = number(f[offset + 2])
            val currency = f[offset + 1] + f[offset + 3]
            val rate = number(if (withTip == null) f[1].ifEmpty { f[2] } else f[4])
            require(amount.signum() >= 0 && rate.signum() >= 0 && currency.length <= 1)
            val factor = rate.movePointLeft(2) + if (withTip == null) BigDecimal.ZERO else BigDecimal.ONE
            return result("${fmt(amount)} × ${fmt(factor)}", amount * factor, currency)
        }

        private fun measure(name: String): Measure? {
            val key = name.lowercase(Locale.ROOT)
            return when {
                name == "B" -> units["byte"]
                name == "b" -> units["bit"]
                name.matches(Regex("[kKMGT]b")) -> units[key.first() + "bit"]
                key in listOf("gal", "gallon", "gallons") -> when (locale.country) {
                    "US" -> units["us gal"]
                    "GB" -> units["imp gal"]
                    else -> null
                }
                else -> units[key]
            }
        }

        private fun conversion(question: String): Result? {
            val prefix = "(?i:(?:convert|convertir|convertis|convierte|حول|حوّل|كم يساوي|what is|how much is|combien font|cuánto son) )?"
            val sep = "(?i:in|to|into|en|a|à|إلى|الى|في|=)"
            val reverse = question.parts("(?i:how many|combien de|cuántos|cuántas|كم) (.+?) (?i:in|are in|dans|hay en|en|في) ($N) ?(.+)")
            val m = if (reverse == null) question.parts("$prefix($N) ?(.+?) $sep (.+)") ?: return null
                else listOf(question, reverse[2], reverse[3], reverse[1])
            val from = measure(m[2]) ?: return null
            val to = measure(m[3]) ?: return null
            if (from.family != to.family) return null
            val x = number(m[1])
            val source = "${m[1]} ${from.symbol}"
            if (from.family != "temp") {
                val factor = fmt(from.factor) + if (to.factor.compareTo(BigDecimal.ONE) == 0) "" else " ÷ ${fmt(to.factor)}"
                return result("$source = ${m[1]} × $factor", divide(x * from.factor, to.factor), " ${to.symbol}")
            }
            val offset = BigDecimal("273.15")
            val c = when (from.symbol) {
                "°F" -> divide((x - BigDecimal(32)) * BigDecimal(5), BigDecimal(9))
                "K" -> x - offset
                else -> x
            }
            require(c >= -offset && from != to)
            val out = when (to.symbol) {
                "°F" -> c * BigDecimal("1.8") + BigDecimal(32)
                "K" -> c + offset
                else -> c
            }
            val base = when (from.symbol) {
                "°F" -> "((${m[1]} − 32) × 5 ÷ 9)"
                "K" -> "(${m[1]} − ${fmt(offset)})"
                else -> m[1]
            }
            val formula = when (to.symbol) {
                "°F" -> "$base × 9 ÷ 5 + 32"
                "K" -> "$base + ${fmt(offset)}"
                else -> base
            }
            return result("$source = $formula", out, " ${to.symbol}")
        }

        private fun date(input: String, today: LocalDate, needYear: Boolean = false): LocalDate? {
            input.parts("[0-9]{4}-[0-9]{2}-[0-9]{2}")?.let { return LocalDate.parse(input) }
            if (!needYear && input in listOf("today", "aujourd'hui", "hoy", "اليوم")) return today
            val s = input.replace(" de ", " ")
            val first = s.parts("([0-9]{1,2}) ([\\p{L}]+)\\.?(?: ([0-9]{4}))?")
            val match = first ?: s.parts("([a-z]+)\\.? ([0-9]{1,2})(?:,? ([0-9]{4}))?") ?: return null
            if (needYear && match[3].isEmpty()) return null
            val month = months[match[if (first == null) 1 else 2]] ?: return null
            return LocalDate.of(match[3].toIntOrNull() ?: today.year, month, match[if (first == null) 2 else 1].toInt())
        }

        /** The next Christmas or New Year's Day. */
        private fun feast(name: String, today: LocalDate): LocalDate? {
            val day = when (name) {
                "christmas", "christmas day", "noël", "noel", "navidad", "عيد الميلاد" -> LocalDate.of(today.year, 12, 25)
                "new year", "new year's day", "nouvel an", "año nuevo", "رأس السنة" -> LocalDate.of(today.year, 1, 1)
                else -> return null
            }
            return if (day < today) day.plusYears(1) else day
        }

        private fun calendar(s: String, today: LocalDate): Result? {
            val join = "(?:(?:and|to|et|y|إلى) |و ?)"
            s.parts("(?:how many |combien de |cuántos |كم )?(?:days between|days from|jours entre|días (?:hay )?entre|يوم بين|الأيام بين) (.+?) $join(.+)")?.let {
                val a = date(it[1], today) ?: return null
                val b = date(it[2], today) ?: return null
                val days = kotlin.math.abs(ChronoUnit.DAYS.between(a, b))
                return result("|$b − $a|", days.toBigDecimal(), label = words("Days", "Jours", "الأيام", "Días"))
            }
            s.parts("(?:how many days (?:are there |are left |left |is it )?(?:until|till|to|before)|days until|(?:il reste )?(?:dans )?combien de jours (?:reste-t-il |il reste |y a-t-il )?(?:avant|jusqu'au|jusqu'à|d'ici)(?: le| la)?|(?:cuántos días )(?:faltan |quedan |hay )?(?:para|hasta)(?: el| la)?|كم يوما? (?:باقي |متبقي |تبقى |بقي )?(?:على|حتى|إلى)) (.+)")?.let {
                val day = feast(it[1], today) ?: date(it[1], today)?.let { d -> if (d < today && !it[1].contains(Regex("[0-9]{4}"))) d.plusYears(1) else d } ?: return null
                if (day < today) return null
                return result("$day − $today", ChronoUnit.DAYS.between(today, day).toBigDecimal(), label = words("Days", "Jours", "الأيام", "Días"))
            }
            s.parts("(?:weekday of|what day(?: of the week)? (?:is|was|will be)|quel jour (?:est|était|sera)(?: le)?|qué día (?:es|fue|será)(?: el)?|ما يوم|أي يوم يوافق|في أي يوم) (.+)")?.let {
                val day = date(it[1], today) ?: return null
                val weekday = day.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
                return Result("${words("Weekday", "Jour", "اليوم", "Día")}: $weekday", "$day = $weekday")
            }
            s.parts("(?:age (?:from|if born|of someone born)|how old am i if (?:i was )?born|how old is someone born|âge si né[e]? le|quel âge ai-je si je suis né[e]? le|edad si nací el|cuántos años tengo si nací el|كم عمري (?:إذا|اذا) ولدت في|عمري من)(?: on)? (.+)")?.let {
                val birth = date(it[1], today, true) ?: return null
                require(birth <= today)
                return result("$today − $birth", ChronoUnit.YEARS.between(birth, today).toBigDecimal(),
                    label = words("Age in years", "Âge en années", "العمر بالسنوات", "Edad en años"))
            }
            s.parts("(?:how many |combien d'|cuántas |كم )?(?:hours between|hours from|heures entre|horas (?:hay )?entre|ساعة بين) (.+?) $join(.+)")?.let {
                return hours(it[1], it[2], today)
            }
            val span = "([0-9]{1,6}) (days?|weeks?|months?|years?|jours?|semaines?|mois|ans?|días?|semanas?|mes(?:es)?|años?|يوم|يوما|أيام|أسبوع|أسابيع|شهر|أشهر|سنة|سنوات)"
            val relative = s.parts("(?:(?:what date|what day) will it be )?(?:in|dans|dentro de|en|بعد) $span")
            val fields = relative ?: s.parts("$span (before|after|from|avant|après|antes de|después de|قبل|بعد) (.+)") ?: return null
            val anchor = if (relative != null) today else date(fields[4], today) ?: return null
            val sign = if (relative == null && fields[3] in listOf("before", "avant", "antes de", "قبل")) -1 else 1
            val unit = when (fields[2]) {
                "week", "weeks", "semaine", "semaines", "semana", "semanas", "أسبوع", "أسابيع" -> ChronoUnit.WEEKS
                "month", "months", "mois", "mes", "meses", "شهر", "أشهر" -> ChronoUnit.MONTHS
                "year", "years", "an", "ans", "año", "años", "سنة", "سنوات" -> ChronoUnit.YEARS
                else -> ChronoUnit.DAYS
            }
            val answer = anchor.plus(sign * fields[1].toLong(), unit)
            val work = "$anchor ${if (sign < 0) "−" else "+"} ${fields[1]} ${fields[2]}"
            return Result("${words("Date", "Date", "التاريخ", "Fecha")}: $answer", "$work = $answer")
        }

        private fun hours(left: String, right: String, today: LocalDate): Result? {
            fun time(s: String): LocalTime {
                val t = requireNotNull(s.parts("([0-9]{1,2})(?::([0-9]{2}))? ?(am|pm)?"))
                var hour = t[1].toInt()
                if (t[3].isNotEmpty()) {
                    require(hour in 1..12)
                    hour = hour % 12 + if (t[3] == "pm") 12 else 0
                } else require(t[2].isNotEmpty())
                return LocalTime.of(hour, t[2].toIntOrNull() ?: 0)
            }
            val dated = right.parts("(.+?) (?:on|le|el|في) (.+)")
            val a = time(left)
            val b = time(dated?.get(1) ?: right)
            val zone = ZoneId.systemDefault()
            val duration = if (dated == null) {
                Duration.between(a, b).plusDays(if (b < a) 1 else 0)
            } else {
                val day = date(dated[2], today) ?: return null
                val start = day.atTime(a)
                val end = day.plusDays(if (b < a) 1 else 0).atTime(b)
                // A skipped or repeated local endpoint doesn't identify one instant.
                if (listOf(start, end).any { zone.rules.getValidOffsets(it).size != 1 }) return null
                Duration.between(start.atZone(zone), end.atZone(zone))
            }
            val context = if (dated == null) words("Clock hours", "Heures au cadran", "ساعات الساعة", "Horas de reloj") else "${dated[2]} $zone"
            return result("$a → $b ($context)", divide(duration.seconds.toBigDecimal(), BigDecimal(3600)), " h")
        }

        private fun arithmetic(s: String): Result? {
            s.parts("(?:what percent(?:age)? is|quel pourcentage représente|qué porcentaje (?:es|representa)|كم نسبة|ما نسبة) ($N) (?:of|de|sur|من) ($N)")?.let {
                return result("${it[1]} ÷ ${it[2]} × 100", divide(number(it[1]).movePointRight(2), number(it[2])), "%")
            }
            val request = if (tool) s else Instant.stripPoliteness(s)
            val body = request.replaceFirst(ask, "").removeSuffix("=").trim()
            if (!tool && (body.matches(Regex("[0-9]{4}[-/][0-9]{1,2}[-/][0-9]{1,2}|[0-9]{1,2}[-/][0-9]{1,2}[-/][0-9]{2,4}")) ||
                    body.matches(Regex("\\+?[0-9]{3,}-[0-9]{3,}-[0-9]+")))) return null
            val normalized = body.replace(percentWords, "%")
            if (!tool) {
                tip(normalized)?.let { return it }
                val pair = add.matchEntire(body) ?: plus.matchEntire(body)
                if (pair != null) {
                    fun operand(word: String) = Instant.spokenNumber(word)?.toBigDecimal()
                        ?: word.parts(N)?.let { number(word) }
                    val a = operand(pair.groupValues[1])
                    val b = operand(pair.groupValues[2])
                    if (a != null && b != null) return result("${fmt(a)} + ${fmt(b)}", a + b)
                }
                if (normalized.parts(RATE) != null) return null
            }
            normalized.parts("($N) ?% (?:off|de réduction sur|de descuento (?:en|sobre)|خصم من) ($N)")?.let {
                val factor = BigDecimal.ONE - number(it[1]).movePointLeft(2)
                return result("$body = ${fmt(factor)} × ${it[2]}", factor * number(it[2]))
            }
            val expr = normalized.replace(Regex("% (?:of|de|من) "), "% × ")
                .replace(Regex(" (?:plus|más|زائد) "), " + ").replace(Regex(" (?:minus|moins|menos|ناقص) "), " - ")
                .replace(Regex(" (?:times|fois|por|في|ضرب) "), " × ").replace(Regex(" (?:divided by|divisé par|dividido por|على) "), " ÷ ")
                .replace("**", "^").replace('*', '×').replace('/', '÷').replace('x', '×')
            val parser = Parser(expr)
            val value = parser.expression()
            if (parser.pos != expr.length || (!tool && !parser.operation)) return null
            val work = expr.parts("($N) ?% × ($N)")?.let { "$body = ${fmt(number(it[1]).movePointLeft(2))} × ${it[2]}" } ?: body
            return result(work, value.decimal())
        }

        // Keep fractions through intermediate operations so 1 / 3 * 3 is exactly 1.
        private inner class Ratio(top: BigDecimal, bottom: BigDecimal = BigDecimal.ONE) {
            private val a = bounded(top)
            private val b = when {
                bottom.signum() == 0 -> { divide(a, bottom); BigDecimal.ONE }
                else -> bounded(bottom).takeIf { it.signum() != 0 } ?: BigDecimal.ONE
            }

            fun decimal() = divide(a, b)
            operator fun unaryMinus() = Ratio(-a, b)
            operator fun plus(r: Ratio) = Ratio(a * r.b + r.a * b, b * r.b)
            operator fun times(r: Ratio) = Ratio(a * r.a, b * r.b)
            operator fun div(r: Ratio) = Ratio(a * r.b, b * r.a)

            fun power(exponent: Ratio): Ratio {
                require(exponent.a.remainder(exponent.b).signum() == 0)
                val power = exponent.decimal()
                if (power.abs() > BigDecimal(1000)) return Ratio(limit())
                val n = power.toInt()
                require(n != 0 || a.signum() != 0)
                fun raise(x: BigDecimal): BigDecimal {
                    val base = x.stripTrailingZeros()
                    val k = kotlin.math.abs(n)
                    if ((base.precision() - 1) * k > 512 || kotlin.math.abs(base.scale()) * k > 512) return limit()
                    return base.pow(k)
                }
                return if (n < 0) Ratio(raise(b), raise(a)) else Ratio(raise(a), raise(b))
            }
        }

        private inner class Parser(val input: String) {
            var pos = 0
            var operation = false
            private var percent = false
            private val literal = Regex("[0-9.,٫٬]+")

            private fun take(c: Char): Boolean {
                while (input.getOrNull(pos) == ' ') pos++
                if (input.getOrNull(pos) != c) return false
                pos++
                return true
            }

            fun expression(depth: Int = 0): Ratio {
                var a = term(depth)
                while (true) {
                    val add = take('+')
                    if (!add && !take('-')) return a
                    operation = true
                    val b = term(depth)
                    val change = if (percent) a * b else b
                    a += if (add) change else -change
                    percent = false
                }
            }

            private fun term(depth: Int): Ratio {
                var a = factor(depth)
                while (true) {
                    val mul = take('×')
                    if (!mul && !take('÷')) return a
                    operation = true
                    val b = factor(depth)
                    a = if (mul) a * b else a / b
                    percent = false
                }
            }

            private fun factor(depth: Int): Ratio {
                require(depth < 32)
                val negative = take('-')
                if (!negative) take('+')
                percent = false
                var a = if (take('(')) expression(depth + 1).also { require(take(')')) } else {
                    val n = requireNotNull(literal.matchAt(input, pos)).value
                    require(!n.endsWith('.') && !n.endsWith(','))
                    pos += n.length
                    Ratio(number(n))
                }
                if (take('^')) {
                    operation = true
                    a = a.power(factor(depth + 1))
                    percent = false
                }
                if (take('%')) {
                    operation = true
                    percent = true
                    a *= Ratio(BigDecimal("0.01"))
                }
                return if (negative) -a else a
            }
        }
    }
}
