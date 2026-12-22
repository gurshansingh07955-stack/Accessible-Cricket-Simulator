import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Patch 423: two numbers with two jobs, and they no longer derive from each other.
//
// THE NAME is MAJOR.MINOR.BUILD, and it is the one he says out loud. MAJOR and MINOR are his, on the one line below, and change
// only when he decides a release means something. BUILD climbs by one each time the code changes: 0.7.0, 0.7.1, 0.7.2. It is
// never added to the other two, so 0.9.9 is followed by 0.9.10 and never by 1.0.0 - the three parts are joined as text.
//
// THE CODE is for Android and nobody says it. It exists to be unique and monotonic so an install can never be refused, and it
// is built from GitHub's run id, which is one sequence for the whole of GitHub: it only goes up, it is never reused, and it is
// assigned before the build starts, so two builds beginning at the same instant cannot collide and nothing has to be locked or
// committed. The run number would not do: it counts per workflow, and today "Build APK" is at 77 while "Build signed release
// APK" is at 4, so the next debug build would be numbered below the next release build and Android would refuse it as older.
//
// WHY THE NAME COUNTS APPLIED PATCHES AND NOT COMMITS. The obvious source is "git rev-list --count HEAD", and it cannot work
// here: every workflow checks out with the default depth of one commit, so that command answers 1 in the build no matter how
// long the history is, and every build would read 0.7.0. Making it work means checking out the whole history on every build,
// which is hundreds of megabytes of audio pack and mapping files, or editing the workflows, which a patch cannot do. The
// applied patches are the same idea that survives all of that: one committed file per change, added and never removed, present
// in every checkout, and counting them needs no history and no network. One patch lands, the number goes up by one.
//
// TO BUMP THE RELEASE, change versionMajorMinor and nothing else: "0.8" gives 0.8.0, 0.8.1 and so on. To start the count
// again, change versionBaselinePatches to the number of files in patches/applied at that moment.
// The build count is the number of files in patches/applied, so it moves by one for every patch that lands,
// including a patch that changes nothing but a comment. That is what happened on the night of 14 December:
// the design batch was finished and the queue was empty, and one more patch was landed deliberately to fire a
// build, because a build can only be started by a push or by a workflow dispatching another workflow. The
// build number is not a release number and nobody should read it as one.
val versionMajorMinor = "0.7"
val versionBaselinePatches = 440
val appliedPatches = file("../patches/applied").listFiles()?.count { it.isFile } ?: 0
val versionBuildCount = (appliedPatches - versionBaselinePatches).coerceAtLeast(0)
val appVersionName = versionMajorMinor + "." + versionBuildCount

val versionBaselineRunId = 49_296_567_462L
val buildRunId = System.getenv("GITHUB_RUN_ID")?.trim()?.toLongOrNull() ?: 0L
val codeCount = if (buildRunId > versionBaselineRunId) buildRunId - versionBaselineRunId else 0L
val appVersionCode = 100_000_000 + codeCount.coerceAtMost(2_000_000_000L).toInt()

// Patch 403: a release build is ALWAYS shrunk and obfuscated.
//
// This was a property for a while (patch 388), so one build could be made with shrinking on without changing the default. That
// was scaffolding for a single test, and the test has answered: the audio pack survives the shrinker (patch 375 names the
// resource in code), a saved match can be resumed under R8 (patch 400 keeps kotlin.Pair's name), and the mapping file is kept
// on every release run so a crash trace can be read. Every build that ships is a release build and Play expects a shrunk one
// anyway, so the test configuration is the shipping configuration now and there is no switch left to be in the wrong position.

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

        // Patch 532: the Hindi pack's own key and IV, separate from the English pair so either pack can be re-keyed
        // without touching the other and a leaked key opens one pack and not both. Like the pair above this is a speed
        // bump and not secrecy: both are checked in, so what they buy is that the audio is not playable after a casual
        // unzip, and nothing more. tools/hindi_pack_build.sh reads these same two constants.
        buildConfigField(
            "String", "HINDI_PACK_KEY_HEX",
            "\"${project.findProperty("hindiPackKeyHex") ?: "37b4a6c4b7e958ae13d01b9226dce8c407d5c84f4c9c606de19d7095d3e313d3"}\""
        )
        buildConfigField(
            "String", "HINDI_PACK_IV_HEX",
            "\"${project.findProperty("hindiPackIvHex") ?: "d361fb35b748ca7ac7273bd250537809"}\""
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
        // Patch 413: the date is used only when the report beside the pack describes THIS pack.
        //
        // It did not. The pack in the tree is the one built on 11 December, restored from git history after the rebuild on
        // 14 December went wrong, and the report left beside it was the one the rebuild wrote. So the phone said "built on
        // 2026-12-14T07:16:09Z" next to a pack built three days earlier, and that date is the one line that answers "is this
        // phone carrying the old voices?". A wrong date is worse than no date, so the report has to identify the pack before
        // its date is believed: by fingerprint where the report carries one (tools/fetch_audio.sh writes one from this patch
        // on), and by file size for the reports written before that.
        val audioPackBuilt = run {
            val report = file("../tools/audio_fetch_report.txt")
            var stamp = "an unknown date"
            if (report.exists()) {
                val lines = report.readLines()
                fun field(name: String): String? =
                    lines.firstOrNull { it.startsWith(name + ":") }?.removePrefix(name + ":")?.trim()
                val fingerprint = field("Pack fingerprint")?.takeIf { it.isNotEmpty() }
                val packedBytes = field("Packed file size")?.removeSuffix("bytes")?.trim()?.toLongOrNull()
                val describesThisPack = when {
                    fingerprint != null ->
                        audioPackSha.startsWith(fingerprint, ignoreCase = true) ||
                            fingerprint.startsWith(audioPackSha, ignoreCase = true)
                    packedBytes != null -> packedBytes == audioPackBytes
                    else -> false
                }
                val built = field("Pack built")
                if (describesThisPack && built != null) stamp = built
            }
            stamp
        }
        buildConfigField("String", "AUDIO_PACK_SHA", "\"$audioPackSha\"")
        buildConfigField("long", "AUDIO_PACK_BYTES", "${audioPackBytes}L")
        buildConfigField("String", "AUDIO_PACK_BUILT", "\"$audioPackBuilt\"")

        // Patch 421: the commit this build came from, short. GITHUB_SHA is the commit the workflow checked out and built, so
        // the value names the thing it describes; a build made by hand has no commit to name and says "unknown" rather than
        // copying a hash that might belong to a different build.
        val gitCommit = (System.getenv("GITHUB_SHA") ?: "").trim().take(7).ifEmpty { "unknown" }
        buildConfigField("String", "GIT_COMMIT", "\"$gitCommit\"")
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
            isMinifyEnabled = true
            // Patch 403: shrinking and obfuscation are on, always, for a release build. They were off for a long time and
            // for good reasons, and each of those reasons has since been fixed rather than avoided:
            // - The first signed release came out well under 80 MB because the resource shrinker removed the audio pack,
            //   which was only ever found by name at run time. Patch 375 names R.raw.audio_pack in code, so the shrinker can
            //   see it; res/raw/keep.xml stays as the second line of defence.
            // - Tapping Resume on a saved match then crashed with LinkedTreeMap cannot be cast to Player: R8 renamed
            //   kotlin.Pair, which stripped the type arguments off MatchState.currentBatsmen, so Gson read two maps instead of
            //   two players. Patch 400 keeps Pair's name, and the mapping file from the build that carries it is the proof.
            // - Gson reads the persistence classes by field name, so proguard-rules.pro keeps logic and persistence exactly as
            //   compiled.
            // The mapping file is kept by the release workflow on every run, so an obfuscated crash trace can always be read
            // back. What shrinking costs is a build that has to be tested as a release build, which is the point: the shipping
            // configuration should be the one that gets tested.
            // Patch 409: resource shrinking is OFF again, which is exactly what patch 313 set on 12 December and what patch
            // 403 turned back on this morning.
            //
            // 313 fixed this same fault the same day it appeared: the first signed release APK came out well under 80 MB with
            // no audio pack in it, so the crowd fell back to the synthesised bed and the commentary to streaming, which is the
            // "older sounds" he kept reporting. 375 then named R.raw.audio_pack in code so the shrinker could see the resource,
            // but that has never been proven in a signed build with shrinking on: the only such build was this morning's, and
            // nobody listened to its audio before this fault came back.
            //
            // Code shrinking and obfuscation stay ON, so the mapping file is still produced and Play still gets a shrunk build;
            // what goes is the resource pass, a few MB on a game that already ships an 80 MB pack. That is the configuration
            // that shipped on 12 and 13 December and that worked.
            isShrinkResources = false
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
