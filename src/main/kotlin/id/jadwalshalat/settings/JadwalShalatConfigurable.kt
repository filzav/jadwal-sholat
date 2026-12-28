package id.jadwalshalat.settings

import com.intellij.notification.NotificationType
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.Cell
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.selected
import com.intellij.util.ui.JBFont
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.actions.SearchCityAction
import id.jadwalshalat.model.PrayerName
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.ui.PrayerNotifier
import id.jadwalshalat.util.PrayerTimeUtils
import javax.swing.JLabel

class JadwalShalatConfigurable : BoundConfigurable(JadwalShalatBundle.message("plugin.name")) {
    private val settings = JadwalShalatSettings.getInstance()
    private var cityLabel: JLabel? = null
    private var reminderOffsetsField: JBTextField? = null
    private var pendingCityId: String = settings.cityId
    private var pendingCityName: String = settings.cityName

    override fun createPanel(): DialogPanel {
        return panel {
            row(JadwalShalatBundle.message("settings.city")) {
                cityLabel = label(pendingCityName).component.apply {
                    putClientProperty("html.disable", true)
                    font = JBFont.label().asBold()
                }
                button(JadwalShalatBundle.message("settings.search")) {
                    SearchCityAction.pickCity(project = null, anchorComponent = cityLabel) { city ->
                        pendingCityId = city.id
                        pendingCityName = city.lokasi
                        cityLabel?.text = pendingCityName
                    }
                }
            }
            group(JadwalShalatBundle.message("settings.group.display")) {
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
            group(JadwalShalatBundle.message("settings.group.reminders")) {
                lateinit var remindersEnabledCheckBox: Cell<JBCheckBox>
                row {
                    remindersEnabledCheckBox = checkBox(JadwalShalatBundle.message("settings.remindersEnabled"))
                        .bindSelected(settings::remindersEnabled)
                }
                row(JadwalShalatBundle.message("settings.reminderOffsets")) {
                    reminderOffsetsField = textField()
                        .bindText(settings::reminderOffsetsText)
                        .enabledIf(remindersEnabledCheckBox.selected)
                        .validationOnInput { field -> validateOffsets(field.text) }
                        .validationOnApply { field -> validateOffsets(field.text) }
                        .component
                }
                row {
                    checkBox(JadwalShalatBundle.message("settings.notifyOnTime"))
                        .bindSelected(settings::notifyOnTime)
                        .enabledIf(remindersEnabledCheckBox.selected)
                }
                row {
                    button(JadwalShalatBundle.message("settings.preview")) {
                        val next = PrayerCoordinator.getInstance().nextPrayer
                        val name = next?.name ?: PrayerName.DZUHUR
                        val time = next?.time ?: "12:00"
                        PrayerNotifier.show(
                            JadwalShalatBundle.message("notification.now.title"),
                            JadwalShalatBundle.message("notification.now", name, time),
                            NotificationType.WARNING,
                            lingerMillis = 8_000,
                        )
                    }.enabledIf(remindersEnabledCheckBox.selected)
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

    private fun com.intellij.ui.layout.ValidationInfoBuilder.validateOffsets(text: String) =
        if (!PrayerTimeUtils.hasValidReminderOffsets(text)) {
            error(JadwalShalatBundle.message("settings.reminderOffsets.invalid"))
        } else {
            null
        }

    override fun isModified(): Boolean {
        return super.isModified() || pendingCityId != settings.cityId
    }

    override fun apply() {
        super.apply()
        val normalizedOffsets = PrayerTimeUtils
            .parseReminderOffsets(settings.reminderOffsetsText)
            .joinToString(", ")
        settings.reminderOffsetsText = normalizedOffsets
        reminderOffsetsField?.text = normalizedOffsets

        val cityChanged = pendingCityId != settings.cityId
        val coordinator = PrayerCoordinator.getInstance()
        if (cityChanged) {
            coordinator.changeCity(pendingCityId, pendingCityName)
        } else {
            coordinator.refreshDisplay()
        }
        cityLabel?.text = settings.cityName
    }

    override fun reset() {
        super.reset()
        pendingCityId = settings.cityId
        pendingCityName = settings.cityName
        cityLabel?.text = pendingCityName
    }
}
