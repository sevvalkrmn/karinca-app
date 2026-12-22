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
        )
        assertEquals(1_000.0, spendable, delta)
        assertEquals(1_500.0, MoneyMath.totalBalance(1_000.0, 500.0), delta)
    }

    @Test
    fun `overspend covered by Kumbara leaves spendable unchanged`() {
        val before = MoneyMath.spendableBalance(1_000.0, 500.0, 500.0)
        // 300 expense (transaction) paid out of the Kumbara (−300 withdrawal entry).
        val after = MoneyMath.spendableBalance(700.0, 500.0, 200.0)
        assertEquals(before, after, delta)
    }

    @Test
    fun `putting spendable money into a goal moves it into the Kumbara`() {
        // 30.000 salary, 10.000 Kumbara; user puts 1.500 into a goal (+1.500 goal_deposit).
        val spendable = MoneyMath.spendableBalance(30_000.0, 0.0, kumbaraBalance = 11_500.0)
        assertEquals(18_500.0, spendable, delta)
        assertEquals(30_000.0, MoneyMath.totalBalance(30_000.0, 0.0), delta)
    }

    @Test
    fun `moving free Kumbara money into a goal changes nothing spendable`() {
        // A goal_transfer pair (−500 free, +500 goal) leaves the Kumbara total as it was.
        assertEquals(
            MoneyMath.spendableBalance(30_000.0, 0.0, 10_000.0),
            MoneyMath.spendableBalance(30_000.0, 0.0, 10_000.0 - 500.0 + 500.0),
            delta,
        )
    }

    @Test
    fun `overspend never reaches into goal compartments`() {
        // Kumbara 10.000 of which 9.000 sits in goals → only 1.000 can cover an overage.
        assertEquals(1_000.0, MoneyMath.kumbaraWithdrawal(overage = 2_500.0, freeKumbaraBalance = 1_000.0), delta)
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
    fun `editing an over-limit expense down gives the Kumbara money back`() {
        // Limit 20k, period total 21k including this 3k expense that drew 1k. Cut to 1k: fits again.
        assertEquals(0.0, MoneyMath.editedExpenseWithdrawal(21_000.0, 3_000.0, 1_000.0, 20_000.0, 4_000.0, 1_000.0), delta)
    }

    @Test
    fun `editing an expense does not count its old amount twice`() {
        // Same 3k expense, unchanged: still exactly the 1k it already holds.
        assertEquals(1_000.0, MoneyMath.editedExpenseWithdrawal(21_000.0, 3_000.0, 3_000.0, 20_000.0, 4_000.0, 1_000.0), delta)
    }

    @Test
    fun `editing an expense up draws the new overage, counting its own withdrawal as available`() {
        // 3k -> 6k: 4k over; free Kumbara 3k plus the 1k it already holds covers it.
        assertEquals(4_000.0, MoneyMath.editedExpenseWithdrawal(21_000.0, 3_000.0, 6_000.0, 20_000.0, 3_000.0, 1_000.0), delta)
    }

    @Test
    fun `an expense moved into a period counts in full`() {
        assertEquals(500.0, MoneyMath.editedExpenseWithdrawal(19_500.0, 0.0, 1_000.0, 20_000.0, 5_000.0, 0.0), delta)
    }

    @Test
    fun `kumbaraWithdrawal never exceeds what the Kumbara holds`() {
        assertEquals(200.0, MoneyMath.kumbaraWithdrawal(overage = 1_000.0, freeKumbaraBalance = 200.0), delta)
        assertEquals(300.0, MoneyMath.kumbaraWithdrawal(overage = 300.0, freeKumbaraBalance = 5_000.0), delta)
    }

    @Test
    fun `kumbaraWithdrawal is zero for an empty or negative Kumbara`() {
        assertEquals(0.0, MoneyMath.kumbaraWithdrawal(1_000.0, 0.0), delta)
        assertEquals(0.0, MoneyMath.kumbaraWithdrawal(1_000.0, -50.0), delta)
    }
}
