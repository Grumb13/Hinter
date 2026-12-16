package dev.grumb13.hinter

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.util.Locale

/**
 * @author legendsayantan
 */
class Utils {
    companion object {

        fun isShizukuSetup(): Boolean = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }

        fun isShizukuAllowed(): Boolean = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }

        fun Context.miuiRequirements() {
            if ("xiaomi" == Build.MANUFACTURER.lowercase(Locale.ROOT)) {
                Toast.makeText(
                    this,
                    getString(R.string.miui_permissions_prompt),
                    Toast.LENGTH_SHORT
                ).show()
                try {
                    val intent = Intent("miui.intent.action.APP_PERM_EDITOR")
                    intent.setClassName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.permissions.PermissionsEditorActivity"
                    )
                    intent.putExtra("extra_pkgname", packageName)
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                } catch (_: SecurityException) {
                }
            }
        }
    }
}
