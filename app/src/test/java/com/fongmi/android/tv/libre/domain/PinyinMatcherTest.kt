package com.fongmi.android.tv.libre.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinyinMatcherTest {

    @Test
    fun matches_chineseTitleByPinyinInitials() {
        assertTrue(PinyinMatcher.matches("庆余年", "qyn"))
        assertTrue(PinyinMatcher.matches("流浪地球", "lldq"))
        assertTrue(PinyinMatcher.matches("CCTV-1 综合", "cctv1"))
        assertFalse(PinyinMatcher.matches("庆余年", "xyz"))
    }

    @Test
    fun toInitials_extractsLettersAndDigits() {
        val initials = PinyinMatcher.toInitials("流浪地球2")
        assertTrue(initials.contains("lldq2", ignoreCase = true))
    }
}
