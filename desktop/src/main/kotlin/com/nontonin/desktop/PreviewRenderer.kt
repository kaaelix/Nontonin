package com.nontonin.desktop

import androidx.compose.foundation.background
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) = runBlocking {
    val outDir = File(args.firstOrNull() ?: "/tmp/nontonin-desktop-preview").apply { mkdirs() }
    println("Loading live Nontonin home catalog...")
    val homeRaw = NontoninDesktopApi.loadHome()
    println("Loaded hero=${homeRaw.hero.size}, topTrending=${homeRaw.topTrending.size}, topSeries=${homeRaw.topSeries.size}, movies=${homeRaw.trendingMovies.size}, series=${homeRaw.trendingSeries.size}, anime=${homeRaw.anime.size}")

    val firstHero = homeRaw.hero.firstOrNull()
    val detailBase = firstHero?.let { NontoninDesktopApi.loadDetail(it) }
    val srcRes = firstHero?.let { DesktopScraper.resolveItemSource(it) }
    val scraped = srcRes?.detail
    val detail = detailBase?.copy(
        scraped = scraped,
        sourceStatus = srcRes?.status ?: DesktopSourceStatus.NOT_FOUND,
        sourceMessage = srcRes?.message.orEmpty(),
        sourceBlockedUrl = srcRes?.blockedUrl.orEmpty(),
        trailerKey = detailBase.trailerKey.ifBlank { scraped?.trailerKey.orEmpty() }
    )
    // Inject hydrated English logo/title back into hero[0] so screenshot shows the real title logo!
    val home = if (detail != null && homeRaw.hero.isNotEmpty()) {
        val patchedHero = listOf(detail.item) + homeRaw.hero.drop(1)
        homeRaw.copy(hero = patchedHero)
    } else homeRaw
    println("Hero title=${detail?.item?.title}, cert=${detail?.certification}, logo=${detail?.item?.logoUrl?.isNotBlank()}, recs=${detail?.recommendations?.size ?: 0}, srcStatus=${srcRes?.status}, servers=${scraped?.players?.size ?: 0}, seasons=${scraped?.seasons?.size ?: 0}, ytKey=${detail?.trailerKey}")

    // Grab a bright live frame from the R2/edge background trailer stream; fall back to HD backdrop if too dark
    val trailerKey = detail?.trailerKey.orEmpty()
    val heroTrailerFrame = if (trailerKey.isNotBlank()) {
        val url = NontoninDesktopApi.trailerMp4Url(trailerKey)
        println("Grabbing live trailer frame from $url ...")
        val candidates = listOf(18, 28, 36, 12)
        candidates.firstNotNullOfOrNull { sec ->
            val bmp = DesktopTrailerDecoder.grabSingleFrame(url, seekSec = sec) ?: return@firstNotNullOfOrNull null
            val pixels = IntArray(bmp.width * bmp.height)
            bmp.readPixels(pixels)
            var sumLuma = 0.0
            val step = maxOf(1, pixels.size / 2000)
            var count = 0
            var i = 0
            while (i < pixels.size) {
                val c = pixels[i]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                sumLuma += 0.2126 * r + 0.7152 * g + 0.0722 * b
                count++
                i += step
            }
            val avg = if (count > 0) sumLuma / count else 0.0
            println("  frame @ ${sec}s avgLuma=${"%.1f".format(avg)}")
            if (avg >= 42.0) bmp else null
        }
    } else null
    println("Trailer frame loaded=${heroTrailerFrame != null}")

    // Also capture a real series detail modal (with Season + Episodes + Server picker!)
    val firstSeries = home.trendingSeries.firstOrNull()
    val seriesDetail = firstSeries?.let { s ->
        val d = NontoninDesktopApi.loadDetail(s)
        val sr = DesktopScraper.resolveItemSource(s)
        d.copy(
            scraped = sr.detail,
            sourceStatus = sr.status,
            sourceMessage = sr.message,
            sourceBlockedUrl = sr.blockedUrl
        )
    }

    // Preload visible images into RAM cache so frame 1 renders sharp artwork!
    val urls = buildSet {
        home.hero.take(2).forEach {
            if (it.backdropUrl.isNotBlank()) add(it.backdropUrl)
            if (it.posterUrl.isNotBlank()) add(it.posterUrl)
        }
        home.topTrending.take(8).forEach { if (it.posterUrl.isNotBlank()) add(it.posterUrl) }
        home.topSeries.take(8).forEach { if (it.posterUrl.isNotBlank()) add(it.posterUrl) }
        home.trendingMovies.take(10).forEach { if (it.posterUrl.isNotBlank()) add(it.posterUrl) }
        detail?.item?.backdropUrl?.takeIf { it.isNotBlank() }?.let(::add)
        detail?.item?.logoUrl?.takeIf { it.isNotBlank() }?.let(::add)
        detail?.recommendations?.take(6)?.forEach { if (it.posterUrl.isNotBlank()) add(it.posterUrl) }
        seriesDetail?.item?.backdropUrl?.takeIf { it.isNotBlank() }?.let(::add)
        seriesDetail?.item?.logoUrl?.takeIf { it.isNotBlank() }?.let(::add)
    }
    println("Preloading ${urls.size} images...")
    coroutineScope {
        urls.map { url -> async { DesktopImageCache.load(url) } }.awaitAll()
    }

    fun renderPng(
        fileName: String,
        initialDetail: DesktopMediaDetail? = null,
        trailerFrame: androidx.compose.ui.graphics.ImageBitmap? = null
    ) {
        val scene = ImageComposeScene(
            width = 1360,
            height = 820,
            density = Density(1f)
        ) {
            NontoninDesktopTheme {
                NontoninDesktopApp(
                    shortcuts = emptyFlow(),
                    modifier = Modifier.background(DesktopColors.Bg),
                    initialHomeData = home,
                    initialSelectedDetail = initialDetail,
                    preloadedHeroTrailerFrame = trailerFrame
                )
            }
        }
        try {
            var img = scene.render(nanoTime = 0L)
            repeat(5) { step ->
                img = scene.render(nanoTime = (step + 1) * 16_000_000L)
            }
            val data = img.encodeToData(EncodedImageFormat.PNG, 95)
                ?: error("Failed to encode PNG for $fileName")
            val target = File(outDir, fileName)
            target.writeBytes(data.bytes)
            println("Saved ${target.absolutePath} (${target.length()} bytes)")
        } finally {
            scene.close()
        }
    }

    renderPng("desktop_home.png", initialDetail = null, trailerFrame = heroTrailerFrame)
    if (detail != null) {
        renderPng("desktop_detail.png", initialDetail = detail)
    }
    if (seriesDetail != null && (seriesDetail.scraped?.seasons?.isNotEmpty() == true)) {
        renderPng("desktop_series_detail.png", initialDetail = seriesDetail)
    }
}
