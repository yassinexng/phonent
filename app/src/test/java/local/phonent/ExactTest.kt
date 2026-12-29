package local.phonent

import java.time.LocalDateTime
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExactTest {
    private val now = LocalDateTime.parse("2024-01-31T22:15")
    private val es = Locale.forLanguageTag("es-ES")
    private val ar = Locale.forLanguageTag("ar-EG")

    private fun answers(vararg cases: Pair<String, String>, locale: Locale = Locale.US) {
        for ((question, expected) in cases) {
            val reply = Exact.answer(question, now, locale)
            assertEquals(question, expected, reply?.text)
            assertTrue(question, reply!!.working.contains(if ('≈' in expected) "≈" else "="))
        }
    }

    @Test fun arithmetic() = answers(
        "What is 0.1 + 0.2?" to "Result: 0.3",
        "2 + 3 × 4" to "Result: 14",
        "(2 + 3) × 4" to "Result: 20",
        "(6 - 8) * (-4 + 1)" to "Result: 6",
        "9 ÷ 2" to "Result: 4.5",
        "-3^2" to "Result: -9",
        "(-3)^2" to "Result: 9",
        "2^-3" to "Result: 0.125",
        "2^3^2" to "Result: 512",
        "2 ** 10" to "Result: 1024",
        "10 - -5" to "Result: 15",
        "-7 times 8" to "Result: -56",
        "1 / 3" to "Result: ≈ 0.333333333333",
        "-2 / 3" to "Result: ≈ -0.666666666667",
        "1 / 3 × 3" to "Result: 1",
        "1/7 + 6/7" to "Result: 1",
        "10000000000000000001 + 5" to "Result: 10000000000000000006",
        "1.500 + 2" to "Result: 3.5",
        "1,500 + 2" to "Result: 1502",
        "1,234.50 - 0.25" to "Result: 1234.25"
    )

    @Test fun percentages() {
        answers(
            "20% of 50" to "Result: 10",
            "50 + 20%" to "Result: 60",
            "80 - 25%" to "Result: 60",
            "20% off 80" to "Result: 64",
            "what percent is 30 of 120" to "Result: 25%",
            "what percentage is 1 of 8?" to "Result: 12.5%",
            "20% of 50%" to "Result: 0.1",
            "10 percent of 25 percent of 800" to "Result: 20",
            "50 + 20% + 10%" to "Result: 66",
            "(20 + 30) + (10%)" to "Result: 55",
            "5% of -200" to "Result: -10"
        )
        assertEquals("15% of 80 = 0.15 × 80 = 12", Exact.answer("15% of 80", now, Locale.US)?.working)
    }

    @Test fun bills() = answers(
        "split $80 between 4 people with a 15% tip" to "Per person: 23$",
        "split a bill of 120 with 20% tip among 6" to "Per person: 24",
        "split 100 between 3 with 10% tip" to "Per person: ≈ 36.67",
        "split 19.99 with 10% tip between 2" to "Per person: ≈ 10.99"
    )

    @Test fun everydaySumsAndTips() {
        answers(
            "Add 12.75 and 2.25" to "Result: 15",
            "What’s the sum of sixteen and nine?" to "Result: 25",
            "Twenty-five plus 4" to "Result: 29",
            "What is a 15 percent tip on $46?" to "Result: 6.9$",
            "Tip of 12.5% on 40" to "Result: 5",
            "$46 with a 15% tip" to "Result: 52.9$",
            "Split 45 between 3 with a 10 percent tip" to "Per person: 16.5"
        )
        answers(
            "Additionne 4,25 et 8" to "Résultat: 12,25",
            "Calcule la somme de huit et onze" to "Résultat: 19",
            "Combien vaut 35 pour cent de 40 ?" to "Résultat: 14",
            "Pourboire de 12,5 % sur 80 €" to "Résultat: 10€",
            "60 € avec 15 pour cent de pourboire" to "Résultat: 69€",
            "Partage 45 entre 3 avec 10 pour cent de pourboire" to "Par personne: 16,5",
            locale = Locale.FRANCE
        )
        answers(
            "اجمع ١١٫٥ و٢" to "النتيجة: 13.5",
            "ما هو مجموع خمسة وسبعة؟" to "النتيجة: 12",
            "كم ۱۲ في المائة من ۵۰؟" to "النتيجة: 6",
            "احسب إكرامية ١٥٪ على ٨٠" to "النتيجة: 12",
            "٨٠ مع ١٥ بالمئة إكرامية" to "النتيجة: 92",
            "اقسم ٤٥ على ٣ مع ١٠ بالمائة إكرامية" to "لكل شخص: 16.5",
            locale = ar
        )
        answers(
            "Suma 17,5 y 2,5" to "Resultado: 20",
            "¿Cuánto es la suma de siete y ocho?" to "Resultado: 15",
            "¿Qué porcentaje representa 4 de 20?" to "Resultado: 20%",
            "Propina del 15 por ciento sobre 50 €" to "Resultado: 7,5€",
            "50 € con 15% de propina" to "Resultado: 57,5€",
            "Divide 45 entre 3 con 10 por ciento de propina" to "Por persona: 16,5",
            locale = es
        )
    }

    @Test fun noPartialCalculations() {
        fun refuse(locale: Locale, vararg requests: String) {
            for (s in requests) assertNull(s, Exact.answer(s, now, locale))
        }
        refuse(Locale.US, "Tip on 75", "15% tip", "Add 45 and", "'add 45 and 3'", "Don't add 3 and 8",
            "15% tip on 80 and text it", "Tip of -20% on 70", "Add five and nine tomorrow", "15% of")
        refuse(Locale.FRANCE, "Pourboire de 10 sur 65", "Somme de 14 et", "Ne calcule pas 15 % de 40",
            "« additionne 3 et 4 »", "Pourboire de 10 % sur 40 puis appelle", "10 % de pourboire sur -50")
        refuse(ar, "إكرامية ٥٪", "اجمع ٨ و", "لا تجمع ٢ و٤", "«اجمع ٣ و٤»", "إكرامية ١٠٪ على ٥٠ ثم افتح الخرائط", "إكرامية -١٠٪ على ٥٠")
        refuse(es, "Propina de 10", "Suma 4 y", "No sumes 7 y 2", "«suma 3 y 4»", "Propina del 5% sobre 20 y llama", "Propina del -5% sobre 30")
    }

    @Test fun measures() = answers(
        "convert 2.5 km to meters" to "Result: 2500 m",
        "1 mile in km" to "Result: 1.609344 km",
        "how many inches are in 6 feet?" to "Result: 72 in",
        "12 in to cm" to "Result: 30.48 cm",
        "2 pounds in kg" to "Result: 0.90718474 kg",
        "2 kg to grams" to "Result: 2000 g",
        "16 ounces to lb" to "Result: 1 lb",
        "2 liters in ml" to "Result: 2000 mL",
        "1 gallon to L" to "Result: 3.785411784 L",
        "1 imperial gallon to L" to "Result: 4.54609 L",
        "-40 °F to °C" to "Result: -40 °C",
        "100 C in F" to "Result: 212 °F",
        "0 K to C" to "Result: -273.15 °C",
        "32°F to K" to "Result: 273.15 K",
        "90 km/h in m/s" to "Result: 25 m/s",
        "60 mph to km/h" to "Result: 96.56064 km/h",
        "1 GB to MB" to "Result: 1000 MB",
        "1 GiB to MiB" to "Result: 1024 MiB",
        "8 Mb to MB" to "Result: 1 MB",
        "2 bytes to bits" to "Result: 16 bit"
    )

    @Test fun calendar() = answers(
        "in 90 days" to "Date: 2024-04-30",
        "in 1 month" to "Date: 2024-02-29",
        "1 month after 31 January 2023" to "Date: 2023-02-28",
        "1 year after 29 February 2024" to "Date: 2025-02-28",
        "3 weeks before 5 March" to "Date: 2024-02-13",
        "2 days before January 1, 2024" to "Date: 2023-12-30",
        "days between 2024-02-28 and 2024-03-01" to "Days: 2",
        "how many days between 1 March 2023 and 28 February 2023?" to "Days: 1",
        "weekday of 2024-02-29" to "Weekday: Thursday",
        "what day of the week was July 20, 1969?" to "Weekday: Sunday",
        "age from 2000-01-31" to "Age in years: 24",
        "How old am I if I was born on 1 February 2000?" to "Age in years: 23",
        "age from 2000-02-29" to "Age in years: 23",
        "hours between 22:15 and 01:45" to "Result: 3.5 h",
        "how many hours between 9 am and 5 pm?" to "Result: 8 h",
        "hours between 12 am and 12 pm" to "Result: 12 h"
    )

    @Test fun clockChanges() {
        val saved = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            answers(
                "hours between 01:00 and 04:00 on 2024-03-10" to "Result: 2 h",
                "hours between 00:00 and 03:00 on 2024-11-03" to "Result: 4 h",
                "days between 2024-03-09 and 2024-03-11" to "Days: 2"
            )
            assertNull(Exact.answer("hours between 02:15 and 04:00 on 2024-03-10", now, Locale.US))
            assertNull(Exact.answer("hours between 01:30 and 04:00 on 2024-11-03", now, Locale.US))
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    @Test fun french() = answers(
        "Combien font 1,5 plus 2 ?" to "Résultat: 3,5",
        "15 % de 200" to "Résultat: 30",
        "20% de réduction sur 100" to "Résultat: 80",
        "Partage 60 entre 3 personnes avec 10% de pourboire" to "Par personne: 22",
        "convertis 2,5 kilomètres en mètres" to "Résultat: 2500 m",
        "dans 3 jours" to "Date: 2024-02-03",
        "3 semaines avant 5 mars" to "Date: 2024-02-13",
        "Combien de jours entre 28 février et 1 mars ?" to "Jours: 2",
        "Quel jour est le 1 janvier 2024 ?" to "Jour: lundi",
        "combien d'heures entre 08:30 et 12:00" to "Résultat: 3,5 h",
        locale = Locale.FRANCE
    )

    @Test fun spanish() = answers(
        "¿Cuánto es 1.500 más 2?" to "Resultado: 1502",
        "1.500,5 - 0,25" to "Resultado: 1500,25",
        "¿Cuánto es el 25% de 80?" to "Resultado: 20",
        "15% de descuento sobre 60" to "Resultado: 51",
        "divide 100 entre 5 personas con 15% de propina" to "Por persona: 23",
        "convierte 2 libras a kg" to "Resultado: 0,90718474 kg",
        "dentro de 2 semanas" to "Fecha: 2024-02-14",
        "3 semanas antes de 5 de marzo" to "Fecha: 2024-02-13",
        "¿Cuántos días hay entre 1 de enero de 2024 y 1 de marzo de 2024?" to "Días: 60",
        "¿Cuántos años tengo si nací el 1 de enero de 2004?" to "Edad en años: 20",
        "¿Cuántas horas hay entre 09:00 y 14:00?" to "Resultado: 5 h",
        locale = es
    )

    @Test fun arabic() = answers(
        "كم يساوي ١٫٥ زائد ٢؟" to "النتيجة: 3.5",
        "١٬٥٠٠ ÷ ٣" to "النتيجة: 500",
        "٢٠٪ من ٨٠" to "النتيجة: 16",
        "ما نسبة ٥ من ٥٠؟" to "النتيجة: 10%",
        "اقسم ٩٠ على ٣ أشخاص مع ١٠٪ إكرامية" to "لكل شخص: 33",
        "حول ٣ كيلومتر إلى متر" to "النتيجة: 3000 m",
        "بعد ٩٠ يوم" to "التاريخ: 2024-04-30",
        "٣ أسابيع قبل ٥ مارس" to "التاريخ: 2024-02-13",
        "كم يوم بين ١ مارس و٥ مارس؟" to "الأيام: 4",
        "كم ساعة بين ١٠:٠٠ و ١٣:٣٠؟" to "النتيجة: 3.5 h",
        locale = ar
    )

    @Test fun limitsAndTool() {
        assertEquals("12", Exact.sum("15% of 80"))
        assertEquals("-6", Exact.sum("-2 * (7 - 4)"))
        assertEquals("≈ 0.142857142857", Exact.sum("1/7"))
        assertEquals("Cannot divide by zero. Use a nonzero divisor.", Exact.sum("1/(3-3)"))
        assertEquals("Cannot divide by zero. Use a nonzero divisor.", Exact.answer("0^-1", now, Locale.US)?.text)
        assertEquals("Calculation too large. Use smaller numbers.", Exact.sum("2^99999999999999"))
        assertEquals("Calculation too large. Use smaller numbers.", Exact.sum("9^9^9"))
        assertNull(Exact.sum("1,500 + 2"))
        assertNull(Exact.sum("Math.pow(2,3)"))
        assertNull(Exact.sum("(".repeat(80) + "1" + ")".repeat(80)))
        assertNull(Exact.answer("1.500 + 2", now, Locale.FRANCE))
        assertNull(Exact.answer("1 gallon to L", now, Locale.ENGLISH))
    }

    @Test fun wholeQuestionsOnly() {
        for (s in listOf(
            "call me at 5", "chapter 3-4", "I need 15% of 80 by noon", "read 2+2 aloud",
            "text 5 + 5 to me", "what is 5 + 3 in binary?", "explain why 2+2=4", "1/0 is undefined",
            "take 2 pills in 3 days", "remind me in 90 days", "meet on 5 March", "turn 20 on 5 May",
            "how many days between jobs?", "walk 2 km to school", "convert 5 kg to miles",
            "split 20 between us", "réveille-moi dans 3 jours", "llama a las 3", "اتصل بي بعد ٣ أيام",
            "2024-02-29", "05/03/2024", "555-123-4567", "weekday of 2023-02-29", "age from 2030-01-01",
            "hours between 25:00 and 12:00", "1,5 + 1", "1.2.3 + 4", "2+", "2 (3)", "(1+2", "5", ""
        )) assertNull(s, Exact.answer(s, now, Locale.US))
    }

    /** The model once answered 33 for the first of these. */
    @Test fun daysUntilADate() {
        val now = java.time.LocalDateTime.of(2026, 12, 29, 12, 0)
        for ((q, days) in listOf("How many days until 1 March 2027?" to 62, "how many days left until March 1, 2027" to 62, "How many days until 1 March?" to 62,
            "How many days until Christmas?" to 361, "Combien de jours avant le 1 mars 2027 ?" to 62, "Combien de jours reste-t-il avant Noël ?" to 361,
            "¿Cuántos días faltan para el 1 de marzo de 2027?" to 62, "كم يوم باقي على 1 مارس 2027؟" to 62))
            assertEquals(q, days.toString(), Exact.answer(q, now, Locale.ENGLISH)?.text?.substringAfter(": "))
        for (q in listOf("How many days until my exam?", "How many days until 1 March 2020?", "How many days until 1 March and 3 April?", "Remind me how many days until 1 March"))
            assertEquals(q, null, Exact.answer(q, now, Locale.ENGLISH))
    }
}
