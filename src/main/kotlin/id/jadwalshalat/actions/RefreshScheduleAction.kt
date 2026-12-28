package id.jadwalshalat.actions

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.ui.Messages
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.settings.JadwalShalatSettings

class RefreshScheduleAction : AnAction(), DumbAware {
    override fun actionPerformed(event: AnActionEvent) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(
            event.project,
            JadwalShalatBundle.message("status.loading"),
            false,
        ) {
            override fun run(indicator: com.intellij.openapi.progress.ProgressIndicator) {
                PrayerCoordinator.getInstance().refreshSync()
            }

            override fun onSuccess() {
                val targetProject = event.project?.takeIf { !it.isDisposed }
                Messages.showInfoMessage(
                    targetProject,
                    JadwalShalatBundle.message(
                        "schedule.refresh.ok",
                        JadwalShalatSettings.getInstance().cityName,
                    ),
                    JadwalShalatBundle.message("plugin.name"),
                )
            }

            override fun onThrowable(error: Throwable) {
                val targetProject = event.project?.takeIf { !it.isDisposed }
                Messages.showErrorDialog(
                    targetProject,
                    error.message ?: JadwalShalatBundle.message("schedule.refresh.failed"),
                    JadwalShalatBundle.message("plugin.name"),
                )
            }
        })
    }
}
