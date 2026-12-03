package com.kerenpandi.displayvirtual

import android.os.Binder
import android.os.IBinder
import android.view.Surface
import java.lang.reflect.Method
import java.lang.reflect.Proxy

class ShellUserService : IShellService.Stub() {

    private val callbacks = HashMap<Int, Any>()
    private val platform: Platform by lazy { Platform.inspect() }

    override fun createTrustedDisplay(
        name: String,
        width: Int,
        height: Int,
        density: Int,
        surface: Surface
    ): String {
        return try {
            require(surface.isValid) { "Surface tidak valid" }
            val failures = StringBuilder()
            for (flags in FLAG_LADDER) {
                try {
                    val config = platform.buildConfig(name, width, height, density, surface, flags)
                    val callback = platform.newCallback()
                    val displayId = platform.create(config, callback)
                    if (displayId >= 0) {
                        synchronized(callbacks) { callbacks[displayId] = callback }
                        val report = StringBuilder("OK:$displayId:0x${flags.toString(16)}")
                        if (failures.isNotEmpty()) report.append(';').append(failures)
                        return report.toString()
                    }
                    failures.append("0x${flags.toString(16)}=displayId<0;")
                } catch (t: Throwable) {
                    val cause = if (t is java.lang.reflect.InvocationTargetException) (t.cause ?: t) else t
                    val message = (cause.message ?: cause.javaClass.simpleName).take(140)
                    failures.append("0x${flags.toString(16)}=").append(message).append(';')
                }
            }
            "ERR:${failures.ifEmpty { "permintaan display ditolak sistem" }}"
        } catch (t: Throwable) {
            "ERR:${t.message ?: t.javaClass.simpleName}"
        }
    }

    override fun releaseDisplay(displayId: Int): String {
        return try {
            val callback = synchronized(callbacks) { callbacks.remove(displayId) } ?: return "OK"
            platform.release(callback)
            "OK"
        } catch (t: Throwable) {
            "ERR:${t.message ?: t.javaClass.simpleName}"
        }
    }

    private class Platform(
        private val manager: Any,
        private val configClass: Class<*>,
        private val builderClass: Class<*>,
        private val callbackClass: Class<*>,
        private val createMethod: Method,
        private val releaseMethod: Method
    ) {
        fun buildConfig(
            name: String,
            width: Int,
            height: Int,
            density: Int,
            surface: Surface,
            flags: Int
        ): Any {
            val constructor = builderClass.getConstructor(
                String::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
            val builder = constructor.newInstance(name, width, height, density)
            builderClass.getMethod("setSurface", Surface::class.java).invoke(builder, surface)
            builderClass.getMethod("setFlags", Int::class.javaPrimitiveType).invoke(builder, flags)
            return builderClass.getMethod("build").invoke(builder)
        }

        fun newCallback(): Any {
            val binder = Binder()
            val handler = { proxy: Any, method: Method, args: Array<out Any?>? ->
                when {
                    method.name == "asBinder" -> binder
                    method.name == "toString" -> "DisplayVirtualDisplayLifecycle"
                    args != null && args.size == 1 && method.name == "equals" -> proxy === args[0]
                    method.returnType == Boolean::class.javaPrimitiveType -> false
                    method.returnType == Int::class.javaPrimitiveType -> 0
                    else -> null
                }
            }
            return Proxy.newProxyInstance(
                callbackClass.classLoader,
                arrayOf(callbackClass),
                handler
            )
        }

        fun create(config: Any, callback: Any): Int {
            val arguments = createMethod.parameterTypes.map { type ->
                when {
                    configClass.isAssignableFrom(type) -> config
                    callbackClass.isAssignableFrom(type) -> callback
                    type == String::class.java -> "com.android.shell"
                    IBinder::class.java.isAssignableFrom(type) -> null
                    !type.isPrimitive -> null
                    type == Boolean::class.javaPrimitiveType -> false
                    type == Int::class.javaPrimitiveType -> 0
                    type == Long::class.javaPrimitiveType -> 0L
                    type == Float::class.javaPrimitiveType -> 0f
                    else -> null
                }
            }.toTypedArray()
            return (createMethod.invoke(manager, *arguments) as? Number)?.toInt() ?: -1
        }

        fun release(callback: Any) {
            releaseMethod.invoke(manager, callback)
        }

        companion object {
            fun inspect(): Platform {
                val managerClass = Class.forName("android.hardware.display.IDisplayManager")
                val configClass = Class.forName("android.hardware.display.VirtualDisplayConfig")
                val builderClass =
                    Class.forName("android.hardware.display.VirtualDisplayConfig\$Builder")
                val callbackClass = Class.forName("android.hardware.display.IVirtualDisplayCallback")
                val binder = Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String::class.java)
                    .invoke(null, "display") as IBinder
                val manager = Class.forName("android.hardware.display.IDisplayManager\$Stub")
                    .getMethod("asInterface", IBinder::class.java)
                    .invoke(null, binder)
                    ?: error("binder DisplayManager tidak tersedia")
                val create = managerClass.methods
                    .filter { it.returnType == Int::class.javaPrimitiveType }
                    .firstOrNull {
                        it.name == "createVirtualDisplay" &&
                            it.parameterTypes.any(configClass::isAssignableFrom) &&
                            it.parameterTypes.any(callbackClass::isAssignableFrom)
                    } ?: error("createVirtualDisplay tidak ditemukan")
                val release = managerClass.methods
                    .firstOrNull {
                        it.name == "releaseVirtualDisplay" &&
                            it.parameterTypes.size == 1 &&
                            callbackClass.isAssignableFrom(it.parameterTypes[0])
                    } ?: error("releaseVirtualDisplay tidak ditemukan")
                create.isAccessible = true
                release.isAccessible = true
                return Platform(manager, configClass, builderClass, callbackClass, create, release)
            }
        }
    }

    private companion object {
        const val FLAG_PUBLIC = 1
        const val FLAG_PRESENTATION = 1 shl 1
        const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
        const val FLAG_SUPPORTS_TOUCH = 1 shl 6
        const val FLAG_TRUSTED = 1 shl 10

        val FLAG_LADDER = intArrayOf(
            FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or FLAG_TRUSTED,
            FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_TRUSTED,
            FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY,
            FLAG_PUBLIC
        )
    }
}
