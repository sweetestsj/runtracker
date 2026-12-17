package com.robinworld.runtracker.domain

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainPurityTest {

    @Test
    fun `all domain source files contain zero android or androidx imports`() {
        val domainDir = sequenceOf(
            File("src/main/java/com/robinworld/runtracker/domain"),
            File("app/src/main/java/com/robinworld/runtracker/domain"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate domain source directory from ${File(".").absolutePath}")

        val kotlinFiles = domainDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()

        assertTrue("Expected domain Kotlin files", kotlinFiles.size >= 11)

        val forbidden = listOf("import android.", "import androidx.", "import org.json.")
        val violations = ArrayList<String>()

        for (file in kotlinFiles) {
            file.readLines().forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (forbidden.any { trimmed.startsWith(it) }) {
                    violations.add("${file.path}:${idx + 1}: $trimmed")
                }
            }
        }

        assertTrue(
            "Found forbidden Android imports in pure domain layer:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }
}
