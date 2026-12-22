package com.nontonin.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

object TvChannelsHelper {
    private const val TAG = "MirunemaTvChannels"
    private const val PREFS = "mirunema_tv_channels"
    private const val KEY_REC_CHANNEL_ID = "ch_rec_id"
    private const val KEY_SERIES_CHANNEL_ID = "ch_series_id"
    private const val KEY_ANIME_CHANNEL_ID = "ch_anime_id"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"

    private const val PROV_RECOMMENDED = "mirunema_recommended"
    private const val PROV_SERIES = "mirunema_series"
    private const val PROV_ANIME = "mirunema_anime"

    private val syncing = AtomicBoolean(false)

    fun syncInBackground(
        context: Context,
        featuredSeed: List<MovieItem>? = null,
        force: Boolean = false,
        onDone: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        if (!force && !UiStyle.isTv(appCtx)) {
            onDone?.invoke()
            return
        }
        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_SYNC_MS, 0L)
        if (!force && featuredSeed == null && System.currentTimeMillis() - last < 30 * 60_000L) {
            onDone?.invoke()
            return
        }
        if (!syncing.compareAndSet(false, true)) {
            onDone?.invoke()
            return
        }

        Lk21Client.executor.execute {
            try {
                val recItems = if (!featuredSeed.isNullOrEmpty()) {
                    featuredSeed
                } else {
                    Lk21Client.fetchFeatured()
                }
                if (recItems.isNotEmpty()) {
                    syncChannel(
                        appCtx,
                        prefKey = KEY_REC_CHANNEL_ID,
                        providerId = PROV_RECOMMENDED,
                        displayName = "Nontonin · Recommended",
                        items = recItems.take(15),
                        makeDefaultBrowsable = true
                    )
                }

                val seriesItems = Lk21Client.fetchSeriesPopular(1)
                    .ifEmpty { Lk21Client.fetchSeriesLatest(1) }
                if (seriesItems.isNotEmpty()) {
                    syncChannel(
                        appCtx,
                        prefKey = KEY_SERIES_CHANNEL_ID,
                        providerId = PROV_SERIES,
                        displayName = "Nontonin · Popular Series",
                        items = seriesItems.take(15),
                        makeDefaultBrowsable = false
                    )
                }

                val animeItems = AnimasuClient.fetchLatest(1)
                if (animeItems.isNotEmpty()) {
                    syncChannel(
                        appCtx,
                        prefKey = KEY_ANIME_CHANNEL_ID,
                        providerId = PROV_ANIME,
                        displayName = "Nontonin · Anime",
                        items = animeItems.take(15),
                        makeDefaultBrowsable = false
                    )
                }

                syncWatchNext(appCtx)
                prefs.edit().putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis()).apply()
            } catch (t: Throwable) {
                Log.e(TAG, "syncInBackground failed", t)
            } finally {
                syncing.set(false)
                onDone?.invoke()
            }
        }
    }

    fun syncWatchNextInBackground(context: Context) {
        val appCtx = context.applicationContext
        if (!UiStyle.isTv(appCtx)) return
        Lk21Client.executor.execute {
            try {
                syncWatchNext(appCtx)
            } catch (t: Throwable) {
                Log.e(TAG, "syncWatchNext failed", t)
            }
        }
    }

    private fun syncChannel(
        context: Context,
        prefKey: String,
        providerId: String,
        displayName: String,
        items: List<MovieItem>,
        makeDefaultBrowsable: Boolean
    ) {
        val channelId = ensureChannel(context, prefKey, providerId, displayName, makeDefaultBrowsable)
        if (channelId <= 0L) return

        val cr = context.contentResolver
        val channelProgramsUri = TvContract.buildPreviewProgramsUriForChannel(channelId)
        try {
            cr.delete(channelProgramsUri, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "Delete preview programs failed for channel $channelId", t)
        }

        val total = items.size
        items.forEachIndexed { idx, item ->
            if (item.link.isBlank() || item.title.isBlank()) return@forEachIndexed
            val subtitle = listOfNotNull(
                item.year?.takeIf { it.isNotBlank() },
                item.quality?.takeIf { it.isNotBlank() },
                item.rating?.takeIf { it.isNotBlank() }?.let { "★ $it" },
                item.duration?.takeIf { it.isNotBlank() }
            ).joinToString(" · ")

            val cv = ContentValues().apply {
                put(TvContract.PreviewPrograms.COLUMN_CHANNEL_ID, channelId)
                put(
                    TvContract.PreviewPrograms.COLUMN_TYPE,
                    if (item.isSeries) TvContract.PreviewPrograms.TYPE_TV_SERIES
                    else TvContract.PreviewPrograms.TYPE_MOVIE
                )
                put(TvContract.PreviewPrograms.COLUMN_BROWSABLE, 1)
                put(TvContract.PreviewPrograms.COLUMN_SEARCHABLE, 1)
                put(TvContract.PreviewPrograms.COLUMN_TRANSIENT, 0)
                put(TvContract.PreviewPrograms.COLUMN_TITLE, item.title)
                if (subtitle.isNotBlank()) {
                    put(TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION, subtitle)
                }
                if (!item.thumbnail.isNullOrBlank()) {
                    put(TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI, item.thumbnail)
                    put(TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI, item.thumbnail)
                }
                put(
                    TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO,
                    TvContract.PreviewPrograms.ASPECT_RATIO_2_3
                )
                put(
                    TvContract.PreviewPrograms.COLUMN_THUMBNAIL_ASPECT_RATIO,
                    TvContract.PreviewPrograms.ASPECT_RATIO_2_3
                )
                put(TvContract.PreviewPrograms.COLUMN_INTENT_URI, buildDetailIntentUri(item))
                put(TvContract.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, item.link)
                put(TvContract.PreviewPrograms.COLUMN_WEIGHT, total - idx)
            }
            try {
                cr.insert(TvContract.PreviewPrograms.CONTENT_URI, cv)
            } catch (t: Throwable) {
                Log.w(TAG, "Insert preview program failed: ${item.title}", t)
            }
        }
    }

    private fun ensureChannel(
        context: Context,
        prefKey: String,
        providerId: String,
        displayName: String,
        makeDefaultBrowsable: Boolean
    ): Long {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cr = context.contentResolver

        var channelId = findExistingChannelId(context, providerId)
        if (channelId <= 0L) {
            val stored = prefs.getLong(prefKey, -1L)
            if (stored > 0L && channelExists(context, stored)) {
                channelId = stored
            }
        }

        val homeUri = Intent(context, MainActivity::class.java)
            .apply { action = Intent.ACTION_MAIN }
            .toUri(Intent.URI_INTENT_SCHEME)

        val cv = ContentValues().apply {
            put(TvContract.Channels.COLUMN_TYPE, TvContract.Channels.TYPE_PREVIEW)
            put(TvContract.Channels.COLUMN_DISPLAY_NAME, displayName)
            put(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI, homeUri)
            put(TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID, providerId)
        }

        if (channelId > 0L) {
            try {
                cr.update(TvContract.buildChannelUri(channelId), cv, null, null)
            } catch (_: Throwable) {}
            prefs.edit().putLong(prefKey, channelId).apply()
            return channelId
        }

        val inserted = try {
            cr.insert(TvContract.Channels.CONTENT_URI, cv)
        } catch (t: Throwable) {
            Log.w(TAG, "Insert channel failed: $displayName", t)
            null
        } ?: return -1L

        channelId = try {
            ContentUris.parseId(inserted)
        } catch (_: Throwable) {
            -1L
        }
        if (channelId <= 0L) return -1L

        prefs.edit().putLong(prefKey, channelId).apply()
        writeChannelLogo(context, channelId)

        if (makeDefaultBrowsable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                TvContract.requestChannelBrowsable(context, channelId)
            } catch (_: Throwable) {
            }
        }
        return channelId
    }

    private fun findExistingChannelId(context: Context, providerId: String): Long {
        return try {
            context.contentResolver.query(
                TvContract.Channels.CONTENT_URI,
                arrayOf(TvContract.Channels._ID, TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID),
                null,
                null,
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(TvContract.Channels._ID)
                val provCol = cursor.getColumnIndex(TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID)
                while (cursor.moveToNext()) {
                    if (provCol >= 0 && cursor.getString(provCol) == providerId && idCol >= 0) {
                        return cursor.getLong(idCol)
                    }
                }
                -1L
            } ?: -1L
        } catch (_: Throwable) {
            -1L
        }
    }

    private fun channelExists(context: Context, channelId: Long): Boolean {
        return try {
            context.contentResolver.query(
                TvContract.buildChannelUri(channelId),
                arrayOf(TvContract.Channels._ID),
                null,
                null,
                null
            )?.use { it.moveToFirst() } == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun writeChannelLogo(context: Context, channelId: Long) {
        try {
            val drawable = context.getDrawable(R.drawable.ic_launcher) ?: return
            val size = 80
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            val logoUri = TvContract.buildChannelLogoUri(channelId)
            context.contentResolver.openOutputStream(logoUri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bmp.recycle()
        } catch (_: Throwable) {
        }
    }

    private fun syncWatchNext(context: Context) {
        val records = WatchHistoryStore.list(context)
            .filter { it.mediaLink.isNotBlank() && it.title.isNotBlank() && it.positionMs > 0L }
            .take(8)

        val cr = context.contentResolver
        try {
            cr.delete(TvContract.WatchNextPrograms.CONTENT_URI, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "Delete watch next failed", t)
        }

        for (rec in records) {
            val item = MovieItem(
                title = rec.title,
                link = rec.mediaLink,
                thumbnail = rec.thumbnail.takeIf { it.isNotBlank() },
                rating = null,
                year = null,
                quality = null,
                duration = null,
                isSeries = rec.isSeries
            )
            val desc = if (rec.isSeries && rec.episodeNo > 0) {
                "S${rec.season.ifBlank { "1" }} E${rec.episodeNo} · ${WatchHistoryStore.formatTime(rec.positionMs)}"
            } else {
                "Resume at ${WatchHistoryStore.formatTime(rec.positionMs)}"
            }
            val cv = ContentValues().apply {
                put(
                    TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
                    TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE
                )
                put(
                    TvContract.WatchNextPrograms.COLUMN_TYPE,
                    if (rec.isSeries) TvContract.WatchNextPrograms.TYPE_TV_SERIES
                    else TvContract.WatchNextPrograms.TYPE_MOVIE
                )
                put(TvContract.WatchNextPrograms.COLUMN_BROWSABLE, 1)
                put(TvContract.WatchNextPrograms.COLUMN_SEARCHABLE, 1)
                put(TvContract.WatchNextPrograms.COLUMN_TITLE, rec.title)
                put(TvContract.WatchNextPrograms.COLUMN_SHORT_DESCRIPTION, desc)
                if (rec.thumbnail.isNotBlank()) {
                    put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI, rec.thumbnail)
                    put(TvContract.WatchNextPrograms.COLUMN_THUMBNAIL_URI, rec.thumbnail)
                }
                put(
                    TvContract.WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO,
                    TvContract.WatchNextPrograms.ASPECT_RATIO_2_3
                )
                put(
                    TvContract.WatchNextPrograms.COLUMN_THUMBNAIL_ASPECT_RATIO,
                    TvContract.WatchNextPrograms.ASPECT_RATIO_2_3
                )
                put(TvContract.WatchNextPrograms.COLUMN_INTENT_URI, buildDetailIntentUri(item))
                put(TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, rec.mediaLink)
                put(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, rec.positionMs.toInt())
                if (rec.durationMs > 0L) {
                    put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, rec.durationMs.toInt())
                }
                put(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, rec.updatedAt)
            }
            try {
                cr.insert(TvContract.WatchNextPrograms.CONTENT_URI, cv)
            } catch (t: Throwable) {
                Log.w(TAG, "Insert watch next failed: ${rec.title}", t)
            }
        }
    }

    private fun buildDetailIntentUri(item: MovieItem): String {
        val uri = Uri.Builder()
            .scheme("mirunema")
            .authority("detail")
            .appendQueryParameter("title", item.title)
            .appendQueryParameter("link", item.link)
            .appendQueryParameter("thumbnail", item.thumbnail ?: "")
            .appendQueryParameter("rating", item.rating ?: "")
            .appendQueryParameter("year", item.year ?: "")
            .appendQueryParameter("quality", item.quality ?: "")
            .appendQueryParameter("isSeries", item.isSeries.toString())
            .build()
        return Intent(Intent.ACTION_VIEW, uri).toUri(Intent.URI_INTENT_SCHEME)
    }
}
