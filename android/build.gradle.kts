plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}

// Keep build outputs outside the project: cloud sync tools lock files mid-build.
allprojects {
    layout.buildDirectory.set(file("${System.getenv("LOCALAPPDATA")}/GreeAC.build/android/${project.name}"))
}
