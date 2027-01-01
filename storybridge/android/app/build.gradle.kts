plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.storybridge.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.storybridge.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "workbench"
    productFlavors {
        create("novel") {
            dimension = "workbench"
            applicationIdSuffix = ".novel"
            versionNameSuffix = "-novel"
            buildConfigField("String", "WORKBENCH_TARGET", "\"novel\"")
            buildConfigField("String", "APP_DISPLAY_NAME", "\"小说工坊\"")
            buildConfigField("String", "DEFAULT_API_BASE_URL", "\"http://10.0.2.2:8080\"")
            resValue("string", "app_name", "小说工坊")
        }
        create("tavern") {
            dimension = "workbench"
            applicationIdSuffix = ".tavern"
            versionNameSuffix = "-tavern"
            buildConfigField("String", "WORKBENCH_TARGET", "\"tavern\"")
            buildConfigField("String", "APP_DISPLAY_NAME", "\"私密酒馆\"")
            buildConfigField("String", "DEFAULT_API_BASE_URL", "\"http://10.0.2.2:8080\"")
            resValue("string", "app_name", "私密酒馆")
        }
    }

    val envKeystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
    val localKeystoreFile = rootProject.file("storybridge-release.jks")
    val resolvedKeystoreFile = when {
        !envKeystorePath.isNullOrBlank() && file(envKeystorePath).exists() -> file(envKeystorePath)
        localKeystoreFile.exists() -> localKeystoreFile
        else -> null
    }

    signingConfigs {
        if (resolvedKeystoreFile != null) {
            create("stable") {
                storeFile = resolvedKeystoreFile
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("ANDROID_KEYSTORE_ALIAS") ?: ""
                keyPassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: ""
            }
        }
    }

    buildTypes {
        debug {
            if (resolvedKeystoreFile != null) {
                signingConfig = signingConfigs.getByName("stable")
            }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (resolvedKeystoreFile != null) {
                signingConfigs.getByName("stable")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.testLogging {
                    events("passed", "skipped", "failed")
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                }
            }
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.webkit:webkit:1.12.1")

    // Room offline cache & reader storage
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Networking & serialization
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Avatar rendering
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Local app-private token storage
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Seam 2 tests: Compose UI + In-Memory Room + Robolectric + MockWebServer
    testImplementation(composeBom)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("androidx.room:room-testing:2.6.1")
}
