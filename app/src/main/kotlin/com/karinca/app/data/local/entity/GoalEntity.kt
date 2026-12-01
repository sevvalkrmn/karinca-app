package com.karinca.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant
import java.time.LocalDate

@Entity(
    tableName = "goals",
    indices = [Index("userId"), Index("updatedAt")],
)
data class GoalEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val name: String,
    val icon: String,
    val targetAmount: Double,
    // Legacy (pre-compartment) "saved so far" — a time-based figure. Since goals became
    // Kumbara compartments the real saved amount is the sum of the goal's ledger rows
    // (GoalRepository.observeActiveWithSaved); this is only read once, to migrate it.
    val currentAmount: Double,
    val targetDate: LocalDate,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val completedAt: Instant?,
    // Legacy, unused since the compartment model (kept so old rows still sync).
    val lastEvaluatedDate: LocalDate?,
)
