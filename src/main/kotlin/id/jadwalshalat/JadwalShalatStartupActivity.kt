package id.jadwalshalat

import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import id.jadwalshalat.service.PrayerCoordinator

class JadwalShalatStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        PrayerCoordinator.getInstance().ensureStarted()
    }
}
