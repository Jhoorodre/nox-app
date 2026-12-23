package eu.kanade.tachiyomi.extension.external

import java.io.File

/**
 * Clean-room compatibility shim for CloudStream `.cs3` archives (Issue #92).
 *
 * Classification: **PARCIALMENTE VIÁVEL** (zero GPL-3.0 code copied from CloudStream).
 *
 * This shim strictly validates `.cs3` archives via [Cs3ArchiveValidator] (ZIP Slip guard,
 * bounded entry count, required `classes.dex` + `manifest.json`, rejection of untrusted
 * native `.so` libraries) and exposes plugin compatibility metadata honestly.
 * Full arbitrary execution of `com.lagradost.cloudstream3.MainAPI` plugins requires
 * a dedicated ABI host layer that is intentionally kept out of the core app to avoid
 * GPL-3.0 coupling or unsafe bytecode/verification bypasses.
 */
data class CloudStreamLoadResult(
    val validated: ValidatedCs3Archive,
    val status: CompatibilityStatus,
    val message: String,
) {
    enum class CompatibilityStatus {
        VALIDATED_METADATA_ONLY,
        BLOCKED_NATIVE_LIBS,
        BLOCKED_INVALID_ARCHIVE,
    }
}

object CloudStreamRuntimeShim {

    fun inspectAndGate(cs3File: File, allowNativeLibs: Boolean = false): CloudStreamLoadResult {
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
        return CloudStreamLoadResult(
            validated = archive,
            status = CloudStreamLoadResult.CompatibilityStatus.VALIDATED_METADATA_ONLY,
            message = "Archive validated (SHA-256 ${archive.sha256.take(12)}...). Repository discovery is supported; full MainAPI DEX runtime execution requires a clean-room ABI host.",
        )
    }
}
