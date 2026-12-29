package com.genprojector.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * 100% boot-safe HOME redirector for projectors where com.newlink.nlprovision (priority=29)
 * hijacks the HOME key and opens com.newlink.overseaslauncher.
 *
 * Instead of disabling system launchers (which risks boot hangs), this tiny service watches
 * ONLY com.newlink.overseaslauncher window transitions and immediately brings GenProjector
 * HomeActivity forward whenever "Open GenProjector on Boot / Default HOME" is enabled.
 */
class HomeRedirectService : AccessibilityService() {
    private var lastRedirectMs = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg != "com.newlink.overseaslauncher") return

        val prefs = getSharedPreferences(HomeActivity.PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(HomeActivity.PREF_AUTO_HOME, true)) return

        val now = System.currentTimeMillis()
        if (now - lastRedirectMs < 350L) return
        lastRedirectMs = now

        runCatching {
            val intent = Intent(this, HomeActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
            }
            startActivity(intent)
        }
    }

    override fun onInterrupt() {
        // Nothing to release.
    }
}
