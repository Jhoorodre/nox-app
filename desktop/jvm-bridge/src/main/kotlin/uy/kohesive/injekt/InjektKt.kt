package uy.kohesive.injekt

import uy.kohesive.injekt.api.FullTypeReference
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.TypeReference
import java.lang.reflect.Type
import java.util.concurrent.ConcurrentHashMap

object InjektRegistry : InjektScope {
    private val factories = ConcurrentHashMap<Type, () -> Any>()
    private val singletons = ConcurrentHashMap<Class<*>, Any>()

    fun <T : Any> registerSingleton(type: Class<T>, instance: T) {
        singletons[type] = instance
    }

    fun <T : Any> registerFactory(type: Type, factory: () -> T) {
        factories[type] = factory
    }

    override fun <R : Any> getInstance(forType: Type): R = get(forType)

    override fun <R : Any> getInstanceOrNull(forType: Type): R? = runCatching { get<R>(forType) }.getOrNull()

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> get(type: Type): T {
        if (type is Class<*>) {
            singletons[type]?.let { return it as T }
            singletons.entries.firstOrNull { type.isAssignableFrom(it.key) }?.value?.let { return it as T }
        }
        factories[type]?.let { return it() as T }
        error("Injekt: no instance registered for type $type")
    }
}

object Injekt {
    inline fun <reified T : Any> get(): T = InjektRegistry.get(T::class.java)
    fun <T : Any> get(type: Type): T = InjektRegistry.get(type)
    fun <T : Any> get(forType: TypeReference<T>): T = InjektRegistry.get(forType.type)
}

object InjektKt {
    @JvmStatic
    fun getInjekt(): InjektScope = InjektRegistry

    @JvmStatic
    fun <T : Any> get(forType: Type): T = InjektRegistry.get(forType)

    @JvmStatic
    inline fun <reified T : Any> get(): T = InjektRegistry.get(T::class.java)

    @JvmStatic
    fun <T : Any> injectLazy(forType: Type): Lazy<T> = lazy { InjektRegistry.get<T>(forType) }

    @JvmStatic
    inline fun <reified T : Any> injectLazy(): Lazy<T> = lazy { InjektRegistry.get<T>(T::class.java) }

    @JvmStatic
    fun get(scope: Any?, typeRef: FullTypeReference<*>): Any = InjektRegistry.get(typeRef.type)

    @JvmStatic
    fun get(typeRef: FullTypeReference<*>): Any = InjektRegistry.get(typeRef.type)

    @JvmStatic
    fun get(scope: Any?, typeRef: TypeReference<*>): Any = InjektRegistry.get(typeRef.type)

    @JvmStatic
    fun get(typeRef: TypeReference<*>): Any = InjektRegistry.get(typeRef.type)

    @JvmStatic
    fun get(cls: Class<*>): Any = InjektRegistry.get(cls)
}

inline fun <reified T : Any> injectLazy(): Lazy<T> = lazy { InjektRegistry.get(T::class.java) }
