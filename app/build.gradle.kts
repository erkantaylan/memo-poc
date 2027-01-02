import java.net.URI
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The site the app talks to. Another one, for trying things out:
//   ./gradlew assembleDebug -Pkitaplik.site=http://localhost:5080
val site = providers.gradleProperty("kitaplik.site").getOrElse("https://etaylan.com").trimEnd('/')

// The release key stays outside the repository; docs/release.md says how to make
// and keep one. The environment wins over the untracked keystore.properties.
val signing: Map<String, String?> = run {
    val file = rootProject.file("keystore.properties")
    val properties = Properties().apply { if (file.isFile) file.inputStream().use(::load) }
    mapOf(
        "KITAPLIK_KEYSTORE" to "storeFile",
        "KITAPLIK_KEYSTORE_PASSWORD" to "storePassword",
        "KITAPLIK_KEY_ALIAS" to "keyAlias",
        "KITAPLIK_KEY_PASSWORD" to "keyPassword",
    ).entries.associate { (variable, property) ->
        property to (providers.environmentVariable(variable).orNull ?: properties.getProperty(property))
    }
}

android {
    namespace = "com.erkantaylan.kitaplik"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.erkantaylan.kitaplik"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0"
        // The only test device is arm64; skip the other ABIs entirely.
        ndk { abiFilters += "arm64-v8a" }

        buildConfigField("String", "SITE", "\"$site\"")
        // The address the browser returns to after signing in, in the manifest.
        val address = URI(site)
        manifestPlaceholders["siteScheme"] = address.scheme
        manifestPlaceholders["siteHost"] = address.host
    }

    signingConfigs {
        // Only when all of it is there. Without it a release build still works
        // and comes out unsigned, which no phone installs.
        if (signing.values.none { it.isNullOrBlank() }) {
            create("release") {
                storeFile = rootProject.file(signing.getValue("storeFile")!!)
                storePassword = signing["storePassword"]
                keyAlias = signing["keyAlias"]
                keyPassword = signing["keyPassword"]
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
            // The emulator on a workstation.
            ndk { abiFilters += "x86_64" }
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.work.runtime)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
