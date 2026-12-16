package dev.tandem.agent

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Writes the real system prompt to build/ for latency experiments (only with DUMP_PROMPT=1). */
class PromptDumpTest {
    @Test
    fun dump() {
        assumeTrue(System.getenv("DUMP_PROMPT") == "1")
        File("build/system-prompt.txt").writeText(Prompt.system(AskLevel.PAYMENTS))
    }
}
