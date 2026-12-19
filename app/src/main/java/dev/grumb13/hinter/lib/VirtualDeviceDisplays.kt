package dev.grumb13.hinter.lib

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.DisplayCutout
import android.view.Surface
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Anti-sleep (the moon) on phones that keep every bubble display in the phone
 * screen's power group, so the bubble sleeps with the screen.
 *
 * With the aconfig flag separate_timeouts on (Samsung One UI on Android 17, the
 * emulator) LogicalDisplayMapper.assignDisplayGroupIdLocked returns the
 * content-mode group (0) before it looks at VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP.
 * Displays of a VirtualDevice are the exception: they get a device display
 * group of their own. So there the moon's display is created through a
 * VirtualDevice (lock state ALWAYS_UNLOCKED).
 *
 * Verified 18/12-26: S25 Ultra (RTL, Android 17) and the emulator with a PIN:
 * own group, still awake after the power button while group 0 dozes, the app
 * stays resumed under the lock screen.
 *
 * Needs a CompanionDeviceManager association of the shell with the
 * APP_STREAMING profile: created once (`cmd companiondevice associate`), then
 * reused; Android keeps it. Runs in the shell process.
 */
@SuppressLint("PrivateApi") // hidden APIs are this file's purpose; every call is caught
object VirtualDeviceDisplays {
    private const val TAG = "VirtualDeviceDisplays"
    private const val SHELL = "com.android.shell"
    const val PROFILE = "android.app.role.COMPANION_DEVICE_APP_STREAMING"

    /** A locally administered MAC address ("HNT"): no real device has it. */
    private const val MAC = "02:00:00:48:4e:54"

    /** VirtualDeviceParams.LOCK_STATE_ALWAYS_UNLOCKED. */
    private const val LOCK_STATE_ALWAYS_UNLOCKED = 1

    /** Flags a VirtualDevice display does not take from the normal list (its device sets group and lock). */
    private const val FLAG_OWN_DISPLAY_GROUP = 2048
    private const val FLAG_ALWAYS_UNLOCKED = 4096

    /** displayId -> its VirtualDevice, closed after the display is released. */
    private val devices = ConcurrentHashMap<Int, Any>()

    fun isDeviceDisplay(displayId: Int): Boolean = devices.containsKey(displayId)

    /** The id of the shell's APP_STREAMING association in `cmd companiondevice list` output, or null. */
    fun parseAssociationId(listOutput: String, pkg: String = SHELL, profile: String = PROFILE): Int? =
        listOutput.lineSequence()
            .filter { it.contains("mPackageName='$pkg'") && it.contains("mDeviceProfile='$profile'") }
            .filterNot { it.contains("mRevoked=true") }
            .mapNotNull { Regex("mId=(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }
            .lastOrNull()

    /** The flags a VirtualDevice display is created with: the normal ones without group and lock. */
    fun deviceFlags(flags: Int): Int = flags and (FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED).inv()

    /** The display group Android gave [displayId], or null when unreadable. */
    fun groupOf(displayId: Int): Int? = try {
        val dmg = Class.forName("android.hardware.display.DisplayManagerGlobal")
        val inst = dmg.getMethod("getInstance").invoke(null)
        val info = dmg.getMethod("getDisplayInfo", Int::class.javaPrimitiveType).invoke(inst, displayId)
        info?.javaClass?.getField("displayGroupId")?.getInt(info)
    } catch (_: Throwable) {
        null
    }

    /**
     * Whether this phone puts bubble displays in the phone screen's group: a
     * display of ours (not a device one) is in group 0, or - with none to
     * look at - Android's separate_timeouts flag is on.
     */
    fun sharesPhoneGroup(
        ourDisplays: Collection<Int>,
        group: (Int) -> Int? = ::groupOf,
        separateTimeouts: () -> String = {
            run(
                "/system/bin/device_config", "get", "lse_desktop_experience",
                "com.android.server.display.feature.flags.separate_timeouts"
            )
        }
    ): Pair<Boolean, String> {
        // 1.7.0: every plain display counts, not only the first one that answers.
        val seen = ourDisplays.filterNot { isDeviceDisplay(it) }.mapNotNull { id -> group(id)?.let { id to it } }
        seen.firstOrNull { it.second == 0 }?.let { (id, _) -> return true to "display $id is in group 0" }
        seen.firstOrNull()?.let { (id, g) -> return false to "display $id is in group $g" }
        val flag = separateTimeouts().trim()
        return when (flag) {
            "true", "false" -> (flag == "true") to "no display to look at; separate_timeouts=$flag"
            else -> false to "no display to look at; separate_timeouts unreadable (${flag.lineSequence().firstOrNull().orEmpty().take(80)})"
        }
    }

    /** OWN_FOCUS and TRUSTED: the parts of a display a stricter VirtualDevice may refuse. */
    private const val FLAG_TRUSTED = 1024
    private const val FLAG_OWN_FOCUS = 16384

    /**
     * 1.7.0: the flags the VirtualDevice path tries, in order: the usual ones, then
     * without TRUSTED and OWN_FOCUS (a phone that refuses those would otherwise fall
     * back to a plain display, which Samsung puts in the phone's own group).
     */
    fun deviceFlagTries(flags: Int): List<Int> =
        listOf(deviceFlags(flags), deviceFlags(flags) and (FLAG_TRUSTED or FLAG_OWN_FOCUS).inv()).distinct()

    /** Creates a display through a VirtualDevice; throws with the reason when it cannot. */
    @SuppressLint("WrongConstant", "NewApi")
    fun create(
        name: String, width: Int, height: Int, dpi: Int, surface: Surface, flags: Int, cutout: DisplayCutout?
    ): Pair<VirtualDisplay, String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            throw UnsupportedOperationException("VirtualDevice displays need Android 14+")
        }
        val assoc = association()
        val vdm = manager()
        val device = try {
            newDevice(vdm, assoc)
        } catch (t: Throwable) {
            // The association may have been revoked meanwhile: look it up again next time.
            cachedAssociation = null
            throw unwrap(t)
        }
        try {
            val b = VirtualDisplayConfig.Builder(name, width, height, dpi)
                .setFlags(deviceFlags(flags))
                .setSurface(surface)
            var cut = "no cutout"
            if (cutout != null) {
                cut = try {
                    b.javaClass.getMethod("setDisplayCutout", DisplayCutout::class.java).invoke(b, cutout)
                    "cutout requested"
                } catch (e: Throwable) {
                    "cutout not set (${e.javaClass.simpleName})"
                }
            }
            val create = device.javaClass.methods.first {
                it.name == "createVirtualDisplay" && it.parameterTypes.size == 3 &&
                    it.parameterTypes[0] == VirtualDisplayConfig::class.java
            }
            val vd = create.invoke(device, b.build(), null, null) as? VirtualDisplay
                ?: throw IllegalStateException("VirtualDevice returned no display")
            val id = vd.display.displayId
            devices[id] = device
            return vd to "VIRTUAL_DEVICE association=$assoc group=${groupOf(id) ?: "?"} $cut"
        } catch (t: Throwable) {
            closeQuietly(device)
            throw unwrap(t)
        }
    }

    /** Closes the VirtualDevice of [displayId]; call after the display itself was released. */
    fun closeFor(displayId: Int) {
        devices.remove(displayId)?.let { closeQuietly(it) }
    }

    fun closeAll() {
        devices.keys.toList().forEach { closeFor(it) }
    }

    // 1.7.0: looked up once per helper process (each lookup is a `cmd companiondevice`
    // process with up to 10 s, and it ran for every anti-sleep display); dropped on failure.
    @Volatile
    private var cachedAssociation: Int? = null

    /** The shell's APP_STREAMING association: the existing one, else a new one. */
    private fun association(): Int {
        cachedAssociation?.let { return it }
        return findOrMakeAssociation().also { cachedAssociation = it }
    }

    private fun findOrMakeAssociation(): Int {
        parseAssociationId(run("/system/bin/cmd", "companiondevice", "list", "0"))?.let { return it }
        // Android 17 takes the MAC address and profile as positional arguments; the
        // help text also lists --mac-address/--profile, so that form is tried second.
        val tries = listOf(
            arrayOf("/system/bin/cmd", "companiondevice", "associate", "0", SHELL, MAC, PROFILE),
            arrayOf("/system/bin/cmd", "companiondevice", "associate", "0", SHELL, "--mac-address", MAC, "--profile", PROFILE),
        )
        val errors = ArrayList<String>()
        for (argv in tries) {
            val out = run(*argv)
            parseAssociationId(run("/system/bin/cmd", "companiondevice", "list", "0"))?.let {
                Log.i(TAG, "created the shell's $PROFILE association $it")
                return it
            }
            errors += out.lineSequence().firstOrNull { it.contains("Exception") }?.take(160) ?: out.take(160)
        }
        throw IllegalStateException("no companion association: ${errors.joinToString(" / ")}")
    }

    private fun manager(): Any {
        val sm = Class.forName("android.os.ServiceManager")
        val binder = sm.getMethod("getService", String::class.java).invoke(null, "virtualdevice") as? IBinder
            ?: throw IllegalStateException("no virtualdevice service")
        val svc = Class.forName("android.companion.virtual.IVirtualDeviceManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val vdmClass = Class.forName("android.companion.virtual.VirtualDeviceManager")
        val ctor = vdmClass.declaredConstructors.first { it.parameterTypes.size == 2 }
        ctor.isAccessible = true
        val ctx: Context = FakeContext.get()
        return ctor.newInstance(svc, ctx)
    }

    private fun newDevice(vdm: Any, association: Int): Any {
        val pb = Class.forName("android.companion.virtual.VirtualDeviceParams\$Builder")
        val builder = pb.getConstructor().newInstance()
        pb.getMethod("setLockState", Int::class.javaPrimitiveType).invoke(builder, LOCK_STATE_ALWAYS_UNLOCKED)
        try {
            pb.getMethod("setName", String::class.java).invoke(builder, "Hinter")
        } catch (_: NoSuchMethodException) {
        }
        val params = pb.getMethod("build").invoke(builder)
        val paramsClass = Class.forName("android.companion.virtual.VirtualDeviceParams")
        return vdm.javaClass.getMethod("createVirtualDevice", Int::class.javaPrimitiveType, paramsClass)
            .invoke(vdm, association, params)
            ?: throw IllegalStateException("VirtualDeviceManager returned no device")
    }

    private fun closeQuietly(device: Any) {
        try {
            device.javaClass.getMethod("close").invoke(device)
        } catch (e: Throwable) {
            Log.w(TAG, "closing a VirtualDevice failed: ${unwrap(e).message}")
        }
    }

    private fun unwrap(t: Throwable): Throwable = (t as? InvocationTargetException)?.targetException ?: t

    /** Runs a fixed command of this file with a time limit; stdout and stderr together. */
    private fun run(vararg argv: String): String = try {
        val p = ProcessBuilder(*argv).redirectErrorStream(true).start()
        p.outputStream.close()
        val out = StringBuilder()
        val reader = Thread {
            try {
                p.inputStream.bufferedReader().forEachLine { out.append(it).append('\n') }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }
        if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly()
        reader.join(1000)
        synchronized(out) { out.toString() }
    } catch (e: Exception) {
        "Error: ${e.message}"
    }
}
