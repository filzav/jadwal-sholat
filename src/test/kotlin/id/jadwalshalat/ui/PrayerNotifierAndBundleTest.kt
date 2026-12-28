package id.jadwalshalat.ui

import com.intellij.notification.NotificationType
import id.jadwalshalat.JadwalShalatBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrayerNotifierAndBundleTest {
    @Test
    fun `reminderType returns WARNING for 5 minutes or less and INFORMATION otherwise`() {
        assertEquals(NotificationType.WARNING, PrayerNotifier.reminderType(1))
        assertEquals(NotificationType.WARNING, PrayerNotifier.reminderType(5))
        assertEquals(NotificationType.INFORMATION, PrayerNotifier.reminderType(6))
        assertEquals(NotificationType.INFORMATION, PrayerNotifier.reminderType(15))
    }

    @Test
    fun `buildBalloonHtml escapes HTML and script tags in title and content`() {
        val html = PrayerNotifier.buildBalloonHtml(
            title = "<script>alert(1)</script> & Title",
            content = "<img src='http://evil.test/x.png'> Subuh \"04:15\"",
        )

        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("<img "))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt; &amp; Title"))
        assertTrue(html.contains("&lt;img src=&#39;http://evil.test/x.png&#39;&gt;"))
        assertTrue(html.contains("<div style='margin-top:4px;'>"))
    }

    @Test
    fun `bundle formats singular and plural reminder minutes cleanly`() {
        assertEquals(
            "Subuh prayer in 1 minute (04:15)",
            JadwalShalatBundle.message("notification.before", "Subuh", 1, "04:15"),
        )
        assertEquals(
            "Subuh prayer in 5 minutes (04:15)",
            JadwalShalatBundle.message("notification.before", "Subuh", 5, "04:15"),
        )
        assertEquals(
            "Dzuhur (Jumu'ah) prayer in 15 minutes (11:55)",
            JadwalShalatBundle.message("notification.before", "Dzuhur (Jumu'ah)", 15, "11:55"),
        )
        assertEquals(
            "Tomorrow · 04:17",
            JadwalShalatBundle.message("toolwindow.next.tomorrow", "04:17"),
        )
        assertEquals(
            "Ashar at 15:20, next prayer",
            JadwalShalatBundle.message("a11y.row.next", "Ashar", "15:20"),
        )
    }
}
