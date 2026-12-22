package com.karinca.app.data.repository

import androidx.room.withTransaction
import com.karinca.app.data.local.KarincaDatabase
import com.karinca.app.data.local.PiggyBankEntryReason
import com.karinca.app.data.local.dao.OutboxDao
import com.karinca.app.data.local.dao.PiggyBankEntryDao
import com.karinca.app.data.local.entity.OutboxEntity
import com.karinca.app.data.local.entity.PiggyBankEntryEntity
import com.karinca.app.data.sync.SyncTable
import com.karinca.app.domain.MoneyMath
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PiggyBankRepository @Inject constructor(
    private val db: KarincaDatabase,
    private val piggyBankEntryDao: PiggyBankEntryDao,
    private val outboxDao: OutboxDao,
) {
    fun observeBalance(userId: String): Flow<Double> = piggyBankEntryDao.observeBalance(userId)

    fun observeManualDepositTotal(userId: String): Flow<Double> = piggyBankEntryDao.observeManualDepositTotal(userId)

    // The Kumbara minus its goal compartments — the only part an overspend may draw on.
    fun observeFreeBalance(userId: String): Flow<Double> = piggyBankEntryDao.observeFreeBalance(userId)

    suspend fun freeBalance(userId: String): Double = piggyBankEntryDao.observeFreeBalance(userId).first()

    // goalId → saved amount (real money in that goal's compartment). Goals with no rows
    // yet are simply absent: read a missing key as 0.
    fun observeGoalBalances(userId: String): Flow<Map<String, Double>> =
        piggyBankEntryDao.observeGoalBalances(userId).map { rows -> rows.associate { it.goalId to it.saved } }

    suspend fun goalBalance(goalId: String): Double = piggyBankEntryDao.goalBalance(goalId)

    // MoneyMath.unreservedBalance, read once: total money minus the Kumbara (goal
    // compartments included) — i.e. today's "Harcanabilir".
    suspend fun unreservedBalance(userId: String, transactionBalance: Double): Double =
        MoneyMath.unreservedBalance(
            transactionBalance = transactionBalance,
            manualKumbaraDeposits = piggyBankEntryDao.observeManualDepositTotal(userId).first(),
            kumbaraBalance = piggyBankEntryDao.observeBalance(userId).first(),
        )

    fun observeEntries(userId: String): Flow<List<PiggyBankEntryEntity>> = piggyBankEntryDao.observeAll(userId)

    // One of two writes this client ever makes to the Kumbara ledger — everything
    // else (salary_limit_diff, monthly_leftover) is deposited server-side by the AI
    // service's monthly job. amount is stored negative; overage is the positive
    // amount the overspend would need. Never withdraws more than the Kumbara
    // actually has — the uncovered remainder isn't tracked here at all, since the
    // real expense transaction has already reduced the real balance by its full
    // amount regardless of what the Kumbara can cover. Tagged with transactionId so
    // deleting that transaction can find and reverse it later.
    suspend fun recordOverspendWithdrawal(userId: String, overage: Double, transactionId: String) {
        // Free part only: money the user put into a goal is never spent automatically.
        val currentBalance = piggyBankEntryDao.observeFreeBalance(userId).first()
        val amountToWithdraw = minOf(overage, currentBalance).coerceAtLeast(0.0)
        if (amountToWithdraw <= 0.0) return

        insertEntry(userId, -amountToWithdraw, PiggyBankEntryReason.OVERSPEND_WITHDRAWAL, transactionId)
    }

    // The user chose "Kumbaraya At" over "Mevcut Bütçeye Ekle" for a new income — no
    // transaction is created for it, this deposit is the only record of that money.
    suspend fun recordManualDeposit(userId: String, amount: Double) {
        insertEntry(userId, amount, PiggyBankEntryReason.MANUAL_DEPOSIT, transactionId = null)
    }

    // Called when a transaction is deleted — if it ever triggered an overspend
    // withdrawal, undoes it with a compensating deposit (the ledger is append-only;
    // the original withdrawal is never edited or removed). A no-op for the vast
    // majority of deletions, which never withdrew anything, and safe to call twice
    // (checks for an existing reversal first).
    // Nets every withdrawal against every reversal for the transaction, so it also
    // undoes a withdrawal re-taken after an edit, and stays a no-op once nothing is out.
    suspend fun reverseOverspendWithdrawalIfAny(userId: String, transactionId: String) {
        val outstanding = overspendWithdrawnFor(transactionId)
        if (outstanding <= 0.0) return
        insertEntry(userId, outstanding, PiggyBankEntryReason.OVERSPEND_REVERSAL, transactionId)
    }

    // How much Kumbara money this expense currently holds (withdrawals minus reversals),
    // as a positive amount; 0 if it never drew any or it was all given back.
    suspend fun overspendWithdrawnFor(transactionId: String): Double =
        -piggyBankEntryDao.getByTransactionId(transactionId)
            .filter {
                it.reason == PiggyBankEntryReason.OVERSPEND_WITHDRAWAL ||
                    it.reason == PiggyBankEntryReason.OVERSPEND_REVERSAL
            }
            .sumOf { it.amount }

    // ---- Goal compartments ----
    // Callers (GoalRepository) validate amounts and wrap multi-row moves in one DB
    // transaction; these only append ledger rows. All amounts are positive here.

    // Spendable money → goal.
    suspend fun depositToGoal(userId: String, goalId: String, amount: Double, entryId: String = UUID.randomUUID().toString()) {
        insertEntry(userId, amount, PiggyBankEntryReason.GOAL_DEPOSIT, transactionId = null, goalId = goalId, id = entryId)
    }

    // Goal → spendable money.
    suspend fun releaseFromGoal(userId: String, goalId: String, amount: Double) {
        insertEntry(userId, -amount, PiggyBankEntryReason.GOAL_RELEASE, transactionId = null, goalId = goalId)
    }

    // Free Kumbara → goal (fromGoal = false), or goal → free Kumbara (fromGoal = true).
    // A balanced pair, so the Kumbara total doesn't move.
    suspend fun transferBetweenKumbaraAndGoal(userId: String, goalId: String, amount: Double, fromGoal: Boolean) {
        val toGoal = if (fromGoal) -amount else amount
        db.withTransaction {
            insertEntry(userId, -toGoal, PiggyBankEntryReason.GOAL_TRANSFER, transactionId = null, goalId = null)
            insertEntry(userId, toGoal, PiggyBankEntryReason.GOAL_TRANSFER, transactionId = null, goalId = goalId)
        }
    }

    suspend fun entryExists(id: String): Boolean = piggyBankEntryDao.get(id) != null

    private suspend fun insertEntry(
        userId: String,
        amount: Double,
        reason: PiggyBankEntryReason,
        transactionId: String?,
        goalId: String? = null,
        id: String = UUID.randomUUID().toString(),
    ) {
        val now = Instant.now()
        val entity = PiggyBankEntryEntity(
            id = id,
            userId = userId,
            amount = amount,
            reason = reason,
            transactionId = transactionId,
            goalId = goalId,
            createdAt = now,
            updatedAt = now,
        )
        db.withTransaction {
            piggyBankEntryDao.upsert(entity)
            outboxDao.enqueue(
                OutboxEntity(
                    tableName = SyncTable.PIGGY_BANK_ENTRIES.remoteName,
                    entityId = entity.id,
                    queuedAt = now,
                )
            )
        }
    }
}
