#!/usr/bin/env bash
set -euo pipefail

# CI-friendly Android project bootstrap for NativeTavern (no private keystore or backcloud.config required).
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

# Preserve committed .metadata and pubspec.lock across `flutter create`.
STATE_DIR="$(mktemp -d)"
for f in .metadata pubspec.lock; do
  [ -f "$f" ] && cp "$f" "$STATE_DIR/$f"
done
cleanup() {
  for f in .metadata pubspec.lock; do
    [ -f "$STATE_DIR/$f" ] && cp "$STATE_DIR/$f" "$f" || rm -f "$f"
  done
  rm -rf "$STATE_DIR"
}
trap cleanup EXIT

APP_ID="com.storybridge.tavern"
APP_NAME="NativeTavern"

flutter create --platforms=android --org com.storybridge .
for f in .metadata pubspec.lock; do
  [ -f "$STATE_DIR/$f" ] && cp "$STATE_DIR/$f" "$f"
done

# Ensure Gradle uses debug signing cleanly when no release keystore is provided.
BUILD_GRADLE_KTS="android/app/build.gradle.kts"
if [ -f "$BUILD_GRADLE_KTS" ]; then
  cat > "$BUILD_GRADLE_KTS" << 'GRADLE_EOF'
import java.io.FileInputStream
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("kotlin-android")
    id("dev.flutter.flutter-gradle-plugin")
}

val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("key.properties")
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

android {
    namespace = "com.storybridge.tavern"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = flutter.ndkVersion

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "com.storybridge.tavern"
        minSdk = maxOf(flutter.minSdkVersion, 24)
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    signingConfigs {
        if (keystoreProperties["storePassword"] != null) {
            create("release") {
                keyAlias = keystoreProperties["keyAlias"] as String?
                keyPassword = keystoreProperties["keyPassword"] as String?
                storeFile = keystoreProperties["storeFile"]?.let { file(it) }
                storePassword = keystoreProperties["storePassword"] as String?
            }
        }
    }

    buildTypes {
        release {
            signingConfig = if (keystoreProperties["storePassword"] != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
}

flutter {
    source = "../.."
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}
GRADLE_EOF
fi

# Update app display label and ensure upstream permissions/queries in AndroidManifest.xml
MANIFEST="android/app/src/main/AndroidManifest.xml"
if [ -f "$MANIFEST" ]; then
  python3 - "$MANIFEST" "$APP_NAME" << 'PYEOF'
import sys, re
path, app_name = sys.argv[1], sys.argv[2]
with open(path, "r", encoding="utf-8") as f:
    text = f.read()
text = re.sub(r'android:label="[^"]*"', f'android:label="{app_name}"', text, count=1)
perms = [
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.RECORD_AUDIO",
    "android.permission.BLUETOOTH_CONNECT",
]
for perm in perms:
    if perm not in text:
        text = text.replace(
            "<application",
            f'    <uses-permission android:name="{perm}"/>\n    <application',
            1,
        )
if "android:usesCleartextTraffic" not in text:
    text = text.replace("<application", '<application android:usesCleartextTraffic="true"', 1)
if "android.speech.RecognitionService" not in text:
    queries_block = (
        "    <queries>\n"
        "        <intent>\n"
        '            <action android:name="android.intent.action.TTS_SERVICE"/>\n'
        "        </intent>\n"
        "        <intent>\n"
        '            <action android:name="android.speech.RecognitionService"/>\n'
        "        </intent>\n"
        "    </queries>\n"
        "</manifest>"
    )
    text = text.replace("</manifest>", queries_block, 1)
with open(path, "w", encoding="utf-8") as f:
    f.write(text)
PYEOF
fi

# Replace generated MainActivity.kt cleanly to avoid duplicate MainActivity classes
MAIN_DIR="android/app/src/main/kotlin/com/storybridge/tavern"
rm -rf "android/app/src/main/kotlin"
mkdir -p "$MAIN_DIR"
cat > "$MAIN_DIR/MainActivity.kt" << 'KT_EOF'
package com.storybridge.tavern

import android.content.Context
import android.telephony.TelephonyManager
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.util.Locale

class MainActivity : FlutterActivity() {
    private val CHANNEL = "com.nativetavern/region"

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "isChinaRegion" -> result.success(isChinaRegion())
                else -> result.notImplemented()
            }
        }
    }

    private fun isChinaRegion(): Boolean {
        try {
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            if (tm?.simCountryIso?.uppercase(Locale.ROOT) == "CN") return true
            if (tm?.networkCountryIso?.uppercase(Locale.ROOT) == "CN") return true
        } catch (_: Exception) {}
        val locale = Locale.getDefault()
        return locale.country == "CN" && locale.language == "zh"
    }
}
KT_EOF

echo "NativeTavern CI Android bootstrap complete: $APP_ID ($APP_NAME)"
