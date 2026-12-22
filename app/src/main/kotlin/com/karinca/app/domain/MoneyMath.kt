package com.karinca.app.domain

// Pure money math shared by Home, Goals and AddTransaction — no Android, Room or Flow
// types, so every rule here is unit-tested (see MoneyMathTest).
//
// The money model in one place:
//  - transactionBalance = all-time income − all-time expense transactions.
//  - Some Kumbara money never had a transaction behind it: "Kumbaraya At" incomes (and
//    Kumbara-destination recurring incomes) are recorded ONLY as manual_deposit entries.
//    That money is real, so it's added back to get the user's total money.
//  - Everything else in the Kumbara (salary_limit_diff, monthly_leftover, withdrawals,
//    reversals, goal deposits/releases) was carved out of transactionBalance, so it's
//    already counted there.
//  - Goals are compartments INSIDE the Kumbara: money the user put into a goal is real
//    Kumbara money (kumbaraBalance includes it). Only the Kumbara's free part (goal
//    compartments excluded) can cover an overspend.
object MoneyMath {

    // Everything the user has — "Mevcut Bakiye". The Kumbara is a part of this, not on top.
    fun totalBalance(transactionBalance: Double, manualKumbaraDeposits: Double): Double =
        transactionBalance + manualKumbaraDeposits

    // Total money minus whatever sits in the Kumbara (goal compartments included).
    fun unreservedBalance(
        transactionBalance: Double,
        manualKumbaraDeposits: Double,
        kumbaraBalance: Double,
    ): Double = totalBalance(transactionBalance, manualKumbaraDeposits) - kumbaraBalance

    // "Harcanabilir": everything outside the Kumbara. Goals no longer reserve anything on
    // their own — money only leaves spendable when the user actually puts it into a goal.
    fun spendableBalance(
        transactionBalance: Double,
        manualKumbaraDeposits: Double,
        kumbaraBalance: Double,
    ): Double = unreservedBalance(transactionBalance, manualKumbaraDeposits, kumbaraBalance)

    // How much of a new expense lands past the month's spending limit. 0 when it still fits.
    fun limitOverage(monthExpenseBefore: Double, expenseAmount: Double, limit: Double): Double {
        val after = monthExpenseBefore + expenseAmount
        if (after <= limit) return 0.0
        return after - maxOf(monthExpenseBefore, limit)
    }

    // What the Kumbara can actually cover of an overage — never more than its FREE part
    // holds (goal compartments are untouchable), never negative. 0 means there's nothing
    // to withdraw (and nothing to ask the user about).
    fun kumbaraWithdrawal(overage: Double, freeKumbaraBalance: Double): Double =
        minOf(overage, freeKumbaraBalance).coerceAtLeast(0.0)

    // What an EDITED expense should have drawn from the Kumbara in total. The expense's
    // old amount comes out of the period total first (oldAmountInPeriod is 0 when it was
    // an income or sat in another period), and what it already drew is counted as back
    // in the Kumbara — the edit returns it before taking the new amount.
    fun editedExpenseWithdrawal(
        periodExpenseTotal: Double,
        oldAmountInPeriod: Double,
        newAmount: Double,
        limit: Double,
        freeKumbaraBalance: Double,
        alreadyWithdrawn: Double,
    ): Double {
        val overage = limitOverage(periodExpenseTotal - oldAmountInPeriod, newAmount, limit)
        return kumbaraWithdrawal(overage, freeKumbaraBalance + alreadyWithdrawn)
    }
}
