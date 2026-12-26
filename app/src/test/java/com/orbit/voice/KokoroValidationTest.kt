package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KokoroValidationTest {
    @Test fun excludesGplData() {
        assertTrue(KokoroValidationRules.modelFiles.none { it.path.startsWith("espeak-ng-data") })
    }
    @Test fun fourVoices() { assertEquals(4, KokoroValidationRules.voices.size) }
    @Test fun fictionalTextLongEnough() {
        assertTrue(KokoroValidationRules.fictionalText.length > 4000)
        assertTrue(KokoroValidationRules.sentences(KokoroValidationRules.fictionalText).size > 100)
    }
}
