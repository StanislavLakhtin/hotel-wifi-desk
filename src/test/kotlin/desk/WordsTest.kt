package desk

import kotlin.test.Test
import kotlin.test.assertEquals

class WordsTest {
    @Test
    fun `Russian numbers agree with their nouns`() {
        assertEquals(
            listOf("1 день", "2 дня", "5 дней", "11 дней", "14 дней", "21 день"),
            listOf(1L, 2, 5, 11, 14, 21).map { Russian.duration(it, 0, 0) },
        )
    }

    @Test
    fun `the browser's first known language wins`() {
        assertEquals(Lang.SW, Lang.preferred("sw-TZ,en;q=0.8"))
        assertEquals(Lang.RU, Lang.preferred("de, ru;q=0.7"))
        assertEquals(Lang.EN, Lang.preferred(null))
    }
}
