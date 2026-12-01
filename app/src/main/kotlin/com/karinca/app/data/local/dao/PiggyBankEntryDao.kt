package com.karinca.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.karinca.app.data.local.entity.PiggyBankEntryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PiggyBankEntryDao {

    @Query("SELECT COALESCE(SUM(amount), 0) FROM piggy_bank_entries WHERE userId = :userId")
    fun observeBalance(userId: String): Flow<Double>

    // Kumbara money with no transaction behind it ("Kumbaraya At" incomes and
    // Kumbara-destination recurring incomes) — see MoneyMath for why this matters.
    @Query("SELECT COALESCE(SUM(amount), 0) FROM piggy_bank_entries WHERE userId = :userId AND reason = 'manual_deposit'")
    fun observeManualDepositTotal(userId: String): Flow<Double>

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
