package id.jadwalshalat.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import id.jadwalshalat.api.MyQuranClient

@State(
    name = "JadwalShalatSettings",
    storages = [Storage("jadwalShalat.xml")],
)
class JadwalShalatSettings : PersistentStateComponent<JadwalShalatSettings.State> {
    class State {
        var cityId: String = DEFAULT_CITY_ID
        var cityName: String = DEFAULT_CITY_NAME
        var cityRegion: String = DEFAULT_CITY_REGION
        var showCityName: Boolean = true
        var compactStatusBar: Boolean = false
        var showImsakAndDhuha: Boolean = false
        var showHijriDate: Boolean = true
        var remindersEnabled: Boolean = true
        var reminderOffsetsText: String = DEFAULT_REMINDER_OFFSETS
        var notifyOnTime: Boolean = true
    }

    private val lock = Any()

    @Volatile
    var cityId: String = DEFAULT_CITY_ID

    @Volatile
    var cityName: String = DEFAULT_CITY_NAME

    @Volatile
    var cityRegion: String = DEFAULT_CITY_REGION

    @Volatile
    var showCityName: Boolean = true

    @Volatile
    var compactStatusBar: Boolean = false

    @Volatile
    var showImsakAndDhuha: Boolean = false

    @Volatile
    var showHijriDate: Boolean = true

    @Volatile
    var remindersEnabled: Boolean = true

    @Volatile
    var reminderOffsetsText: String = DEFAULT_REMINDER_OFFSETS

    @Volatile
    var notifyOnTime: Boolean = true

    fun updateCity(newCityId: String, newCityName: String, newRegion: String? = null) {
        synchronized(lock) {
            cityId = newCityId
            cityName = newCityName
            if (newRegion != null) {
                cityRegion = newRegion
            }
        }
    }

    override fun getState(): State = synchronized(lock) {
        State().also { copy ->
            copy.cityId = cityId
            copy.cityName = cityName
            copy.cityRegion = cityRegion
            copy.showCityName = showCityName
            copy.compactStatusBar = compactStatusBar
            copy.showImsakAndDhuha = showImsakAndDhuha
            copy.showHijriDate = showHijriDate
            copy.remindersEnabled = remindersEnabled
            copy.reminderOffsetsText = reminderOffsetsText
            copy.notifyOnTime = notifyOnTime
        }
    }

    override fun loadState(state: State) {
        synchronized(lock) {
            val validatedId = runCatching { MyQuranClient.validateCityId(state.cityId) }
                .getOrDefault(DEFAULT_CITY_ID)
            // Migrate legacy myQuran v2 Jakarta ID ("1301") to v3 hash ID automatically.
            cityId = if (validatedId == LEGACY_JAKARTA_CITY_ID) DEFAULT_CITY_ID else validatedId
            cityName = state.cityName.trim().ifEmpty { DEFAULT_CITY_NAME }
            cityRegion = state.cityRegion.trim().ifEmpty { DEFAULT_CITY_REGION }
            showCityName = state.showCityName
            compactStatusBar = state.compactStatusBar
            showImsakAndDhuha = state.showImsakAndDhuha
            showHijriDate = state.showHijriDate
            remindersEnabled = state.remindersEnabled
            reminderOffsetsText = state.reminderOffsetsText.trim().ifEmpty { DEFAULT_REMINDER_OFFSETS }
            notifyOnTime = state.notifyOnTime
        }
    }

    companion object {
        const val DEFAULT_CITY_ID = "58a2fc6ed39fd083f55d4182bf88826d"
        const val DEFAULT_CITY_NAME = "KOTA JAKARTA"
        const val DEFAULT_CITY_REGION = "DKI JAKARTA"
        const val DEFAULT_REMINDER_OFFSETS = "15, 10, 5"
        private const val LEGACY_JAKARTA_CITY_ID = "1301"

        fun getInstance(): JadwalShalatSettings {
            return ApplicationManager.getApplication().getService(JadwalShalatSettings::class.java)
        }
    }
}
