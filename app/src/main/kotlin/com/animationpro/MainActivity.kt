package com.animationpro

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** The mini UI: status, URL, token, start/stop. Everything else is done by agents over MCP. */
class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var urlView: TextView
    private lateinit var publicView: TextView
    private lateinit var tokenView: TextView
    private lateinit var toggleButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(28), dp(20), dp(20))
        root.setBackgroundColor(0xFF121216.toInt())

        val title = TextView(this)
        title.text = "Animation Pro MCP"
        title.textSize = 22f
        title.setTextColor(0xFFE4E4E7.toInt())
        root.addView(title)

        statusView = TextView(this)
        statusView.textSize = 15f
        statusView.setPadding(0, dp(10), 0, dp(10))
        root.addView(statusView)

        urlView = TextView(this)
        urlView.textSize = 14f
        urlView.setTextColor(0xFF93C5FD.toInt())
        urlView.setPadding(0, dp(4), 0, dp(4))
        root.addView(urlView)

        publicView = TextView(this)
        publicView.textSize = 14f
        publicView.setTextColor(0xFF86EFAC.toInt())
        publicView.setPadding(0, dp(8), 0, dp(4))
        root.addView(publicView)

        tokenView = TextView(this)
        tokenView.textSize = 13f
        tokenView.setTextColor(0xFFA1A1AA.toInt())
        tokenView.setPadding(0, dp(4), 0, dp(14))
        root.addView(tokenView)

        val row1 = LinearLayout(this)
        row1.orientation = LinearLayout.HORIZONTAL
        row1.addView(button("Copy URL") {
            copy("MCP URL", "http://127.0.0.1:${Prefs.port(this)}/mcp")
        })
        row1.addView(button("Copy public URL") {
            copy("Public URL", Prefs.publicUrl(this))
        })
        row1.addView(button("Copy token") {
            copy("MCP token", Prefs.token(this))
        })
        root.addView(row1)

        val row2 = LinearLayout(this)
        row2.orientation = LinearLayout.HORIZONTAL
        toggleButton = button("Stop") {
            if (McpService.running) McpService.stop(this) else McpService.start(this)
            root.postDelayed({ refresh() }, 500)
        }
        row2.addView(toggleButton)
        row2.addView(button("Rotate token") {
            Prefs.rotateToken(this)
            copy("MCP token", Prefs.token(this))
            refresh()
        })
        root.addView(row2)

        val hint = TextView(this)
        hint.text = "Give the public URL to Gemini (Settings → Connected Apps → Add a custom app). " +
            "It works while this app runs — no Termux, no tunnel command. " +
            "The consent page asks for the Bearer token once."
        hint.textSize = 12f
        hint.setTextColor(0xFF71717A.toInt())
        hint.setPadding(0, dp(16), 0, 0)
        root.addView(hint)

        setContentView(root)
        McpService.start(this)
        root.postDelayed({ refresh() }, 600)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val running = McpService.running
        statusView.text = if (running) "● Server running on 127.0.0.1:${Prefs.port(this)}" else "○ Server stopped"
        statusView.setTextColor(if (running) 0xFF4ADE80.toInt() else 0xFFFBBF24.toInt())
        urlView.text = "http://127.0.0.1:${Prefs.port(this)}/mcp"
        publicView.text = "Public: ${Prefs.publicUrl(this)}" +
            if (McpService.relayConnected) "  (relay connected)" else "  (connecting…)"
        tokenView.text = "Bearer token: ${Prefs.token(this)}"
        toggleButton.text = if (running) "Stop" else "Start"
    }

    private fun button(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setOnClickListener { onClick() }
        b.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(8) }
        return b
    }

    private fun copy(label: String, text: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        android.widget.Toast.makeText(this, "$label copied", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
