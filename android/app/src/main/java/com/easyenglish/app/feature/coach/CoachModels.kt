package com.easyenglish.app.feature.coach

import androidx.compose.runtime.Immutable

@Immutable
data class CoachMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val correctedText: String? = null,
    val feedback: String? = null,
) {
    /** True only when the coach actually changed the sentence (ignoring case and spacing). */
    val hasCorrection: Boolean
        get() = !correctedText.isNullOrBlank() && correctedText.trim().lowercase() != text.trim().lowercase()
}

data class Topic(val emoji: String, val label: String)

val COACH_TOPICS = listOf(
    Topic("☕", "Ordering Coffee"),
    Topic("💼", "Job Interview"),
    Topic("✈️", "Airport & Travel"),
    Topic("🍕", "Restaurant Dinner"),
    Topic("🎬", "Movies & Hobbies"),
)
