package id.jadwalshalat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrayerThemeAndUiTest {
    @Test
    fun `urgencyFor classifies remaining time thresholds accurately`() {
        assertEquals(UrgencyLevel.URGENT, PrayerTheme.urgencyFor(0L))
        assertEquals(UrgencyLevel.URGENT, PrayerTheme.urgencyFor(5 * 60_000L))
        assertEquals(UrgencyLevel.SOON, PrayerTheme.urgencyFor(5 * 60_000L + 1L))
        assertEquals(UrgencyLevel.SOON, PrayerTheme.urgencyFor(15 * 60_000L))
        assertEquals(UrgencyLevel.NORMAL, PrayerTheme.urgencyFor(15 * 60_000L + 1L))
    }

    @Test
    fun `urgency levels provide distinct semantic badges and theme-adaptive colors`() {
        val labels = UrgencyLevel.entries.map(PrayerTheme::urgencyBadgeLabel).toSet()
        assertEquals(3, labels.size)
        UrgencyLevel.entries.forEach { level ->
            assertNotEquals(PrayerTheme.accentColor(level), PrayerTheme.surfaceColor(level))
            assertTrue(PrayerTheme.urgencyBadgeLabel(level).isNotBlank())
        }
    }

    @Test
    fun `rounded pill progress bar clamps values and updates accessibility description`() {
        val bar = RoundedPillProgressBar(initialPercent = 150)
        assertEquals(100, bar.percent)

        bar.percent = -20
        assertEquals(0, bar.percent)

        bar.targetPrayerName = "Dzuhur"
        bar.percent = 65
        assertEquals(65, bar.percent)
        val desc = bar.accessibleContext.accessibleDescription.orEmpty()
        assertTrue("Expected accessible description to include 65% and Dzuhur, got: $desc", desc.contains("65%") && desc.contains("Dzuhur"))
    }

    @Test
    fun `clickable header label is keyboard focusable and exposes push button role`() {
        val header = ClickableHeaderLabel("KOTA JAKARTA") {}
        assertTrue(header.isFocusable)
        assertEquals(javax.accessibility.AccessibleRole.PUSH_BUTTON, header.accessibleContext.accessibleRole)
    }
}
