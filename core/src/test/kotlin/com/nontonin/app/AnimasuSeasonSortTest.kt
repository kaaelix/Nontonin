package com.nontonin.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AnimasuSeasonSortTest {

    @Test
    fun detectsRomanSeasonAndPartNumbers() {
        assertEquals("1", AnimasuClient.detectSeasonNumber("Overlord"))
        assertEquals("2", AnimasuClient.detectSeasonNumber("Mob Psycho 100 II"))
        assertEquals("3", AnimasuClient.detectSeasonNumber("Overlord III"))
        assertEquals("4", AnimasuClient.detectSeasonNumber("Overlord IV"))
        assertEquals("2", AnimasuClient.detectSeasonNumber("Tensei shitara Slime Datta Ken Season 2 Part 2"))
        assertEquals(2, AnimasuClient.detectPartNumber("Tensei shitara Slime Datta Ken Season 2 Part 2"))
        assertEquals(2, AnimasuClient.detectPartNumber("Attack on Titan Cour 2"))
        assertEquals("S2 · P2", AnimasuClient.formatSeasonBadge("Tensei shitara Slime Datta Ken Season 2 Part 2"))
        assertEquals("S4", AnimasuClient.formatSeasonBadge("Overlord IV"))
        assertEquals("Movie", AnimasuClient.formatSeasonBadge("Overlord Movie: Sei Oukoku-hen"))
        assertEquals("OVA", AnimasuClient.formatSeasonBadge("Slime OVA"))
        assertEquals("", AnimasuClient.formatSeasonBadge("Overlord"))
    }

    @Test
    fun sortsSeasonsChronologicallyIncludingPartsOvaAndMovies() {
        fun item(t: String, id: String, isSeries: Boolean = true) =
            MovieItem(t, id, null, "", "", "", "", isSeries = isSeries)
        val items = listOf(
            item("Overlord Movie", "m1", isSeries = false),
            item("Overlord IV", "s4"),
            item("Overlord Kanwa - Special", "sp"),
            item("Overlord Season 2 Part 2", "s2p2"),
            item("Overlord OVA", "ova"),
            item("Overlord", "s1"),
            item("Overlord Season 2", "s2"),
            item("Overlord III", "s3")
        )
        val sorted = items.sortedWith(
            compareBy<MovieItem>(
                { AnimasuClient.seasonSortKey(it, "Overlord").first },
                { AnimasuClient.seasonSortKey(it, "Overlord").second },
                { AnimasuClient.seasonSortKey(it, "Overlord").third }
            )
        ).map { it.link }
        assertEquals(listOf("s1", "s2", "s2p2", "s3", "s4", "sp", "ova", "m1"), sorted)
    }

    @Test
    fun decodesHexHtmlEntitiesInCleanText() {
        assertEquals("Status: Selesai ✓", Lk21Client.cleanText("Status: Selesai &#x2713;"))
        assertEquals("A - B", Lk21Client.cleanText("A &#8211; B"))
    }
}
