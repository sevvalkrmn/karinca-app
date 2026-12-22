package com.karinca.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.karinca.app.data.local.entity.PiggyBankEntryEntity
import kotlinx.coroutines.flow.Flow
import java.time.Instant

data class GoalBalance(val goalId: String, val saved: Double)

@Dao
interface PiggyBankEntryDao {

    @Query("SELECT COALESCE(SUM(amount), 0) FROM piggy_bank_entries WHERE userId = :userId")
    fun observeBalance(userId: String): Flow<Double>

    // Kumbara money with no transaction behind it ("Kumbaraya At" incomes and
    // Kumbara-destination recurring incomes) — see MoneyMath for why this matters.
    @Query("SELECT COALESCE(SUM(amount), 0) FROM piggy_bank_entries WHERE userId = :userId AND reason = 'manual_deposit'")
    fun observeManualDepositTotal(userId: String): Flow<Double>

    // Same, for deposits made in [from, until) — the period summary notification.
    @Query(
        """
        SELECT COALESCE(SUM(amount), 0) FROM piggy_bank_entries
        WHERE userId = :userId AND reason = 'manual_deposit' AND createdAt >= :from AND createdAt < :until
        """
    )
    suspend fun manualDepositsBetween(userId: String, from: Instant, until: Instant): Double

    // The Kumbara's free part: everything not sitting in a goal compartment. Only this
    // part can cover an overspend — goal money is never touched automatically.
    @Query("SELECT COALESCE(SUM(amount), 0) FROM piggy_bank_entries WHERE userId = :userId AND goalId IS NULL")
    fun observeFreeBalance(userId: String): Flow<Double>

    @Query("SELECT goalId, SUM(amount) AS saved FROM piggy_bank_entries WHERE userId = :userId AND goalId IS NOT NULL GROUP BY goalId")
    fun observeGoalBalances(userId: String): Flow<List<GoalBalance>>

    @Query("SELECT COALESCE(SUM(amount), 0) FROM piggy_bank_entries WHERE goalId = :goalId")
    suspend fun goalBalance(goalId: String): Double

    @Query("SELECT * FROM piggy_bank_entries WHERE userId = :userId ORDER BY createdAt DESC")
    fun observeAll(userId: String): Flow<List<PiggyBankEntryEntity>>

    @Query("SELECT * FROM piggy_bank_entries WHERE id = :id")
    suspend fun get(id: String): PiggyBankEntryEntity?

    @Query("SELECT * FROM piggy_bank_entries WHERE transactionId = :transactionId")
    suspend fun getByTransactionId(transactionId: String): List<PiggyBankEntryEntity>

    @Upsert
    suspend fun upsert(entry: PiggyBankEntryEntity)

    @Upsert
    suspend fun upsertAll(entries: List<PiggyBankEntryEntity>)
}
