package id.jadwalshalat.actions

import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAware
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.model.PrayerName
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.ui.PrayerNotifier

class PreviewReminderAction : AnAction(), DumbAware {
    override fun actionPerformed(event: AnActionEvent) {
        val next = PrayerCoordinator.getInstance().nextPrayer
        val name = next?.name ?: PrayerName.DZUHUR
        val time = next?.time ?: "12:00"
        PrayerNotifier.show(
            JadwalShalatBundle.message("notification.now.title"),
            JadwalShalatBundle.message("notification.now", name, time),
            NotificationType.WARNING,
            lingerMillis = 0,
        )
    }
}
