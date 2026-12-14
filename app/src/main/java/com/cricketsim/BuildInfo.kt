package com.cricketsim

/**
 * Patch 421: which build this is, in one place.
 *
 * Everything that says the version reads these three values and nothing else: Settings, where he hears it; the About page;
 * and the problem report. They come from BuildConfig, which the build fills with the same version name and version code the
 * APK itself carries, so a screen cannot say one thing while the app is another. This afternoon's pack date came from a file
 * that described a different pack; that cannot happen here, because there is no second copy of this to go stale.
 */
object BuildInfo {

    val versionName: String = BuildConfig.VERSION_NAME
    val versionCode: Int = BuildConfig.VERSION_CODE
    val commit: String = BuildConfig.GIT_COMMIT

    /** The sentence he hears: one short sentence, so the numbers are never read out on their own. */
    fun sentence(): String =
        "This is version " + versionName + ", build " + versionCode + ", from commit " + commit + "."

    /** The same identity as a line for a written report. */
    fun line(): String = "Version " + versionName + " (build " + versionCode + "), commit " + commit
}
