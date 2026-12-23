package com.nontonin.app

data class MovieItem(
    val title: String,
    val link: String,
    val thumbnail: String?,
    val rating: String?,
    val year: String?,
    val quality: String?,
    val duration: String?,
    val isSeries: Boolean
)

data class GenreItem(
    val name: String,
    val url: String
)

data class PlayerServer(
    val name: String,
    val server: String,
    val embedUrl: String,
    val referer: String
)

data class EpisodeItem(
    val season: String,
    val episodeNo: Int,
    val title: String,
    val url: String
)

data class MovieDetail(
    val title: String,
    val poster: String?,
    val synopsis: String,
    val tags: String,
    val details: String,
    val isSeries: Boolean,
    val players: List<PlayerServer>,
    val seasons: Map<String, List<EpisodeItem>>,
    val trailerYoutubeKey: String = "",
    val tmdbId: Int = 0,
    val backdropUrl: String = "",
    val logoUrl: String = "",
    val tmdbRating: String = ""
)
