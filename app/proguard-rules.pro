# Add project specific ProGuard rules here.

# --- Persistence (see persistence/MatchSaveStore.kt) ---
# Gson reads these classes' fields by NAME via reflection to save and load
# a match. Minification renames classes and fields by default, which would
# make a saved match unreadable the moment the JSON's keys no longer match
# what Gson looks for on the next launch. Keep the whole logic and
# persistence packages exactly as compiled, names included.
-keep class com.cricketsim.logic.** { *; }
-keep class com.cricketsim.persistence.** { *; }
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keepattributes Signature
-keepattributes *Annotation*

# Gson ships its own consumer rules for TypeToken/generic handling; the
# above is the app-specific addition on top of that.

# --- kotlin.Pair, and why a saved match could not be resumed (patch 400) ---
# A shrunk release build crashed on Resume with "LinkedTreeMap cannot be cast to com.cricketsim.logic.Player", and the mapping
# file from that exact build says why. R8 renamed kotlin.Pair to F1.f, and the field MatchState.currentBatsmen, which is a
# Pair<Player, Player>, came out with the signature "LF1/f;" - the type arguments gone. Gson reads a field by its declared
# type: with no arguments it sees a raw Pair, reads the two slots as Object, and builds a LinkedTreeMap for each. The save
# loads happily with two maps where two players should be, and the first use of .first throws.
#
# Only this one field was affected, because R8 rewrites a signature only when it names a class it has renamed: every other
# generic in the saved tree is a List or a Map of our own logic classes, which are kept by name and never renamed.
#
# Keeping Pair's name means there is nothing to rewrite, so the arguments survive and Gson reads Players again. It keeps no
# code from being shrunk and renames nothing else. If it ever proves not to be enough, the next step is an explicit Gson
# adapter for Pair rather than a broader keep rule.
-keepnames class kotlin.Pair
