import java.net.URI
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}

fun buildConfigStringLiteral(raw: String): String =
    "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val configuredCloudApiBaseUrl: String =
    (providers.gradleProperty("cloud.api.base.url").orNull
        ?: localProperties.getProperty("cloud.api.base.url"))?.trim().orEmpty()

val validateReleaseEndpoint by tasks.registering {
    val endpoint = configuredCloudApiBaseUrl
    doLast {
        if (endpoint.isNotEmpty()) {
            val url = URI(endpoint)
            val host = url.host?.lowercase().orEmpty()
            require(url.scheme == "https" && '.' in host && !host.endsWith(".local") &&
                !host.endsWith(".localhost") && host.any(Char::isLetter) &&
                url.userInfo == null && url.query == null && url.fragment == null) {
                "Release Cloud API requires a public HTTPS hostname without credentials, query or fragment"
            }
        }
    }
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(validateReleaseEndpoint) }

// Release signing comes from keystore.properties in the project root (git-ignored).
// Without that file the release build stays unsigned, so CI and forks still build.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}
val hasReleaseSigning: Boolean =
    listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
        .all { !keystoreProperties.getProperty(it).isNullOrBlank() }

android {
    namespace = "com.example.voicenotes"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.akbar02work.voicenotes"
        minSdk = 24
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            val debugCloudUrl = configuredCloudApiBaseUrl.ifEmpty { "http://127.0.0.1:8000" }
            buildConfigField("String", "CLOUD_API_BASE_URL", buildConfigStringLiteral(debugCloudUrl))
        }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            buildConfigField("String", "CLOUD_API_BASE_URL", buildConfigStringLiteral(configuredCloudApiBaseUrl))
            // R8 shrinks and optimizes Compose/Kotlin code: faster cold start and scrolling.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
    packaging {
        jniLibs {
            excludes += setOf(
                "**/libsherpa-onnx-c-api.so",
                "**/libsherpa-onnx-cxx-api.so"
            )
        }
        resources {
            excludes += setOf(
                "META-INF/LICENSE.md",
                "META-INF/LICENSE-notice.md"
            )
        }
    }
}

dependencies {
    // AndroidX Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    
    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.compose.material:material-icons-extended")
    
    // Navigation
    implementation(libs.androidx.navigation.compose)
    
    // Hilt DI
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    
    // Network & JSON
    implementation(libs.okhttp.core)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)
    
    // Room Database
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    
    // DataStore
    implementation(libs.datastore.preferences)

    // Reliable on-device model downloads + native ONNX inference
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.sherpa.onnx)
    implementation(libs.llama.android)
    implementation(libs.commons.compress)

    // Google Play Billing for the Cloud Premium subscription
    implementation(libs.play.billing)
    
    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    // Robolectric runs the Room migration test on the JVM (no emulator needed)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.robolectric)

    // Debug
    debugImplementation(libs.androidx.compose.ui.tooling)

    coreLibraryDesugaring(libs.desugar.jdk.libs)
}
