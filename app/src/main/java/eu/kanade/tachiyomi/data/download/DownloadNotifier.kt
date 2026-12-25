package eu.kanade.tachiyomi.data.download

import android.app.PendingIntent
import android.content.Context
import android.graphics.BitmapFactory
import androidx.core.app.NotificationCompat
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.data.notification.NotificationHandler
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.lang.chop
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.notify
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.action_cancel_all
import tachiyomi.i18n.action_pause
import tachiyomi.i18n.action_resume
import tachiyomi.i18n.action_show_manga
import tachiyomi.i18n.chapter_downloading_progress
import tachiyomi.i18n.chapter_paused
import tachiyomi.i18n.download_notifier_download_paused
import tachiyomi.i18n.download_notifier_downloader_title
import tachiyomi.i18n.download_notifier_unknown_error
import uy.kohesive.injekt.injectLazy
import java.util.regex.Pattern

internal data class DownloadNotificationActionSpec(
    val icon: Int,
    val title: String,
    val intent: PendingIntent?,
)

internal fun deduplicateNotificationActions(
    actions: List<DownloadNotificationActionSpec>,
): List<DownloadNotificationActionSpec> {
    val seen = HashSet<String>(actions.size)
    return actions.filter { seen.add(it.title) }
}

/**
 * DownloadNotifier is used to show notifications when downloading one or multiple chapters.
 *
 * @param context context of application
 */
internal class DownloadNotifier(private val context: Context) {

    private val preferences: SecurityPreferences by injectLazy()

    private val lock = Any()

    private val progressNotificationBuilder by lazy {
        context.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_PROGRESS) {
            setLargeIcon(BitmapFactory.decodeResource(context.resources, R.drawable.ic_nox_large))
            setAutoCancel(false)
            setOnlyAlertOnce(true)
        }
    }

    /**
     * Status of download. Used for correct notification icon.
     */
    @Volatile
    private var isDownloading = false

    /**
     * Shows a notification from this builder.
     *
     * @param id the id of the notification.
     */
    private fun NotificationCompat.Builder.show(id: Int) {
        context.notify(id, build())
    }

    private fun NotificationCompat.Builder.addDeduplicatedActions(actions: List<DownloadNotificationActionSpec>) {
        deduplicateNotificationActions(actions).forEach { action ->
            addAction(action.icon, action.title, action.intent)
        }
    }

    private fun buildErrorNotificationTitle(chapter: String?, mangaTitle: String?): String {
        return when {
            !mangaTitle.isNullOrBlank() && !chapter.isNullOrBlank() -> "$mangaTitle: $chapter"
            !mangaTitle.isNullOrBlank() -> mangaTitle
            else -> context.stringResource(MR.strings.download_notifier_downloader_title)
        }
    }

    /**
     * Dismiss the downloader's notification. Downloader error notifications use a different id, so
     * those can only be dismissed by the user.
     */
    fun dismissProgress() {
        synchronized(lock) {
            context.cancelNotification(Notifications.ID_DOWNLOAD_CHAPTER_PROGRESS)
            isDownloading = false
        }
    }

    /**
     * Called when download progress changes.
     *
     * @param download download object containing download information.
     */
    fun onProgressChange(download: Download) {
        synchronized(lock) {
            val pagesSnapshot = download.pages
            val totalPages = pagesSnapshot?.size ?: 0
            val downloadedImages = download.downloadedImages

            with(progressNotificationBuilder) {
                if (!isDownloading) {
                    setSmallIcon(android.R.drawable.stat_sys_download)
                    clearActions()
                    // Open download manager when clicked
                    setContentIntent(NotificationHandler.openDownloadManagerPendingActivity(context))
                    isDownloading = true
                    addDeduplicatedActions(
                        listOf(
                            DownloadNotificationActionSpec(
                                R.drawable.ic_pause_24dp,
                                context.stringResource(MR.strings.action_pause),
                                NotificationReceiver.pauseDownloadsPendingBroadcast(context),
                            ),
                            DownloadNotificationActionSpec(
                                R.drawable.ic_book_24dp,
                                context.stringResource(MR.strings.action_show_manga),
                                NotificationReceiver.openEntryPendingActivity(context, download.manga.id),
                            ),
                        ),
                    )
                }

                val downloadingProgressText = context.stringResource(
                    MR.strings.chapter_downloading_progress,
                    downloadedImages,
                    totalPages,
                )

                if (preferences.hideNotificationContent.get()) {
                    setContentTitle(downloadingProgressText)
                    setContentText(null)
                } else {
                    val title = download.manga.title.chop(15)
                    val quotedTitle = Pattern.quote(title)
                    val chapter = download.chapter.name.replaceFirst(
                        "$quotedTitle[\\s]*[-]*[\\s]*".toRegex(RegexOption.IGNORE_CASE),
                        "",
                    )
                    setContentTitle("$title - $chapter".chop(30))
                    setContentText(downloadingProgressText)
                }

                setProgress(totalPages, downloadedImages, false)
                setOngoing(true)

                show(Notifications.ID_DOWNLOAD_CHAPTER_PROGRESS)
            }
        }
    }

    /**
     * Show notification when download is paused.
     */
    fun onPaused() {
        synchronized(lock) {
            with(progressNotificationBuilder) {
                setContentTitle(context.stringResource(MR.strings.chapter_paused))
                setContentText(context.stringResource(MR.strings.download_notifier_download_paused))
                setSmallIcon(R.drawable.ic_pause_24dp)
                setProgress(0, 0, false)
                setOngoing(false)
                clearActions()
                // Open download manager when clicked
                setContentIntent(NotificationHandler.openDownloadManagerPendingActivity(context))
                addDeduplicatedActions(
                    listOf(
                        DownloadNotificationActionSpec(
                            R.drawable.ic_play_arrow_24dp,
                            context.stringResource(MR.strings.action_resume),
                            NotificationReceiver.resumeDownloadsPendingBroadcast(context),
                        ),
                        DownloadNotificationActionSpec(
                            R.drawable.ic_close_24dp,
                            context.stringResource(MR.strings.action_cancel_all),
                            NotificationReceiver.clearDownloadsPendingBroadcast(context),
                        ),
                    ),
                )

                show(Notifications.ID_DOWNLOAD_CHAPTER_PROGRESS)
            }

            // Reset initial values
            isDownloading = false
        }
    }

    /**
     * Resets the state once downloads are completed.
     */
    fun onComplete() {
        synchronized(lock) {
            context.cancelNotification(Notifications.ID_DOWNLOAD_CHAPTER_PROGRESS)

            // Reset states to default
            isDownloading = false
        }
    }

    /**
     * Called when the downloader receives a warning.
     *
     * @param reason the text to show.
     * @param timeout duration after which to automatically dismiss the notification.
     * @param mangaId the id of the entry being warned about
     * Only works on Android 8+.
     */
    fun onWarning(reason: String, timeout: Long? = null, contentIntent: PendingIntent? = null, mangaId: Long? = null) {
        synchronized(lock) {
            val builder = context.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_ERROR) {
                setContentTitle(context.stringResource(MR.strings.download_notifier_downloader_title))
                setStyle(NotificationCompat.BigTextStyle().bigText(reason))
                setSmallIcon(R.drawable.ic_warning_white_24dp)
                setAutoCancel(true)
                setContentIntent(contentIntent ?: NotificationHandler.openDownloadManagerPendingActivity(context))
                if (mangaId != null) {
                    addDeduplicatedActions(
                        listOf(
                            DownloadNotificationActionSpec(
                                R.drawable.ic_book_24dp,
                                context.stringResource(MR.strings.action_show_manga),
                                NotificationReceiver.openEntryPendingActivity(context, mangaId),
                            ),
                        ),
                    )
                }
                setProgress(0, 0, false)
                timeout?.let { setTimeoutAfter(it) }
            }
            builder.show(Notifications.ID_DOWNLOAD_CHAPTER_ERROR)
        }
    }

    /**
     * Called when the downloader receives an error. It's shown as a separate notification to avoid
     * being overwritten.
     *
     * @param error string containing error information.
     * @param chapter string containing chapter title.
     * @param mangaId the id of the entry that the error occurred on
     */
    fun onError(error: String? = null, chapter: String? = null, mangaTitle: String? = null, mangaId: Long? = null) {
        synchronized(lock) {
            val message = error?.takeIf { it.isNotBlank() }
                ?: context.stringResource(MR.strings.download_notifier_unknown_error)
            val builder = context.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_ERROR) {
                setContentTitle(buildErrorNotificationTitle(chapter, mangaTitle))
                setContentText(message)
                setStyle(NotificationCompat.BigTextStyle().bigText(message))
                setSmallIcon(R.drawable.ic_warning_white_24dp)
                setAutoCancel(false)
                setContentIntent(NotificationHandler.openDownloadManagerPendingActivity(context))
                if (mangaId != null) {
                    addDeduplicatedActions(
                        listOf(
                            DownloadNotificationActionSpec(
                                R.drawable.ic_book_24dp,
                                context.stringResource(MR.strings.action_show_manga),
                                NotificationReceiver.openEntryPendingActivity(context, mangaId),
                            ),
                        ),
                    )
                }
                setProgress(0, 0, false)
            }
            builder.show(Notifications.ID_DOWNLOAD_CHAPTER_ERROR)
        }
    }
}
