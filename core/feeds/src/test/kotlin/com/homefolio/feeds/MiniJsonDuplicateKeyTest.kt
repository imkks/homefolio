package com.homefolio.feeds

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class MiniJsonDuplicateKeyTest {

    @Test
    fun `duplicate keys rejected when strict`() {
        assertThrows(IllegalArgumentException::class.java) {
            MiniJson.parse(
                """{"a":1,"a":2}""",
                rejectDuplicateKeys = true,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            MiniJson.parse(
                """{"outer":{"a":1,"a":2}}""",
                rejectDuplicateKeys = true,
            )
        }
    }

    @Test
    fun `lenient default keeps last value for feeds`() {
        val parsed = MiniJson.parse("""{"a":1,"a":2}""") as Map<*, *>
        assertEquals("2", parsed["a"].toString())
    }
}
