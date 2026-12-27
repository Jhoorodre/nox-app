package eu.kanade.tachiyomi.extension.external

import android.content.Context
import dalvik.system.DexClassLoader
import java.io.File

/**
 * Clean-room compatibility shim and isolated `DexClassLoader` loader for CloudStream `.cs3` archives (Issue #92).
 * Zero GPL-3.0 implementation code copied from CloudStream.
 */
data class CloudStreamLoadResult(
    val validated: ValidatedCs3Archive,
    val status: CompatibilityStatus,
    val message: String,
    val registeredProviders: List<String> = emptyList(),
) {
    enum class CompatibilityStatus {
        LOADED,
        VALIDATED_METADATA_ONLY,
        BLOCKED_NATIVE_LIBS,
        BLOCKED_INVALID_ARCHIVE,
    }
}

object CloudStreamRuntimeShim {

    fun inspectAndGate(
        cs3File: File,
        allowNativeLibs: Boolean = false,
        context: Context? = null,
    ): CloudStreamLoadResult {
        val archive = try {
            Cs3ArchiveValidator.validate(cs3File)
        } catch (e: Throwable) {
            throw IllegalArgumentException("Blocked unsafe or invalid .cs3 archive: ${e.message}", e)
        }
        if (archive.hasNativeLibs && !allowNativeLibs) {
            return CloudStreamLoadResult(
                validated = archive,
                status = CloudStreamLoadResult.CompatibilityStatus.BLOCKED_NATIVE_LIBS,
                message = "Plugin '${archive.pluginClassName}' contains native .so libraries and is blocked by sandbox policy.",
            )
        }
        if (context == null) {
            return CloudStreamLoadResult(
                validated = archive,
                status = CloudStreamLoadResult.CompatibilityStatus.VALIDATED_METADATA_ONLY,
                message = "Archive validated (SHA-256 ${archive.sha256.take(12)}...). Contexto Android ausente para carregamento DexClassLoader.",
            )
        }
        return try {
            val roFile = File(context.codeCacheDir, "cs3_ro_${archive.sha256.take(16)}.cs3")
            if (!roFile.exists() || roFile.length() != cs3File.length()) {
                val tmp = File(context.codeCacheDir, "cs3_ro_${archive.sha256.take(16)}.tmp")
                cs3File.copyTo(tmp, overwrite = true)
                tmp.setReadOnly()
                if (roFile.exists()) {
                    roFile.setWritable(true)
                    roFile.delete()
                }
                if (!tmp.renameTo(roFile)) {
                    cs3File.copyTo(roFile, overwrite = true)
                }
            }
            // Android 14+ (API 34–37) requires DEX/JAR/CS3 files loaded by DexClassLoader to be read-only.
            roFile.setReadOnly()
            val optDir = File(context.codeCacheDir, "cs3_odex_${archive.sha256.take(16)}").apply { mkdirs() }
            val loader = DexClassLoader(
                roFile.absolutePath,
                optDir.absolutePath,
                null,
                CloudStreamRuntimeShim::class.java.classLoader,
            )
            val cls = loader.loadClass(archive.pluginClassName)
            val instance = cls.getDeclaredConstructor().newInstance()
            val zeroArgLoad = cls.methods.firstOrNull { it.name == "load" && it.parameterCount == 0 }
            val oneArgLoad = cls.methods.firstOrNull { it.name == "load" && it.parameterCount == 1 }
            when {
                zeroArgLoad != null -> zeroArgLoad.invoke(instance)
                oneArgLoad != null -> oneArgLoad.invoke(instance, context)
            }
            CloudStreamLoadResult(
                validated = archive,
                status = CloudStreamLoadResult.CompatibilityStatus.LOADED,
                message = "Plugin '${archive.pluginClassName}' carregado via DexClassLoader somente-leitura (SHA-256 ${archive.sha256.take(12)}...).",
                registeredProviders = listOf(archive.pluginClassName),
            )
        } catch (t: Throwable) {
            CloudStreamLoadResult(
                validated = archive,
                status = CloudStreamLoadResult.CompatibilityStatus.VALIDATED_METADATA_ONLY,
                message = "Plugin '${archive.pluginClassName}' validado, mas requer APIs adicionais: ${t::class.simpleName}: ${t.message}",
            )
        }
    }
}
