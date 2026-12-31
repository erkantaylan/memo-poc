package com.erkantaylan.kitaplik.upload

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.erkantaylan.kitaplik.Kitaplik
import com.erkantaylan.kitaplik.R
import com.erkantaylan.kitaplik.auth.SessionEndedException
import com.erkantaylan.kitaplik.auth.SignedOutException
import com.erkantaylan.kitaplik.catalog.RefusedException
import com.erkantaylan.kitaplik.ui.messageOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One book on its way to the site, as the list shows it. */
sealed interface Upload {
    val id: String
    val title: String

    data class Waiting(override val id: String, override val title: String) : Upload
    data class Sending(override val id: String, override val title: String, val fraction: Float) : Upload
    data class Added(
        override val id: String,
        override val title: String,
        val bookId: String,
        val alreadyThere: Boolean,
    ) : Upload

    /** [again] is what to send for another try, where one could help. */
    data class Failed(
        override val id: String,
        override val title: String,
        val reason: String,
        val again: NewBook?,
    ) : Upload
}

/**
 * Sends a book, outliving the screen it was started from. A dropped connection
 * is tried again by itself; a refusal is final and says why.
 */
class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as Kitaplik
        val book = bookFrom(inputData)
        if (!book.file.isFile) return failed("The file is no longer on this phone.", book, again = false)

        // Without this Android stops the work after ten minutes, which a big
        // book on a slow line needs more than. Not always allowed; then the ten
        // minutes have to do.
        runCatching { setForeground(getForegroundInfo()) }

        return try {
            var shown = -1
            val added = BookUploader(app.uploadApi).add(book) { sent, total ->
                val percent = (sent * 100 / total).toInt()
                if (percent != shown) {
                    shown = percent
                    setProgressAsync(workDataOf(PERCENT to percent))
                }
            }
            // It is on the phone already, so it need not come down again.
            app.store.keep(book.file, added.book.toItem())
            Result.success(
                workDataOf(BOOK_ID to added.book.id.toString(), ALREADY to added.alreadyThere)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: RefusedException) {
            if (e.code in 500..599 || e.code == 429) retryOr(e, book) else failed(messageOf(e), book, again = false)
        } catch (e: SessionEndedException) {
            failed(messageOf(e), book, again = true)
        } catch (e: SignedOutException) {
            failed(messageOf(e), book, again = true)
        } catch (e: IOException) {
            retryOr(e, book)
        }
    }

    private fun retryOr(e: IOException, book: NewBook): Result =
        if (runAttemptCount + 1 < MAX_ATTEMPTS) Result.retry() else failed(messageOf(e), book, again = true)

    private fun failed(reason: String, book: NewBook, again: Boolean): Result {
        if (!again) book.file.delete()
        return Result.failure(
            Data.Builder().putAll(inputData).putString(REASON, reason).putBoolean(AGAIN, again).build()
        )
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Adding books", NotificationManager.IMPORTANCE_LOW)
        )
        val notification: Notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Adding to the library")
            .setContentText(inputData.getString(TITLE))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION, notification)
        }
    }

    companion object {
        private const val TAG = "add-book"
        private const val TITLE_TAG = "title:"
        private const val CHANNEL = "uploads"
        private const val NOTIFICATION = 1
        private const val MAX_ATTEMPTS = 8

        private const val PATH = "path"
        private const val FILENAME = "filename"
        private const val TITLE = "title"
        private const val AUTHOR = "author"
        private const val SHELF = "shelf"
        private const val PERCENT = "percent"
        private const val BOOK_ID = "book"
        private const val ALREADY = "already"
        private const val REASON = "reason"
        private const val AGAIN = "again"

        fun start(context: Context, book: NewBook) {
            val work = OneTimeWorkRequestBuilder<UploadWorker>()
                .setInputData(
                    workDataOf(
                        PATH to book.file.path,
                        FILENAME to book.filename,
                        TITLE to book.title,
                        AUTHOR to book.author,
                        SHELF to book.shelf,
                    )
                )
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .addTag(TAG)
                // The only thing about a job that can be read while it waits.
                .addTag(TITLE_TAG + book.title)
                .build()
            WorkManager.getInstance(context).enqueue(work)
        }

        fun uploads(context: Context): Flow<List<Upload>> =
            WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG).map { it.mapNotNull(::uploadFrom) }

        /** Takes everything that has finished off the list. */
        fun clearFinished(context: Context) {
            WorkManager.getInstance(context).pruneWork()
        }

        private fun bookFrom(data: Data) = NewBook(
            file = File(data.getString(PATH).orEmpty()),
            filename = data.getString(FILENAME).orEmpty(),
            title = data.getString(TITLE).orEmpty(),
            author = data.getString(AUTHOR).orEmpty(),
            shelf = data.getString(SHELF).orEmpty(),
        )

        private fun uploadFrom(info: WorkInfo): Upload? {
            val id = info.id.toString()
            val title = info.tags.firstOrNull { it.startsWith(TITLE_TAG) }?.removePrefix(TITLE_TAG).orEmpty()
            val output = info.outputData
            return when (info.state) {
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> Upload.Waiting(id, title)
                WorkInfo.State.RUNNING ->
                    Upload.Sending(id, title, info.progress.getInt(PERCENT, 0) / 100f)
                WorkInfo.State.SUCCEEDED -> Upload.Added(
                    id, title, output.getString(BOOK_ID).orEmpty(), output.getBoolean(ALREADY, false))
                WorkInfo.State.FAILED -> Upload.Failed(
                    id, title,
                    reason = output.getString(REASON) ?: "It could not be added.",
                    again = if (output.getBoolean(AGAIN, false)) bookFrom(output) else null,
                )
                WorkInfo.State.CANCELLED -> null
            }
        }
    }
}
