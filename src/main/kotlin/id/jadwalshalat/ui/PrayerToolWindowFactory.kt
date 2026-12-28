package id.jadwalshalat.ui

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory

class PrayerToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = PrayerSchedulePanel(project)
        val content = ContentFactory.getInstance().createContent(panel, "", false)
        content.setDisposer(panel)
        toolWindow.contentManager.addContent(content)

        val manager = ActionManager.getInstance()
        val titleActions = listOfNotNull(
            manager.getAction("id.jadwalshalat.SearchCity"),
            manager.getAction("id.jadwalshalat.Refresh"),
            manager.getAction("id.jadwalshalat.ToggleCityName"),
            manager.getAction("id.jadwalshalat.ToggleReminders"),
            manager.getAction("id.jadwalshalat.PreviewReminder"),
        )
        toolWindow.setTitleActions(titleActions)
    }
}
