package com.karinca.app.data.remote.dto

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ProfileDto(
    val id: String,
    @SerialName("reference_type") val referenceType: String,
    @SerialName("reference_amount") val referenceAmount: Double,
    @SerialName("target_date") val targetDate: String? = null,
    @SerialName("reference_set_at") val referenceSetAt: String,
    @SerialName("regular_monthly_income") val regularMonthlyIncome: Double,
    @SerialName("variable_monthly_income") val variableMonthlyIncome: Double? = null,
    @SerialName("coach_tone") val coachTone: String,
    // Always sent (EncodeDefault): with defaults omitted, changing a payday back to 1
    // would be skipped on push and the server would keep the old day.
    @EncodeDefault @SerialName("income_day_of_month") val incomeDayOfMonth: Int = 1,
    @SerialName("initial_already_spent_amount") val initialAlreadySpentAmount: Double? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    // Only present on pull responses; omitted on push since the server trigger owns it.
    @SerialName("server_updated_at") val serverUpdatedAt: String? = null,
)
