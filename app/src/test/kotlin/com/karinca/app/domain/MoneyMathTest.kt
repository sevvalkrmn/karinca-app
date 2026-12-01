package com.karinca.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class MoneyMathTest {

    private val delta = 0.0001

    @Test
    fun `salary split - Kumbara carved out of the salary is subtracted once`() {
        // Onboarding: 30.000 income, 20.000 limit → 10.000 salary_limit_diff into Kumbara.
        val spendable = MoneyMath.spendableBalance(
            transactionBalance = 30_000.0,
            manualKumbaraDeposits = 0.0,
            kumbaraBalance = 10_000.0,
            goalReservations = 0.0,
        )
        assertEquals(20_000.0, spendable, delta)
        assertEquals(30_000.0, MoneyMath.totalBalance(30_000.0, 0.0), delta)
    }

    @Test
    fun `Kumbaraya At income does not reduce spendable`() {
        // Regression: a 500 income sent straight to the Kumbara has no transaction, so it
        // used to be subtracted from a balance it was never part of (1000 → 500).
        val spendable = MoneyMath.spendableBalance(
            transactionBalance = 1_000.0,
            manualKumbaraDeposits = 500.0,
            kumbaraBalance = 500.0,
            goalReservations = 0.0,
        )
        assertEquals(1_000.0, spendable, delta)
        assertEquals(1_500.0, MoneyMath.totalBalance(1_000.0, 500.0), delta)
    }

    @Test
    fun `overspend covered by Kumbara leaves spendable unchanged`() {
        val before = MoneyMath.spendableBalance(1_000.0, 500.0, 500.0, 0.0)
        // 300 expense (transaction) paid out of the Kumbara (−300 withdrawal entry).
        val after = MoneyMath.spendableBalance(700.0, 500.0, 200.0, 0.0)
        assertEquals(before, after, delta)
    }

    @Test
    fun `goal reservations come out of spendable`() {
        val spendable = MoneyMath.spendableBalance(30_000.0, 0.0, 10_000.0, goalReservations = 1_500.0)
        assertEquals(18_500.0, spendable, delta)
    }

    @Test
    fun `limitOverage is zero while still under the limit`() {
        assertEquals(0.0, MoneyMath.limitOverage(monthExpenseBefore = 15_000.0, expenseAmount = 5_000.0, limit = 20_000.0), delta)
    }

    @Test
    fun `limitOverage counts only the part past the limit`() {
        assertEquals(1_000.0, MoneyMath.limitOverage(19_000.0, 2_000.0, 20_000.0), delta)
    }

    @Test
    fun `limitOverage is the whole expense once already over`() {
        assertEquals(500.0, MoneyMath.limitOverage(21_000.0, 500.0, 20_000.0), delta)
    }

    @Test
    fun `kumbaraWithdrawal never exceeds what the Kumbara holds`() {
        assertEquals(200.0, MoneyMath.kumbaraWithdrawal(overage = 1_000.0, kumbaraBalance = 200.0), delta)
        assertEquals(300.0, MoneyMath.kumbaraWithdrawal(overage = 300.0, kumbaraBalance = 5_000.0), delta)
    }

    @Test
    fun `kumbaraWithdrawal is zero for an empty or negative Kumbara`() {
        assertEquals(0.0, MoneyMath.kumbaraWithdrawal(1_000.0, 0.0), delta)
        assertEquals(0.0, MoneyMath.kumbaraWithdrawal(1_000.0, -50.0), delta)
    }
}
