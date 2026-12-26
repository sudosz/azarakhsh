import java.util.Properties

plugins {
    kotlin("multiplatform") version "2.1.21" apply false
    kotlin("android") version "2.1.21" apply false
    kotlin("plugin.serialization") version "2.1.21" apply false
    id("com.android.application") version "8.9.2" apply false
    id("org.jetbrains.compose") version "1.8.2" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21" apply false
}

// XcodeGen and Gradle share the same tracked release metadata.
val releaseMetadata = Properties().apply {
    rootProject.file("apple/Version.xcconfig").inputStream().use(::load)
}
val releaseVersion = requireNotNull(releaseMetadata.getProperty("MARKETING_VERSION"))
require(releaseVersion.matches(Regex("""(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)"""))) {
    "Release version must be a canonical numeric version"
}
val releaseComponents = releaseVersion.split(".")
require(releaseComponents[0].toInt() <= 255 && releaseComponents[1].toInt() <= 255 &&
    releaseComponents[2].toInt() <= 65535) { "Release version exceeds MSI version limits" }
val releaseBuild = requireNotNull(releaseMetadata.getProperty("CURRENT_PROJECT_VERSION")).toInt()
require(releaseBuild in 1..2_100_000_000) { "Invalid Android version code" }

allprojects {
    version = releaseVersion
    extra["releaseBuild"] = releaseBuild
}

tasks.register("checkProject") {
    group = "verification"
    description = "Compile the apps, test the shared logic and lint both Android targets."
    dependsOn(":app:desktopTest", ":app:lintDebug", ":wear:lintDebug",
        ":app:assembleDebug", ":wear:assembleDebug", ":wear:testDebugUnitTest")
}
