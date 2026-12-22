package com.fittodoay.android

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.roundToInt

internal enum class ChallengeKind(val label: String, val hint: String, val goals: List<Int>) {
    PERSONAL("Личный", "Своя цель", listOf(2, 3, 4, 5)),
    RACE("Соревновательный", "Кто первым достигнет цели", listOf(2, 3, 4, 5)),
    TEAM("Командный", "Одна цель на всех", listOf(10, 15, 20))
}

internal data class Member(val id: Int, val name: String, val done: Int)
internal data class RankingEntry(val member: Member, val avatar: String, val planned: Int, val percent: Int, val rank: Int)
internal data class Award(val title: String, val description: String, val earned: Boolean)
internal data class Challenge(
    val id: Int, val title: String, val kind: ChallengeKind, val goal: Int,
    val start: String, val end: String, val status: String, val members: List<Member>, val pending: Int
) {
    val done get() = when (kind) {
        ChallengeKind.RACE -> members.maxOfOrNull { it.done } ?: 0
        ChallengeKind.PERSONAL -> members.firstOrNull()?.done ?: 0
        ChallengeKind.TEAM -> members.sumOf { it.done }
    }
}

internal data class Motivation(
    val joined: Boolean, val start: LocalDate, val done: Int, val planned: Int, val streak: Int,
    val ranking: List<RankingEntry>, val challenges: List<Challenge>, val awards: List<Award>
) {
    val percent get() = if (planned > 0) (100.0 * done / planned).roundToInt().coerceIn(0, 100) else 0
    val invitations = challenges.filter { it.status == "invited" }
    fun badge(unread: Int) = unread + invitations.size
}

internal fun parseMotivation(data: JSONObject): Motivation {
    fun member(row: JSONObject) = Member(row.getInt("id"),
        row.text("name").takeUnless { it.isBlank() || '@' in it } ?: "Пользователь", row.getInt("done"))
    val me = data.getJSONObject("me")
    val joined = data.getBoolean("joined")
    return Motivation(joined, LocalDate.parse(data.getString("week_start")), me.getInt("done"), me.getInt("planned"), me.getInt("streak"),
        if (!joined) emptyList() else data.array("ranking").map {
            RankingEntry(member(it), it.text("avatar_url"), it.getInt("planned"), it.getInt("percent"), it.getInt("rank"))
        },
        data.array("challenges").map {
            Challenge(it.getInt("id"), it.getString("title"), ChallengeKind.valueOf(it.getString("kind").uppercase()),
                it.getInt("goal"), it.getString("start"), it.getString("end"), it.getString("status"),
                it.array("members").map(::member), it.optInt("pending"))
        },
        data.array("awards").map { Award(it.getString("title"), it.getString("description"), it.getBoolean("earned")) })
}

private const val MOTIVATION = "/api/social/motivation/"
internal suspend fun Api.motivation(week: Int): Motivation {
    require(week in 0..1)
    return parseMotivation(call("$MOTIVATION?week=$week", useLocalFallback = false) as JSONObject)
}

internal sealed interface MotivationAction {
    data class Ranking(val joined: Boolean) : MotivationAction
    data class Respond(val id: Int, val accept: Boolean) : MotivationAction
    data class Create(val title: String, val kind: ChallengeKind, val goal: Int, val friends: Set<Int>) : MotivationAction
}

internal suspend fun Api.submitMotivation(action: MotivationAction) {
    val (path, body) = when (action) {
        is MotivationAction.Ranking -> "ranking/" to obj("joined" to action.joined)
        is MotivationAction.Respond -> "challenges/${action.id}/respond/" to obj("accept" to action.accept)
        is MotivationAction.Create -> with(action) {
            require(title.trim().length in 1..44 && goal in kind.goals)
            require((kind == ChallengeKind.PERSONAL) == friends.isEmpty() && friends.all { it > 0 })
            "challenges/" to obj("title" to title.trim(), "kind" to kind.name.lowercase(),
                "goal" to goal, "friend_ids" to JSONArray(friends))
        }
    }
    call(MOTIVATION + path, "POST", body, useLocalFallback = false)
}
