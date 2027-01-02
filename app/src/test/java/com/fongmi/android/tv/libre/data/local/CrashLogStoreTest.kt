package com.fongmi.android.tv.libre.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashLogStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun recordListReadPruneAndPathGuard() {
        val dir = tempFolder.newFolder("crash_logs_test")
        CrashLogStore.initForTest(dir)

        val baseMs = 1_767_350_000_000L
        for (i in 1..12) {
            val saved = CrashLogStore.record(
                threadName = if (i % 2 == 0) "main" else "worker-$i",
                throwable = IllegalStateException("boom-$i"),
                intercepted = i == 12,
                nowMs = baseMs + i * 1_000L,
            )
            assertNotNull(saved)
        }

        // 最多保留最新 10 条
        val logs = CrashLogStore.listLogs()
        assertEquals(10, logs.size)
        assertTrue(logs.first().intercepted)
        assertTrue(logs.first().summary.contains("boom-12"))
        assertFalse(logs[1].intercepted)
        assertTrue(logs[1].summary.contains("boom-11"))

        val content = CrashLogStore.readLog(logs.first().fileName)
        assertNotNull(content)
        assertTrue(content!!.contains("INTERCEPTED_SPIDER_ERROR"))
        assertTrue(content.contains("boom-12"))

        // 严格防路径穿越
        assertNull(CrashLogStore.readLog("../secret.txt"))
        assertNull(CrashLogStore.readLog("not_a_crash.txt"))
        assertFalse(CrashLogStore.deleteLog("../secret.txt"))

        val combined = CrashLogStore.exportAllText()
        assertTrue(combined.contains("boom-12"))
        assertTrue(combined.contains("boom-3"))

        assertEquals(10, CrashLogStore.clearAll())
        assertEquals(0, CrashLogStore.listLogs().size)
    }
}
