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
import com.example.engine.SpeedPreset
import com.example.ui.components.formatDurationMs
import java.io.File
import kotlin.math.roundToInt

object PurrMoNotifications {

    const val CHANNEL_PROGRESS_ID = "purrmo_rendering_progress"
    const val CHANNEL_COMPLETE_ID = "purrmo_render_complete"

    const val NOTIFICATION_ID_PROGRESS = 1001
    const val NOTIFICATION_ID_COMPLETE = 1002

    const val EXTRA_OPEN_CLIP_ID = "extra_open_clip_id"

    private const val BERRY_ROSE_ARGB = 0xFFD84B7E.toInt()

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

    fun buildProgressNotification(
        context: Context,
        clipTitle: String,
        progress: RenderProgress,
    ): Notification {
        ensureChannels(context)
        val pct = (progress.fraction * 100f).roundToInt().coerceIn(0, 100)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val cancelIntent = Intent(context, SlowMoRenderService::class.java).apply {
            action = SlowMoRenderService.ACTION_CANCEL_RENDER
        }
        val cancelPending = PendingIntent.getService(
            context,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val catAvatar = decodeDrawableBitmap(context, R.drawable.img_purrmo_rendering_cat, 192)
        val subLine = "$pct% · ${progress.generatedOutputFrames} smooth frames · Safe to lock screen"

        return NotificationCompat.Builder(context, CHANNEL_PROGRESS_ID)
            .setSmallIcon(R.drawable.ic_cat_notif)
            .setLargeIcon(catAvatar)
            .setColor(BERRY_ROSE_ARGB)
            .setContentTitle(context.getString(R.string.notif_progress_title))
            .setContentText("$clipTitle · $pct% woven")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("$clipTitle\n$subLine\n${progress.stageLabel}"),
            )
            .setProgress(100, pct, progress.fraction <= 0.02f)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openPending)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.action_cancel_render),
                cancelPending,
            )
            .build()
    }

    fun postCompletionNotification(
        context: Context,
        clip: SlowMoClipEntity,
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val openClipIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_CLIP_ID, clip.id)
        }
        val openPending = PendingIntent.getActivity(
            context,
            (clip.id % 10_000L).toInt() + 100,
            openClipIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val speedLabel = SpeedPreset.fromFactor(clip.speedFactor).label
        val durationLabel = formatDurationMs(clip.outputDurationMs)
        val cuteBody = "\"${clip.title}\" is now $durationLabel of silky $speedLabel slow motion! Tap to watch, save & share ✨"

        val previewBitmap = loadClipThumbOrFallback(context, clip.thumbnailPath)
        val catIcon = decodeDrawableBitmap(context, R.drawable.ic_purrmo_logo, 160)

        val builder = NotificationCompat.Builder(context, CHANNEL_COMPLETE_ID)
            .setSmallIcon(R.drawable.ic_cat_notif)
            .setLargeIcon(catIcon ?: previewBitmap)
            .setColor(BERRY_ROSE_ARGB)
            .setContentTitle(context.getString(R.string.notif_complete_title))
            .setContentText(cuteBody)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(openPending)

        if (previewBitmap != null) {
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(previewBitmap)
                    .bigLargeIcon(catIcon)
                    .setSummaryText(cuteBody),
            )
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(cuteBody))
        }

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_COMPLETE, builder.build())
        }
    }

    fun postErrorNotification(
        context: Context,
        errorMessage: String,
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            2,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE_ID)
            .setSmallIcon(R.drawable.ic_cat_notif)
            .setColor(BERRY_ROSE_ARGB)
            .setContentTitle(context.getString(R.string.notif_error_title))
            .setContentText(errorMessage)
            .setStyle(NotificationCompat.BigTextStyle().bigText(errorMessage))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_COMPLETE, notification)
        }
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

    private fun loadClipThumbOrFallback(context: Context, thumbnailPath: String): Bitmap? {
        if (thumbnailPath.isNotBlank()) {
            val file = File(thumbnailPath)
            if (file.exists()) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
                    return BitmapFactory.decodeFile(file.absolutePath, opts)
                }
            }
        }
        return decodeDrawableBitmap(context, R.drawable.img_purrmo_hero_cat, 512)
    }

    private fun decodeDrawableBitmap(context: Context, resId: Int, maxDim: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(context.resources, resId, bounds)
            var sample = 1
            while (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeResource(context.resources, resId, opts)
        }.getOrNull()
    }
}
