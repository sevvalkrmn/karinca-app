package com.karinca.app.data.remote.dto

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ConsentDto(
    val id: String,
    @SerialName("kvkk_consent_at") val kvkkConsentAt: String,
    @SerialName("kvkk_consent_version") val kvkkConsentVersion: String,
    // Null = AI processing declined. Always sent on push (EncodeDefault), even as an
    // explicit null, so a decline is written rather than silently skipped; the default
    // only makes pulls tolerant of a row that lacks the column.
    @EncodeDefault @SerialName("llm_consent_at") val llmConsentAt: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    // Only present on pull responses; omitted on push since the server trigger owns it.
    @SerialName("server_updated_at") val serverUpdatedAt: String? = null,
)
