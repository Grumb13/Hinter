package dev.grumb13.hinter

import android.app.Application
import android.util.Log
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
        tryHiddenApiSetup({ HiddenApiBypass.addHiddenApiExemptions("") }) { reason ->
            Log.w("HinterApplication", "Hidden API setup unavailable: $reason")
        }
    }
}

/** A refused exemption or incompatible library must not prevent the status UI from opening. */
internal fun tryHiddenApiSetup(setup: () -> Boolean, warn: (String) -> Unit) {
    val accepted = try {
        setup()
    } catch (e: Exception) {
        return warn(e.javaClass.simpleName)
    } catch (e: LinkageError) {
        return warn(e.javaClass.simpleName)
    }
    if (!accepted) warn("refused")
}
