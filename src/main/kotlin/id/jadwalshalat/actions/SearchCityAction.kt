package id.jadwalshalat.actions

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.PopupStep
import com.intellij.openapi.ui.popup.util.BaseListPopupStep
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.api.MyQuranClient
import id.jadwalshalat.model.City
import id.jadwalshalat.service.PrayerCoordinator
import java.awt.Component

class SearchCityAction : AnAction(), DumbAware {
    override fun actionPerformed(event: AnActionEvent) {
        searchAndApply(event.project)
    }

    companion object {
        fun searchAndApply(project: Project?, onCitySelected: ((City) -> Unit)? = null) {
            pickCity(project = project, anchorComponent = null) { selected ->
                applyCity(selected)
                onCitySelected?.invoke(selected)
            }
        }

        fun pickCity(
            project: Project?,
            anchorComponent: Component? = null,
            onCitySelected: (City) -> Unit,
        ) {
            if (project != null && project.isDisposed) {
                return
            }
            ProgressManager.getInstance().run(object : Task.Modal(
                project,
                JadwalShalatBundle.message("city.search.title"),
                true,
            ) {
                private var cities: List<City> = emptyList()
                private var error: Exception? = null

                override fun run(indicator: ProgressIndicator) {
                    indicator.text = JadwalShalatBundle.message("status.loading")
                    indicator.checkCanceled()
                    try {
                        cities = MyQuranClient.fetchCities(indicator)
                        indicator.checkCanceled()
                    } catch (cancelled: ProcessCanceledException) {
                        throw cancelled
                    } catch (interrupted: InterruptedException) {
                        Thread.currentThread().interrupt()
                        indicator.checkCanceled()
                        error = interrupted
                    } catch (exception: Exception) {
                        error = exception
                    }
                }

                override fun onSuccess() {
                    if (project != null && project.isDisposed) {
                        return
                    }
                    val loadError = error
                    if (loadError != null) {
                        Messages.showErrorDialog(
                            project,
                            sanitizeDialogError(loadError, JadwalShalatBundle.message("city.search.failed")),
                            JadwalShalatBundle.message("plugin.name"),
                        )
                        return
                    }
                    if (cities.isEmpty()) {
                        Messages.showInfoMessage(
                            project,
                            JadwalShalatBundle.message("city.search.empty"),
                            JadwalShalatBundle.message("plugin.name"),
                        )
                        return
                    }
                    showCityPopup(project, anchorComponent, cities, onCitySelected)
                }
            })
        }

        private fun showCityPopup(
            project: Project?,
            anchorComponent: Component?,
            cities: List<City>,
            onCitySelected: (City) -> Unit,
        ) {
            val popup = JBPopupFactory.getInstance().createListPopup(
                object : BaseListPopupStep<City>(
                    JadwalShalatBundle.message("city.search.title"),
                    cities,
                ) {
                    override fun getTextFor(value: City): String = "${value.lokasi}  (${value.id})"

                    override fun isSpeedSearchEnabled(): Boolean = true

                    override fun onChosen(selectedValue: City, finalChoice: Boolean): PopupStep<*>? {
                        if (finalChoice) {
                            onCitySelected(selectedValue)
                        }
                        return FINAL_CHOICE
                    }
                },
            )
            when {
                anchorComponent != null && anchorComponent.isShowing -> popup.showUnderneathOf(anchorComponent)
                project != null && !project.isDisposed -> popup.showCenteredInCurrentWindow(project)
                else -> popup.showInFocusCenter()
            }
        }

        private fun applyCity(city: City) {
            PrayerCoordinator.getInstance().changeCity(city.id, city.lokasi)
        }

        private fun sanitizeDialogError(error: Throwable, fallback: String): String {
            val raw = error.message?.trim().orEmpty()
            return if (raw.isEmpty() || raw.contains('<') || raw.length > 240) fallback else raw
        }
    }
}
