package com.karinca.app.ui.goals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.karinca.app.data.local.entity.GoalEntity
import com.karinca.app.data.repository.AuthRepository
import com.karinca.app.data.repository.GoalMoneyResult
import com.karinca.app.data.repository.GoalRepository
import com.karinca.app.data.repository.GoalWithSaved
import com.karinca.app.data.sync.SyncScheduler
import com.karinca.app.domain.GoalPlan
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

// Every goal defaults to the same icon — no icon-picker UI has been designed yet, so
// letting the user choose one per goal isn't possible without inventing that screen.
const val DEFAULT_GOAL_ICON = "savings"

// What a goal card needs: the goal, the real money in its Kumbara compartment, and the
// coaching numbers derived from it ("haftada ₺X", behind/reached/overdue).
data class GoalCardState(val goal: GoalEntity, val plan: GoalPlan.Result) {
    val saved: Double get() = plan.saved
}

fun GoalWithSaved.toCardState(today: LocalDate = LocalDate.now()) = GoalCardState(
    goal = goal,
    plan = GoalPlan.evaluate(
        targetAmount = goal.targetAmount,
        saved = saved,
        startDate = goal.createdAt.atZone(ZoneId.systemDefault()).toLocalDate(),
        targetDate = goal.targetDate,
        today = today,
    ),
)

sealed interface GoalsEvent {
    data object Created : GoalsEvent
    // A money move asked for more than its source holds; nothing was written.
    data object InsufficientBudget : GoalsEvent      // more than Harcanabilir
    data object InsufficientKumbara : GoalsEvent     // more than the Kumbara's free part
    data object InsufficientGoalBalance : GoalsEvent // more than the goal holds
}

@HiltViewModel
class GoalsViewModel @Inject constructor(
    authRepository: AuthRepository,
    private val goalRepository: GoalRepository,
    private val syncScheduler: SyncScheduler,
) : ViewModel() {

    private val userId = authRepository.currentUserIdOrNull()

    // null means "not loaded yet" — distinct from an empty list, which means "loaded, and
    // there really are no goals." Without this distinction the screen would show the empty
    // state's mascot/copy for a beat on every open before Room's first real emission
    // arrives, even when goals already exist.
    val goals: StateFlow<List<GoalCardState>?> =
        (userId?.let(goalRepository::observeActiveWithSaved) ?: flowOf(emptyList()))
            .map { list -> list.map { it.toCardState() } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _events = MutableSharedFlow<GoalsEvent>()
    val events: SharedFlow<GoalsEvent> = _events.asSharedFlow()

    // Creating a goal reserves nothing any more — money only moves when the user puts
    // some in — so there's no budget gate or confirmation step.
    fun addGoal(name: String, targetAmount: Double, targetDate: LocalDate) {
        val uid = userId ?: return
        viewModelScope.launch {
            goalRepository.create(uid, name, DEFAULT_GOAL_ICON, targetAmount, targetDate)
            syncScheduler.requestImmediateSync()
            _events.emit(GoalsEvent.Created)
        }
    }

    // currentAmount is what the user typed into "Mevcut Tutar"; the difference is moved
    // between Harcanabilir and the goal (GoalRepository.setSaved).
    fun updateGoal(id: String, name: String, targetAmount: Double, currentAmount: Double, targetDate: LocalDate) {
        val uid = userId ?: return
        viewModelScope.launch {
            goalRepository.updateDetails(id, uid, name, targetAmount, targetDate)
            report(goalRepository.setSaved(id, uid, currentAmount))
            syncScheduler.requestImmediateSync()
        }
    }

    // ---- Money moves (wired to UI once the design for them arrives) ----

    fun depositToGoal(id: String, amount: Double) = move { uid -> goalRepository.deposit(id, uid, amount) }

    fun releaseFromGoal(id: String, amount: Double) = move { uid -> goalRepository.release(id, uid, amount) }

    fun moveFromKumbara(id: String, amount: Double) = move { uid -> goalRepository.moveFromKumbara(id, uid, amount) }

    fun moveToKumbara(id: String, amount: Double) = move { uid -> goalRepository.moveToKumbara(id, uid, amount) }

    fun completeGoal(id: String) {
        val uid = userId ?: return
        viewModelScope.launch {
            goalRepository.complete(id, uid)
            syncScheduler.requestImmediateSync()
        }
    }

    fun deleteGoal(id: String) {
        val uid = userId ?: return
        viewModelScope.launch {
            goalRepository.softDelete(id, uid)
            syncScheduler.requestImmediateSync()
        }
    }

    private fun move(block: suspend (String) -> GoalMoneyResult) {
        val uid = userId ?: return
        viewModelScope.launch {
            report(block(uid))
            syncScheduler.requestImmediateSync()
        }
    }

    private suspend fun report(result: GoalMoneyResult) {
        when (result) {
            GoalMoneyResult.Ok -> Unit
            GoalMoneyResult.NotEnoughSpendable -> _events.emit(GoalsEvent.InsufficientBudget)
            GoalMoneyResult.NotEnoughInKumbara -> _events.emit(GoalsEvent.InsufficientKumbara)
            GoalMoneyResult.NotEnoughInGoal -> _events.emit(GoalsEvent.InsufficientGoalBalance)
        }
    }
}
