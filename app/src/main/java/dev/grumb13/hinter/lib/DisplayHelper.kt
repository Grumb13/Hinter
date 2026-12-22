package dev.grumb13.hinter.lib

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.os.Binder.clearCallingIdentity
import android.os.Binder.restoreCallingIdentity
import android.os.Build
import android.os.DeadObjectException
import android.os.IBinder
import android.os.IInterface
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.DisplayCutout
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import java.lang.reflect.Method


/**
 * @author legendsayantan
 */
class DisplayHelper {
    @SuppressLint("BlockedPrivateApi", "PrivateApi")
    companion object{

        private val displayLock = Any()
        // Written from several binder threads (create from the app's main thread,
        // release from its io thread, destroyAll on connect): guarded by displayLock
        // so display + surface lifecycle stays atomic.
        private val activeDisplays = java.util.concurrent.ConcurrentHashMap<Int, VirtualDisplay>()
        // Binder-unparceled Surfaces owned by this process per display; VirtualDisplay.setSurface()
        // and VirtualDisplay.release() do not call Surface.release() on the old Surface.
        private val activeSurfaces = java.util.concurrent.ConcurrentHashMap<Int, Surface>()

        /** How each display was created (VD_CUTOUT line), for the in-app log. */
        private val creationReports = java.util.concurrent.ConcurrentHashMap<Int, String>()

        fun creationReport(displayId: Int): String? = creationReports[displayId]

        /** The ids of the virtual (bubble) displays this process holds now. */
        fun activeDisplayIds(): Set<Int> = activeDisplays.keys.toSet()

        private fun releaseQuietly(surface: Surface?) {
            if (surface == null) return
            try {
                surface.release()
            } catch (_: Throwable) {
            }
        }

        private val cachedSetDisplayIdKey by lazy {
            try {
                KeyEvent::class.java.getDeclaredMethod("setDisplayId", Int::class.javaPrimitiveType)
                    .apply { isAccessible = true }
            } catch (e: Exception) {
                null
            }
        }

        @Volatile
        private var cachedInputManager: Any? = null

        @Volatile
        private var cachedInjectInputEvent: Method? = null

        private val inputManagerLock = Any()

        private fun isBinderAlive(service: Any): Boolean {
            val binder = (service as? IInterface)?.asBinder() ?: try {
                service.javaClass.getMethod("asBinder").invoke(service) as? IBinder
            } catch (_: Throwable) {
                null
            }
            return binder?.isBinderAlive == true
        }

        private fun clearInputManagerCache() {
            synchronized(inputManagerLock) {
                cachedInputManager = null
                cachedInjectInputEvent = null
            }
        }

        private fun getInputManager(): Pair<Any, Method>? {
            val existingIm = cachedInputManager
            val existingInject = cachedInjectInputEvent
            if (existingIm != null && existingInject != null && isBinderAlive(existingIm)) {
                return existingIm to existingInject
            }
            return synchronized(inputManagerLock) {
                val im2 = cachedInputManager
                val inject2 = cachedInjectInputEvent
                if (im2 != null && inject2 != null && isBinderAlive(im2)) {
                    return@synchronized im2 to inject2
                }
                try {
                    val smClass = Class.forName("android.os.ServiceManager")
                    val getService = smClass.getMethod("getService", String::class.java)
                    val inputBinder = getService.invoke(null, "input") as? IBinder ?: return@synchronized null
                    val stubClass = Class.forName("android.hardware.input.IInputManager\$Stub")
                    val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
                    val im = asInterface.invoke(null, inputBinder) ?: return@synchronized null
                    val inject = im.javaClass.getMethod(
                        "injectInputEvent",
                        InputEvent::class.java,
                        Int::class.javaPrimitiveType
                    )
                    cachedInputManager = im
                    cachedInjectInputEvent = inject
                    im to inject
                } catch (e: Exception) {
                    cachedInputManager = null
                    cachedInjectInputEvent = null
                    null
                }
            }
        }

        @SuppressLint("PrivateApi", "BlockedPrivateApi")
        fun injectKeyEventToDisplay(
            displayId: Int,
            action: Int,
            keyCode: Int,
            metaState: Int
        ) {
            // 1) Create KeyEvent
            val now = SystemClock.uptimeMillis()
            val event = KeyEvent(
                now, now,
                action, keyCode, /*repeat*/0,
                metaState, /*deviceId*/0,
                /*scancode*/0, /*flags*/0, InputDevice.SOURCE_TOUCHSCREEN
            )

            // 2) Reflectively set its displayId (hidden API)
            val setDisplay = cachedSetDisplayIdKey
                ?: throw NoSuchMethodException("KeyEvent.setDisplayId unavailable")
            setDisplay.invoke(event, displayId)

            // 3) Get live IInputManager and inject (mode 0 = ASYNC), retrying once on dead binder
            for (attempt in 0..1) {
                val (im, injectMethod) = getInputManager()
                    ?: throw IllegalStateException("IInputManager unavailable")
                try {
                    injectMethod.invoke(im, event, 0)
                    return
                } catch (e: java.lang.reflect.InvocationTargetException) {
                    if (e.targetException is DeadObjectException && attempt == 0) {
                        clearInputManagerCache()
                        continue
                    }
                    throw e
                }
            }
        }

        private val cachedSetDisplayIdMotion by lazy {
            try {
                MotionEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
            } catch (e: Exception) {
                null
            }
        }

        /**
         * Injects [event] into [displayId] and says what happened: "ok", "failed"
         * (Android refused or dropped it), or why it was not sent. Mode 0 (async)
         * only reports what Android refuses at once; [waitForResult] (mode 1,
         * INJECT_INPUT_EVENT_MODE_WAIT_FOR_RESULT) first waits until Android has
         * found the window the event goes to. Without setDisplayId the event is
         * NOT sent: it would land on the main screen instead of the bubble.
         */
        fun injectMotionEvent(
            event: MotionEvent,
            displayId: Int,
            waitForResult: Boolean = false
        ): String {
            try {
                val setDisplay = cachedSetDisplayIdMotion
                    ?: return "not sent: no MotionEvent.setDisplayId on this build"
                setDisplay.invoke(event, displayId)
                val mode = if (waitForResult) 1 else 0
                for (attempt in 0..1) {
                    val (im, inject) = getInputManager()
                        ?: return "not sent: no input manager"
                    try {
                        return when (val r = inject.invoke(im, event, mode)) {
                            true -> "ok"
                            false -> "failed"
                            else -> "unknown result: $r"
                        }
                    } catch (e: java.lang.reflect.InvocationTargetException) {
                        if (e.targetException is DeadObjectException && attempt == 0) {
                            clearInputManagerCache()
                            continue
                        }
                        throw e
                    }
                }
                return "not sent: input manager died"
            } catch (e: Exception) {
                val c = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
                return "error: ${c.javaClass.simpleName}: ${c.message}"
            } finally {
                event.recycle()
            }
        }

        @SuppressLint("WrongConstant")
        fun createVirtualDisplay(context: Context, requestedName: String, width: Int, height: Int, dpi: Int, surface: Surface): Int {
            android.util.Log.d("HinterDebug", "createVirtualDisplay called with name=$requestedName")
            // Lab 8 / v1.5.6: anti-sleep (ALWAYS_UNLOCKED) and non-game taskbar hiding
            // (#noDecors) travel as markers on the name (no AIDL change). The display keeps
            // the plain package name.
            val opts = AwakeDisplayName.parseOptions(requestedName)
            val name = opts.packageName
            val alwaysUnlocked = opts.alwaysUnlocked
            val hideSystemDecors = opts.hideSystemDecors
            val noCutout = opts.noCutout
            val token = clearCallingIdentity()
            var ownedSurface: Surface? = surface
            try {
                // Instantiate DisplayManager using FakeContext
                val fakeContext = FakeContext.get()
                val dmClass = android.hardware.display.DisplayManager::class.java
                val ctor = dmClass.getDeclaredConstructor(Context::class.java)
                ctor.isAccessible = true
                val dm = ctor.newInstance(fakeContext)

                val baseFallbacks = listOf(
                    // 0. Super Combo + OWN_FOCUS (16384, needs TRUSTED; scrcpy sets it on
                    //    Android 14+). Keeps 512 (VIRTUAL_DISPLAY_FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS):
                    //    removing 512 on Android 17 causes severe frame pacing hitches (1-2.7 s stalls
                    //    and 1-15 fps hidden drain in Unity games).
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or 8 or 512 or 1024 or 2048 or 16384,

                    // 1. The Super Combo: User's working flags + Scrcpy + OWN_DISPLAY_GROUP (2048)
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or 8 or 512 or 1024 or 2048,

                    // 2. User's exact working combo + 2048
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or 2048,

                    // 3. Scrcpy standard + 2048
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or 8 or 512 or 1024 or 2048,

                    // 4. Original Ultimate Combo (No 2048)
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or 8 or 512 or 1024,

                    // 5. User's exact working combo (Known Good)
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION,

                    // 6. Scrcpy standard
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or 8 or 512 or 1024,

                    // 7. Minimal Public with 2048
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or 2048,

                    // 8. Safe Public
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or 8,

                    // 9. Bare minimum Public
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC,

                    // 10. Presentation only
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or 8,

                    // 11. Auto Mirror Fallback
                    16
                )
                // Lab 8: with anti-sleep, combination 0 plus ALWAYS_UNLOCKED (4096)
                // first. Android refuses it without ADD_ALWAYS_UNLOCKED_DISPLAY
                // (SecurityException, DisplayManagerService.java:2222-2227) and
                // ignores it without an own display group (:2213-2218); then the
                // list goes on exactly as before. reqFlags in the creation report
                // shows which one was used.
                val flagFallbacks = AwakeDisplayName.fallbacks(baseFallbacks, alwaysUnlocked, hideSystemDecors)

                // A display has no camera cutout of its own, so an app that lays
                // out around the cutout (Unity's safe area) places its UI
                // differently than in full screen. For a portrait display of the
                // phone's own size, give it the main screen's cutout. Each flag
                // combination is tried with the cutout first and then exactly as
                // before, so a refused cutout never costs a flag combination.
                // Beta5: a video display (#noCutout) never gets the phone's
                // cutout; after a resize or turn the inherited camera inset
                // displaces the video app's own controls.
                val (cutout, cutoutWhy) = cutoutRequest(noCutout) { mainScreenCutout(dm, width, height) }
                var cutoutUnavailable: String? = null
                var cutoutError: String? = null

                // Anti-sleep where this phone keeps bubble displays in the phone screen's
                // power group (separate_timeouts: Samsung One UI, the emulator): there only
                // a VirtualDevice's display gets a group of its own (VirtualDeviceDisplays).
                // Anywhere else, or when it fails, the display is made as before.
                var deviceNote: String? = null
                if (alwaysUnlocked) {
                    val (shared, why) = VirtualDeviceDisplays.sharesPhoneGroup(activeDisplays.keys.toList())
                    if (shared) {
                        // 1.7.0: the usual flags, then without TRUSTED/OWN_FOCUS (at most two tries).
                        val refused = ArrayList<String>()
                        for (deviceFlags in VirtualDeviceDisplays.deviceFlagTries(flagFallbacks.first())) {
                            try {
                                val (vd, made) = VirtualDeviceDisplays.create(
                                    name, width, height, dpi, surface, deviceFlags, cutout
                                )
                                val report = "$made flags=0x${Integer.toHexString(deviceFlags)}" +
                                    (if (refused.isEmpty()) "" else " after ${refused.joinToString(" / ")}")
                                val id = vd.display.displayId
                                synchronized(displayLock) {
                                    activeDisplays[id] = vd
                                    activeSurfaces[id] = surface
                                    creationReports[id] = "$report ($why)"
                                }
                                ownedSurface = null
                                android.util.Log.d("HinterDebug", "Created VirtualDevice display $id: $report ($why)")
                                return id
                            } catch (t: Throwable) {
                                refused += "0x${Integer.toHexString(deviceFlags)}: ${t.javaClass.simpleName}: ${t.message?.take(120)}"
                            }
                        }
                        deviceNote = "VIRTUAL_DEVICE failed (${refused.joinToString(" / ")}; $why), made the usual way"
                        android.util.Log.w("HinterDebug", deviceNote)
                    }
                }

                for (flags in flagFallbacks) {
                    var vd: VirtualDisplay? = null
                    var path = "legacy"
                    if (cutout != null && cutoutUnavailable == null) {
                        try {
                            vd = createWithCutout(dm, name, width, height, dpi, surface, flags, cutout)
                            if (vd != null) path = "config"
                        } catch (e: NoSuchMethodException) {
                            cutoutUnavailable = "setDisplayCutout not found (missing on this build or blocked)"
                        } catch (e: UnsupportedOperationException) {
                            cutoutUnavailable = e.message
                        } catch (e: Throwable) {
                            val c = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
                            if (cutoutError == null) cutoutError = "${c.javaClass.simpleName}: ${c.message}".take(160)
                            android.util.Log.e("HinterDebug", "Cutout display refused for flags $flags: ${c.message}")
                        }
                    }
                    try {
                        if (vd == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            vd = try {
                                val cfg = VirtualDisplayConfig.Builder(name, width, height, dpi)
                                    .setFlags(flags)
                                    .setSurface(surface)
                                    .setRequestedRefreshRate(TARGET_VIRTUAL_REFRESH_HZ)
                                    .build()
                                dm.createVirtualDisplay(cfg)?.also { path = "config-60hz" }
                            } catch (t: Throwable) {
                                android.util.Log.d("HinterDebug", "60 Hz VirtualDisplayConfig refused for flags $flags: ${t.message}")
                                null
                            }
                        }
                        if (vd == null) vd = dm.createVirtualDisplay(name, width, height, dpi, surface, flags)
                        if (vd != null) {
                            val id = vd.display.displayId
                            if (id == 0) {
                                vd.release()
                                vd = null
                                continue // OEM bug: returned primary display
                            }
                            val report = listOfNotNull(
                                deviceNote, cutoutReport(vd, path, flags, cutout, cutoutWhy, cutoutUnavailable ?: cutoutError)
                            ).joinToString("; ")
                            synchronized(displayLock) {
                                activeDisplays[id] = vd
                                activeSurfaces[id] = surface
                                creationReports[id] = report
                            }
                            ownedSurface = null
                            android.util.Log.d("HinterDebug", "Successfully created VirtualDisplay with flags: $flags; $report")
                            return id
                        }
                    } catch (e: SecurityException) {
                        try { vd?.release() } catch (_: Throwable) {}
                        android.util.Log.d("HinterDebug", "SecurityException for flags $flags: ${e.message}")
                    } catch (e: Exception) {
                        try { vd?.release() } catch (_: Throwable) {}
                        android.util.Log.d("HinterDebug", "Exception for flags $flags: ${e.message}")
                    }
                }
                android.util.Log.e("HinterDebug", "All fallbacks failed to create VirtualDisplay.")
                return -1 // All fallbacks failed
            } catch (e: Throwable) {
                e.printStackTrace()
                android.util.Log.e("HinterDebug", "Fatal throwable in createVirtualDisplay: ${e.stackTraceToString()}")
            } finally {
                releaseQuietly(ownedSurface)
                restoreCallingIdentity(token)
            }
            android.util.Log.e("HinterDebug", "Returning -1 from createVirtualDisplay")
            return -1
        }

        /** Explicit 60 Hz pacing on Android 14+ so Java Display.getRefreshRate() and SurfaceFlinger VSYNC agree. */
        const val TARGET_VIRTUAL_REFRESH_HZ = 60f

        /** What the VD_CUTOUT line says when a video display skips the phone's cutout. */
        const val VIDEO_NO_CUTOUT = "video display - phone cutout not copied"

        /**
         * The cutout to request for a display, and why. A video display
         * ([noCutout], from [AwakeDisplayName.NO_CUTOUT_SUFFIX]) never gets the
         * phone's cutout, and the main screen is not even read for it.
         */
        internal fun cutoutRequest(
            noCutout: Boolean,
            mainScreen: () -> Pair<DisplayCutout?, String>
        ): Pair<DisplayCutout?, String> =
            if (noCutout) null to VIDEO_NO_CUTOUT else mainScreen()

        /**
         * The main screen's cutout when a [width]x[height] display can take it
         * unchanged (portrait, same size, phone not turned), else null - plus
         * why, for the log.
         */
        private fun mainScreenCutout(dm: DisplayManager, width: Int, height: Int): Pair<DisplayCutout?, String> = try {
            val d0 = dm.getDisplay(Display.DEFAULT_DISPLAY)
            val real = Point().also { p -> d0?.let { @Suppress("DEPRECATION") it.getRealSize(p) } }
            val c = d0?.cutout
            when {
                d0 == null -> null to "main screen not found"
                width >= height -> null to "landscape display"
                d0.rotation != Surface.ROTATION_0 -> null to "phone turned (rotation ${d0.rotation})"
                real.x != width || real.y != height -> null to "size ${width}x$height is not the main screen's ${real.x}x${real.y}"
                c == null -> null to "main screen has no cutout"
                else -> c to "main screen cutout"
            }
        } catch (e: Throwable) {
            null to "main screen cutout not read: ${e.javaClass.simpleName}"
        }

        /**
         * Creates the display through VirtualDisplayConfig with [cutout] set
         * (the hidden system API setDisplayCutout, called by reflection). The
         * config route creates the same display as the legacy call; Android may
         * still refuse or drop the cutout, which [cutoutReport] shows.
         */
        @SuppressLint("WrongConstant", "NewApi")
        private fun createWithCutout(
            dm: DisplayManager, name: String, width: Int, height: Int, dpi: Int,
            surface: Surface, flags: Int, cutout: DisplayCutout
        ): VirtualDisplay? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                throw UnsupportedOperationException("cutout needs Android 14+")
            }
            val b = VirtualDisplayConfig.Builder(name, width, height, dpi)
                .setFlags(flags)
                .setSurface(surface)
                .setRequestedRefreshRate(TARGET_VIRTUAL_REFRESH_HZ)
            b.javaClass.getMethod("setDisplayCutout", DisplayCutout::class.java).invoke(b, cutout)
            return dm.createVirtualDisplay(b.build())
        }

        /**
         * Whether Android's virtual_display_insets feature flag is on.
         * "absent" = the AOSP flag class is not visible in this process (expected
         * in public builds); "err:…" = another lookup failure.
         */
        private fun insetsFlagState(): String = try {
            Class.forName("android.companion.virtualdevice.flags.Flags")
                .getMethod("virtualDisplayInsets").invoke(null)?.toString() ?: "null"
        } catch (e: ClassNotFoundException) {
            "absent"
        } catch (e: NoClassDefFoundError) {
            "absent"
        } catch (e: Throwable) {
            "err:${e.javaClass.simpleName}"
        }

        /**
         * One log line: did the new display get the main screen's cutout?
         * applied = it has a cutout of the same depth; ignored = Android took
         * the request but the display has none; refused = the request threw and
         * the display was created as before; not requested = why it was skipped.
         */
        private fun cutoutReport(
            vd: VirtualDisplay, path: String, flags: Int, requested: DisplayCutout?,
            why: String, error: String?
        ): String {
            val d0Top = requested?.safeInsetTop
            val vdCut = try { vd.display.cutout } catch (_: Throwable) { null }
            val vdTop = vdCut?.safeInsetTop
            val rawFlags = try { vd.display.flags } catch (_: Throwable) { null }
            val dispFlags = rawFlags?.let { "0x" + Integer.toHexString(it) } ?: "?"
            // Display.FLAG_OWN_FOCUS = 1 << 11 (hidden): did Android keep OWN_FOCUS?
            val ownFocus = rawFlags?.let { (it and (1 shl 11)) != 0 }?.toString() ?: "?"
            val hz = try { String.format(java.util.Locale.ROOT, "%.1f", vd.display.refreshRate) } catch (_: Throwable) { "?" }
            val verdict = when {
                requested == null -> "not requested ($why)"
                path == "config" && vdTop == d0Top -> "applied"
                path == "config" -> "ignored by Android"
                else -> "refused (${error ?: "unknown"})"
            }
            return "VD_CUTOUT $verdict path=$path hz=$hz flag=${insetsFlagState()} reqFlags=0x${Integer.toHexString(flags)} " +
                "displayFlags=$dispFlags ownFocus=$ownFocus d0Top=${d0Top ?: "-"} vdTop=${vdTop ?: "none"}"
        }

        fun resizeVirtualDisplay(displayId: Int, width: Int, height: Int, dpi: Int) {
            synchronized(displayLock) {
                activeDisplays[displayId]?.resize(width, height, dpi)
            }
        }

        /** Re-points [displayId] at [surface]; false when this process no longer holds that display. */
        fun updateVirtualDisplaySurface(displayId: Int, surface: Surface): Boolean {
            var oldSurface: Surface? = null
            synchronized(displayLock) {
                val vd = activeDisplays[displayId]
                if (vd == null) {
                    releaseQuietly(surface)
                    return false
                }
                try {
                    vd.surface = surface
                } catch (t: Throwable) {
                    releaseQuietly(surface)
                    throw t
                }
                val prev = activeSurfaces.put(displayId, surface)
                if (prev != null && prev !== surface) {
                    oldSurface = prev
                }
            }
            releaseQuietly(oldSurface)
            return true
        }

        fun destroyVirtualDisplay(displayId: Int) {
            val surfaceToRelease: Surface?
            var failure: Throwable? = null
            synchronized(displayLock) {
                // Review E7: a throwing release() must not leave the surface and the
                // creation report behind (destroyAllVirtualDisplays already guards it).
                try {
                    activeDisplays.remove(displayId)?.release()
                } catch (t: Throwable) {
                    failure = t
                }
                surfaceToRelease = activeSurfaces.remove(displayId)
                creationReports.remove(displayId)
            }
            // A VirtualDevice display: its device goes once the display is released.
            try {
                VirtualDeviceDisplays.closeFor(displayId)
            } finally {
                releaseQuietly(surfaceToRelease)
            }
            // The caller still learns that the release itself failed.
            failure?.let { throw it }
        }

        /**
         * Releases every display this process holds. The root process is a
         * Shizuku daemon that outlives the app, so displays of a crashed or
         * force-stopped app run stay alive (with their app still running,
         * invisibly) until this is called. Returns how many were released.
         */
        fun destroyAllVirtualDisplays(): Int {
            val surfacesToRelease = ArrayList<Surface>()
            val count: Int
            synchronized(displayLock) {
                val ids = activeDisplays.keys.toList()
                count = ids.size
                ids.forEach { id ->
                    try {
                        activeDisplays.remove(id)?.release()
                    } catch (_: Throwable) {
                    }
                    activeSurfaces.remove(id)?.let { surfacesToRelease += it }
                    creationReports.remove(id)
                }
            }
            VirtualDeviceDisplays.closeAll()
            surfacesToRelease.forEach { releaseQuietly(it) }
            return count
        }
    }
}

