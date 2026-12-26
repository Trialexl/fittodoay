package com.fittodoay.android

import androidx.compose.runtime.*
import org.json.JSONObject

internal enum class PresetStage { Library, Detail, Settings, Confirm }

/** Only accepted edits are durable. A restored request always needs a new confirmation. */
internal class PresetFlow(saved: JSONObject?, private val persist: (JSONObject) -> Unit) {
    var current by mutableStateOf(saved?.optJSONObject("draft")?.let(::restorePreset))
        private set
    var stage by mutableStateOf(PresetStage.Library)
        private set
    var tab by mutableIntStateOf(0)

    fun open(plan: Preset) {
        update(PresetDraft(plan))
        resume()
    }
    fun resume() {
        checkNotNull(current)
        tab = 0
        stage = PresetStage.Detail
    }
    fun update(next: PresetDraft) {
        check(stage != PresetStage.Confirm)
        current = next
        persist(obj("draft" to next.saved()))
    }
    fun settings() {
        check(stage == PresetStage.Detail)
        stage = PresetStage.Settings
    }
    fun review() {
        check(stage == PresetStage.Settings)
        stage = PresetStage.Confirm
    }
    fun confirmedRequest() = current?.takeIf { stage == PresetStage.Confirm }
    fun completed() {
        current = null
        persist(JSONObject())
        stage = PresetStage.Library
    }
    fun back() {
        stage = when (stage) {
            PresetStage.Confirm -> PresetStage.Settings
            PresetStage.Settings -> PresetStage.Detail
            else -> PresetStage.Library
        }
    }
}
