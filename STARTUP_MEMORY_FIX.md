# Opening the game on 32-bit, low-memory phones (patch 162)

**The problem.** On a Samsung Galaxy M02s (Android 12, 32-bit) the game opened, did nothing, and returned to the home screen after two or three seconds. The cause (found by reading the startup path; no crash log was available) was the 80 MB audio pack: `AudioPack.ensureLoaded` read the whole encrypted resource into memory, decrypted it into a second 80 MB array and copied it into a third (about 240 MB at the peak, 80 MB kept for the whole run). `SoundEngine.warmUp` asks for every sound at once at startup, so the first request did all of that. On a phone whose heap limit is lower the game ran out of memory (an `OutOfMemoryError`, which the old `catch (e: Exception)` did not catch), and the process died.

**The fix.**

* `audio/AudioPack.kt` no longer holds the pack. A clip is read **in place, straight out of the APK**, and only its own few 16-byte blocks are decrypted (AES-CBC lets a block be decrypted from the ciphertext block before it). This needs the resource stored uncompressed: `app/build.gradle.kts` now has `androidResources { noCompress += "bin" }` (it is encrypted, so it did not compress anyway; the APK does not grow). Memory used: one clip at a time.
* If the resource cannot be opened in place, the pack is decrypted **once, as a stream,** into `files/audio/pack_<install time>.dec` and clips are read from that file; still nothing big in memory.
* Any failure, including running out of memory, is now "this clip is not bundled" (a synthesized sound or a download, as before), never a crash.
* `android:largeHeap="true"` in the manifest gives the whole app more headroom on small phones.

**A crash report you can share.** `persistence/CrashGuard.kt` already noted that a crash had happened; it now also saves a readable report (the device, Android version, processor type, the app's memory limits, and the error with its stack trace) in `last_crash.txt`. **Settings > Problem report** (shown only when there is one) has **Share crash report** and **Delete crash report**. If a phone still has a problem, ask for that report.

**Not verified.** None of this could be run on a 32-bit phone here; the cause is the most likely one from the code, not proven. Everything else the game does at startup is small.
