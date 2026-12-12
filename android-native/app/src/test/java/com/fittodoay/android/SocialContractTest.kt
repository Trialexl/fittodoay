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
            "id":91,"created_at":"2026-12-11T18:20:00Z","program_name":"Сила","day_name":"Грудь",
            "muscles":["Грудь","Трицепс"],"set_count":7,"tonnage":1420.5,"like_count":3,"comment_count":2,
            "is_liked":true,"user":{"id":4,"display_name":"Иван","avatar_url":"/api/social/avatar/4/"}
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
        assertEquals(SocialFollowAction.PENDING, socialFollowAction(obj("is_following" to false, "follow_request_pending" to true)))
        assertEquals(SocialFollowAction.UNFOLLOW, socialFollowAction(obj("is_following" to true, "follow_request_pending" to false)))
    }

    @Test fun likeResultAndFlatCommentsPreserveServerPermissions() {
        val updated = applySocialLike(obj("id" to 9, "is_liked" to false, "like_count" to 4), liked = true)
        assertTrue(updated.getBoolean("is_liked"))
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
}
