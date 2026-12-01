package com.karinca.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.karinca.app.data.local.CoachTone
import com.karinca.app.data.local.ReferenceType
import java.time.Instant
import java.time.LocalDate

@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey val id: String, // == auth user id
    val referenceType: ReferenceType,
    val referenceAmount: Double,
    val targetDate: LocalDate?, // only meaningful when referenceType == GOAL
    val referenceSetAt: Instant,
    val regularMonthlyIncome: Double,
    val variableMonthlyIncome: Double?, // optional — irregular/gig income on top of the regular amount
    val coachTone: CoachTone,
    // Day of the month the salary arrives (1-31, clamped to short months). Dates the
    // auto-generated salary and bounds the budget period (see DateRanges.budgetPeriod).
    // The default matches MIGRATION_12_13 and the Postgres column default.
    @ColumnInfo(defaultValue = "1") val incomeDayOfMonth: Int = 1,
    // Only meaningful at profile creation — read once by the settle_initial_income
    // Postgres trigger to prorate the very first Kumbara sweep, then never used again.
    val initialAlreadySpentAmount: Double?,
    val createdAt: Instant,
    val updatedAt: Instant, // client-authoritative last-write-wins field
)
