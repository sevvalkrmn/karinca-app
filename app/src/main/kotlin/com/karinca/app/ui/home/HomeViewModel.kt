package com.karinca.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.karinca.app.data.local.CategoryKind
import com.karinca.app.data.local.entity.CategoryEntity
import com.karinca.app.data.local.entity.GoalEntity
import com.karinca.app.data.local.entity.ProfileEntity
import com.karinca.app.data.local.entity.TransactionEntity
import com.karinca.app.data.repository.AuthRepository
import com.karinca.app.data.repository.CategoryRepository
import com.karinca.app.data.repository.GoalRepository
import com.karinca.app.data.repository.PiggyBankRepository
import com.karinca.app.data.repository.ProfileRepository
import com.karinca.app.data.repository.TransactionRepository
import com.karinca.app.domain.MoneyMath
import com.karinca.app.ui.transactions.ComparisonPeriod
import com.karinca.app.ui.transactions.DateRanges
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import javax.inject.Inject

data class TransactionWithCategory(val transaction: TransactionEntity, val category: CategoryEntity?)

private data class BalanceInfo(
    val balance: Double,
    val monthNet: Double,
    val monthExpense: Double,
    val dailyExpense: Double,
)

// Everything Home needs before the Kumbara flows join in (see the outer combine).
private data class HomePartial(
    val state: HomeUiState,
    val transactionBalance: Double,
    val goalReservations: Double,
)

data class HomeUiState(
    val displayName: String? = null,
    // "Mevcut Bakiye": all the user's money, Kumbara included (MoneyMath.totalBalance).
    val balance: Double = 0.0,
    // "Harcanabilir": total money minus the Kumbara, minus what active goals are paced to
    // hold by today (MoneyMath.spendableBalance). Neither deduction is a real transaction,
    // just a display nudge.
    val spendableBalance: Double = 0.0,
    val balanceTrendPercent: Double? = null,
    val dailyExpense: Double = 0.0,
    val piggyBankBalance: Double = 0.0,
    val profile: ProfileEntity? = null,
    // % of this month's expenses against the profile's single reference amount, regardless
    // of whether the user labeled that reference a "Limit" or a "Goal" — the home card
    // always reads as a plain budget-usage percentage, with no branching on referenceType.
    val budgetPercent: Double? = null,
    val topGoals: List<GoalEntity> = emptyList(),
    val recentTransactions: List<TransactionWithCategory> = emptyList(),
    val isLoading: Boolean = true,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    profileRepository: ProfileRepository,
    categoryRepository: CategoryRepository,
    transactionRepository: TransactionRepository,
    goalRepository: GoalRepository,
    piggyBankRepository: PiggyBankRepository,
) : ViewModel() {

    val uiState: StateFlow<HomeUiState> = run {
        val uid = authRepository.currentUserIdOrNull()
        if (uid == null) {
            flowOf(HomeUiState(isLoading = false))
        } else {
            val today = LocalDate.now()
            val thisMonth = DateRanges.current(ComparisonPeriod.MONTH)
            val lastMonth = DateRanges.previous(ComparisonPeriod.MONTH)

            val balanceInfo = combine(
                transactionRepository.observeAllTimeTotal(uid, CategoryKind.INCOME),
                transactionRepository.observeAllTimeTotal(uid, CategoryKind.EXPENSE),
                transactionRepository.observeTotal(uid, CategoryKind.INCOME, thisMonth.from, thisMonth.to),
                transactionRepository.observeTotal(uid, CategoryKind.EXPENSE, thisMonth.from, thisMonth.to),
                transactionRepository.observeTotal(uid, CategoryKind.EXPENSE, today, today),
            ) { allIncome, allExpense, monthIncome, monthExpense, dailyExpense ->
                BalanceInfo(
                    balance = allIncome - allExpense,
                    monthNet = monthIncome - monthExpense,
                    monthExpense = monthExpense,
                    dailyExpense = dailyExpense,
                )
            }

            val previousMonthNet = combine(
                transactionRepository.observeTotal(uid, CategoryKind.INCOME, lastMonth.from, lastMonth.to),
                transactionRepository.observeTotal(uid, CategoryKind.EXPENSE, lastMonth.from, lastMonth.to),
            ) { income, expense -> income - expense }

            val recentWithCategory = combine(
                transactionRepository.observeRecentAll(uid, limit = 5),
                categoryRepository.observeSelectable(uid),
            ) { transactions, categories ->
                val byId = categories.associateBy { it.id }
                transactions.map { TransactionWithCategory(it, byId[it.categoryId]) }
            }

            val data = combine(
                balanceInfo,
                previousMonthNet,
                profileRepository.observe(uid),
                goalRepository.observeActive(uid),
                recentWithCategory,
            ) { balance, prevNet, profile, goals, recent ->
                val trend = if (prevNet > 0) (balance.monthNet - prevNet) / prevNet * 100.0 else null
                val topGoals = goals.sortedBy { it.targetDate }.take(2)
                // balance/spendableBalance are filled in by the outer combine below, once
                // the Kumbara flows join in — they need MoneyMath's whole money model.
                val state = HomeUiState(
                    balanceTrendPercent = trend,
                    dailyExpense = balance.dailyExpense,
                    profile = profile,
                    budgetPercent = if (profile != null && profile.referenceAmount > 0) {
                        balance.monthExpense / profile.referenceAmount * 100.0
                    } else null,
                    topGoals = topGoals,
                    recentTransactions = recent,
                    isLoading = false,
                )
                HomePartial(
                    state = state,
                    transactionBalance = balance.balance,
                    goalReservations = goals.sumOf { it.pacedAmount(today) },
                )
            }

            // authRepository.state re-emits whenever the Supabase session changes (e.g.
            // after AuthRepository.updateName()), which is what makes displayName
            // re-read instead of freezing at whatever it was when this Flow first combined.
            combine(
                data,
                piggyBankRepository.observeBalance(uid),
                piggyBankRepository.observeManualDepositTotal(uid),
                authRepository.state,
            ) { partial, piggyBalance, manualDeposits, _ ->
                partial.state.copy(
                    balance = MoneyMath.totalBalance(partial.transactionBalance, manualDeposits),
                    piggyBankBalance = piggyBalance,
                    spendableBalance = MoneyMath.spendableBalance(
                        transactionBalance = partial.transactionBalance,
                        manualKumbaraDeposits = manualDeposits,
                        kumbaraBalance = piggyBalance,
                        goalReservations = partial.goalReservations,
                    ),
                    displayName = authRepository.currentUserFirstNameOrNull()?.trim()?.takeIf { it.isNotBlank() },
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())
}
