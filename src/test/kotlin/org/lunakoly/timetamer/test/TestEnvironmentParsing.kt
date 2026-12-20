package org.lunakoly.timetamer.test

import io.github.cdimascio.dotenv.dotenv
import org.junit.jupiter.api.assertDoesNotThrow
import org.lunakoly.timetamer.env.parseEnvironment
import kotlin.test.Test

class TestEnvironmentParsing {
    @Test
    fun testFormat(): Unit = assertDoesNotThrow {
        dotenv { filename = "sample.env" }.parseEnvironment()
    }
}
