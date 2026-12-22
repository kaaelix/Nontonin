package com.nontonin.app

import android.content.Context
import android.content.SharedPreferences

object AppSettings {
    private const val PREFS = "mirunema_settings"
    private const val LEGACY_PREFS = "lk21_prefs"
    private const val LEGACY_AUTO_NATIVE = "auto_native"

    const val KEY_AUTO_NATIVE = "auto_native"
    const val KEY_DEFAULT_QUALITY = "default_quality"
    const val KEY_PREFERRED_SERVER = "preferred_server"
    const val KEY_DEFAULT_SPEED = "default_speed"
    const val KEY_AUTO_LANDSCAPE = "auto_landscape"
    const val KEY_AUTO_NEXT_EP = "auto_next_episode"
    const val KEY_REMEMBER_RESUME = "remember_resume"

    const val KEY_SWIPE_GESTURES = "swipe_gestures"
    const val KEY_DOUBLE_TAP_PAUSE = "double_tap_pause"
    const val KEY_SEEK_STEP_SEC = "seek_step_sec"

    const val KEY_STRICT_POPUP_SHIELD = "strict_popup_shield"
    const val KEY_BLOCK_AD_HOSTS = "block_ad_hosts"
    const val KEY_DOH_PROVIDER = "doh_provider"
    const val KEY_DOH_WEB_STREAMS = "doh_web_streams"

    const val KEY_LIVE_SUGGESTIONS = "live_suggestions"
    const val KEY_CONTINUE_WATCHING = "continue_watching"
    const val KEY_SAVE_SEARCH_HISTORY = "save_search_history"
    const val KEY_AUTO_SUBTITLES = "auto_subtitles"

    const val KEY_API_MODE = "lk21_api_mode"
    const val KEY_LK21_BASE_URL = "lk21_base_url"
    const val KEY_SERIES_BASE_URL = "series_base_url"
    const val KEY_CUSTOM_API_URL = "custom_api_url"
    const val KEY_API_BRIDGE_TOKEN = "api_bridge_token"
    const val KEY_PREVIEW_TV_MODE = "preview_tv_mode"
    const val KEY_TMDB_API_KEY = "tmdb_api_key"
    const val KEY_HERO_VIDEO_BG = "hero_video_bg"
    const val KEY_HERO_TRAILER_AUDIO_ON = "hero_trailer_audio_on"
    const val KEY_TRAILER_API_URL = "trailer_api_url"

    const val DEFAULT_TMDB_API_KEY = ""
    const val DEFAULT_TMDB_PROXY_BASE = "https://nontonin.sera.ai.id/3"
    const val DEFAULT_YTDLP_API_URL = "https://ytdlpyton.nvlgroup.my.id/download/ytmp4"
    const val DEFAULT_YTDLP_API_KEY = ""

    const val API_MODE_DIRECT = "direct"
    const val API_MODE_WORKER = "worker"
    const val API_MODE_REST = "rest"

    const val DEFAULT_LK21_BASE_URL = "https://lk21.de"
    const val DEFAULT_SERIES_BASE_URL = "https://tv1.nontondrama.vip"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun autoNativePlayer(context: Context): Boolean {
        val p = prefs(context)
        if (!p.contains(KEY_AUTO_NATIVE)) {
            val legacy = context.applicationContext
                .getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
                .getBoolean(LEGACY_AUTO_NATIVE, true)
            p.edit().putBoolean(KEY_AUTO_NATIVE, legacy).apply()
            return legacy
        }
        return p.getBoolean(KEY_AUTO_NATIVE, true)
    }

    fun setAutoNativePlayer(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_NATIVE, enabled).apply()
        context.applicationContext
            .getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(LEGACY_AUTO_NATIVE, enabled).apply()
    }

    fun defaultQuality(context: Context): String =
        prefs(context).getString(KEY_DEFAULT_QUALITY, "Auto") ?: "Auto"

    fun setDefaultQuality(context: Context, quality: String) {
        prefs(context).edit().putString(KEY_DEFAULT_QUALITY, quality).apply()
    }

    fun preferredServer(context: Context): String =
        prefs(context).getString(KEY_PREFERRED_SERVER, "P2P") ?: "P2P"

    fun setPreferredServer(context: Context, server: String) {
        prefs(context).edit().putString(KEY_PREFERRED_SERVER, server).apply()
    }

    fun defaultSpeed(context: Context): Float =
        prefs(context).getFloat(KEY_DEFAULT_SPEED, 1.0f)

    fun setDefaultSpeed(context: Context, speed: Float) {
        prefs(context).edit().putFloat(KEY_DEFAULT_SPEED, speed).apply()
    }

    fun autoLandscapeOnPlay(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_LANDSCAPE, true)

    fun setAutoLandscapeOnPlay(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_LANDSCAPE, enabled).apply()
    }

    fun autoNextEpisode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_NEXT_EP, true)

    fun setAutoNextEpisode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_NEXT_EP, enabled).apply()
    }

    fun rememberResumePosition(context: Context): Boolean =
        prefs(context).getBoolean(KEY_REMEMBER_RESUME, true)

    fun setRememberResumePosition(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_REMEMBER_RESUME, enabled).apply()
    }

    fun swipeGesturesEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SWIPE_GESTURES, true)

    fun setSwipeGesturesEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SWIPE_GESTURES, enabled).apply()
    }

    fun doubleTapCenterPause(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DOUBLE_TAP_PAUSE, true)

    fun setDoubleTapCenterPause(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DOUBLE_TAP_PAUSE, enabled).apply()
    }

    fun seekStepSeconds(context: Context): Int =
        prefs(context).getInt(KEY_SEEK_STEP_SEC, 10).coerceIn(5, 60)

    fun setSeekStepSeconds(context: Context, sec: Int) {
        prefs(context).edit().putInt(KEY_SEEK_STEP_SEC, sec).apply()
    }

    fun strictPopupShield(context: Context): Boolean =
        prefs(context).getBoolean(KEY_STRICT_POPUP_SHIELD, true)

    fun setStrictPopupShield(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_STRICT_POPUP_SHIELD, enabled).apply()
    }

    fun blockAdHosts(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BLOCK_AD_HOSTS, true)

    fun setBlockAdHosts(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BLOCK_AD_HOSTS, enabled).apply()
    }

    fun liveSearchSuggestions(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LIVE_SUGGESTIONS, true)

    fun setLiveSearchSuggestions(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LIVE_SUGGESTIONS, enabled).apply()
    }

    fun showContinueWatching(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CONTINUE_WATCHING, true)

    fun setShowContinueWatching(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CONTINUE_WATCHING, enabled).apply()
    }

    fun saveSearchHistory(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SAVE_SEARCH_HISTORY, true)

    fun setSaveSearchHistory(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SAVE_SEARCH_HISTORY, enabled).apply()
    }

    fun autoAttachSubtitles(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_SUBTITLES, true)

    fun setAutoAttachSubtitles(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_SUBTITLES, enabled).apply()
    }

    fun dohProvider(context: Context): String =
        prefs(context).getString(KEY_DOH_PROVIDER, DohNetwork.PROVIDER_CLOUDFLARE)
            ?: DohNetwork.PROVIDER_CLOUDFLARE

    fun setDohProvider(context: Context, provider: String) {
        prefs(context).edit().putString(KEY_DOH_PROVIDER, provider).apply()
    }

    fun dohProxyWebStreams(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DOH_WEB_STREAMS, true)

    fun setDohProxyWebStreams(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DOH_WEB_STREAMS, enabled).apply()
    }

    fun apiMode(context: Context): String =
        prefs(context).getString(KEY_API_MODE, API_MODE_DIRECT) ?: API_MODE_DIRECT

    fun setApiMode(context: Context, mode: String) {
        prefs(context).edit().putString(KEY_API_MODE, mode).apply()
    }

    fun lk21BaseUrl(context: Context): String =
        (prefs(context).getString(KEY_LK21_BASE_URL, DEFAULT_LK21_BASE_URL) ?: DEFAULT_LK21_BASE_URL)
            .trim().ifEmpty { DEFAULT_LK21_BASE_URL }.trimEnd('/')

    fun setLk21BaseUrl(context: Context, url: String) {
        val clean = url.trim().ifEmpty { DEFAULT_LK21_BASE_URL }.trimEnd('/')
        prefs(context).edit().putString(KEY_LK21_BASE_URL, clean).apply()
    }

    fun seriesBaseUrl(context: Context): String =
        (prefs(context).getString(KEY_SERIES_BASE_URL, DEFAULT_SERIES_BASE_URL) ?: DEFAULT_SERIES_BASE_URL)
            .trim().ifEmpty { DEFAULT_SERIES_BASE_URL }.trimEnd('/')

    fun setSeriesBaseUrl(context: Context, url: String) {
        val clean = url.trim().ifEmpty { DEFAULT_SERIES_BASE_URL }.trimEnd('/')
        prefs(context).edit().putString(KEY_SERIES_BASE_URL, clean).apply()
    }

    fun customApiBaseUrl(context: Context): String =
        (prefs(context).getString(KEY_CUSTOM_API_URL, "") ?: "").trim().trimEnd('/')

    fun setCustomApiBaseUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_CUSTOM_API_URL, url.trim().trimEnd('/')).apply()
    }

    fun apiBridgeToken(context: Context): String =
        (prefs(context).getString(KEY_API_BRIDGE_TOKEN, "") ?: "").trim()

    fun setApiBridgeToken(context: Context, token: String) {
        prefs(context).edit().putString(KEY_API_BRIDGE_TOKEN, token.trim()).apply()
    }

    fun apiModeShortLabel(context: Context): String = when (apiMode(context)) {
        API_MODE_WORKER -> "API-WORKER"
        API_MODE_REST -> "API-REST"
        else -> "DIRECT"
    }

    fun previewTvMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PREVIEW_TV_MODE, false)

    fun setPreviewTvMode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PREVIEW_TV_MODE, enabled).apply()
    }

    fun tmdbApiKey(context: Context): String =
        (prefs(context).getString(KEY_TMDB_API_KEY, DEFAULT_TMDB_API_KEY) ?: DEFAULT_TMDB_API_KEY).trim()

    fun setTmdbApiKey(context: Context, key: String) {
        prefs(context).edit().putString(KEY_TMDB_API_KEY, key.trim()).apply()
        TmdbClient.clearCache()
    }

    fun heroVideoBgEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HERO_VIDEO_BG, true)

    fun setHeroVideoBgEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HERO_VIDEO_BG, enabled).apply()
    }

    fun heroTrailerAudioOn(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HERO_TRAILER_AUDIO_ON, true)

    fun setHeroTrailerAudioOn(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HERO_TRAILER_AUDIO_ON, enabled).apply()
    }

    fun trailerApiUrl(context: Context): String =
        (prefs(context).getString(KEY_TRAILER_API_URL, "") ?: "").trim().trimEnd('/')

    fun setTrailerApiUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_TRAILER_API_URL, url.trim().trimEnd('/')).apply()
        TrailerStreamResolver.clearCache()
    }
}
