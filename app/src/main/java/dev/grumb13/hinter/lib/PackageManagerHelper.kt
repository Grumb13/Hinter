package dev.grumb13.hinter.lib

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import dev.grumb13.hinter.model.AppItem

/**
 * @author legendsayantan
 */
class PackageManagerHelper {
    companion object {
        @SuppressLint("PrivateApi")
        fun grantPermissions(
            pkgName: String,
            perms: List<String>,
            packageManager: PackageManager
        ): String {
            val log = StringBuilder()
            val runtimePerms = ArrayList<String>()

            // Handle special/appops permissions independently so a runtime-permission binder failure
            // (e.g. API 30+ IPermissionManager changes) never blocks SYSTEM_ALERT_WINDOW.
            for (perm in perms) {
                when (perm) {
                    Manifest.permission.SYSTEM_ALERT_WINDOW ->
                        log.append(grantViaAppOps(packageManager, pkgName, perm))
                    else ->
                        runtimePerms.add(perm)
                }
            }

            if (runtimePerms.isEmpty()) {
                log.append("Success")
                return log.toString()
            }

            try {
                // 1) Resolve IPermissionManager on API 30+, falling back to IPackageManager on API 29.
                val smClass = Class.forName("android.os.ServiceManager")
                val getService = smClass.getMethod("getService", String::class.java)

                val (serviceObj, serviceLabel) = resolveRuntimePermissionService(getService, log)
                    ?: throw RuntimeException("Neither IPermissionManager nor IPackageManager found")

                // 2) Find grantRuntimePermission method on the resolved service.
                val allMethods = serviceObj.javaClass.methods.filter { it.name == "grantRuntimePermission" }
                if (allMethods.isEmpty()) {
                    throw RuntimeException("No grantRuntimePermission methods found on $serviceLabel")
                }
                val grant = allMethods.first { m ->
                    val p = m.parameterTypes
                    p.size >= 3 && p[0] == String::class.java && p[1] == String::class.java
                }.apply { isAccessible = true }
                log.append("Using $serviceLabel signature: ${grant.parameterTypes.joinToString { it.simpleName }}\n")

                // 3) Prepare userId/UserHandle
                val userHandleClz = Class.forName("android.os.UserHandle")
                val myUserId = userHandleClz.getMethod("myUserId").invoke(null) as Int
                val userHandle = try {
                    userHandleClz.getMethod("of", Int::class.javaPrimitiveType)
                        .invoke(null, myUserId)
                        .also { log.append("Created UserHandle via of($myUserId)\n") }
                } catch (e: NoSuchMethodException) {
                    userHandleClz.getMethod("getUserHandleForUid", Int::class.javaPrimitiveType)
                        .invoke(null, android.os.Process.myUid())
                        .also { log.append("Created UserHandle via getUserHandleForUid\n") }
                }

                // 4) Invoke for each runtime permission
                val params = grant.parameterTypes
                for (perm in runtimePerms) {
                    try {
                        val args: Array<Any> = when {
                            // (String pkg, String perm, int userId) — API 29-33
                            params.size == 3 && params[2] == Int::class.javaPrimitiveType ->
                                arrayOf(pkgName, perm, myUserId)

                            // (String pkg, String perm, UserHandle)
                            params.size == 3 && params[2] == userHandleClz ->
                                arrayOf(pkgName, perm, userHandle)

                            // (String pkg, String perm, String persistentDeviceId, int userId) — API 35+
                            params.size == 4 &&
                                params[2] == String::class.java &&
                                params[3] == Int::class.javaPrimitiveType ->
                                arrayOf(pkgName, perm, PERSISTENT_DEVICE_ID_DEFAULT, myUserId)

                            // (String pkg, String perm, int deviceId, int userId) — API 34 IPermissionManager
                            params.size == 4 &&
                                params[2] == Int::class.javaPrimitiveType &&
                                params[3] == Int::class.javaPrimitiveType ->
                                if (serviceLabel == "IPermissionManager") {
                                    arrayOf(pkgName, perm, 0, myUserId)
                                } else {
                                    arrayOf(pkgName, perm, myUserId, 0x1)
                                }

                            // (String pkg, String perm, UserHandle, boolean)
                            params.size == 4 &&
                                params[2] == userHandleClz &&
                                params[3] == Boolean::class.javaPrimitiveType ->
                                arrayOf(pkgName, perm, userHandle, true)

                            else ->
                                throw IllegalStateException("Unexpected signature: ${grant.parameterTypes.contentToString()}")
                        }
                        grant.invoke(serviceObj, *args)
                        log.append("Granted $perm to $pkgName\n")
                    } catch (inner: Exception) {
                        log.append("Error granting $perm: ${inner.stackTraceToString()}\n")
                    }
                }

                log.append("Success")
            } catch (e: Exception) {
                log.append("Runtime permission error: ${e.stackTraceToString()}")
            }
            return log.toString()
        }

        private const val PERSISTENT_DEVICE_ID_DEFAULT = "default:0"

        @SuppressLint("PrivateApi")
        private fun resolveRuntimePermissionService(
            getService: java.lang.reflect.Method,
            log: StringBuilder
        ): Pair<Any, String>? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    val permBinder = getService.invoke(null, "permissionmgr") as? IBinder
                    if (permBinder != null) {
                        val stub = Class.forName("android.permission.IPermissionManager\$Stub")
                        val asInterface = stub.getMethod("asInterface", IBinder::class.java)
                        val svc = asInterface.invoke(null, permBinder)
                        if (svc != null) {
                            log.append("Obtained IPermissionManager interface\n")
                            return svc to "IPermissionManager"
                        }
                    }
                } catch (e: Exception) {
                    log.append("IPermissionManager lookup failed (${e.javaClass.simpleName}: ${e.message}); falling back to IPackageManager\n")
                }
            }
            return try {
                val binder = getService.invoke(null, "package") as? IBinder ?: return null
                val stub = Class.forName("android.content.pm.IPackageManager\$Stub")
                val asInterface = stub.getMethod("asInterface", IBinder::class.java)
                val ipm = asInterface.invoke(null, binder) ?: return null
                log.append("Obtained IPackageManager interface\n")
                ipm to "IPackageManager"
            } catch (e: Exception) {
                log.append("IPackageManager lookup failed (${e.javaClass.simpleName}: ${e.message})\n")
                null
            }
        }

        @SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi")
        fun grantViaAppOps(packageManager: PackageManager, pkgName: String, perm: String): String {
            val log = StringBuilder()
            try {
                log.append("Handling $perm via AppOpsManager service\n")

                val aoClz = Class.forName("android.app.AppOpsManager")
                val getAos = aoClz.getDeclaredMethod("getService").apply { isAccessible = true }
                val aos = getAos.invoke(null)!!

                val permToOp = aoClz.getDeclaredMethod("permissionToOpCode", String::class.java)
                val opCode = permToOp.invoke(null, perm) as Int
                log.append("-> OP code for $perm: $opCode\n")

                val modeField = aoClz.getDeclaredField("MODE_ALLOWED").apply { isAccessible = true }
                val modeAllowed = modeField.getInt(null)

                val setMode = aos.javaClass.getDeclaredMethod(
                    "setMode",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    String::class.java,
                    Int::class.javaPrimitiveType
                ).apply { isAccessible = true }
                log.append("-> setMode signature ok\n")

                val uid = packageManager.getPackageInfo(pkgName, 0).applicationInfo?.uid
                if (uid == null) {
                    log.append("Error: applicationInfo/uid missing for $pkgName\n")
                    return log.toString()
                }

                setMode.invoke(aos, opCode, uid, pkgName, modeAllowed)
                log.append("✔️ Allowed $perm\n")
            } catch (e: Exception) {
                log.append("Error: ${e.stackTraceToString()}\n")
            }
            return log.toString()
        }

        fun getLaunchableApps(pm: PackageManager): List<AppItem> {
            val intent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolveInfoList = pm.queryIntentActivities(intent, 0)
            return resolveInfoList.map { info ->
                val label = info.loadLabel(pm).toString()
                val pkgName = info.activityInfo.packageName
                val icon = info.activityInfo.loadIcon(pm)
                AppItem(
                    image = icon,
                    appName = label,
                    packageName = pkgName
                )
            }
        }
    }
}