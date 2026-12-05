package com.easyenglish.app

import com.easyenglish.app.core.settings.Accent
import com.easyenglish.app.core.settings.AppSettings
import com.easyenglish.app.core.settings.SettingsRepository
import com.easyenglish.app.core.settings.ThemeMode
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRepositoryTest {
    @Test
    fun `fresh install has sensible defaults`() = runBlocking {
        val s = testSettings().current()
        assertEquals(AppSettings(), s)
        assertFalse(s.onboarded)
    }

    @Test
    fun `updates persist and are sanitised`() = runBlocking {
        val repo = testSettings()
        repo.update { it.copy(displayName = "  Priya Sharma ", theme = ThemeMode.DARK, accent = Accent.INDIA, speechRate = 9f, geminiModel = " ") }
        val s = repo.current()
        assertEquals("Priya Sharma", s.displayName)
        assertEquals("Priya", s.firstName)
        assertEquals(ThemeMode.DARK, s.theme)
        assertEquals(Accent.INDIA, s.accent)
        assertEquals(2f, s.speechRate)
        assertEquals(AppSettings.DEFAULT_MODEL, s.geminiModel)
    }

    @Test
    fun `practice counts and streak follow real days`() = runBlocking {
        var day = LocalDate.of(2026, 12, 1)
        val repo = testSettings { day }
        repo.recordSentence()
        repo.recordSentence()
        assertEquals(1, repo.progress.first().streakDays)
        day = day.plusDays(1)
        repo.recordCall(125)
        val p = repo.progress.first()
        assertEquals(2, p.streakDays)
        assertEquals(2, p.sentences)
        assertEquals(2, p.callMinutes)
        day = day.plusDays(3)
        assertEquals(0, repo.progress.first().streakDays)
    }

    @Test
    fun `very short calls don't count towards the streak`() = runBlocking {
        val repo = testSettings()
        repo.recordCall(10)
        assertEquals(0, repo.progress.first().streakDays)
    }

    @Test
    fun `reset settings keeps name and onboarding`() = runBlocking {
        val repo = testSettings()
        repo.update { it.copy(onboarded = true, displayName = "Sam", theme = ThemeMode.DARK, relayOnly = true) }
        repo.resetSettings()
        val s = repo.current()
        assertTrue(s.onboarded)
        assertEquals("Sam", s.displayName)
        assertEquals(ThemeMode.SYSTEM, s.theme)
        assertFalse(s.relayOnly)
    }

    @Test
    fun `install id is stable`() = runBlocking {
        val repo = testSettings()
        assertEquals(repo.installId(), repo.installId())
    }

    @Test
    fun `streak rules`() {
        assertEquals(1, SettingsRepository.nextStreak(0, null, 100))
        assertEquals(1, SettingsRepository.nextStreak(1, 100, 100))
        assertEquals(2, SettingsRepository.nextStreak(1, 99, 100))
        assertEquals(1, SettingsRepository.nextStreak(5, 97, 100))
        assertEquals(3, SettingsRepository.visibleStreak(3, 99, 100))
        assertEquals(0, SettingsRepository.visibleStreak(3, 98, 100))
    }
}
