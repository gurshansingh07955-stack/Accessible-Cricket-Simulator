package com.cricketsim.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.BuildConfig
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.Customisation
import com.cricketsim.logic.SafeFiles
import com.cricketsim.persistence.DataBundle
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.TextButton
import com.cricketsim.ui.accessibility.RegisterScreenActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Patch 309: Settings > Your data. Save a copy of everything the game keeps on this phone, or put a copy back.
 *
 * WHY IT IS A SCREEN OF ITS OWN. A career, a tournament in progress, the trophies and the statistics all live in the app's own
 * storage, and uninstalling the app takes every one of them. This is the way out of that: one file the player can keep, and the
 * same file put back.
 *
 * HOW IT IS OPERATED. Nothing here is a dialog. Every step is a page with a Back button first and real buttons, so a screen reader
 * can finish the whole flow, and each step is also spoken through GameServices.announceSpoken as it happens ("Saving your data",
 * then "Saved cricket-sim-data-2026-12-12.json, with 3 careers, ..."). The file is chosen with Android's own file picker (the Storage
 * Access Framework), so the game needs no storage permission and the player can put the copy in Drive, in Downloads or on a card.
 *
 * THE IMPORT CANNOT HAPPEN BY ACCIDENT. Reading a copy shows what is in it first, on its own page, and only then does the player get a
 * button that replaces what is on the phone. Nothing is deleted even then: the data it replaced is kept beside it (see SafeFiles and
 * DataBundle.restore).
 */
@Composable
fun YourDataScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()

    var step by remember { mutableStateOf<Step>(Step.Menu) }
    // Bumped after an import, so the list of files kept aside is read again.
    var revision by remember { mutableStateOf(0) }

    fun say(text: String) {
        services?.announceSpoken(text)
    }

    // Writing the copy: the player chooses where in Android's own file picker, then the file is written.
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) {
            step = Step.Menu
            say("No file was chosen. Nothing was saved.")
        } else {
            step = Step.Working("Saving your data.")
            say("Saving your data.")
            scope.launch {
                val outcome = withContext(Dispatchers.IO) { writeCopy(context, uri) }
                step = if (outcome.ok) Step.Saved(outcome.message) else Step.Refused(outcome.message)
                say(outcome.message)
            }
        }
    }

    // Reading a copy: chosen with the same picker, then read and checked before anything is replaced.
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            step = Step.Menu
            say("No file was chosen. Nothing was changed.")
        } else {
            step = Step.Working("Reading the copy.")
            say("Reading the copy.")
            scope.launch {
                val read = withContext(Dispatchers.IO) { readCopy(context, uri) }
                if (read.parsed != null) {
                    step = Step.Preview(read.parsed, read.lines)
                    say("This copy holds: " + read.lines.joinToString(", ") + ". Nothing has been changed yet.")
                } else {
                    step = Step.Refused(read.message)
                    say(read.message)
                }
            }
        }
    }

    fun startExport() {
        exportLauncher.launch(DataBundle.suggestedName())
    }

    fun startImport() {
        importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
    }

    // TalkBack actions, so the two things this screen does are one gesture away from anywhere on the page (patch 171's pattern).
    RegisterScreenActions(
        listOf(
            QuickAction("Save a copy of your data") { if (step is Step.Menu) startExport() },
            QuickAction("Restore a copy of your data") { if (step is Step.Menu) startImport() }
        )
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        val back: () -> Unit = { if (step is Step.Preview) step = Step.Menu else onBack() }
        // Patch 431: Back is a text button, the same rule as Settings, Match info and the match screen. It stays first and full
        // width. Save a copy of your data is left as the one filled button on this screen, because it is what the screen is for.
        TextButton(onClick = back, modifier = Modifier.fillMaxWidth()) { Text(if (step is Step.Preview) "Cancel" else "Back") }
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            text = "Your data",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s12))

        when (val current = step) {
            is Step.Menu -> {
                Text(
                    "Everything the game keeps on this phone can be saved into one file, and put back later: your careers, a match in progress, " +
                        "the tournaments and series you have started, your trophies, your custom formats, your own grounds, today's challenges, " +
                        "your statistics, and the teams and players you made. It is the way to move all of it to a new phone, and the way to get it " +
                        "back if you ever uninstall the game.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(Space.s16))
                Button(onClick = { startExport() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Save a copy of your data")
                }
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    "You choose where the file goes: Drive, Downloads, or anywhere else on the phone. The game needs no permission for it.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(Space.s24))
                OutlinedButton(onClick = { startImport() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Restore from a copy")
                }
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    "You will see what is in the copy before anything on this phone is changed.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(Space.s24))
                Text(
                    "Not in the copy: your settings, and the pictures (a career's profile photo and a team's logo). A restored career with no picture " +
                        "simply shows none.",
                    style = MaterialTheme.typography.bodySmall
                )
                val kept = remember(revision) { SafeFiles.keptAside(context.filesDir) }
                if (kept.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(Space.s24))
                    Text(
                        text = "Files kept aside",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() }
                    )
                    Spacer(modifier = Modifier.height(Space.s4))
                    Text(
                        "The game could not read these, so instead of writing over them it kept them. Nothing here has been deleted.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    kept.forEach { file ->
                        Spacer(modifier = Modifier.height(Space.s8))
                        Text(file.name, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            is Step.Working -> {
                Text(current.message, style = MaterialTheme.typography.bodyLarge)
            }

            is Step.Saved -> {
                Text("Saved", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                Spacer(modifier = Modifier.height(Space.s8))
                Text(current.message, style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s16))
                Button(onClick = { step = Step.Menu }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
            }

            is Step.Refused -> {
                Text("Nothing was changed", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                Spacer(modifier = Modifier.height(Space.s8))
                Text(current.message, style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s16))
                Button(onClick = { step = Step.Menu }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
            }

            is Step.Preview -> {
                Text(
                    "This copy holds",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() }
                )
                Spacer(modifier = Modifier.height(Space.s8))
                current.lines.forEach { line ->
                    Text("- $line", style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s4))
                }
                Spacer(modifier = Modifier.height(Space.s12))
                Text(
                    "Nothing on this phone has been changed yet. Restoring replaces what the game has now with what is in this copy. " +
                        "What is on the phone now is kept beside the new data, so a mistake can still be undone.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(Space.s16))
                Button(
                    onClick = {
                        step = Step.Working("Restoring your data.")
                        say("Restoring your data.")
                        scope.launch {
                            val restored = withContext(Dispatchers.IO) {
                                val result = DataBundle.restore(context.filesDir, current.parsed)
                                // The custom teams, players and grounds are read once at start-up, so they are read again now.
                                Customisation.init(context.filesDir)
                                result
                            }
                            val lines = ArrayList<String>()
                            lines.add(if (restored.written == 1) "1 file was put back" else "${restored.written} files were put back")
                            if (restored.failed.isNotEmpty()) lines.add("${restored.failed.size} could not be written")
                            if (restored.keptAside > 0) lines.add("${restored.keptAside} that the copy did not have were kept aside")
                            val message = lines.joinToString(", ") + "."
                            revision++
                            step = Step.Done(message)
                            say("Restored. $message Open a screen to see it.")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Replace what is on this phone with this copy")
                }
                Spacer(modifier = Modifier.height(Space.s8))
                OutlinedButton(onClick = { step = Step.Menu }, modifier = Modifier.fillMaxWidth()) {
                    Text("Cancel")
                }
            }

            is Step.Done -> {
                Text("Restored", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                Spacer(modifier = Modifier.height(Space.s8))
                Text(current.message, style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    "Every screen reads its data when it opens, so the game now shows what came from the copy. If a screen was already open, " +
                        "close the game and open it again.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(Space.s16))
                Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Done") }
            }
        }
    }
}

/** One page of the flow. Nothing is a dialog: each of these is a page with a Back button, so a screen reader can finish it. */
private sealed interface Step {
    object Menu : Step
    class Working(val message: String) : Step
    class Saved(val message: String) : Step
    class Refused(val message: String) : Step
    class Preview(val parsed: DataBundle.Parsed, val lines: List<String>) : Step
    class Done(val message: String) : Step
}

private class Outcome(val ok: Boolean, val message: String)

private class Read(val parsed: DataBundle.Parsed?, val lines: List<String>, val message: String)

/** Writes the whole copy to the place the player chose, and comes back with the sentence to say about it. */
private fun writeCopy(context: Context, uri: Uri): Outcome {
    val text = try {
        DataBundle.build(context.filesDir, BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")")
    } catch (e: Exception) {
        return Outcome(false, "The data could not be read: ${e.message ?: "the phone refused it"}. Nothing was saved, and nothing on this phone has changed.")
    }
    try {
        val stream = context.contentResolver.openOutputStream(uri)
            ?: return Outcome(false, "The file could not be created. Nothing was saved.")
        stream.use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
        }
    } catch (e: Exception) {
        return Outcome(false, "The file could not be written: ${e.message ?: "the phone refused it"}. Nothing was saved, and nothing on this phone has changed.")
    }
    val name = displayName(context, uri) ?: "the file you chose"
    val summary = try {
        DataBundle.summary(DataBundle.parse(text))
    } catch (e: Exception) {
        emptyList()
    }
    val what = if (summary.isEmpty()) "your data" else summary.joinToString(", ")
    return Outcome(true, "Saved $name, with $what. It is in the folder you chose.")
}

/** Reads a copy and says what is in it. Nothing is written here. */
private fun readCopy(context: Context, uri: Uri): Read {
    val text = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = input.readBytes()
            if (bytes.size > DataBundle.MAX_BYTES) return Read(null, emptyList(), "That file is too big to be a copy of the game's data.")
            String(bytes, Charsets.UTF_8)
        } ?: return Read(null, emptyList(), "That file could not be opened.")
    } catch (e: Exception) {
        return Read(null, emptyList(), "That file could not be read: ${e.message ?: "the phone refused it"}. Nothing on this phone has changed.")
    }
    val parsed = try {
        DataBundle.parse(text)
    } catch (e: DataBundle.BadCopy) {
        return Read(null, emptyList(), e.message ?: "That file is not a copy of the game's data. Nothing on this phone has changed.")
    } catch (e: Exception) {
        return Read(null, emptyList(), "That file is not a copy of the game's data. Nothing on this phone has changed.")
    }
    val lines = ArrayList<String>()
    val made = DataBundle.madeOn(parsed)
    if (made.isNotEmpty()) lines.add("made on $made")
    lines.addAll(DataBundle.summary(parsed))
    return Read(parsed, lines, "")
}

/** The name the file was saved under, for the sentence the player hears. Android gives no folder path, so only the name is read. */
private fun displayName(context: Context, uri: Uri): String? = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst() && cursor.columnCount > 0) cursor.getString(0) else null
    }
} catch (e: Exception) {
    null
}
