package af.shizuku.manager.automation

import af.shizuku.common.util.WindowHierarchyStream
import af.shizuku.server.IAIAutomationBridge
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.util.Xml
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.xmlpull.v1.XmlSerializer
import rikka.shizuku.Shizuku
import timber.log.Timber
import java.io.StringWriter

/**
 * AICore+ Automation Bridge
 * Provides privileged UI hierarchy dumping and physical input simulation for AI automation.
 */
class AICorePlusService : AccessibilityService() {
    private val bridge =
        object : IAIAutomationBridge.Stub() {
            override fun onTransact(
                code: Int,
                data: android.os.Parcel,
                reply: android.os.Parcel?,
                flags: Int,
            ): Boolean =
                WindowHierarchyStream.onTransact(code, data, reply) {
                    val xml = this@AICorePlusService.dumpHierarchy()
                    WindowHierarchyStream.pipe(if (xml.startsWith("<error>")) "" else xml)
                } ||
                    super.onTransact(code, data, reply, flags)

            override fun getWindowHierarchy(): String = this@AICorePlusService.getWindowHierarchy()

            override fun simulateTouch(
                x: Float,
                y: Float,
            ): Boolean = this@AICorePlusService.simulateTouch(x, y)

            override fun simulateSwipe(
                x1: Float,
                y1: Float,
                x2: Float,
                y2: Float,
                duration: Int,
            ): Boolean =
                this@AICorePlusService.simulateSwipe(x1, y1, x2, y2, duration)

            override fun simulateText(text: String?): Boolean = this@AICorePlusService.simulateText(text ?: "")

            override fun getPixelColor(
                x: Int,
                y: Int,
            ): Int = this@AICorePlusService.getPixelColor(x, y)

            override fun captureLayer(layerId: Int): android.graphics.Bitmap? = this@AICorePlusService.captureLayer(layerId)
        }

    companion object {
        // WeakReference prevents leaking the AccessibilityService across reconnects
        private var _instance: java.lang.ref.WeakReference<AICorePlusService>? = null
        val instance: AICorePlusService? get() = _instance?.get()
    }

    // The system can bind this service before the Shizuku+ server is up (after a boot or an app
    // update), and a restarted server starts without a bridge; register on every binder arrival.
    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { registerBridge() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        _instance = java.lang.ref.WeakReference(this)
        Timber.d("AICorePlusService connected")
        // Connected means it is enabled; remembered as consent for the OEM-disable self-heal, unless
        // it was already on from a build that could enable it by itself.
        if (!af.shizuku.manager.ShizukuSettings
                .isAICoreAccessibilityInherited()
        ) {
            af.shizuku.manager.ShizukuSettings
                .markAICoreAccessibilityUserEnabled()
        }
        // Sticky: runs right away when the server is already connected. Removed first because the
        // system may call onServiceConnected again on the same instance.
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
    }

    private fun registerBridge() {
        try {
            if (!Shizuku.pingBinder()) return
            val binder = Shizuku.getBinder()
            val service =
                moe.shizuku.server.IShizukuService.Stub
                    .asInterface(binder)
            service.registerAIAutomationBridge(bridge)
            Timber.d("Successfully registered AIAutomationBridge to server")
        } catch (e: Exception) {
            Timber.e(e, "Failed to register AIAutomationBridge")
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // This service primarily acts as a bridge for explicit commands,
        // but can optionally listen for specific UI transitions if needed.
    }

    override fun onInterrupt() {
        Timber.d("AICorePlusService interrupted")
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        super.onDestroy()
        _instance = null
        // Destroyed while the process lives = the service was turned off.
        af.shizuku.manager.ShizukuSettings
            .clearAICoreAccessibilityInherited()
    }

    /**
     * Dumps the current view hierarchy starting from the active window root.
     * @return XML string representation of the hierarchy.
     */
    fun dumpHierarchy(): String {
        if (!af.shizuku.manager.ShizukuSettings
                .isAICoreExperimentalEnabled()
        ) {
            return "<error>Experimental features disabled</error>"
        }
        val rootNode = rootInActiveWindow ?: return "<error>Root node unavailable</error>"
        return try {
            val output = StringWriter()
            val serializer = Xml.newSerializer()
            serializer.setOutput(output)
            buildXml(rootNode, serializer)
            serializer.flush()
            output.toString()
        } finally {
            rootNode.recycle()
        }
    }

    /**
     * Alias for dumpHierarchy to match IAICorePlus AIDL.
     */
    fun getWindowHierarchy(): String = dumpHierarchy()

    private fun buildXml(
        node: AccessibilityNodeInfo,
        xml: XmlSerializer,
    ) {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        xml.startTag(null, "node")
        xml.attribute(null, "class", node.className?.toString() ?: "")
        xml.attribute(null, "package", node.packageName?.toString() ?: "")
        xml.attribute(null, "bounds", "[${bounds.left},${bounds.top}][${bounds.right},${bounds.bottom}]")
        if (!node.text.isNullOrEmpty()) xml.attribute(null, "text", node.text.toString())
        if (!node.contentDescription.isNullOrEmpty()) xml.attribute(null, "content-desc", node.contentDescription.toString())
        if (!node.viewIdResourceName.isNullOrEmpty()) xml.attribute(null, "resource-id", node.viewIdResourceName)
        xml.attribute(null, "checkable", node.isCheckable.toString())
        xml.attribute(null, "checked", node.isChecked.toString())
        xml.attribute(null, "clickable", node.isClickable.toString())
        xml.attribute(null, "enabled", node.isEnabled.toString())
        xml.attribute(null, "focusable", node.isFocusable.toString())
        xml.attribute(null, "focused", node.isFocused.toString())
        xml.attribute(null, "scrollable", node.isScrollable.toString())
        xml.attribute(null, "long-clickable", node.isLongClickable.toString())
        xml.attribute(null, "password", node.isPassword.toString())
        xml.attribute(null, "selected", node.isSelected.toString())
        xml.attribute(null, "editable", node.isEditable.toString())
        xml.attribute(null, "visible-to-user", node.isVisibleToUser.toString())

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                try {
                    buildXml(child, xml)
                } finally {
                    child.recycle()
                }
            }
        }
        xml.endTag(null, "node")
    }

    /**
     * Simulates a physical tap at the given coordinates.
     */
    fun performTap(
        x: Float,
        y: Float,
    ): Boolean {
        if (!af.shizuku.manager.ShizukuSettings
                .isAICoreExperimentalEnabled()
        ) {
            return false
        }
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 50)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    /**
     * Alias for performTap to match IAICorePlus AIDL.
     */
    fun simulateTouch(
        x: Float,
        y: Float,
    ): Boolean = performTap(x, y)

    /**
     * Simulates a swipe between two coordinates.
     */
    fun performSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 300,
    ): Boolean {
        if (!af.shizuku.manager.ShizukuSettings
                .isAICoreExperimentalEnabled()
        ) {
            return false
        }
        val path =
            Path().apply {
                moveTo(startX, startY)
                lineTo(endX, endY)
            }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    /**
     * Alias for performSwipe to match IAICorePlus AIDL.
     */
    fun simulateSwipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        duration: Int,
    ): Boolean =
        performSwipe(x1, y1, x2, y2, duration.toLong())

    /**
     * Simulates typing text input.
     * Note: Requires a focused input field and may use the Clipboard or ImeService.
     */
    fun simulateText(text: String): Boolean {
        if (!af.shizuku.manager.ShizukuSettings
                .isAICoreExperimentalEnabled()
        ) {
            return false
        }
        val rootNode = rootInActiveWindow ?: return false
        val focusedNode = rootNode.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        rootNode.recycle()
        focusedNode ?: return false
        val arguments =
            android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
        val result = focusedNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        focusedNode.recycle()
        return result
    }

    /**
     * Get a color sample from any pixel on the screen.
     * Uses AccessibilityService.takeScreenshot on API 30+.
     */
    fun getPixelColor(
        x: Int,
        y: Int,
    ): Int {
        if (!af.shizuku.manager.ShizukuSettings
                .isAICoreExperimentalEnabled()
        ) {
            return android.graphics.Color.TRANSPARENT
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val latch = java.util.concurrent.CountDownLatch(1)
            var resultColor = android.graphics.Color.TRANSPARENT

            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val hardwareBuffer = screenshot.hardwareBuffer
                        try {
                            // getPixel isn't supported on a hardware bitmap; read from a software copy.
                            val bitmap =
                                android.graphics.Bitmap
                                    .wrapHardwareBuffer(hardwareBuffer, screenshot.colorSpace)
                                    ?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                            if (bitmap != null && x in 0 until bitmap.width && y in 0 until bitmap.height) {
                                resultColor = bitmap.getPixel(x, y)
                            }
                            bitmap?.recycle()
                        } finally {
                            // A full-screen buffer each call; don't leave it to the GC.
                            hardwareBuffer.close()
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        Timber.e("takeScreenshot failed with error code $errorCode")
                        latch.countDown()
                    }
                },
            )

            latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
            return resultColor
        }
        return android.graphics.Color.TRANSPARENT
    }

    /**
     * Schedule a high-priority task on the Neural Processing Unit (NPU).
     * Stub for AICore 5 advanced methods.
     */
    fun scheduleNPULoad(params: android.os.Bundle): Boolean {
        if (!af.shizuku.manager.ShizukuSettings
                .isAICoreExperimentalEnabled()
        ) {
            return false
        }
        Timber.d("Scheduling NPU load via AICore+ Bridge: $params")
        // In a real implementation, this would communicate with a vendor-specific NPU service
        return true
    }

    /**
     * Capture a privileged screenshot of a specific window/layer for AI analysis.
     * Uses AccessibilityService.takeScreenshot on API 30+.
     */
    fun captureLayer(layerId: Int): android.graphics.Bitmap? {
        if (!af.shizuku.manager.ShizukuSettings
                .isAICoreExperimentalEnabled()
        ) {
            return null
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val latch = java.util.concurrent.CountDownLatch(1)
            var resultBitmap: android.graphics.Bitmap? = null

            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val hardwareBuffer = screenshot.hardwareBuffer
                        try {
                            // Convert to software bitmap so it can be returned/processed
                            val hwBitmap = android.graphics.Bitmap.wrapHardwareBuffer(hardwareBuffer, screenshot.colorSpace)
                            resultBitmap = hwBitmap?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                        } finally {
                            hardwareBuffer.close()
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        Timber.e("takeScreenshot failed with error code $errorCode")
                        latch.countDown()
                    }
                },
            )

            latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
            return resultBitmap
        }
        return null
    }

    /**
     * Get current system intelligence context.
     * Returns real data about the device and service state.
     */
    fun getSystemContext(): android.os.Bundle =
        android.os.Bundle().apply {
            putString("bridge_version", "1.6.0")
            putBoolean("accessibility_enabled", true)
            putInt("sdk_int", android.os.Build.VERSION.SDK_INT)
            putString("device_model", android.os.Build.MODEL)
            putString("android_version", android.os.Build.VERSION.RELEASE)

            // Detect if we're on a heavy skin like One UI or MIUI
            val brand =
                android.os.Build.BRAND
                    .lowercase()
            val manufacturer =
                android.os.Build.MANUFACTURER
                    .lowercase()
            putBoolean("is_samsung", brand.contains("samsung") || manufacturer.contains("samsung"))
            putBoolean("is_xiaomi", brand.contains("xiaomi") || manufacturer.contains("xiaomi"))

            // Add current foreground activity info if possible
            rootInActiveWindow?.let { root ->
                putString("foreground_package", root.packageName?.toString())
                @Suppress("DEPRECATION")
                root.recycle()
            }
        }
}
