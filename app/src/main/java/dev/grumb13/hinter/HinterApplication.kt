package dev.grumb13.hinter

import android.app.Application
import dev.grumb13.hinter.lib.CrashLog
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Runs once per app process, whatever started it: the launcher, the Quick Settings
 * tile, or Android restarting the bubble service. Until 1.6.1 the hidden-API
 * exemption was set only by MainActivity, so a process started by the tile or a
 * service restart ran without it. Both calls are idempotent and cheap.
 */
class HinterApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        HiddenApiBypass.addHiddenApiExemptions("")
    }
}
