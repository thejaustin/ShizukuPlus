package rikka.shizuku.server.overlay

import android.os.IBinder
import android.os.ServiceManager
import java.lang.reflect.InvocationTargetException

/** [OverlayBackend] on the system's IOverlayManager, by reflection. Android 12 and up. */
class SystemOverlayBackend : OverlayBackend {
    private val overlayClass get() = Class.forName("android.content.om.FabricatedOverlay")
    private val int = Int::class.javaPrimitiveType!!
    private val string = String::class.java

    override fun register(owner: String, name: String, target: String, entries: List<OverlayEntry>) =
        unwrap {
            // The builder takes (owner, name, target) on every version; the 2-argument constructor
            // Android 14 added is on FabricatedOverlay itself.
            val builderClass = Class.forName("android.content.om.FabricatedOverlay\$Builder")
            val builder = builderClass.getConstructor(string, string, string).newInstance(owner, name, target)
            for (entry in entries) {
                if (entry.type == ResourceOverlayEngine.TYPE_STRING) {
                    setString(builderClass, builder, entry)
                } else {
                    builderClass
                        .getMethod("setResourceValue", string, int, int)
                        .invoke(builder, entry.resourceName, entry.type, ResourceOverlayEngine.parseInt(entry.value))
                }
            }
            val overlay = builderClass.getMethod("build").invoke(builder)
            commit { it.javaClass.getMethod("registerFabricatedOverlay", overlayClass).invoke(it, overlay) }
        }

    /** Text values came in Android 13; Android 14 added a configuration argument. */
    private fun setString(builderClass: Class<*>, builder: Any, entry: OverlayEntry) {
        try {
            builderClass
                .getMethod("setResourceValue", string, int, string, string)
                .invoke(builder, entry.resourceName, entry.type, entry.value, null)
        } catch (_: NoSuchMethodException) {
            try {
                builderClass
                    .getMethod("setResourceValue", string, int, string)
                    .invoke(builder, entry.resourceName, entry.type, entry.value)
            } catch (_: NoSuchMethodException) {
                throw IllegalArgumentException("this Android version can't overlay text resources")
            }
        }
    }

    override fun setEnabled(identifier: String, enabled: Boolean, userId: Int) =
        unwrap {
            val id = overlayIdentifier(identifier)
            commit {
                it.javaClass
                    .getMethod("setEnabled", id.javaClass, Boolean::class.javaPrimitiveType, int)
                    .invoke(it, id, enabled, userId)
            }
        }

    override fun unregister(identifier: String) =
        unwrap {
            val id = overlayIdentifier(identifier)
            commit { it.javaClass.getMethod("unregisterFabricatedOverlay", id.javaClass).invoke(it, id) }
        }

    override fun list(userId: Int): List<OverlayState> =
        unwrap {
            val service = overlayManager()
            val all = service.javaClass.getMethod("getAllOverlays", int).invoke(service, userId) as Map<*, *>
            all.values.flatMap { it as List<*> }.filterNotNull().map {
                OverlayState(
                    it.javaClass.getMethod("getOverlayIdentifier").invoke(it)!!.toString(),
                    it.javaClass.getMethod("isEnabled").invoke(it) as Boolean,
                )
            }
        }

    private fun overlayIdentifier(id: String): Any =
        Class.forName("android.content.om.OverlayIdentifier").getMethod("fromString", string).invoke(null, id)!!

    private fun commit(fill: (Any) -> Unit) {
        val builder = Class.forName("android.content.om.OverlayManagerTransaction\$Builder").getConstructor().newInstance()
        fill(builder)
        val transaction = builder.javaClass.getMethod("build").invoke(builder)
        val service = overlayManager()
        service.javaClass
            .getMethod("commit", Class.forName("android.content.om.OverlayManagerTransaction"))
            .invoke(service, transaction)
    }

    private fun overlayManager(): Any {
        val binder = ServiceManager.getService("overlay") ?: throw IllegalStateException("overlay service not found")
        return Class
            .forName("android.content.om.IOverlayManager\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)!!
    }

    private inline fun <T> unwrap(block: () -> T): T =
        try {
            block()
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
}
