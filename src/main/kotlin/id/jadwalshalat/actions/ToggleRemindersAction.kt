package id.jadwalshalat.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.project.DumbAware
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.settings.JadwalShalatSettings

class ToggleRemindersAction : ToggleAction(), DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun isSelected(event: AnActionEvent): Boolean {
        return JadwalShalatSettings.getInstance().remindersEnabled
    }

    override fun setSelected(event: AnActionEvent, state: Boolean) {
        JadwalShalatSettings.getInstance().remindersEnabled = state
        PrayerCoordinator.getInstance().refreshDisplay()
    }
}
