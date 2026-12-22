package com.fittodoay.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SocialContractTest {
    @Test fun pagedNotificationsKeepWorkoutDestinationAfterMerging() {
        val first = obj("id" to 3, "kind" to "like", "count" to 2, "workout_day_id" to 20)
        val next = obj("id" to 2, "kind" to "comment", "workout_day_id" to 10)
        val merged = socialPage("/api/social/notifications/", JSONArray().put(next), listOf(first))
        val notes = socialNotes(merged.rows)
        assertEquals(listOf("workout:20", "workout:10"), notes.map(::socialDestination))
    }

    @Test fun communityReturnUsesExistingDeadlineOrPartialProgressOnly() {
        val pending = obj("exercise" to obj("source" to obj("name" to "Жим"), "sets" to JSONArray().put(obj()).put(obj())),
            "set" to obj("set_index" to 2))
        val progress = WorkoutProgress(0, 1, 1, 2, false)
        val rest = communityReturn(pending, 123456L, false, progress)!!
        assertEquals(123456L, rest.deadline)
        assertEquals("Жим · 2/2", rest.title)
        assertEquals("Отдых", rest.phase)
        assertEquals("Подходы · 1/2", communityReturn(null, 0, false, progress)!!.title)
        assertNull(communityReturn(null, 0, false, progress.copy(doneSets = 0)))
        assertNull(communityReturn(null, 0, false, progress.copy(doneSets = 2)))
        assertNull(communityReturn(null, 0, false, progress.copy(early = true)))
    }

    @Test fun shareableEditorDistinguishesKeepingReplacingAndRemovingPhoto() {
        assertEquals("/api/social/shareable/", socialListPath("shareable"))
        fun fields(photo: ByteArray? = null, remove: Boolean = false) =
            publicationEditorFields("friends", "Жим", false, true, true, photo, remove)
        assertFalse(fields().has("photo_base64"))
        assertSame(JSONObject.NULL, fields(remove = true).get("photo_base64"))
        val jpeg = byteArrayOf(-1, -40, -1, -39)
        assertArrayEquals(jpeg, java.util.Base64.getDecoder().decode(fields(jpeg).getString("photo_base64")))
        assertThrows(IllegalArgumentException::class.java) { fields(ByteArray(3 * 1024 * 1024 + 1)) }
        assertThrows(IllegalArgumentException::class.java) { fields(jpeg, true) }
    }

    @Test fun profileShowsOnlyReturnedActivityAndRecordsForLast84Days() {
        val stats = obj("weekly_streak" to 4, "activity" to JSONArray().put(obj("date" to "2026-12-22", "set_count" to 7))
            .put(obj("date" to "2025-01-01", "set_count" to 21)), "records" to JSONArray().put(obj("exercise_name" to "Жим", "weight" to 60, "reps" to 2, "date" to "2026-12-21")))
        val data = sportsProfile(obj("stats" to stats), java.time.LocalDate.parse("2026-12-22"))!!
        assertEquals(84, data.days.size)
        assertEquals(7, data.days.last().second)
        assertEquals(7, data.days.sumOf { it.second })
        assertEquals(4, data.streak)
        assertEquals("Жим · 60 кг × 2", data.records.single().first)
        assertNull(sportsProfile(JSONObject()))
        assertEquals("/api/social/profile/27/workouts/", socialListPath("profile:27"))
        assertNull(socialListPath("profile:../"))
    }

    @Test fun activeAthleteOpensLatestVisiblePostWithConversation() {
        fun post(id: Int, user: Int, published: Boolean = true) = obj("id" to id, "owner" to obj("id" to user),
            "published" to published, "photo_url" to "/api/social/workouts/$id/photo/",
            "record" to obj("exercise_name" to "Жим", "weight" to 42.5, "reps" to 5),
            "latest_comment" to obj("id" to 4, "text" to "Как?", "user" to obj("display_name" to "Ира")))
        val rows = listOf(post(8, 2, false), post(7, 2), post(6, 2), post(5, 1), post(4, 3))
        val athletes = activeAthletes(rows, 1)
        assertEquals(listOf(7, 4), athletes.map { it.id })
        val first = athletes.first()
        assertFalse(first.showTonnage)
        assertEquals("/api/social/workouts/7/photo/", first.photoPath)
        assertEquals("Жим · 42,5 кг × 5", first.record)
        assertEquals("@Ира ", first.latestComment!!.replyPrefix())
        val reaction = applySocialFire(first.raw, obj("fired" to true, "fire_count" to 12))
        val updated = parseSocialFeed(JSONArray().put(reaction)).single()
        assertTrue(updated.fired)
        assertEquals(12, updated.fireCount)
    }

    @Test fun communityStartsWithFeedBeforeFriends() {
        assertEquals("feed", DEFAULT_SOCIAL_TAB)
        assertEquals(listOf("feed" to "Лента", "friends" to "Друзья", "motivation" to "Соревнования"), SOCIAL_TABS)
    }

    @Test fun privateMetricsStayHiddenAndCommentEditingUsesTextKey() {
        val anonymous = parseSocialFeed(obj("results" to org.json.JSONArray().put(obj("id" to 1, "tonnage" to JSONObject.NULL, "published" to true)))).single()
        assertEquals(0.0, anonymous.tonnage, 0.0)
        assertFalse(anonymous.showTonnage)
        val own = parseSocialFeed(obj("results" to org.json.JSONArray().put(obj("id" to 1, "tonnage" to 120.0, "published" to true)))).single()
        assertTrue(own.showTonnage)
        assertEquals("Новый", updateComment(obj("id" to 2, "text" to "Старый"), "  Новый ").getString("text"))
        val notes = socialNotes(obj("results" to org.json.JSONArray().put(obj("id" to 1, "kind" to "like", "count" to 3))))
        assertTrue(notes.single().getString("message").contains("3"))
    }

    @Test fun publicationPayloadPreservesCaptionAndReusesPublishedMetrics() {
        val day = obj("id" to 7, "status" to "completed", "date" to "2026-12-12")
        val payload = publicationPayload(day, "Далось тяжело", "friends", true, false, true)
        assertEquals("Далось тяжело", payload!!.getString("caption"))
        assertEquals("friends", payload.getString("audience"))
        assertFalse(payload.getBoolean("show_tonnage"))
        assertTrue(payload.getBoolean("comments_enabled"))
        try { publicationPayload(day, "x".repeat(1001), "friends", false, false, true); fail("Long caption must be rejected") } catch (_: IllegalArgumentException) { }
        assertEquals(false, publicationPayload(day, "", "nobody", true, true, false)!!.getBoolean("show_weights"))
        assertNull(publicationPayload(obj("status" to "unfinished"), "", "friends", false, false, true))
        val existing = obj("audience" to "followers", "caption" to "Старое", "show_weights" to true,
            "show_tonnage" to true, "comments_enabled" to false, "published" to true, "likes" to 8, "tonnage" to 120.0, "owner" to obj("id" to 3))
        val updated = applyPublication(existing, obj("audience" to "nobody", "caption" to "",
            "show_weights" to false, "show_tonnage" to false, "comments_enabled" to true))
        assertEquals("nobody", updated.getString("audience")); assertFalse(updated.getBoolean("published"))
        assertEquals(8, updated.getInt("likes")); assertEquals(120.0, updated.getDouble("tonnage"), 0.0)
        assertEquals("", updated.getString("caption"))
        assertEquals(existing.getJSONObject("owner").toString(), updated.getJSONObject("owner").toString())
    }

    @Test fun socialGraphUsesAccountNotRequestAndNeverRefollowsOnUnblock() {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.start()
        try {
            val api = Api(server.url("/").toString().trimEnd('/')) { "unit" }
            val row = obj("id" to 9, "user" to obj("id" to 42))
            val calls = listOf("DELETE /api/social/followers/42/", "POST /api/social/users/42/block/", "DELETE /api/social/users/42/block/")
            calls.forEach { server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(204)) }
            kotlinx.coroutines.runBlocking {
                for (action in listOf(ConnectionAction.Remove, ConnectionAction.Block, ConnectionAction.Unblock))
                    api.changeConnection(row, action)
            }
            assertEquals(3, server.requestCount)
            assertEquals(calls, calls.map { server.takeRequest().run { "$method $path" } })
        } finally { server.shutdown() }
    }

    @Test fun invitationIsLocalQrAndOnlyResolvesAProfileOnOurOrigin() {
        val url = inviteUrl(42)
        assertEquals(BuildConfig.SERVER_URL + "/social?invite=42", url)
        assertEquals(42, invitedAccount(url))
        for (invalid in listOf(url.replace("https", "http"), url.replace("/social", ".evil/social"),
            url + "&invite=2", url + "/follow/", url.replace("42", "0"), url + "99999999999")) assertNull(invitedAccount(invalid))
        val qr = inviteQr(42)
        assertEquals(url, com.google.zxing.qrcode.decoder.Decoder().decode(qr).text)
    }

    @Test fun sharingDefaultsSupportFriendsWithoutRevivingPrivateHistory() {
        val defaults = socialPrivacyPayload("friends")
        for (field in listOf("auto_publish", "show_weights", "show_tonnage", "notify_workouts"))
            assertFalse(defaults.getBoolean(field))
        val privateEdit = socialPrivacyPayload("nobody", autoPublish = true, previous = "nobody")
        assertFalse(privateEdit.has("workout_visibility"))
        assertFalse(privateEdit.getBoolean("auto_publish"))
        assertEquals("nobody", socialPrivacyPayload("nobody", previous = "followers").getString("workout_visibility"))
    }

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
        assertEquals(8, settings.length())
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