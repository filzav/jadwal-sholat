package id.jadwalshalat.service

import com.intellij.util.messages.Topic

fun interface PrayerScheduleListener {
    fun onUpdated()

    companion object {
        val TOPIC: Topic<PrayerScheduleListener> = Topic.create(
            "Jadwal Shalat Schedule",
            PrayerScheduleListener::class.java,
        )
    }
}
