package com.karinca.app.data.repository

import androidx.room.withTransaction
import com.karinca.app.data.local.CategoryKind
import com.karinca.app.data.local.KarincaDatabase
import com.karinca.app.data.local.dao.GoalDao
import com.karinca.app.data.local.dao.OutboxDao
import com.karinca.app.data.local.entity.GoalEntity
import com.karinca.app.data.local.entity.OutboxEntity
import com.karinca.app.data.sync.SyncTable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

// A goal plus the real money sitting in its Kumbara compartment.
data class GoalWithSaved(val goal: GoalEntity, val saved: Double)

sealed interface GoalMoneyResult {
    data object Ok : GoalMoneyResult
    // The amount is more than the source holds — nothing was written.
    data object NotEnoughSpendable : GoalMoneyResult
    data object NotEnoughInKumbara : GoalMoneyResult
    data object NotEnoughInGoal : GoalMoneyResult
}

// Goals are compartments of the Kumbara: a goal's progress is the sum of the ledger rows
// tagged with its id (see PiggyBankRepository), never a number computed from time.
// GoalEntity.currentAmount / lastEvaluatedDate are legacy columns from the old time-based
// model — read once by migrateLegacyAmounts(), never written by this version.
@Singleton
class GoalRepository @Inject constructor(
    private val db: KarincaDatabase,
    private val goalDao: GoalDao,
    private val outboxDao: OutboxDao,
    private val transactionRepository: TransactionRepository,
    private val piggyBankRepository: PiggyBankRepository,
) {
    fun observeActive(userId: String): Flow<List<GoalEntity>> = goalDao.observeActive(userId)

    fun observeActiveWithSaved(userId: String): Flow<List<GoalWithSaved>> =
        combine(goalDao.observeActive(userId), piggyBankRepository.observeGoalBalances(userId)) { goals, balances ->
            goals.map { GoalWithSaved(it, balances[it.id] ?: 0.0) }
        }

    suspend fun get(id: String): GoalEntity? = goalDao.get(id)

    suspend fun create(userId: String, name: String, icon: String, targetAmount: Double, targetDate: LocalDate): String {
        val now = Instant.now()
        val entity = GoalEntity(
            id = UUID.randomUUID().toString(),
            userId = userId,
            name = name,
            icon = icon,
            targetAmount = targetAmount,
            currentAmount = 0.0,
            targetDate = targetDate,
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
            completedAt = null,
            lastEvaluatedDate = null,
        )
        persistAndEnqueue(entity, now)
        return entity.id
    }

    suspend fun updateDetails(id: String, userId: String, name: String, targetAmount: Double, targetDate: LocalDate) {
        val existing = requireOwned(id, userId)
        val now = Instant.now()
        persistAndEnqueue(existing.copy(name = name, targetAmount = targetAmount, targetDate = targetDate, updatedAt = now), now)
    }

    // ---- Moving money (amount > 0) ----

    // Harcanabilir → goal.
    suspend fun deposit(id: String, userId: String, amount: Double): GoalMoneyResult {
        requireOwned(id, userId)
        if (amount > spendable(userId) + EPSILON) return GoalMoneyResult.NotEnoughSpendable
        piggyBankRepository.depositToGoal(userId, id, amount)
        return GoalMoneyResult.Ok
    }

    // Goal → Harcanabilir.
    suspend fun release(id: String, userId: String, amount: Double): GoalMoneyResult {
        requireOwned(id, userId)
        if (amount > piggyBankRepository.goalBalance(id) + EPSILON) return GoalMoneyResult.NotEnoughInGoal
        piggyBankRepository.releaseFromGoal(userId, id, amount)
        return GoalMoneyResult.Ok
    }

    // Kumbara's free part → goal.
    suspend fun moveFromKumbara(id: String, userId: String, amount: Double): GoalMoneyResult {
        requireOwned(id, userId)
        if (amount > piggyBankRepository.freeBalance(userId) + EPSILON) return GoalMoneyResult.NotEnoughInKumbara
        piggyBankRepository.transferBetweenKumbaraAndGoal(userId, id, amount, fromGoal = false)
        return GoalMoneyResult.Ok
    }

    // Goal → Kumbara's free part.
    suspend fun moveToKumbara(id: String, userId: String, amount: Double): GoalMoneyResult {
        requireOwned(id, userId)
        if (amount > piggyBankRepository.goalBalance(id) + EPSILON) return GoalMoneyResult.NotEnoughInGoal
        piggyBankRepository.transferBetweenKumbaraAndGoal(userId, id, amount, fromGoal = true)
        return GoalMoneyResult.Ok
    }

    // The edit sheet's "Mevcut Tutar" field: the difference becomes a deposit from (or a
    // release back to) Harcanabilir, so the goal shows exactly what the user typed.
    suspend fun setSaved(id: String, userId: String, newSaved: Double): GoalMoneyResult {
        val delta = newSaved - piggyBankRepository.goalBalance(id)
        return when {
            delta > EPSILON -> deposit(id, userId, delta)
            delta < -EPSILON -> release(id, userId, -delta)
            else -> GoalMoneyResult.Ok
        }
    }

    // ---- Lifecycle ----

    // The user reached the goal and goes to spend it: its money goes back to Harcanabilir
    // (the purchase itself is a normal expense transaction).
    suspend fun complete(id: String, userId: String) {
        val existing = requireOwned(id, userId)
        val now = Instant.now()
        db.withTransaction {
            val saved = piggyBankRepository.goalBalance(id)
            if (saved > EPSILON) piggyBankRepository.releaseFromGoal(userId, id, saved)
            persistAndEnqueue(existing.copy(completedAt = now, updatedAt = now), now)
        }
    }

    // Deleting a goal never loses money: whatever it held returns to the Kumbara's free part.
    suspend fun softDelete(id: String, userId: String) {
        val existing = requireOwned(id, userId)
        val now = Instant.now()
        db.withTransaction {
            val saved = piggyBankRepository.goalBalance(id)
            if (saved > EPSILON) piggyBankRepository.transferBetweenKumbaraAndGoal(userId, id, saved, fromGoal = true)
            persistAndEnqueue(existing.copy(deletedAt = now, updatedAt = now), now)
        }
    }

    // One-time move to the compartment model: an active goal's old "saved so far"
    // (GoalEntity.currentAmount, a time-based figure that was held back from Harcanabilir)
    // becomes real money in its compartment. The entry id is derived from the goal id, so
    // this is idempotent — on this device across app opens, and across devices (the
    // server keeps the first copy; see SyncWorker's ignoreDuplicates push).
    suspend fun migrateLegacyAmounts(userId: String) {
        for (goal in goalDao.observeActive(userId).first()) {
            if (goal.currentAmount <= EPSILON) continue
            val entryId = legacyEntryId(goal.id)
            if (piggyBankRepository.entryExists(entryId)) continue
            piggyBankRepository.depositToGoal(userId, goal.id, goal.currentAmount, entryId)
        }
    }

    private suspend fun spendable(userId: String): Double {
        val income = transactionRepository.observeAllTimeTotal(userId, CategoryKind.INCOME).first()
        val expense = transactionRepository.observeAllTimeTotal(userId, CategoryKind.EXPENSE).first()
        return piggyBankRepository.unreservedBalance(userId, transactionBalance = income - expense)
    }

    private suspend fun requireOwned(id: String, userId: String): GoalEntity {
        val existing = goalDao.get(id)
        require(existing != null && existing.userId == userId) {
            "Goal $id is not owned by $userId"
        }
        return existing
    }

    private suspend fun persistAndEnqueue(entity: GoalEntity, now: Instant) {
        db.withTransaction {
            goalDao.upsert(entity)
            outboxDao.enqueue(
                OutboxEntity(
                    tableName = SyncTable.GOALS.remoteName,
                    entityId = entity.id,
                    queuedAt = now,
                )
            )
        }
    }

    companion object {
        private const val EPSILON = 0.005

        fun legacyEntryId(goalId: String): String =
            UUID.nameUUIDFromBytes("$goalId:legacy_goal_amount".toByteArray()).toString()
    }
}
