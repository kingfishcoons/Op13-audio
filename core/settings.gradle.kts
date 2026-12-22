// Lets the measurement engine build and test on its own, without the Android SDK:
//   ./gradlew -p core test
// The root build ignores this file and includes :core as a normal module.
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
    plugins {
        kotlin("jvm") version "2.2.20"
    }
}
dependencyResolutionManagement {
    repositories { mavenCentral() }
}
rootProject.name = "core"
