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
//    reversals) was carved out of transactionBalance, so it's already counted there.
object MoneyMath {

    // Everything the user has — "Mevcut Bakiye". The Kumbara is a part of this, not on top.
    fun totalBalance(transactionBalance: Double, manualKumbaraDeposits: Double): Double =
        transactionBalance + manualKumbaraDeposits

    // Total money minus whatever sits in the Kumbara: the pool everyday spending and goal
    // reservations both come out of.
    fun unreservedBalance(
        transactionBalance: Double,
        manualKumbaraDeposits: Double,
        kumbaraBalance: Double,
    ): Double = totalBalance(transactionBalance, manualKumbaraDeposits) - kumbaraBalance

    // "Harcanabilir": the unreserved pool minus what active goals are paced to hold by today.
    fun spendableBalance(
        transactionBalance: Double,
        manualKumbaraDeposits: Double,
        kumbaraBalance: Double,
        goalReservations: Double,
    ): Double = unreservedBalance(transactionBalance, manualKumbaraDeposits, kumbaraBalance) - goalReservations

    // How much of a new expense lands past the month's spending limit. 0 when it still fits.
    fun limitOverage(monthExpenseBefore: Double, expenseAmount: Double, limit: Double): Double {
        val after = monthExpenseBefore + expenseAmount
        if (after <= limit) return 0.0
        return after - maxOf(monthExpenseBefore, limit)
    }

    // What the Kumbara can actually cover of an overage — never more than it holds, never
    // negative. 0 means there's nothing to withdraw (and nothing to ask the user about).
    fun kumbaraWithdrawal(overage: Double, kumbaraBalance: Double): Double =
        minOf(overage, kumbaraBalance).coerceAtLeast(0.0)
}
