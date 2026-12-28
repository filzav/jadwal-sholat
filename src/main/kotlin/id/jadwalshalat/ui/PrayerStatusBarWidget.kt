package id.jadwalshalat.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.util.Consumer
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.actions.SearchCityAction
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.service.PrayerScheduleListener
import java.awt.Component
import java.awt.event.MouseEvent
import kotlinx.coroutines.CoroutineScope

class PrayerStatusBarWidgetFactory : StatusBarWidgetFactory {
    override fun getId(): String = PrayerStatusBarWidget.ID

    override fun getDisplayName(): String = JadwalShalatBundle.message("plugin.name")

    override fun isAvailable(project: Project): Boolean = true

    override fun createWidget(project: Project, scope: CoroutineScope): StatusBarWidget {
        return PrayerStatusBarWidget(project)
    }

    override fun disposeWidget(widget: StatusBarWidget) {
        Disposer.dispose(widget)
    }

    override fun canBeEnabledOn(statusBar: StatusBar): Boolean = true
}

class PrayerStatusBarWidget(
    private val project: Project,
) : StatusBarWidget, StatusBarWidget.TextPresentation {
    @Volatile
    private var statusBar: StatusBar? = null
    private val connection = ApplicationManager.getApplication().messageBus.connect(this)
    private var lastText: String? = null
    private var lastTooltip: String? = null

    override fun ID(): String = ID

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    override fun getAlignment(): Float = Component.CENTER_ALIGNMENT

    override fun getText(): String = PrayerCoordinator.getInstance().uiSnapshot.statusText

    override fun getTooltipText(): String = PrayerCoordinator.getInstance().uiSnapshot.tooltipText

    override fun getClickConsumer(): Consumer<MouseEvent> {
        return Consumer {
            if (!project.isDisposed) {
                SearchCityAction.searchAndApply(project)
            }
        }
    }

    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
        PrayerCoordinator.getInstance().ensureStarted()
        connection.subscribe(
            PrayerScheduleListener.TOPIC,
            PrayerScheduleListener { updateIfChanged() },
        )
        updateIfChanged()
    }

    private fun updateIfChanged() {
        val bar = statusBar ?: return
        val snapshot = PrayerCoordinator.getInstance().uiSnapshot
        if (snapshot.statusText == lastText && snapshot.tooltipText == lastTooltip) {
            return
        }
        lastText = snapshot.statusText
        lastTooltip = snapshot.tooltipText
        bar.updateWidget(ID())
    }

    override fun dispose() {
        statusBar = null
    }

    companion object {
        const val ID = "JadwalShalat"
    }
}
