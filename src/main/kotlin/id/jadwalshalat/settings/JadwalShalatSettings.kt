package id.jadwalshalat.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.XmlSerializerUtil

@State(
    name = "JadwalShalatSettings",
    storages = [Storage("jadwalShalat.xml")],
)
class JadwalShalatSettings : PersistentStateComponent<JadwalShalatSettings> {
    var cityId: String = DEFAULT_CITY_ID
    var cityName: String = DEFAULT_CITY_NAME
    var showCityName: Boolean = true
    var compactStatusBar: Boolean = false
    var showImsakAndDhuha: Boolean = false
    var showHijriDate: Boolean = true
    var remindersEnabled: Boolean = true
    var reminderOffsetsText: String = DEFAULT_REMINDER_OFFSETS
    var notifyOnTime: Boolean = true
    var cachedTodayJson: String? = null
    var cachedTomorrowJson: String? = null

    override fun getState(): JadwalShalatSettings = this

    override fun loadState(state: JadwalShalatSettings) {
        XmlSerializerUtil.copyBean(state, this)
    }

    companion object {
        const val DEFAULT_CITY_ID = "1301"
        const val DEFAULT_CITY_NAME = "KOTA JAKARTA"
        const val DEFAULT_REMINDER_OFFSETS = "15, 10, 5"

        fun getInstance(): JadwalShalatSettings {
            return ApplicationManager.getApplication().getService(JadwalShalatSettings::class.java)
        }
    }
}
