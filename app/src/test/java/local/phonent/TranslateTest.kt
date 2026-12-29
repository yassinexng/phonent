package local.phonent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslateTest {
    @Test fun wordsToTranslateAreRecognised() {
        for (s in listOf("Translate to French: Where is the train station?", "translate into Arabic “good morning”", "Please translate this to Spanish:\nI will be late.",
            "Traduis en anglais : je suis en retard", "Peux-tu traduire en espagnol « bonne nuit »", "Traduce al inglés: ¿dónde está la estación?", "ترجم إلى الفرنسية: أين المحطة؟")) assertTrue(s, Translate.asks(s))
    }

    @Test fun otherRequestsKeepTheirTools() {
        for (s in listOf("Translate my last message", "Set an alarm for 6:45", "Remind me to translate the letter: page 2", "Text Sam: translate this for me",
            "Make an app that can translate: French and Spanish", "Translate to French:", "translated text: hello")) assertFalse(s, Translate.asks(s))
    }
}
