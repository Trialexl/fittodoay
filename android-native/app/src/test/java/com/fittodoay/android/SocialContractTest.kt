package com.fittodoay.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SocialContractTest {
    @Test fun socialRoutesRemainOnlineOnlyAndSearchStartsAtThreeCharacters() {
        assertFalse(isLocalDataPath("/api/social/feed/"))
        assertNull(socialUserSearchPath("ab"))
        assertEquals("/api/social/users/?q=%D0%98%D0%B2%D0%B0%D0%BD+%D0%9F%D0%B5%D1%82%D1%80%D0%BE%D0%B2", socialUserSearchPath("  Иван Петров  "))
    }

    @Test fun feedParserKeepsSnakeCaseWorkoutAndAuthorFields() {
        val response = JSONObject("""{
          "results":[{
            "id":91,"date":"2026-12-11","program_name":"Сила","day_name":"Грудь",
            "muscles":["Грудь","Трицепс"],"set_count":7,"tonnage":1420.5,"like_count":3,"comment_count":2,
            "liked_by_me":true,"owner":{"id":4,"display_name":"Иван","avatar_url":"/api/social/avatar/4/"}
          }],"next":null
        }""")
        val item = parseSocialFeed(response).single()
        assertEquals(91, item.id)
        assertEquals("Иван", item.user.displayName)
        assertEquals("/api/social/avatar/4/", item.user.avatarUrl)
        assertEquals(listOf("Грудь", "Трицепс"), item.muscles)
        assertEquals(7, item.setCount)
        assertEquals(1420.5, item.tonnage, 0.0)
        assertTrue(item.liked)
        assertEquals(3, item.likeCount)
        assertEquals(2, item.commentCount)
    }

    @Test fun followStateMapsToOnlineActionsWithoutInventingASecondQueue() {
        assertEquals(42, socialUserId(obj("id" to 9, "user" to obj("id" to 42))))
        assertEquals(SocialFollowAction.FOLLOW, socialFollowAction(obj("is_following" to false, "follow_request_pending" to false)))
        assertEquals(SocialFollowAction.PENDING, socialFollowAction(obj("is_following" to false, "follow_status" to "pending")))
        assertEquals(SocialFollowAction.UNFOLLOW, socialFollowAction(obj("is_following" to true, "follow_request_pending" to false)))
    }

    @Test fun likeResultAndFlatCommentsPreserveServerPermissions() {
        val updated = applySocialLike(obj("id" to 9, "liked_by_me" to false, "like_count" to 4), liked = true)
        assertTrue(updated.getBoolean("liked_by_me"))
        assertEquals(5, updated.getInt("like_count"))
        assertEquals(4, applySocialLike(updated, liked = false).getInt("like_count"))

        val comments = parseSocialComments(JSONObject().put("results", JSONArray()
            .put(obj("id" to 1, "text" to "Первый", "can_delete" to false, "user" to obj("id" to 2, "display_name" to "А")))
            .put(obj("id" to 2, "text" to "Второй", "can_delete" to true, "user" to obj("id" to 3, "display_name" to "Б")))))
        assertEquals(listOf(false, true), comments.map { it.canDelete })
        assertEquals(listOf("Первый", "Второй"), comments.map { it.text })
    }

    @Test fun notificationsAndPrivacyUseContractKeys() {
        val notifications = parseSocialNotifications(JSONObject("""{"unread_count":2,"results":[
          {"id":7,"kind":"follow_request","is_read":false,"created_at":"2026-12-12T08:00:00Z","actor":{"id":8,"display_name":"Мария"}},
          {"id":6,"kind":"like","is_read":true,"created_at":"2026-12-11T08:00:00Z"}
        ]}"""))
        assertEquals(2, notifications.unreadCount)
        assertEquals("Мария", notifications.items.first().actor?.displayName)
        assertFalse(notifications.items.first().read)
        assertEquals("followers", socialPrivacyPayload("followers").getString("workout_visibility"))
    }

    @Test fun avatarValidationAcceptsOnlyContractFormatsAndFiveMegabytes() {
        assertEquals("image/jpeg", validateSocialAvatar("photo.jpg", "image/jpeg", 5L * 1024 * 1024))
        assertEquals("image/webp", validateSocialAvatar("photo.webp", "application/octet-stream", 12))
        try { validateSocialAvatar("photo.gif", "image/gif", 12); fail("GIF must be rejected") } catch (_: IllegalArgumentException) { }
        try { validateSocialAvatar("photo.png", "image/png", 5L * 1024 * 1024 + 1); fail("Oversize avatar must be rejected") } catch (_: IllegalArgumentException) { }
    }

    @Test fun profileNeverExposesLegacyEmailOrUsesProfilePkAsAccount() {
        assertEquals("Пользователь", parseSocialUser(obj("display_name" to "abc@example.org")).displayName)
        assertEquals("fit_7", parseSocialUser(obj("nickname" to "fit_7")).nickname)
        assertEquals(7, socialAccountId(obj("user_id" to 7, "id" to 15)))
        assertNull(socialAccountId(obj("id" to 15)))
        assertNull(socialStats(JSONObject()))
        assertEquals(listOf(8,2,1,6), socialStats(JSONObject("""{"stats":{"workouts_count":8,"followers_count":2,"following_count":1,"likes_received":6}}""")))
    }

    @Test fun privacyOnlySendsCommunityFields() {
        val settings = socialPrivacyPayload("nobody", "approval", " Лена ", " fit_1 ")
        assertEquals(4, settings.length())
        assertEquals("Лена", settings.getString("display_name"))
        assertEquals("fit_1", settings.getString("nickname"))
        assertEquals("approval", settings.getString("follow_policy"))
        for (invalid in listOf("ab", "кот", "x.y", "a".repeat(31))) assertFalse(validNickname(invalid))
        assertTrue(validNickname(""))
        assertThrows(IllegalArgumentException::class.java) { socialPrivacyPayload("public") }
        assertThrows(IllegalArgumentException::class.java) { socialPrivacyPayload("followers", "private") }
    }

    @Test fun detailsUseActualSetsAndDateNotCreationTime() {
        val today = java.time.LocalDate.parse("2026-01-01")
        assertEquals("Сегодня", socialDate("2026-01-01", today))
        assertEquals("Вчера", socialDate("2025-12-31", today))
        val row = JSONObject("""{"date":"2025-12-31","completion_percent":75,"exercise_count":2,"sets":[
          {"exercise_name":"Жим","set_index":2,"actual_weight":22.5,"actual_reps":10,"actual_time":null},
          {"exercise_name":"Планка","set_index":1,"actual_time":60,"actual_reps":null}]}""")
        val card = parseSocialFeed(JSONArray().put(row)).single()
        assertEquals(2, card.exerciseCount); assertEquals(75, card.completion)
        assertEquals("2025-12-31", card.createdAt)
        assertEquals(listOf("2. 22,5 кг × 10", "1. 60 с"), socialSets(row).values.flatten())
    }

    @Test fun nextIsRestrictedToSameEndpointAndRowsDeduplicate() {
        val path = "/api/social/feed/"
        val page = socialPage(path, JSONObject("""{"results":[{"id":2},{"id":1}],"next":"https://server/api/social/feed/?cursor=abc%3D"}"""), listOf(obj("id" to 2)))
        assertEquals(listOf(2,1), page.rows.map { it.getInt("id") })
        assertEquals("/api/social/feed/?cursor=abc%3D", page.next)
        assertNull(socialPage(path, obj("next" to "https://server/api/profile/?cursor=a")).next)
    }

    @Test fun notificationsNavigateAndFollowUsesReturnedStatus() {
        assertTrue(socialReadAll().getBoolean("all"))
        assertEquals("requests", socialDestination(obj("kind" to "follow_request")))
        assertEquals("workout:8", socialDestination(obj("workout_day_id" to 8)))
        assertEquals("profile:5", socialDestination(obj("actor" to obj("id" to 5))))
        val pending = socialRelation(obj("id" to 4), "pending")
        assertEquals(SocialFollowAction.PENDING, socialFollowAction(pending))
        assertEquals(SocialFollowAction.UNFOLLOW, socialFollowAction(socialRelation(pending, "accepted")))
        assertEquals(SocialFollowAction.FOLLOW, socialFollowAction(socialRelation(pending, null)))
    }
}
