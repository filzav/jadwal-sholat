package id.jadwalshalat.ui

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.MessageType
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.openapi.wm.ToolWindowBalloonShowOptions
import com.intellij.openapi.wm.ToolWindowManager

object PrayerNotifier {
    private const val TOOL_WINDOW_ID = "Jadwal Shalat"

    fun show(
        title: String,
        content: String,
        type: NotificationType,
        lingerMillis: Long = 12_000,
    ) {
        val app = ApplicationManager.getApplication() ?: return
        if (app.isDisposed) {
            return
        }
        app.invokeLater(
            {
                if (app.isDisposed) {
                    return@invokeLater
                }
                val project = activeProject()
                if (!showToolWindowBalloon(project, title, content, type, lingerMillis)) {
                    showFallbackNotification(project, title, content, type)
                }
            },
            ModalityState.any(),
        )
    }

    private fun activeProject(): Project? {
        val focused = IdeFocusManager.getGlobalInstance().lastFocusedFrame?.project
        if (focused != null && !focused.isDisposed) {
            return focused
        }
        return ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }
    }

    private fun showToolWindowBalloon(
        project: Project?,
        title: String,
        content: String,
        type: NotificationType,
        lingerMillis: Long,
    ): Boolean {
        if (project == null || project.isDisposed) {
            return false
        }
        val toolWindowManager = ToolWindowManager.getInstance(project)
        if (toolWindowManager.getToolWindow(TOOL_WINDOW_ID) == null) {
            return false
        }
        toolWindowManager.getToolWindowBalloon(TOOL_WINDOW_ID)?.hide()

        val html = buildBalloonHtml(title, content)

        toolWindowManager.notifyByBalloon(
            ToolWindowBalloonShowOptions(
                toolWindowId = TOOL_WINDOW_ID,
                type = messageType(type),
                htmlBody = html,
                balloonCustomizer = { builder ->
                    builder
                        .setFadeoutTime(lingerMillis)
                        .setCloseButtonEnabled(true)
                        .setHideOnClickOutside(false)
                        .setHideOnKeyOutside(false)
                },
            ),
        )
        return true
    }

    private fun showFallbackNotification(
        project: Project?,
        title: String,
        content: String,
        type: NotificationType,
    ) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(TOOL_WINDOW_ID)
            ?.createNotification(escape(title), escape(content), type)
            ?.setImportant(true)
            ?.notify(project)
    }

    private fun messageType(type: NotificationType): MessageType = when (type) {
        NotificationType.ERROR -> MessageType.ERROR
        NotificationType.WARNING -> MessageType.WARNING
        else -> MessageType.INFO
    }

    internal fun buildBalloonHtml(title: String, content: String): String {
        return "<div style='padding:2px 4px;'>" +
            "<div><b>${escape(title)}</b></div>" +
            "<div style='margin-top:4px;'>${escape(content)}</div>" +
            "</div>"
    }

    internal fun escape(text: String): String = StringUtil.escapeXmlEntities(text)

    fun reminderType(offsetMinutes: Int): NotificationType {
        return if (offsetMinutes <= 5) NotificationType.WARNING else NotificationType.INFORMATION
    }
}
