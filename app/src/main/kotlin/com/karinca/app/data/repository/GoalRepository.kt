package com.karinca.app.data.repository

import androidx.room.withTransaction
import com.karinca.app.data.local.CategoryKind
import com.karinca.app.data.local.KarincaDatabase
import com.karinca.app.data.local.dao.GoalDao
import com.karinca.app.data.local.dao.OutboxDao
import com.karinca.app.data.local.entity.GoalEntity
import com.karinca.app.data.local.entity.OutboxEntity
import com.karinca.app.data.sync.SyncTable
import com.karinca.app.domain.GoalProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GoalRepository @Inject constructor(
    private val db: KarincaDatabase,
    private val goalDao: GoalDao,
    private val outboxDao: OutboxDao,
    private val transactionRepository: TransactionRepository,
    private val piggyBankRepository: PiggyBankRepository,
) {
    fun observeActive(userId: String): Flow<List<GoalEntity>> = goalDao.observeActive(userId)

    suspend fun get(id: String): GoalEntity? = goalDao.get(id)

    suspend fun create(
        userId: String,
        name: String,
        icon: String,
        targetAmount: Double,
        initialAmount: Double,
        targetDate: LocalDate,
    ): String {
        val now = Instant.now()
        val entity = GoalEntity(
            id = UUID.randomUUID().toString(),
            userId = userId,
            name = name,
            icon = icon,
            targetAmount = targetAmount,
            currentAmount = initialAmount,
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

    suspend fun updateDetails(
        id: String,
        userId: String,
        name: String,
        targetAmount: Double,
        currentAmount: Double,
        targetDate: LocalDate,
    ) {
        val existing = requireOwned(id, userId)
        val now = Instant.now()
        persistAndEnqueue(
            existing.copy(
                name = name,
                targetAmount = targetAmount,
                currentAmount = currentAmount,
                targetDate = targetDate,
                updatedAt = now,
            ),
            now,
        )
    }

    suspend fun addContribution(id: String, userId: String, amount: Double) {
        val existing = requireOwned(id, userId)
        val now = Instant.now()
        persistAndEnqueue(existing.copy(currentAmount = existing.currentAmount + amount, updatedAt = now), now)
    }

    suspend fun complete(id: String, userId: String) {
        val existing = requireOwned(id, userId)
        val now = Instant.now()
        persistAndEnqueue(existing.copy(completedAt = now, updatedAt = now), now)
    }

    suspend fun softDelete(id: String, userId: String) {
        val existing = requireOwned(id, userId)
        val now = Instant.now()
        persistAndEnqueue(existing.copy(deletedAt = now, updatedAt = now), now)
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

    // Ratchets each active goal's real, verified progress forward by however many full
    // days have elapsed since it was last checked — but only for days the user's money
    // (total minus the Kumbara, the same pool Home's "Harcanabilir" uses) can still back.
    // Oldest goal first, sharing one running pool (see GoalProgress). A goal the money
    // can't currently back is never deleted: it just pauses and catches up later.
    suspend fun evaluateProgress(userId: String) {
        val today = LocalDate.now()
        val goals = goalDao.observeActive(userId).first().sortedBy { it.createdAt }
        if (goals.isEmpty()) return

        val income = transactionRepository.observeAllTimeTotal(userId, CategoryKind.INCOME).first()
        val expense = transactionRepository.observeAllTimeTotal(userId, CategoryKind.EXPENSE).first()
        val available = piggyBankRepository.unreservedBalance(userId, transactionBalance = income - expense)

        val inputs = goals.map { goal ->
            GoalProgress.Input(
                id = goal.id,
                startDate = goal.createdAt.atZone(ZoneId.systemDefault()).toLocalDate(),
                targetDate = goal.targetDate,
                targetAmount = goal.targetAmount,
                currentAmount = goal.currentAmount,
                lastEvaluatedDate = goal.lastEvaluatedDate,
            )
        }
        val goalsById = goals.associateBy { it.id }
        for (result in GoalProgress.evaluate(inputs, available, today)) {
            val goal = goalsById.getValue(result.id)
            if (result.lastEvaluatedDate == goal.lastEvaluatedDate) continue
            val now = Instant.now()
            persistAndEnqueue(
                goal.copy(
                    currentAmount = result.currentAmount,
                    lastEvaluatedDate = result.lastEvaluatedDate,
                    updatedAt = now,
                ),
                now,
            )
        }
    }
}
