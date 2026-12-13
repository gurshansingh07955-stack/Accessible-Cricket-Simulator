package com.cricketsim

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * The window that opens BY ITSELF when the game crashes (patch 163), so the report can be copied or shared even when the game cannot be opened again.
 *
 * A crashing process cannot show anything, so this activity runs in its OWN process (android:process=":crash" in the manifest): CrashGuard starts it
 * from the crash handler, then ends the crashed process. It is built from plain Android views (no Compose, nothing from the game) so that whatever
 * broke the game cannot break this window: a heading, an explanation, four buttons FIRST (Copy report, Share report, Open the game again, Close) and the
 * report itself last, because it is long. The report is the same text Settings > Problem report offers (last_crash.txt).
 */
class CrashReportActivity : Activity() {

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = intent.getStringExtra(EXTRA_REPORT) ?: "No report was saved."
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        fun label(text: String, size: Float, bold: Boolean): TextView = TextView(this).apply {
            this.text = text
            textSize = size
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
        }
        val heading = label("The game closed unexpectedly", 22f, true)
        if (Build.VERSION.SDK_INT >= 28) heading.isAccessibilityHeading = true
        root.addView(heading)
        root.addView(label("Sorry about that. Please copy or share the report below, so that the problem can be found and fixed.", 16f, false))
        fun button(text: String, action: () -> Unit) {
            val b = Button(this).apply {
                this.text = text
                setOnClickListener { action() }
            }
            root.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        button("Copy report") { copyReport(report, root) }
        button("Share report") { shareReport(report) }
        button("Open the game again") { reopen() }
        button("Close") { closeWindow() }
        val body = label(report, 12f, false).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        root.addView(body)
        // Patch 379: from Android 16 this window draws behind the status and navigation bars too, and this is the one
        // screen where the buttons matter most, so it pads itself by the space those bars take.
        val scroll = ScrollView(this)
        scroll.addView(root)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(scroll)
    }

    private fun copyReport(report: String, anchor: LinearLayout) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Crash report", report))
        Toast.makeText(this, "Report copied", Toast.LENGTH_SHORT).show()
        anchor.announceForAccessibility("Report copied")
    }

    private fun shareReport(report: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Cricket game crash report")
            putExtra(Intent.EXTRA_TEXT, report)
        }
        startActivity(Intent.createChooser(send, "Share crash report"))
    }

    private fun reopen() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    private fun closeWindow() {
        finishAndRemoveTask()
    }

    /** This window's own process is not needed once it is closed. */
    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) Process.killProcess(Process.myPid())
    }

    companion object {
        const val EXTRA_REPORT = "report"
    }
}
