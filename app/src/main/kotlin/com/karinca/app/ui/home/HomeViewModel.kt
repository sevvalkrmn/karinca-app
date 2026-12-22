package com.karinca.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.karinca.app.data.local.CategoryKind
import com.karinca.app.data.local.entity.CategoryEntity
import com.karinca.app.data.local.entity.ProfileEntity
import com.karinca.app.data.local.entity.TransactionEntity
import com.karinca.app.data.repository.AuthRepository
import com.karinca.app.data.repository.CategoryRepository
import com.karinca.app.data.repository.GoalRepository
import com.karinca.app.data.repository.PiggyBankRepository
import com.karinca.app.data.repository.ProfileRepository
import com.karinca.app.data.repository.TransactionRepository
import com.karinca.app.domain.MoneyMath
import com.karinca.app.ui.currentDateFlow
import com.karinca.app.ui.goals.GoalCardState
import com.karinca.app.ui.goals.toCardState
import com.karinca.app.ui.transactions.ComparisonPeriod
import com.karinca.app.ui.transactions.DateRanges
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class TransactionWithCategory(val transaction: TransactionEntity, val category: CategoryEntity?)

private data class BalanceInfo(
    val balance: Double,
    val monthNet: Double,
    val dailyExpense: Double,
)

// Everything Home needs before the Kumbara flows join in (see the outer combine).
private data class HomePartial(
    val state: HomeUiState,
    val transactionBalance: Double,
)

data class HomeUiState(
    val displayName: String? = null,
    // "Mevcut Bakiye": all the user's money, Kumbara included (MoneyMath.totalBalance).
    val balance: Double = 0.0,
    // "Harcanabilir": total money minus the Kumbara, goal compartments included
    // (MoneyMath.spendableBalance).
    val spendableBalance: Double = 0.0,
    val balanceTrendPercent: Double? = null,
    val dailyExpense: Double = 0.0,
    val piggyBankBalance: Double = 0.0,
    val profile: ProfileEntity? = null,
    // % of this month's expenses against the profile's single reference amount, regardless
    // of whether the user labeled that reference a "Limit" or a "Goal" — the home card
    // always reads as a plain budget-usage percentage, with no branching on referenceType.
    val budgetPercent: Double? = null,
    val topGoals: List<GoalCardState> = emptyList(),
    val recentTransactions: List<TransactionWithCategory> = emptyList(),
    val isLoading: Boolean = true,
)

@OptIn(ExperimentalCoroutinesApi::class)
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
            // Everything is rebuilt when the day changes: "bugün harcanan", the month
            // ranges and the budget period all hang off today's date.
            // "Month" here is the budget period (payday to payday), like everywhere else.
            val payday = profileRepository.observe(uid).map { it?.incomeDayOfMonth ?: 1 }.distinctUntilChanged()
            combine(currentDateFlow(), payday) { day, paydayOfMonth -> day to paydayOfMonth }.flatMapLatest { (today, paydayOfMonth) ->
                val thisMonth = DateRanges.current(ComparisonPeriod.MONTH, today, paydayOfMonth)
                val lastMonth = DateRanges.previous(ComparisonPeriod.MONTH, today, paydayOfMonth)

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
                    goalRepository.observeActiveWithSaved(uid),
                    recentWithCategory,
                ) { balance, prevNet, profile, goals, recent ->
                    val trend = if (prevNet > 0) (balance.monthNet - prevNet) / prevNet * 100.0 else null
                    val topGoals = goals.sortedBy { it.goal.targetDate }.take(2).map { it.toCardState(today) }
                    // balance/spendableBalance are filled in by the outer combine below, once
                    // the Kumbara flows join in — they need MoneyMath's whole money model.
                    val state = HomeUiState(
                        balanceTrendPercent = trend,
                        dailyExpense = balance.dailyExpense,
                        profile = profile,
                        // budgetPercent is filled in by the outer combine: it counts the budget
                        // period (payday to payday), which depends on the profile's payday.
                        topGoals = topGoals,
                        recentTransactions = recent,
                        isLoading = false,
                    )
                    HomePartial(
                        state = state,
                        transactionBalance = balance.balance,
                    )
                }

                // authRepository.state re-emits whenever the Supabase session changes (e.g.
                // after AuthRepository.updateName()), which is what makes displayName
                // re-read instead of freezing at whatever it was when this Flow first combined.
                // This budget period's spending, re-queried whenever the payday changes.
                val budgetPeriodExpense = profileRepository.observe(uid).flatMapLatest { profile ->
                    val period = DateRanges.budgetPeriod(today, profile?.incomeDayOfMonth ?: 1)
                    transactionRepository.observeTotal(uid, CategoryKind.EXPENSE, period.from, period.to)
                }

                combine(
                    data,
                    piggyBankRepository.observeBalance(uid),
                    piggyBankRepository.observeManualDepositTotal(uid),
                    budgetPeriodExpense,
                    authRepository.state,
                ) { partial, piggyBalance, manualDeposits, periodExpense, _ ->
                    val profile = partial.state.profile
                    partial.state.copy(
                        budgetPercent = if (profile != null && profile.referenceAmount > 0) {
                            periodExpense / profile.referenceAmount * 100.0
                        } else null,
                        balance = MoneyMath.totalBalance(partial.transactionBalance, manualDeposits),
                        piggyBankBalance = piggyBalance,
                        spendableBalance = MoneyMath.spendableBalance(
                            transactionBalance = partial.transactionBalance,
                            manualKumbaraDeposits = manualDeposits,
                            kumbaraBalance = piggyBalance,
                        ),
                        displayName = authRepository.currentUserFirstNameOrNull()?.trim()?.takeIf { it.isNotBlank() },
                    )
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())
}
