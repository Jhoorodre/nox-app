package eu.kanade.tachiyomi.extension.util

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.extension.installer.Installer
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.storage.getUriCompat
import eu.kanade.tachiyomi.util.system.isPackageInstalled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * The installer which installs, updates and uninstalls the extensions.
 *
 * @param context The application context.
 */
internal class ExtensionInstaller(
    private val context: Context,
    private val onPrivateExtensionInstalled: suspend (pkgName: String) -> Boolean = { true },
) {

    private val scope = CoroutineScope(Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val activeTokens = ConcurrentHashMap<String, Long>()
    private val activeSteps = ConcurrentHashMap<Long, MutableStateFlow<InstallStep>>()
    private val packageMutexes = ConcurrentHashMap<String, Mutex>()
    private val tokenSeq = AtomicLong(0L)
    private val extensionInstaller = Injekt.get<BasePreferences>().extensionInstaller

    private val httpClient: OkHttpClient by lazy {
        val base = Injekt.get<NetworkHelper>().client
        base.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .apply {
                interceptors().removeAll { it.javaClass.name.contains("Cloudflare", ignoreCase = true) }
            }
            .build()
    }

    /**
     * Adds the given extension to the downloads queue and returns an observable containing its
     * step in the installation process.
     *
     * @param url The url of the apk.
     * @param extension The extension to install.
     * @param isUpdateForPrivatelyInstalled If this is an update for a privately installed extension
     */
    fun downloadAndInstall(
        url: String,
        extension: Extension,
        isUpdateForPrivatelyInstalled: Boolean = false,
    ): Flow<InstallStep> {
        val canonicalPkg = canonicalPackageKey(extension.pkgName)
        val downloadId = positiveDownloadId(canonicalPkg)
        cancelInstall(canonicalPkg)

        val token = tokenSeq.incrementAndGet()
        val step = MutableStateFlow(InstallStep.Pending)
        activeTokens[canonicalPkg] = token
        activeSteps[downloadId] = step
        val pkgMutex = packageMutexes.getOrPut(canonicalPkg) { Mutex() }

        lateinit var launchedJob: Job
        launchedJob = scope.launch {
            var activeCall: Call? = null
            val tmpFile = File(context.cacheDir, "extension_${canonicalPkg}_${System.nanoTime()}.apk")
            try {
                pkgMutex.withLock {
                    if (activeTokens[canonicalPkg] != token) {
                        if (!step.value.isCompleted()) step.value = InstallStep.Idle
                        return@withLock
                    }
                    step.value = InstallStep.Downloading
                    val request = Request.Builder().url(url).build()
                    val call = httpClient.newCall(request)
                    activeCall = call
                    activeCalls[canonicalPkg] = call
                    call.execute().use { response ->
                        if (!response.isSuccessful) {
                            throw Exception("Failed to download extension (${response.code})")
                        }
                        response.body.byteStream().use { input ->
                            tmpFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                    }

                    if (activeTokens[canonicalPkg] != token) {
                        if (!step.value.isCompleted()) step.value = InstallStep.Idle
                        return@withLock
                    }
                    step.value = InstallStep.Installing
                    installApk(
                        downloadId = downloadId,
                        tempFile = tmpFile,
                        stepFlow = step,
                        isUpdateForPrivatelyInstalled = isUpdateForPrivatelyInstalled,
                        isAnime = extension.isAnime,
                    )
                }
            } catch (e: CancellationException) {
                if (!step.value.isCompleted()) step.value = InstallStep.Idle
                throw e
            } catch (e: Throwable) {
                if (e is InterruptedException) {
                    if (!step.value.isCompleted()) step.value = InstallStep.Idle
                } else {
                    logcat(LogPriority.ERROR, e)
                    if (!step.value.isCompleted()) step.value = InstallStep.Error
                }
            } finally {
                tmpFile.delete()
                activeCall?.let { activeCalls.remove(canonicalPkg, it) }
                activeTokens.remove(canonicalPkg, token)
                activeJobs.remove(canonicalPkg, launchedJob)
                activeSteps.remove(downloadId, step)
                if (!step.value.isCompleted()) step.value = InstallStep.Error
            }
        }

        activeJobs[canonicalPkg] = launchedJob

        return step.asStateFlow()
            .onCompletion {
                if (activeTokens[canonicalPkg] == token) {
                    activeCalls.remove(canonicalPkg)?.cancel()
                    activeTokens.remove(canonicalPkg, token)
                }
                activeJobs.remove(canonicalPkg, launchedJob)
                activeSteps.remove(downloadId, step)
                launchedJob.cancel()
            }
    }

    /**
     * Starts an intent to install the extension at the given uri.
     *
     * @param tempFile The file of the extension to install. Delete after use.
     * @param isUpdateForPrivatelyInstalled If this install is an update for a privately installed extension
     */
    private suspend fun installApk(
        downloadId: Long,
        tempFile: File,
        stepFlow: MutableStateFlow<InstallStep>,
        isUpdateForPrivatelyInstalled: Boolean = false,
        isAnime: Boolean = false,
    ) {
        // 1-to-1 private extensions mode (Yomotsu v0.22.10+ / v0.23.0):
        // Every extension (Manga, Anime, Novel) installs atomically into app-private storage —
        // zero PackageInstaller, zero Play Protect prompts, instant 1-click install.
        installApkPrivately(downloadId, tempFile, stepFlow)
    }

    private suspend fun installApkPrivately(
        downloadId: Long,
        tempFile: File,
        stepFlow: MutableStateFlow<InstallStep>,
    ) {
        try {
            val pkgName = ExtensionLoader.installPrivateExtensionPackage(
                context = context,
                file = tempFile,
                notifyBroadcast = false,
            )
            if (pkgName != null && onPrivateExtensionInstalled(pkgName)) {
                stepFlow.value = InstallStep.Installed
            } else {
                stepFlow.value = InstallStep.Error
            }
        } catch (e: CancellationException) {
            if (!stepFlow.value.isCompleted()) stepFlow.value = InstallStep.Idle
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "Failed to read downloaded extension file." }
            stepFlow.value = InstallStep.Error
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Cancels extension install and emits a terminal Idle step so waiting collectors never hang.
     */
    fun cancelInstall(pkgName: String) {
        val canonicalPkg = canonicalPackageKey(pkgName)
        val downloadId = positiveDownloadId(canonicalPkg)
        activeTokens.remove(canonicalPkg)
        activeCalls.remove(canonicalPkg)?.cancel()
        activeJobs.remove(canonicalPkg)?.cancel()
        activeSteps.remove(downloadId)?.let { flow ->
            if (!flow.value.isCompleted()) {
                flow.value = InstallStep.Idle
            }
        }
        Installer.cancelInstallQueue(context, downloadId)
    }

    /**
     * Starts an intent to uninstall the extension by the given package name.
     *
     * @param pkgName The package name of the extension to uninstall
     */
    fun uninstallApk(pkgName: String, isPrivate: Boolean = false) {
        val canonicalPkg = canonicalPackageKey(pkgName)
        if (!isPrivate && context.isPackageInstalled(canonicalPkg)) {
            @Suppress("DEPRECATION")
            val intent = Intent(Intent.ACTION_UNINSTALL_PACKAGE, "package:$canonicalPkg".toUri())
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } else {
            ExtensionLoader.uninstallPrivateExtension(context, canonicalPkg)
            ExtensionInstallReceiver.notifyRemoved(context, canonicalPkg)
        }
    }

    /**
     * Sets the step of the installation of an extension.
     *
     * @param downloadId The id of the download.
     * @param step New install step.
     */
    fun updateInstallStep(downloadId: Long, step: InstallStep) {
        activeSteps[downloadId]?.let { it.value = step }
    }

    companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
        const val EXTRA_DOWNLOAD_ID = "ExtensionInstaller.extra.DOWNLOAD_ID"
        private val SOURCE_SUFFIX_REGEX = Regex("""--?\d+$""")

        fun canonicalPackageKey(pkgName: String): String {
            val stripped = pkgName.replace(SOURCE_SUFFIX_REGEX, "")
            return if (stripped != pkgName && stripped.contains('.')) stripped else pkgName
        }

        fun positiveDownloadId(pkgName: String): Long =
            (canonicalPackageKey(pkgName).hashCode().toLong() and 0x7FFFFFFFL).coerceAtLeast(1L)
    }
}
