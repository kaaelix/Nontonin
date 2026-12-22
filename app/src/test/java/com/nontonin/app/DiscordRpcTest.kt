package com.nontonin.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@Config(sdk = [34])
class DiscordRpcTest {

    @Test
    fun buildsValidEnglishWatchingPayloadWithTimestamps() {
        val nowMs = 1_700_000_000_000L
        val raw = DiscordPresenceClient.buildPresencePayloadJson(
            title = "Dune: Part Two",
            details = "Dune: Part Two",
            state = "Movie",
            playing = true,
            positionMs = 60_000L,
            durationMs = 2_700_000L,
            nowMs = nowMs,
            largeImageAsset = "mp:external/abc/https/image.tmdb.org/t/p/w500/poster.jpg",
            largeImageText = "Dune: Part Two",
            applicationId = DiscordAccountStore.DEFAULT_APPLICATION_ID
        )
        val root = JSONObject(raw)
        assertEquals(3, root.getInt("op"))
        val act = root.getJSONObject("d").getJSONArray("activities").getJSONObject(0)
        assertEquals(3, act.getInt("type")) // WATCHING
        assertEquals("Dune: Part Two", act.getString("name"))
        assertEquals(DiscordAccountStore.DEFAULT_APPLICATION_ID, act.getString("application_id"))
        assertEquals("Dune: Part Two", act.getString("details"))
        assertEquals("Movie", act.getString("state"))
        val assets = act.getJSONObject("assets")
        assertEquals("mp:external/abc/https/image.tmdb.org/t/p/w500/poster.jpg", assets.getString("large_image"))
        assertEquals("Dune: Part Two", assets.getString("large_text"))
        val ts = act.getJSONObject("timestamps")
        assertEquals(nowMs - 60_000L, ts.getLong("start"))
        assertEquals(nowMs - 60_000L + 2_700_000L, ts.getLong("end"))
        assertEquals(
            "mp:external/xyz/https/img.example.com/a.jpg",
            DiscordPresenceClient.parseKizzyAssetId("""{"id":"mp:external/xyz/https/img.example.com/a.jpg"}""")
        )
        assertEquals(
            null,
            DiscordPresenceClient.parseKizzyAssetId("""{"id":"mp:attachments/9292992/299292/test.png"}""")
        )

        val seriesRaw = DiscordPresenceClient.buildPresencePayloadJson(
            title = "Breaking Bad",
            details = "Breaking Bad",
            state = "Series · S1 E3",
            playing = true,
            positionMs = 12_000L,
            durationMs = 2_800_000L,
            nowMs = nowMs,
            applicationId = DiscordAccountStore.DEFAULT_APPLICATION_ID
        )
        val seriesAct = JSONObject(seriesRaw).getJSONObject("d").getJSONArray("activities").getJSONObject(0)
        assertEquals("Breaking Bad", seriesAct.getString("name"))
        assertEquals("Breaking Bad", seriesAct.getString("details"))
        assertEquals("Series · S1 E3", seriesAct.getString("state"))
    }

    @Test
    fun buildsValidClearPresencePayload() {
        val root = JSONObject(DiscordPresenceClient.buildClearPayloadJson())
        assertEquals(3, root.getInt("op"))
        assertEquals(0, root.getJSONObject("d").getJSONArray("activities").length())
        DiscordPresenceClient.clearPresence()
        assertEquals("Idle", DiscordPresenceClient.lastStatusText)
    }

    @Test
    fun storesMultipleAccountsAndTogglesIndependently() {
        val ctx = RuntimeEnvironment.getApplication()
        assertEquals("abc.def.ghi", DiscordAccountStore.sanitizeToken("  \"Bearer abc.def.ghi\"  "))
        assertEquals("abc.def.ghi", DiscordAccountStore.sanitizeToken("  \"\"abc.def.ghi\"\"\n"))
        DiscordAccountStore.addOrUpdate(ctx, "alice", "Alice", "tok_aaaaaaaaaaaaaaaaaaaaaa_1")
        DiscordAccountStore.addOrUpdate(ctx, "bob", "Bob", "tok_bbbbbbbbbbbbbbbbbbbbbb_2")
        DiscordAccountStore.setEnabled(ctx, true)

        val all = DiscordAccountStore.listAccounts(ctx)
        assertEquals(2, all.size)
        assertEquals(2, DiscordAccountStore.listEnabledAccounts(ctx).size)

        val bob = all.first { it.username == "bob" }
        DiscordAccountStore.toggleAccount(ctx, bob.id, false)
        assertEquals(1, DiscordAccountStore.listEnabledAccounts(ctx).size)

        DiscordAccountStore.removeAccount(ctx, bob.id)
        val remaining = DiscordAccountStore.listAccounts(ctx)
        assertEquals(1, remaining.size)
        assertTrue(remaining.first().username == "alice")
    }
}
