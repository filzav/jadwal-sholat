package id.jadwalshalat.actions

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.ui.Messages
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.service.RefreshOutcome

class RefreshScheduleAction : AnAction(), DumbAware {
    override fun actionPerformed(event: AnActionEvent) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(
            event.project,
            JadwalShalatBundle.message("status.loading"),
            true,
        ) {
            private var outcome: RefreshOutcome? = null

            override fun run(indicator: ProgressIndicator) {
                outcome = PrayerCoordinator.getInstance().refreshSync(indicator)
            }

            override fun onSuccess() {
                val result = outcome ?: return
                if (!result.updated) {
                    return
                }
                val targetProject = event.project?.takeIf { !it.isDisposed }
                Messages.showInfoMessage(
                    targetProject,
                    JadwalShalatBundle.message("schedule.refresh.ok", result.cityName),
                    JadwalShalatBundle.message("plugin.name"),
                )
            }

            override fun onThrowable(error: Throwable) {
                val targetProject = event.project?.takeIf { !it.isDisposed }
                val raw = error.message?.trim().orEmpty()
                val message = if (raw.isEmpty() || raw.contains('<') || raw.length > 240) {
                    JadwalShalatBundle.message("schedule.refresh.failed")
                } else {
                    raw
                }
                Messages.showErrorDialog(
                    targetProject,
                    message,
                    JadwalShalatBundle.message("plugin.name"),
                )
            }
        })
    }
}
