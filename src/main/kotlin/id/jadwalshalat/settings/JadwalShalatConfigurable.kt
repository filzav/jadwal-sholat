package id.jadwalshalat.settings

import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.actions.SearchCityAction
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.util.PrayerTimeUtils
import javax.swing.JLabel

class JadwalShalatConfigurable : BoundConfigurable(JadwalShalatBundle.message("plugin.name")) {
    private val settings = JadwalShalatSettings.getInstance()
    private var cityLabel: JLabel? = null

    override fun createPanel(): DialogPanel {
        return panel {
            row(JadwalShalatBundle.message("settings.city")) {
                cityLabel = label(settings.cityName).component
                button(JadwalShalatBundle.message("settings.search")) {
                    SearchCityAction.searchAndApply(null) { city ->
                        cityLabel?.text = city.lokasi
                    }
                }
            }
            group("Display") {
                row {
                    checkBox(JadwalShalatBundle.message("settings.showCity"))
                        .bindSelected(settings::showCityName)
                }
                row {
                    checkBox(JadwalShalatBundle.message("settings.compactStatusBar"))
                        .bindSelected(settings::compactStatusBar)
                }
                row {
                    checkBox(JadwalShalatBundle.message("settings.showImsakDhuha"))
                        .bindSelected(settings::showImsakAndDhuha)
                }
                row {
                    checkBox(JadwalShalatBundle.message("settings.showHijri"))
                        .bindSelected(settings::showHijriDate)
                }
            }
            group("Reminders") {
                row {
                    checkBox(JadwalShalatBundle.message("settings.remindersEnabled"))
                        .bindSelected(settings::remindersEnabled)
                }
                row(JadwalShalatBundle.message("settings.reminderOffsets")) {
                    textField()
                        .bindText(settings::reminderOffsetsText)
                        .validationOnApply { field ->
                            if (!PrayerTimeUtils.hasValidReminderOffsets(field.text)) {
                                error(JadwalShalatBundle.message("settings.reminderOffsets.invalid"))
                            } else {
                                null
                            }
                        }
                }
                row {
                    checkBox(JadwalShalatBundle.message("settings.notifyOnTime"))
                        .bindSelected(settings::notifyOnTime)
                }
                row {
                    comment(JadwalShalatBundle.message("settings.reminders"))
                }
            }
            row {
                comment(JadwalShalatBundle.message("settings.comment"))
            }
        }
    }

    override fun apply() {
        super.apply()
        settings.reminderOffsetsText = PrayerTimeUtils
            .parseReminderOffsets(settings.reminderOffsetsText)
            .joinToString(", ")
        cityLabel?.text = settings.cityName
        PrayerCoordinator.getInstance().refreshDisplay()
    }

    override fun reset() {
        super.reset()
        cityLabel?.text = settings.cityName
    }
}
