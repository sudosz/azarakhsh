plugins {
    kotlin("multiplatform") version "2.1.21" apply false
    kotlin("android") version "2.1.21" apply false
    kotlin("plugin.serialization") version "2.1.21" apply false
    id("com.android.application") version "8.9.2" apply false
    id("org.jetbrains.compose") version "1.8.2" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21" apply false
}

tasks.register("checkProject") {
    group = "verification"
    description = "Compile the apps, test the shared logic and lint both Android targets."
    dependsOn(":app:desktopTest", ":app:lintDebug", ":wear:lintDebug",
        ":app:assembleDebug", ":wear:assembleDebug", ":wear:testDebugUnitTest")
}
