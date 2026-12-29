package com.genprojector.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 100% boot-safe startup receiver. Runs ONLY after Android finishes booting (BOOT_COMPLETED):
 *  - Never disables nlprovision or writes init hooks, so boot can never hang.
 *  - Optionally launches GenProjector HomeActivity so GenProjector greets the user automatically.
 *  - Optionally starts BtRelay's uid=2000 ShellCaptureMain daemon via localhost ADB (:5555).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != "android.intent.action.QUICKBOOT_POWERON") return

        val prefs = context.getSharedPreferences(HomeActivity.PREFS, Context.MODE_PRIVATE)
        val autoHome = prefs.getBoolean(HomeActivity.PREF_AUTO_HOME, true)
        val autoBtRelay = prefs.getBoolean(HomeActivity.PREF_BTRELAY_AUTOSTART, true)

        if (autoHome) {
            runCatching {
                val home = Intent(context, HomeActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                context.startActivity(home)
            }
        }

        if (autoBtRelay) {
            val pending = goAsync()
            Thread({
                try {
                    // Wait briefly for adbd (:5555) and Wi-Fi to settle after boot.
                    for (attempt in 1..10) {
                        val res = LocalAdb.ensureBtRelayRunning()
                        if (res.ok) break
                        Thread.sleep(2500L)
                    }
                } catch (_: Exception) {
                } finally {
                    pending.finish()
                }
            }, "GenProjBootBtRelay").start()
        }
    }
}
