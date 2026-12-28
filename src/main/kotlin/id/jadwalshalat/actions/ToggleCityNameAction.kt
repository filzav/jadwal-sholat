package id.jadwalshalat.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.project.DumbAware
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.settings.JadwalShalatSettings

class ToggleCityNameAction : ToggleAction(), DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun isSelected(event: AnActionEvent): Boolean {
        return JadwalShalatSettings.getInstance().showCityName
    }

    override fun setSelected(event: AnActionEvent, state: Boolean) {
        JadwalShalatSettings.getInstance().showCityName = state
        PrayerCoordinator.getInstance().refreshDisplay()
    }
}
