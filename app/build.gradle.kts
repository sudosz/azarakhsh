import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.application")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    androidTarget { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    jvm("desktop")
    if (System.getProperty("os.name").startsWith("Mac")) {
        listOf(iosArm64(), iosSimulatorArm64(), iosX64()).forEach {
            it.binaries.framework {
                baseName = "AzarakhshKit"
                isStatic = true
            }
        }
    }

    sourceSets {
        val androidAcceptance by creating {
            kotlin.srcDir("src/androidAcceptance/kotlin")
            dependencies { implementation("io.ktor:ktor-client-mock:3.1.3") }
        }
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation("io.ktor:ktor-client-core:3.1.3")
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.components.resources)
            implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.6.2")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("io.ktor:ktor-client-mock:3.1.3")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
        }
        androidMain.dependencies {
            implementation("io.ktor:ktor-client-okhttp:3.1.3")
            implementation("androidx.activity:activity-compose:1.10.1")
            // Wear Data Layer brings in an older Fragment incompatible with Activity Result.
            implementation("androidx.fragment:fragment:1.8.8")
            implementation("androidx.core:core-ktx:1.15.0")
            implementation("androidx.work:work-runtime-ktx:2.10.1")
            implementation("com.google.android.gms:play-services-wearable:19.0.0")
        }
        sourceSets.matching { it.name == "iosMain" }.configureEach {
            dependencies {
                implementation("io.ktor:ktor-client-darwin:3.1.3")
            }
        }
        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation("io.ktor:ktor-client-okhttp:3.1.3")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
            }
        }
    }
}

android {
    namespace = "io.github.sudosz.azarakhsh"
    compileSdk = 35
    defaultConfig {
        applicationId = namespace
        minSdk = 24
        targetSdk = 35
        versionCode = project.extra["releaseBuild"] as Int
        versionName = project.version.toString()
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
        create("acceptance") {
            initWith(getByName("debug"))
            isDebuggable = true
            applicationIdSuffix = ".acceptance"
            versionNameSuffix = "-acceptance"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "debug"
        }
    }
    sourceSets["preview"].manifest.srcFile("src/androidPreview/AndroidManifest.xml")
    sourceSets["acceptance"].manifest.srcFile("src/androidAcceptance/AndroidManifest.xml")
    packaging.resources.excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1")
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}

compose.resources {
    packageOfResClass = "io.github.sudosz.azarakhsh.resources"
}

compose.desktop {
    application {
        mainClass = "io.github.sudosz.azarakhsh.DesktopKt"
        buildTypes.release.proguard {
            isEnabled.set(true)
            configurationFiles.from(project.file("desktop.pro"))
        }
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "Azarakhsh"
            packageVersion = project.version.toString()
            description = "Household power outage planner"
            vendor = "sudosz"
            modules("java.prefs", "jdk.localedata", "jdk.crypto.ec")
            linux {
                packageName = "azarakhsh"
                iconFile.set(project.file("icons/azarakhsh.png"))
            }
            windows { iconFile.set(project.file("icons/azarakhsh.ico")) }
            macOS {
                // JDK 17 jpackage rejects a zero major component on macOS.
                // Keep a monotonic native package version independent of marketing version.
                packageVersion = "1.0.${project.extra["releaseBuild"]}"
                packageBuildVersion = project.extra["releaseBuild"].toString()
                iconFile.set(project.file("icons/azarakhsh.icns"))
            }
        }
    }
}
