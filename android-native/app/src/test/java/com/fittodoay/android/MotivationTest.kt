package com.fittodoay.android

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MotivationTest {
    private val week = """{"joined":true,"week_start":"2026-12-21","me":{"done":3,"planned":4,"streak":6},
        "ranking":[{"id":1,"name":"А","avatar_url":null,"done":2,"planned":2,"percent":100,"rank":1},
        {"id":2,"name":"Б","done":3,"planned":3,"percent":100,"rank":1}],
        "challenges":[{"id":7,"title":"Цель","kind":"team","goal":10,"start":"2026-12-21","end":"2026-12-27",
        "status":"active","pending":2,"members":[{"id":1,"name":"А","done":2},{"id":2,"name":"Б","done":3}]}],
        "awards":[{"title":"Серия","description":"Шесть недель","earned":true}]}"""

    @Test fun respectsServerTiesAndCountsOnlyIncomingInvitations() {
        val data = parseMotivation(JSONObject(week))
        assertEquals(75, data.percent)
        assertEquals(0, data.copy(planned = 0).percent)
        assertEquals(100, data.copy(done = 8).percent)
        assertEquals(listOf(1, 1), data.ranking.map { it.rank })
        assertEquals("", data.ranking.first().avatar)
        assertTrue(data.awards.single().earned)
        assertEquals(2, data.badge(2))
        val invite = parseMotivation(JSONObject(week.replace("active", "invited")))
        assertEquals(3, invite.badge(2))
        assertEquals(1, invite.badge(0))
    }

    @Test fun teamPoolsButRaceShowsLeader() {
        val game = parseMotivation(JSONObject(week)).challenges.single()
        assertEquals(5, game.done)
        assertEquals(3, game.copy(kind = ChallengeKind.RACE).done)
        assertEquals(2, game.copy(kind = ChallengeKind.PERSONAL, members = game.members.take(1)).done)
    }

    @Test fun consentCreationAndBothResponsesUseSocialContract() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = Api(server.url("/").toString().trimEnd('/')) { "test" }
            server.enqueue(MockResponse().setBody(week))
            assertEquals(6, api.motivation(1).streak)
            assertEquals("/api/social/motivation/?week=1", server.takeRequest().path)
            suspend fun post(action: MotivationAction, expected: String): JSONObject {
                server.enqueue(MockResponse().setBody("{}"))
                api.submitMotivation(action)
                val request = server.takeRequest()
                assertEquals("POST", request.method)
                assertEquals("/api/social/motivation/$expected/", request.path)
                return JSONObject(request.body.readUtf8())
            }
            for (choice in listOf(true, false)) {
                assertEquals(choice, post(MotivationAction.Ranking(choice), "ranking").getBoolean("joined"))
                assertEquals(choice, post(MotivationAction.Respond(7, choice), "challenges/7/respond").getBoolean("accept"))
            }
            for (kind in ChallengeKind.entries) {
                val ids = if (kind == ChallengeKind.PERSONAL) emptySet() else setOf(42, 51)
                val body = post(MotivationAction.Create("  Цель  ", kind, kind.goals.first(), ids), "challenges")
                assertEquals("Цель", body.getString("title"))
                assertEquals(kind.name.lowercase(), body.getString("kind"))
                assertEquals(kind.goals.first(), body.getInt("goal"))
                val sent = body.getJSONArray("friend_ids")
                assertEquals(ids.toList(), (0 until sent.length()).map { sent.getInt(it) })
            }
        }
    }
}
