package rikka.shizuku.server

import android.graphics.Rect
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ServiceManager
import android.util.Log
import af.shizuku.server.IWindowManagerPlus
import af.shizuku.common.util.UserHandleCompat
import rikka.hidden.compat.ActivityManagerApis
import rikka.shizuku.server.api.IContentProviderUtils
import rikka.shizuku.server.util.ShellExecutor

/**
 * Implementation of WindowManagerPlus using Android's window management APIs.
 * 
 * This class provides enhanced window management features including:
 * - Force resizable activities
 * - Pin windows to regions (Desktop Mode)
 * - Bubble mode support
 * - Always-on-top windows
 * 
 * Uses reflection to access hidden IActivityTaskManager and IWindowManager APIs.
 */
class WindowManagerPlusImpl(private val allowed: java.util.function.BooleanSupplier) : IWindowManagerPlus.Stub() {

    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
        rikka.shizuku.server.util.RiskyBinderGate.enforce(code, allowed, "WindowManagerPlus")
        return super.onTransact(code, data, reply, flags)
    }
    companion object {
        private const val TAG = "WindowManagerPlusImpl"
        private const val TASK_SERVICE_NAME = "task"
        private const val WINDOW_SERVICE_NAME = "window"
        private const val ACTIVITY_TASK_SERVICE_NAME = "activity_task"
    }

    private fun callingUserId() = UserHandleCompat.getUserId(Binder.getCallingUid())

    /**
     * Write a system setting via the settings ContentProvider — works at shell UID
     * without exec() on all API levels and on Samsung SELinux-restricted builds.
     * [namespace] must be one of "global", "secure", or "system".
     */
    private fun putSetting(namespace: String, key: String, value: String): Boolean {
        return try {
            val userId = callingUserId()
            val provider = ActivityManagerApis.getContentProviderExternal(
                "settings", userId, null, "com.android.shell"
            ) ?: return false
            // Without _user the provider goes by the server, which is always the main user.
            val extras = Bundle().apply { putString("value", value); putInt("_user", userId) }
            IContentProviderUtils.callCompat(
                provider, null, "settings", "PUT_$namespace", key, extras
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "putSetting $namespace/$key failed", e)
            false
        }
    }

    /**
     * Force enable free-form resizing for a specific package.
     * 
     * Bypasses the app's manifest restrictions by using hidden
     * ActivityTaskManager APIs to force resizeable mode.
     * 
     * @param packageName The package name to modify
     * @param enabled Whether to enable or disable force resizable mode
     */
    override fun forceResizable(packageName: String?, enabled: Boolean) {
        if (packageName == null) {
            Log.w(TAG, "forceResizable called with null packageName")
            return
        }

        Log.d(TAG, "Setting force resizable for $packageName: $enabled")

        try {
            // Try using ActivityTaskManager APIs
            val activityTaskManager = getActivityTaskManager()
            if (activityTaskManager != null) {
                // Use setForceResizable if available (Android 11+)
                try {
                    val setForceResizableMethod = activityTaskManager.javaClass.getMethod(
                        "setForceResizable",
                        String::class.java,
                        Boolean::class.java
                    )
                    setForceResizableMethod.invoke(activityTaskManager, packageName, enabled)
                    Log.d(TAG, "Successfully set force resizable for $packageName")
                    return
                } catch (e: NoSuchMethodException) {
                    Log.d(TAG, "setForceResizable method not available", e)
                }
            }

            // Per-package Android 12+ CompatChange override (#635)
            var compatApplied = false
            if (rikka.shizuku.server.util.InputValidationUtils.isValidPackageName(packageName)) {
                val action = if (enabled) "enable" else "reset"
                // --no-kill: am compat force-stops the app by default, and the manager replays
                // this for every saved package on each Plus settings sync. The override persists
                // and applies on the app's next launch.
                // FORCE_RESIZE_APP (174042936) is overridable, so shell may set it for
                // non-debuggable apps on user builds. (There is no ALLOW_RESIZEABLE_ACTIVITY
                // change: am compat rejects that name, verified on Android 16.)
                compatApplied = ShellExecutor.execBool("am", "compat", action, "--no-kill", "FORCE_RESIZE_APP", packageName)
            }
            if (compatApplied) {
                Log.d(TAG, "Applied per-app resize compat override for $packageName: $enabled")
                return
            }

            // Last resort when no per-app override works: the device-wide developer option.
            // Only ever switch it on. Writing 0 from a per-app toggle would also turn it off for
            // every other app, and for a user who enabled it in Developer options themselves.
            if (enabled) {
                putSetting("global", "force_resizable_activities", "1")
                Log.d(TAG, "Per-app resize override unavailable; set global force_resizable_activities=1")
            } else {
                Log.d(TAG, "Per-app resize override unavailable; leaving global force_resizable_activities as is")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set force resizable for $packageName", e)
        }
    }

    /**
     * Pin a window to a specific region of the screen (Desktop Mode).
     * 
     * Uses ActivityTaskManager to lock a task to a specific screen region,
     * useful for desktop mode implementations.
     * 
     * @param taskId The task ID to pin
     * @param region The screen region to pin the task to
     */
    override fun pinToRegion(taskId: Int, region: Rect?) {
        Log.d(TAG, "Pinning task $taskId to region: $region")

        try {
            val activityTaskManager = getActivityTaskManager()
            if (activityTaskManager != null) {
                // Try to use resizeTask or setTaskBounds
                try {
                    // The third argument is a resize mode, RESIZE_MODE_USER | RESIZE_MODE_FORCED.
                    val resizeTaskMethod = activityTaskManager.javaClass.getMethod(
                        "resizeTask",
                        Int::class.java,
                        Rect::class.java,
                        Int::class.java
                    )
                    resizeTaskMethod.invoke(activityTaskManager, taskId, region, 3)
                    Log.d(TAG, "Successfully pinned task $taskId to region")
                    return
                } catch (e: NoSuchMethodException) {
                    Log.d(TAG, "resizeTask method not available, trying alternatives", e)
                }

                try {
                    val setTaskBoundsMethod = activityTaskManager.javaClass.getMethod(
                        "setTaskBounds",
                        Int::class.java,
                        Rect::class.java
                    )
                    setTaskBoundsMethod.invoke(activityTaskManager, taskId, region)
                    Log.d(TAG, "Successfully set task bounds for task $taskId")
                    return
                } catch (e: NoSuchMethodException) {
                    Log.d(TAG, "setTaskBounds method not available", e)
                }
            }

            Log.w(TAG, "This Android has no way to resize task $taskId")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pin task $taskId to region", e)
        }
    }

    /**
     * Force an app into a system bubble.
     * 
     * Uses ActivityTaskManager to set a task as a bubble, making it
     * appear in the system's bubble UI (Android 11+).
     * 
     * @param taskId The task ID to set as bubble
     * @param enabled Whether to enable or disable bubble mode
     */
    override fun setAsBubble(taskId: Int, enabled: Boolean) {
        Log.d(TAG, "Setting task $taskId as bubble: $enabled")

        try {
            val activityTaskManager = getActivityTaskManager()
            if (activityTaskManager != null) {
                // Try to use setTaskAsBubble or similar method
                try {
                    val setTaskAsBubbleMethod = activityTaskManager.javaClass.getMethod(
                        "setTaskAsBubble",
                        Int::class.java,
                        Boolean::class.java
                    )
                    setTaskAsBubbleMethod.invoke(activityTaskManager, taskId, enabled)
                    Log.d(TAG, "Successfully set task $taskId as bubble: $enabled")
                    return
                } catch (e: NoSuchMethodException) {
                    Log.d(TAG, "setTaskAsBubble method not available, trying alternatives", e)
                }

                // Try using IWindowManager for bubble settings
                val windowManager = getWindowManager()
                if (windowManager != null) {
                    try {
                        val setBubbleMethod = windowManager.javaClass.getMethod(
                            "setTaskBubble",
                            Int::class.java,
                            Boolean::class.java
                        )
                        setBubbleMethod.invoke(windowManager, taskId, enabled)
                        Log.d(TAG, "Successfully set task bubble via WindowManager")
                        return
                    } catch (e: NoSuchMethodException) {
                        Log.d(TAG, "setTaskBubble method not available in WindowManager", e)
                    }
                }
            }

            // Fallback: Log the request (actual bubble implementation requires notification APIs)
            Log.d(TAG, "Bubble request for task $taskId logged (requires NotificationManager for full implementation)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set task $taskId as bubble", e)
        }
    }

    /**
     * Configure the position and visibility of the Android 17 'Bubble Bar'.
     * 
     * Sets system settings for bubble bar configuration.
     * 
     * @param settings Bundle containing:
     *   - "position": Position of bubble bar ("top", "bottom", "left", "right")
     *   - "visibility": Visibility setting ("always", "auto", "never")
     *   - "size": Size setting ("small", "medium", "large")
     */
    override fun configureBubbleBar(settings: Bundle?) {
        val position = settings?.getString("position", "bottom") ?: "bottom"
        val visibility = settings?.getString("visibility", "auto") ?: "auto"
        val size = settings?.getString("size", "medium") ?: "medium"

        Log.d(TAG, "Configuring bubble bar: position=$position, visibility=$visibility, size=$size")

        // Write via ContentProvider — works at shell UID on Samsung SELinux builds
        putSetting("secure", "bubble_bar_position", position)
        settings?.getString("visibility")?.let { vis -> putSetting("secure", "bubble_bar_visibility", vis) }
        settings?.getString("size")?.let { sz -> putSetting("secure", "bubble_bar_size", sz) }

        Log.d(TAG, "Bubble bar configuration saved")
    }

    /**
     * Set a window as 'Always on Top' using privileged flags.
     * 
     * Uses ActivityTaskManager or WindowManager to set the always-on-top
     * flag for a specific task.
     * 
     * @param taskId The task ID to modify
     * @param enabled Whether to enable or disable always-on-top
     */
    override fun setAlwaysOnTop(taskId: Int, enabled: Boolean) {
        Log.d(TAG, "Setting always-on-top for task $taskId: $enabled")

        try {
            val activityTaskManager = getActivityTaskManager()
            if (activityTaskManager != null) {
                // Try to use setAlwaysOnTop method
                try {
                    val setAlwaysOnTopMethod = activityTaskManager.javaClass.getMethod(
                        "setAlwaysOnTop",
                        Int::class.java,
                        Boolean::class.java
                    )
                    setAlwaysOnTopMethod.invoke(activityTaskManager, taskId, enabled)
                    Log.d(TAG, "Successfully set always-on-top for task $taskId")
                    return
                } catch (e: NoSuchMethodException) {
                    Log.d(TAG, "setAlwaysOnTop method not available in ActivityTaskManager", e)
                }

                // Try setTaskWindowingMode with fullscreen or pinned mode
                try {
                    val setTaskWindowingModeMethod = activityTaskManager.javaClass.getMethod(
                        "setTaskWindowingMode",
                        Int::class.java,
                        Int::class.java
                    )
                    // WINDOWING_MODE_PINNED = 5
                    val mode = if (enabled) 5 else 1 // PINNED or FREEFORM
                    setTaskWindowingModeMethod.invoke(activityTaskManager, taskId, mode)
                    Log.d(TAG, "Successfully set task windowing mode for task $taskId")
                    return
                } catch (e: NoSuchMethodException) {
                    Log.d(TAG, "setTaskWindowingMode method not available", e)
                }
            }

            // Try IWindowManager
            val windowManager = getWindowManager()
            if (windowManager != null) {
                try {
                    val setAlwaysOnTopMethod = windowManager.javaClass.getMethod(
                        "setAlwaysOnTop",
                        IBinder::class.java,
                        Boolean::class.java
                    )
                    // Get app token for the task
                    val appToken = getAppTokenForTask(taskId)
                    if (appToken != null) {
                        setAlwaysOnTopMethod.invoke(windowManager, appToken, enabled)
                        Log.d(TAG, "Successfully set always-on-top via WindowManager")
                        return
                    }
                } catch (e: NoSuchMethodException) {
                    Log.d(TAG, "setAlwaysOnTop method not available in WindowManager", e)
                }
            }

            // Fallback: Try cmd window command (may not work on all devices)
            val state = if (enabled) "true" else "false"
            ShellExecutor.execBool("cmd", "window", "set-always-on-top", taskId.toString(), state)
            Log.d(TAG, "Executed cmd window command for always-on-top")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set always-on-top for task $taskId", e)
        }
    }

    override fun setImmersiveMode(enabled: Boolean) {
        // Write via ContentProvider — works at shell UID on Samsung SELinux builds
        val value = if (enabled) "immersive.full=*" else "immersive.none=*"
        putSetting("global", "policy_control", value)
    }

    // What min/peak were before the first enable, to put back; they apply outside DeX too.
    private val ratesBeforeDex = java.util.concurrent.ConcurrentHashMap<Int, Map<String, String>>()

    @Synchronized
    override fun setDexHighRefreshRate(enabled: Boolean) {
        val keys = listOf("min_refresh_rate", "peak_refresh_rate")
        val user = callingUserId().toString()
        if (enabled) {
            val saved =
                ratesBeforeDex.getOrPut(user.toInt()) {
                    keys.associateWith { ShellExecutor.exec("settings", "--user", user, "get", "system", it) }
                }
            // Never lower a faster panel's peak.
            val peak = saved["peak_refresh_rate"]?.toFloatOrNull() ?: 0f
            putSetting("system", "min_refresh_rate", "120.0")
            if (peak < 120f) putSetting("system", "peak_refresh_rate", "120.0")
        } else {
            val saved = ratesBeforeDex.remove(user.toInt())
            for (key in keys) {
                // Nothing saved (never switched on, or the server restarted since): undo only our own value.
                if (saved == null && ShellExecutor.exec("settings", "--user", user, "get", "system", key) != "120.0") continue
                val before = saved?.get(key)?.takeIf { it.toFloatOrNull() != null }
                // Unset is Android's own default; 60 would cap the phone's screen as well.
                if (before != null) putSetting("system", key, before) else ShellExecutor.execBool("settings", "--user", user, "delete", "system", key)
            }
        }
        putSetting("global", "dex_force_high_refresh_rate", if (enabled) "1" else "0")
    }

    /**
     * Get a list of visible windows and their basic properties.
     * 
     * Uses WindowManagerService to iterate through all windows and extract
     * titles, packages, and bounds for intelligence parsing.
     */
    override fun getVisibleWindows(): Bundle {
        val bundle = Bundle()
        val windowList = ArrayList<Bundle>()
        
        // Android gives shell no list of windows; this used to answer with a made-up one.
        bundle.putParcelableArrayList("windows", windowList)
        return bundle
    }

    /**
     * Get IActivityTaskManager instance via ServiceManager.
     * 
     * @return IActivityTaskManager instance, or null if not available
     */
    private fun getActivityTaskManager(): Any? {
        return try {
            // Try multiple service names
            val serviceNames = listOf(ACTIVITY_TASK_SERVICE_NAME, TASK_SERVICE_NAME)
            
            for (serviceName in serviceNames) {
                val binder = ServiceManager.getService(serviceName)
                if (binder != null) {
                    try {
                        val stubClass = Class.forName("android.app.IActivityTaskManager\$Stub")
                        val asInterfaceMethod = stubClass.getMethod("asInterface", IBinder::class.java)
                        return asInterfaceMethod.invoke(null, binder)
                    } catch (e: Exception) {
                        Log.d(TAG, "Failed to get IActivityTaskManager from $serviceName", e)
                    }
                }
            }
            null
        } catch (e: Exception) {
            Log.d(TAG, "IActivityTaskManager not available", e)
            null
        }
    }

    /**
     * Get IWindowManager instance via ServiceManager.
     * 
     * @return IWindowManager instance, or null if not available
     */
    private fun getWindowManager(): Any? {
        return try {
            val binder = ServiceManager.getService(WINDOW_SERVICE_NAME)
            if (binder != null) {
                val stubClass = Class.forName("android.view.IWindowManager\$Stub")
                val asInterfaceMethod = stubClass.getMethod("asInterface", IBinder::class.java)
                return asInterfaceMethod.invoke(null, binder)
            }
            null
        } catch (e: Exception) {
            Log.d(TAG, "IWindowManager not available", e)
            null
        }
    }

    /**
     * Get app token for a specific task.
     * 
     * @param taskId The task ID
     * @return App token IBinder, or null if not found
     */
    private fun getAppTokenForTask(taskId: Int): IBinder? {
        return try {
            val activityTaskManager = getActivityTaskManager()
            if (activityTaskManager != null) {
                try {
                    val getTaskTokenMethod = activityTaskManager.javaClass.getMethod(
                        "getTaskToken",
                        Int::class.java
                    )
                    return getTaskTokenMethod.invoke(activityTaskManager, taskId) as? IBinder
                } catch (e: NoSuchMethodException) {
                    Log.d(TAG, "getTaskToken method not available", e)
                }
            }
            null
        } catch (e: Exception) {
            Log.d(TAG, "Failed to get app token for task $taskId", e)
            null
        }
    }

    override fun isFeatureSupported(feature: String?): Boolean = feature in supportedFeatures

    override fun getSupportedFeatures(): List<String> = features

    private val features: List<String> by lazy {
        val atm = getActivityTaskManager()?.javaClass?.methods.orEmpty()
        val wm = getWindowManager()?.javaClass?.methods.orEmpty()

        fun Array<out java.lang.reflect.Method>.has(vararg names: String) = any { it.name in names }
        buildList {
            if (Build.VERSION.SDK_INT >= 31 || atm.has("setForceResizable")) add("force_resizable")
            if (atm.any { m -> m.name == "resizeTask" && m.parameterTypes.size == 3 && m.parameterTypes[2] == Int::class.java } ||
                atm.has("setTaskBounds")
            ) {
                add("pin_to_region")
            }
            if (atm.has("setTaskAsBubble") || wm.has("setTaskBubble")) add("bubble")
            if (atm.has("setAlwaysOnTop") || wm.has("setAlwaysOnTop")) add("always_on_top")
            // Android 12 stopped reading policy_control.
            if (Build.VERSION.SDK_INT < 31) add("immersive_mode")
            if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) add("dex_high_refresh_rate")
        }
    }
}
