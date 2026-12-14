import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The ONE place to change the version. versionName is what people see (Settings > Apps),
// versionCode must go up by 1 with every release so Android treats it as an update.
// The version is also put in the APK file name below, so builds are easy to tell apart.
val appVersionName = "0.1.1"
val appVersionCode = 2

// Patch 388: whether a release build is shrunk and obfuscated.
//
// It was a pair of hard-coded false lines, which meant the only way to make one test build with shrinking on was to edit
// this file, build, and edit it back. That is two commits and a window in which somebody else's build is the wrong shape.
// It is a property now: cricketsim.shrinkRelease in gradle.properties. Off unless that says true, so the default build is
// exactly what it was, and one line turns it on for one build.
val shrinkRelease: Boolean = (providers.gradleProperty("cricketsim.shrinkRelease").orNull ?: "false").toBoolean()

base {
    archivesName.set("Accessible-Cricket-Simulator-v$appVersionName")
}

android {
    namespace = "com.cricketsim"
    // Patch 378: API 36 (Android 16). Play requires targetSdk 36 for new apps. The Android Gradle plugin here is older
    // than this API level, so gradle.properties suppresses its warning about that; see the note there.
    compileSdk = 36

    defaultConfig {
        applicationId = "com.cricketsim"
        // 24 = Android 7.0 (Nougat). This already covers the requirement of
        // "Android 9 at minimum, 8 if possible" — 7.0 is lower than both, so
        // nothing needed to change here. There is no native (NDK/C++) code
        // anywhere in this app — no bundled .so libraries, nothing
        // architecture-specific — so a single APK built from this module
        // already runs unmodified on 32-bit devices (armeabi-v7a, x86)
        // exactly as it does on 64-bit ones. Nothing here needs an
        // `ndk { abiFilters }` or a `splits { abi }` block, because there is
        // nothing to filter or split.
        minSdk = 24
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // The key/IV that decrypt the bundled audio pack (see
        // audio/AudioPack.kt and tools/fetch_audio.sh) — read into
        // BuildConfig so a plain build works with zero setup, using the
        // same constant checked into fetch_audio.sh. Passing
        // -PaudioPackKeyHex=... -PaudioPackIvHex=... (from a CI secret
        // that is NEVER committed) overrides it. See AudioPack.kt's doc
        // comment for why that is the meaningfully more secure option.
        buildConfigField(
            "String", "AUDIO_PACK_KEY_HEX",
            "\"${project.findProperty("audioPackKeyHex") ?: "df49894bbeb5bc80ee17563f080390e2eae82814a6d58bcf8315519abc24ec66"}\""
        )
        buildConfigField(
            "String", "AUDIO_PACK_IV_HEX",
            "\"${project.findProperty("audioPackIvHex") ?: "48b415240d5285efe644906d4b4a3b2a"}\""
        )

        // Patch 401: which audio this build is carrying, in three constants.
        //
        // A phone playing old voices is impossible to diagnose from the outside: the app and the pack look the same from
        // every angle, and the only symptom is a sound that is a year out of date. So the pack's own fingerprint goes into
        // the build, computed from the file itself at build time so it can never disagree with what is in the APK, and the
        // date comes from the line tools/fetch_audio.sh writes into its report when it builds the pack. Settings shows both,
        // and that is enough to answer "which audio has this phone got" without guessing.
        val audioPackFile = file("src/main/res/raw/audio_pack.bin")
        val audioPackSha = if (audioPackFile.exists()) {
            // Streamed rather than read whole: the pack is 80 MB and the Gradle daemon has other things to do with its heap.
            val digest = MessageDigest.getInstance("SHA-256")
            audioPackFile.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    digest.update(buffer, 0, n)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }.take(12)
        } else "no pack"
        val audioPackBytes = if (audioPackFile.exists()) audioPackFile.length() else 0L
        val audioPackBuilt = run {
            val report = file("../tools/audio_fetch_report.txt")
            var stamp = "an unknown date"
            if (report.exists()) {
                report.useLines { lines ->
                    lines.firstOrNull { it.startsWith("Pack built: ") }
                        ?.let { stamp = it.removePrefix("Pack built: ").trim() }
                }
            }
            stamp
        }
        buildConfigField("String", "AUDIO_PACK_SHA", "\"$audioPackSha\"")
        buildConfigField("long", "AUDIO_PACK_BYTES", "${audioPackBytes}L")
        buildConfigField("String", "AUDIO_PACK_BUILT", "\"$audioPackBuilt\"")
    }

    signingConfigs {
        // The release key (patch 311). It is created once by the "Make the release signing key" workflow, which
        // commits it as tools/release-keystore.b64; the build decodes that into app/release.keystore and this reads it.
        // The passwords come from repository secrets and are never in the repo, so the keystore on its own cannot
        // sign anything. If the keystore is not there, a release build fails loudly rather than falling back to the
        // debug key: a debug-signed "release" APK could never be updated by a properly signed one.
        create("release") {
            val ks = file("release.keystore")
            if (ks.exists()) {
                storeFile = ks
                storePassword = System.getenv("RELEASE_STORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
        // Overrides AGP's implicit debug signingConfig, which otherwise
        // auto-generates a NEW keystore per machine (e.g. every fresh CI
        // runner) — meaning every build previously had a DIFFERENT
        // signing key, so installing a new build over an old one failed
        // with "App not installed" (a signature mismatch) unless the old
        // one was uninstalled first. This debug keystore is checked in
        // as base64 (tools/debug-keystore.b64, decoded by the CI
        // workflow before the build) precisely so every build — local or
        // CI — shares the same key and can update in place. It carries
        // none of the risk a real signing key would: it is a debug-only
        // key with the standard well-known Android debug credentials,
        // never used for a release build.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            // Patch 312: sign the release build with the release key from patch 311. Without this line the release
            // build type has no signingConfig at all and produces an APK Android will not install.
            signingConfig = signingConfigs.getByName("release")
            // Obfuscates and shrinks the compiled code, and removes unused
            // resources. Two things that would otherwise break silently:
            // - Gson reads the persistence data classes by field NAME to
            //   save/load a match; proguard-rules.pro keeps those classes
            //   exactly as compiled, or every saved match would fail to
            //   read back after this is turned on.
            // - R.raw.audio_pack is only ever looked up dynamically
            //   (context.resources.getIdentifier("audio_pack", "raw", ...)),
            //   which the resource shrinker cannot see as a "use"; without
            //   res/raw/keep.xml explicitly protecting it, shrinkResources
            //   would delete the entire bundled audio pack from the APK.
            isMinifyEnabled = shrinkRelease
            // Patch 314: minification is OFF for release as well, so a release build differs from the debug build in its
            // signing key and nothing else. 313 turned resource shrinking off because the audio pack was missing from the
            // first release APK. The next release build still failed, in a different place: tapping Resume on a saved
            // match crashed with java.lang.ClassCastException, an obfuscated class that could not be cast to
            // com.cricketsim.logic.Player. That is R8 changing what a cast sees, and the keep rules above did not cover
            // it. The whole point of the release build is to be the same game as the debug build, so until there is a
            // rule set proven to survive R8, R8 does not run. proguardFiles stays, so the rules are still here when it
            // is turned back on. The cost is a bigger APK and readable crash traces, which is what is wanted while the
            // game is still being fixed.
            // Patch 313: resource shrinking stays OFF for release. The bundled audio pack
            // (res/raw/audio_pack.bin, 79.7 MB, 1893 clips) is found at run time by name, and
            // res/raw/keep.xml's tools:keep rule was meant to protect it from the shrinker. The first signed
            // release APK, built with shrinking on, came out well under 80 MB: the pack was not in it, so the
            // crowd fell back to the synthesized bed and the commentary to streaming. That is the "older
            // sounds". Rather than trust a keep rule the shrinker can miss, shrinking is off; minification
            // stays on, so the code is still shrunk and obfuscated and the mapping file is still produced.
            // The cost is the unused resources, a few MB on a game that already ships an 80 MB pack.
            isShrinkResources = shrinkRelease
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    // The encrypted audio pack (res/raw/audio_pack.bin, about 80 MB) is read in place, a clip at a time, straight out of the APK
    // (audio/AudioPack.kt), which needs it stored uncompressed. It is encrypted, so it would not compress anyway: the APK does not grow.
    androidResources {
        noCompress += "bin"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")
    // Stated explicitly (it already arrives transitively) because the audio
    // engine relies on Dispatchers.Main and coroutine timers.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Saving and resuming a match: reflection-based JSON over the existing
    // data classes (see persistence/MatchSaveStore.kt). Kept safe under
    // minification by proguard-rules.pro's keep rules.
    implementation("com.google.code.gson:gson:2.11.0")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.06.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
