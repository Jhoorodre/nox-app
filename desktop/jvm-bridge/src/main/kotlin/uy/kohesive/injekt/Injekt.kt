package uy.kohesive.injekt.api

import java.lang.reflect.Type

abstract class FullTypeReference<T> {
    val type: Type
        get() = (javaClass.genericSuperclass as java.lang.reflect.ParameterizedType).actualTypeArguments[0]
}

interface InjektScope : InjektFactory {
    override fun <R : Any> getInstance(forType: Type): R
    override fun <R : Any> getInstanceOrNull(forType: Type): R? = getInstance(forType)
}
