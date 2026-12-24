package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.SlowMoClipEntity
import com.example.engine.RenderProgress
import com.example.engine.RenderProgressTracker
import com.example.engine.SpeedPreset
import com.example.ui.components.formatDurationMs
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

object PurrMoNotifications {

    const val CHANNEL_PROGRESS_ID = "purrmo_rendering_progress"
    const val CHANNEL_COMPLETE_ID = "purrmo_render_complete"

    const val NOTIFICATION_ID_PROGRESS = 1001
    const val NOTIFICATION_ID_BATCH_SUMMARY = 1002
    const val NOTIFICATION_ID_ERROR = 1003
    private const val NOTIFICATION_ID_CLIP_BASE = 2000

    private const val GROUP_COMPLETED_CLIPS = "com.example.purrmo.GROUP_COMPLETED_CLIPS"

    const val EXTRA_OPEN_CLIP_ID = "extra_open_clip_id"
    const val EXTRA_OPEN_MY_CLIPS = "extra_open_my_clips"
    const val EXTRA_OPEN_QUEUE_SHEET = "extra_open_queue_sheet"

    private const val BERRY_ROSE_ARGB = 0xFFD84B7E.toInt()
    private const val MAX_LARGE_ICON_PX = 128
    private const val MAX_BIG_PICTURE_PX = 512

    @Volatile
    private var cachedRenderingCatAvatar: Bitmap? = null

    @Volatile
    private var cachedPurrMoLogoAvatar: Bitmap? = null

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val progressChannel = NotificationChannel(
            CHANNEL_PROGRESS_ID,
            context.getString(R.string.notif_channel_progress_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.notif_channel_progress_desc)
            setShowBadge(false)
        }

        val completeChannel = NotificationChannel(
            CHANNEL_COMPLETE_ID,
            context.getString(R.string.notif_channel_complete_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.notif_channel_complete_desc)
            enableVibration(true)
            enableLights(true)
            lightColor = BERRY_ROSE_ARGB
        }

        manager.createNotificationChannel(progressChannel)
        manager.createNotificationChannel(completeChannel)
    }

    /**
     * Ultra-lightweight zero-bitmap fallback notification guaranteed to stay tiny over Binder IPC.
     */
    fun buildMinimalSafeProgressNotification(context: Context): Notification {
        ensureChannels(context)
        return NotificationCompat.Builder(context, CHANNEL_PROGRESS_ID)
            .setSmallIcon(R.drawable.ic_cat_notif)
            .setColor(BERRY_ROSE_ARGB)
            .setContentTitle(context.getString(R.string.notif_progress_title))
            .setContentText(context.getString(R.string.render_subtitle))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()
    }

    fun buildProgressNotification(
        context: Context,
        clipTitle: String,
        progress: RenderProgress,
        currentIndex: Int = 1,
        totalInBatch: Int = 1,
        waitingCount: Int = 0,
    ): Notification {
        ensureChannels(context)
        val pct = (progress.fraction * 100f).roundToInt().coerceIn(0, 100)

        val openQueueIntent = createSingleTaskMainIntent(context).apply {
            putExtra(EXTRA_OPEN_QUEUE_SHEET, true)
        }
        val openPending = PendingIntent.getActivity(
            context,
            0,
            openQueueIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val cancelIntent = Intent(context, SlowMoRenderService::class.java).apply {
            action = SlowMoRenderService.ACTION_CANCEL_ALL
        }
        val cancelPending = PendingIntent.getService(
            context,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val catAvatar = getCachedRenderingCatAvatar(context)
        val batchTitle = if (totalInBatch > 1) {
            "PurrMo is weaving ($currentIndex of $totalInBatch)… 🐾"
        } else {
            context.getString(R.string.notif_progress_title)
        }
        val etaLabel = RenderProgressTracker.formatEtaShort(progress.estimatedRemainingMs)
        val etaSuffix = if (etaLabel != null) " · $etaLabel" else ""
        val queueSuffix = if (waitingCount > 0) " · $waitingCount in queue" else ""
        val contentLine = "$clipTitle · $pct%$etaSuffix$queueSuffix"
        val subLine = "$pct%$etaSuffix · ${progress.generatedOutputFrames} smooth frames$queueSuffix"

        return NotificationCompat.Builder(context, CHANNEL_PROGRESS_ID)
            .setSmallIcon(R.drawable.ic_cat_notif)
            .apply { if (catAvatar != null && !catAvatar.isRecycled) setLargeIcon(catAvatar) }
            .setColor(BERRY_ROSE_ARGB)
            .setContentTitle(batchTitle)
            .setContentText(contentLine)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("$clipTitle\n$subLine\n${progress.stageLabel}"),
            )
            .setProgress(100, pct, progress.fraction <= 0f && progress.currentSourceFrame == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPending)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                if (waitingCount > 0) {
                    context.getString(R.string.queue_cancel_all)
                } else {
                    context.getString(R.string.action_cancel_render)
                },
                cancelPending,
            )
            .build()
    }

    /**
     * Posts a unique cute high-priority notification for each finished video so queued clips
     * pop up individually instead of overwriting one another.
     */
    fun postCompletionNotification(
        context: Context,
        clip: SlowMoClipEntity,
        remainingInQueue: Int = 0,
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val uniqueClipNotifId = NOTIFICATION_ID_CLIP_BASE + ((clip.id % 10_000L).toInt().coerceAtLeast(1))

        val openClipIntent = createSingleTaskMainIntent(context).apply {
            putExtra(EXTRA_OPEN_CLIP_ID, clip.id)
        }
        val openPending = PendingIntent.getActivity(
            context,
            uniqueClipNotifId,
            openClipIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val speedPreset = SpeedPreset.fromFactor(clip.speedFactor)
        val durationLabel = formatDurationMs(clip.outputDurationMs)
        val queueNote = if (remainingInQueue > 0) {
            " ($remainingInQueue more weaving in queue…)"
        } else {
            ""
        }
        val cuteBody = if (speedPreset.isFpsBoostOnly) {
            "\"${clip.title}\" is now boosted to silky ${clip.fps} fps ($durationLabel)!$queueNote Tap to watch ✨"
        } else {
            "\"${clip.title}\" is now $durationLabel of silky ${speedPreset.label} (${clip.fps} fps) slow motion!$queueNote Tap to watch ✨"
        }

        val previewBitmap = loadClipThumbOrFallback(context, clip.thumbnailPath)
        val catIcon = getCachedLogoAvatar(context)

        val builder = NotificationCompat.Builder(context, CHANNEL_COMPLETE_ID)
            .setSmallIcon(R.drawable.ic_cat_notif)
            .apply { (catIcon ?: previewBitmap)?.takeIf { !it.isRecycled }?.let { setLargeIcon(it) } }
            .setColor(BERRY_ROSE_ARGB)
            .setContentTitle(context.getString(R.string.notif_complete_title))
            .setContentText(cuteBody)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setGroup(GROUP_COMPLETED_CLIPS)
            .setAutoCancel(true)
            .setContentIntent(openPending)

        if (previewBitmap != null && !previewBitmap.isRecycled) {
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(previewBitmap)
                    .bigLargeIcon(catIcon?.takeIf { !it.isRecycled })
                    .setSummaryText(cuteBody),
            )
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(cuteBody))
        }

        notifySafely(context, uniqueClipNotifId, builder.build())
    }

    /**
     * Posts a celebratory all-done summary notification when a multi-video batch finishes draining.
     */
    fun postBatchAllDoneNotification(
        context: Context,
        completedClips: List<SlowMoClipEntity>,
    ) {
        if (completedClips.size < 2 || !canPostNotifications(context)) return
        ensureChannels(context)

        val openClipsIntent = createSingleTaskMainIntent(context).apply {
            putExtra(EXTRA_OPEN_MY_CLIPS, true)
        }
        val openPending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_BATCH_SUMMARY,
            openClipsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = context.getString(R.string.notif_batch_complete_title, completedClips.size)
        val summaryLine = "All ${completedClips.size} silky slow-mo videos are saved in My Clips! Tap to watch & share 🐾"
        val inboxStyle = NotificationCompat.InboxStyle()
            .setBigContentTitle(title)
            .setSummaryText("PurrMo Batch Complete")
        completedClips.take(5).forEach { clip ->
            inboxStyle.addLine("🐾 ${clip.title} · ${formatDurationMs(clip.outputDurationMs)}")
        }
        if (completedClips.size > 5) {
            inboxStyle.addLine("+ ${completedClips.size - 5} more silky clips")
        }

        val catIcon = getCachedLogoAvatar(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE_ID)
            .setSmallIcon(R.drawable.ic_cat_notif)
            .apply { catIcon?.takeIf { !it.isRecycled }?.let { setLargeIcon(it) } }
            .setColor(BERRY_ROSE_ARGB)
            .setContentTitle(title)
            .setContentText(summaryLine)
            .setStyle(inboxStyle)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setGroup(GROUP_COMPLETED_CLIPS)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()

        notifySafely(context, NOTIFICATION_ID_BATCH_SUMMARY, notification)
    }

    fun postErrorNotification(
        context: Context,
        clipTitle: String,
        errorMessage: String,
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val openAppIntent = createSingleTaskMainIntent(context)
        val openPending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_ERROR,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val body = "\"$clipTitle\": $errorMessage"
        val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE_ID)
            .setSmallIcon(R.drawable.ic_cat_notif)
            .setColor(BERRY_ROSE_ARGB)
            .setContentTitle(context.getString(R.string.notif_error_title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()

        notifySafely(context, NOTIFICATION_ID_ERROR, notification)
    }

    fun notifySafely(context: Context, notificationId: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission was revoked between check and post; fail silently.
        } catch (_: Throwable) {
            // Ignore OEM notification manager quirks.
        }
    }

    fun cancelProgressNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_PROGRESS)
        }
    }

    internal fun createSingleTaskMainIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun getCachedRenderingCatAvatar(context: Context): Bitmap? {
        val existing = cachedRenderingCatAvatar
        if (existing != null && !existing.isRecycled) return existing
        return decodeBoundedResourceBitmap(
            context = context,
            resId = R.drawable.img_purrmo_rendering_cat,
            maxDimPx = MAX_LARGE_ICON_PX,
        ).also { cachedRenderingCatAvatar = it }
    }

    private fun getCachedLogoAvatar(context: Context): Bitmap? {
        val existing = cachedPurrMoLogoAvatar
        if (existing != null && !existing.isRecycled) return existing
        return decodeBoundedResourceBitmap(
            context = context,
            resId = R.drawable.ic_purrmo_logo,
            maxDimPx = MAX_LARGE_ICON_PX,
        ).also { cachedPurrMoLogoAvatar = it }
    }

    private fun loadClipThumbOrFallback(context: Context, thumbnailPath: String): Bitmap? {
        if (thumbnailPath.isNotBlank()) {
            val file = File(thumbnailPath)
            if (file.exists()) {
                val decoded = decodeBoundedFileBitmap(file.absolutePath, MAX_BIG_PICTURE_PX)
                if (decoded != null) return decoded
            }
        }
        return decodeBoundedResourceBitmap(context, R.drawable.img_purrmo_hero_cat, MAX_BIG_PICTURE_PX)
    }

    /**
     * Decodes a drawable resource with `inScaled = false` so high-DPI real phones (xxhdpi/xxxhdpi)
     * never upscale a 1024px drawable into a 16 MB bitmap that breaks Android's 1 MB Binder limit.
     */
    private fun decodeBoundedResourceBitmap(
        context: Context,
        resId: Int,
        maxDimPx: Int,
    ): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inScaled = false
        }
        BitmapFactory.decodeResource(context.resources, resId, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inScaled = false
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val raw = BitmapFactory.decodeResource(context.resources, resId, opts) ?: return null
        scaleDownIfNeeded(raw, maxDimPx)
    }.getOrNull()

    private fun decodeBoundedFileBitmap(path: String, maxDimPx: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val raw = BitmapFactory.decodeFile(path, opts) ?: return null
        scaleDownIfNeeded(raw, maxDimPx)
    }.getOrNull()

    private fun computeInSampleSize(width: Int, height: Int, maxDimPx: Int): Int {
        var sample = 1
        while (max(width / sample, height / sample) > maxDimPx * 2) {
            sample *= 2
        }
        return sample
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimPx: Int): Bitmap {
        val maxSide = max(bitmap.width, bitmap.height)
        if (maxSide <= maxDimPx) return bitmap
        val ratio = maxDimPx.toFloat() / maxSide.toFloat()
        val dstW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val dstH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, dstW, dstH, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }
}
