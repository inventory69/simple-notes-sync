package dev.dettmer.simplenotes.markdown

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Was zählt als Bild, was als Beispiel in Code? Dieselben Fälle stehen im Desktop (`src-tauri/src/assets.rs`). Hält sich eine
 * App nicht daran, fragt sie beim Verschlüsseln nach Bildern, die nie fehlten. Änderungen immer in beiden.
 */
class ImagesOutsideCodeTest {
    private val cases = listOf(
        "![](.assets/a.png)" to listOf("a.png"),
        "`![](.assets/a.png)`" to emptyList(),
        "Type `1. ![](.assets/a.png)` here" to emptyList(),
        "``![](.assets/a.png)``" to emptyList(),
        "`![](.assets/a.png)` and ![](.assets/b.png)" to listOf("b.png"),
        "![](.assets/a.png) and `code`" to listOf("a.png"),
        "one ` tick ![](.assets/a.png)" to listOf("a.png"),
        "a ` tick\n![](.assets/a.png)\nb ` tick" to listOf("a.png"),
        "```\n![](.assets/a.png)\n```\n![](.assets/b.png)" to listOf("b.png"),
        "  ```md\n![](.assets/a.png)\n  ```\n![](.assets/b.png)" to listOf("b.png"),
        "![](.assets/a.png)\n```\n![](.assets/b.png)" to listOf("a.png"),
        "```\r\n![](.assets/a.png)\r\n```\r\n![](.assets/b.png)" to listOf("b.png"),
        "~~~\n![](.assets/a.png)\n~~~" to listOf("a.png")
    )

    @Test
    fun `examples in code are not images`() {
        for ((text, expected) in cases) {
            assertEquals(text, expected, imagesOutsideCode(text).map { it.groupValues[2] }.toList())
        }
    }
}
