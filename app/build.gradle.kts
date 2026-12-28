plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp") // Used for Room's annotation processing
    id("com.google.gms.google-services") // Cloud Sync: reads google-services.json below
}

android {
    namespace = "com.example.cricketscorer"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.cricketscorer"
        minSdk = 24
        targetSdk = 34
        // App updates: every CI build gets a higher versionCode (the GitHub Actions run
        // number), so the in-app "new version available" check and Firebase App Distribution
        // can tell builds apart. Local builds without the env var stay at 1.
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("VERSION_CODE") ?: "0")
    }

    // Google Sign-In's DEVELOPER_ERROR (Backup & Resync, req #1) was caused by this: every
    // debug build was signed with whatever throwaway ~/.android/debug.keystore happened to
    // exist on that machine — and the GitHub Actions runner generates a brand new one on
    // every single run, since nothing persists it between jobs. That means the app's SHA-1
    // fingerprint (which Google Cloud Console's OAuth client is matched against) changed
    // on every build, so no registered fingerprint could ever stay valid.
    // Fix: sign every debug build with this one fixed, repo-committed keystore instead, so
    // the SHA-1 is identical on every machine/CI run forever. See README.md for the
    // one-time Google Cloud Console setup this still requires.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        // The build people install. Compose runs much slower in a debug build. Signed with the
        // same keystore, so it installs over the older debug builds (matches are kept) and Google
        // sign-in keeps working.
        getByName("release") {
            signingConfig = signingConfigs.getByName("debug")
            // Shrinking stays off: Firestore, Drive and Room need keep rules tested on a phone first.
            isMinifyEnabled = false
        }
    }

    lint {
        checkReleaseBuilds = false
    }

    buildFeatures {
        compose = true
        buildConfig = true // BuildConfig.VERSION_CODE for the update check
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // The Google Drive API client libraries transitively pull in Apache HttpClient/HttpCore
    // jars that duplicate META-INF metadata files, which breaks packaging even with the
    // dependency-level excludes below. Drop the duplicated files explicitly.
    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/license.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/notice.txt",
                "META-INF/INDEX.LIST"
            )
        }
    }
}

dependencies {
    // Core / Compose
    implementation("androidx.core:core-ktx:1.13.1")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    // Only for pull-down-to-refresh (ui/SwipeAndRefresh.kt); version comes from the BOM above.
    implementation("androidx.compose.material:material")
    implementation("androidx.activity:activity-compose:1.9.0")

    // Lifecycle / ViewModel
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // Room
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Google Sign-In + Drive (Backup & Resync — req #1: match history synced to the user's
    // Google Drive App Data folder so it survives a reinstall)
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    implementation("com.google.api-client:google-api-client-android:2.2.0") {
        exclude(group = "org.apache.httpcomponents")
    }
    implementation("com.google.apis:google-api-services-drive:v3-rev20220815-2.0.0") {
        exclude(group = "org.apache.httpcomponents")
    }
    implementation("com.google.http-client:google-http-client-gson:1.44.1") {
        exclude(group = "org.apache.httpcomponents")
    }
    implementation("com.google.http-client:google-http-client:1.44.1") {
        exclude(group = "org.apache.httpcomponents")
    }

    // Cloud Sync (Firestore) — mirrors a live match between Mobile1 (TeamA) and Mobile2
    // (TeamB) so both can update the same score. See SYNC_SETUP.md.
    implementation(platform("com.google.firebase:firebase-bom:33.5.1"))
    implementation("com.google.firebase:firebase-firestore-ktx")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")

    // Join Shared Match by QR (req: scan in addition to typing the 6-char code):
    // - zxing core renders the "Match Code" as a QR bitmap (pure Java, no extra permissions).
    // - play-services-code-scanner launches Google's own scanner UI/activity to read it back,
    //   which means no CAMERA permission needs to be declared or requested by this app at all
    //   (see AndroidManifest.xml's com.google.mlkit.vision.DEPENDENCIES meta-data).
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // req #5: "show some loading icon like how much percentage is downloaded" instead of Play
    // Services' own generic "module downloading" message — ModuleInstallClient (used from
    // QrCode.kt's ensureBarcodeScannerModuleInstalled) lives in play-services-base and gives
    // real bytesDownloaded/totalBytesToDownload progress while the scanner module installs.
    implementation("com.google.android.gms:play-services-base:18.5.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
