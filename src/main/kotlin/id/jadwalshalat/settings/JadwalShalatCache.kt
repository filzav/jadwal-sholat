package id.jadwalshalat.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/**
 * Non-roamable local cache for daily prayer schedule JSON so daily schedule churn
 * does not pollute synced IDE settings.
 */
@Service(Service.Level.APP)
@State(
    name = "JadwalShalatCache",
    storages = [Storage(value = "jadwalShalatCache.xml", roamingType = RoamingType.DISABLED)],
)
class JadwalShalatCache : PersistentStateComponent<JadwalShalatCache.State> {
    class State {
        var cachedTodayJson: String? = null
        var cachedTomorrowJson: String? = null
    }

    private val lock = Any()

    @Volatile
    var cachedTodayJson: String? = null

    @Volatile
    var cachedTomorrowJson: String? = null

    fun save(todayJson: String?, tomorrowJson: String?) {
        synchronized(lock) {
            cachedTodayJson = todayJson
            cachedTomorrowJson = tomorrowJson
        }
    }

    override fun getState(): State = synchronized(lock) {
        State().also { copy ->
            copy.cachedTodayJson = cachedTodayJson
            copy.cachedTomorrowJson = cachedTomorrowJson
        }
    }

    override fun loadState(state: State) {
        synchronized(lock) {
            cachedTodayJson = state.cachedTodayJson
            cachedTomorrowJson = state.cachedTomorrowJson
        }
    }

    companion object {
        fun getInstance(): JadwalShalatCache {
            return ApplicationManager.getApplication().getService(JadwalShalatCache::class.java)
        }
    }
}
