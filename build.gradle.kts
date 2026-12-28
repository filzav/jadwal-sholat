import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.extensions.intellijPlatform
import java.util.Properties

plugins {
    kotlin("jvm") version "2.3.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
        androidStudioInstallers()
    }
}

dependencies {
    intellijPlatform {
        val localPath = providers.gradleProperty("localIdePath").orElse(
            providers.fileContents(layout.projectDirectory.file("local.properties")).asText.map { content ->
                Properties().apply { load(content.reader()) }.getProperty("localIdePath").orEmpty().trim()
            },
        )
        val localFile = localPath.orNull?.takeIf { it.isNotBlank() }?.let { file(it) }
        if (localFile != null && localFile.exists()) {
            local(localFile)
        } else {
            androidStudio(providers.gradleProperty("platformVersion"))
        }
        testFramework(TestFrameworkType.Platform)
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.opentest4j:opentest4j:1.3.0")
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        allWarningsAsErrors.set(true)
        extraWarnings.set(true)
    }
}

intellijPlatform {
    pluginConfiguration {
        id = "id.jadwalshalat"
        name = providers.gradleProperty("pluginName")
        version = providers.gradleProperty("pluginVersion")
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = providers.gradleProperty("pluginUntilBuild")
        }
    }
}

tasks {
    wrapper {
        gradleVersion = "9.0.0"
    }
}
