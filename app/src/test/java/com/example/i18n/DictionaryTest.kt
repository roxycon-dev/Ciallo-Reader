package com.example.i18n

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class DictionaryTest {
    @Test fun englishKeysAreUnique() {
        val source = File("src/main/java/com/example/i18n/Strings.kt").readText()
            .substringAfter("private fun englishDictionary(): Map<String, String> = mapOf(")
            .substringBefore("\n)")
        val entries = Regex("""(?m)^\s*"((?:[^"\\\n]|\\.)*)"\s+to\s+""").findAll(source)
            .map { it.groupValues[1] }.toList()
        assertTrue("Dictionary was not parsed", entries.isNotEmpty())
        val duplicates = entries.groupingBy { it }.eachCount().filterValues { it > 1 }
        assertTrue("Duplicate translations $duplicates", duplicates.isEmpty())
    }
}
