package com.karinca.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.karinca.app.data.local.PiggyBankEntryReason
import java.time.Instant

// Append-only ledger row — never updated or deleted once written. The Kumbara's
// displayed balance is always SUM(amount) over these, never a stored counter, so
// this client (overspend withdrawals) and the server's monthly job (salary/limit
// deposits) can each freely insert their own rows without ever conflicting.
@Entity(
    tableName = "piggy_bank_entries",
    indices = [Index("userId"), Index("updatedAt"), Index("transactionId"), Index("goalId")],
)
data class PiggyBankEntryEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val amount: Double, // positive = deposit, negative = withdrawal
    val reason: PiggyBankEntryReason,
    // Only set for OVERSPEND_WITHDRAWAL/OVERSPEND_REVERSAL — the transaction that
    // caused (or, for a reversal, whose deletion undid) this withdrawal. Null for
    // server-deposited entries, which have no single transaction behind them.
    val transactionId: String? = null,
    // Which goal compartment of the Kumbara this row belongs to. Null = the Kumbara's
    // free (unallocated) part. A goal's saved amount is SUM(amount) over its rows.
    val goalId: String? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
)
