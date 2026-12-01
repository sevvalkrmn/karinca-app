package com.karinca.app.ui.report

import com.karinca.app.data.local.CoachTone
import com.karinca.app.data.local.entity.WeeklyReportEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class CoachReportStateTest {

    // Shaped exactly like what ai-service stores in weekly_reports.facts_json
    // (ReportFacts.model_dump(mode="json")), including a field this build doesn't know.
    private val factsJson = """
        {"contract_version":"v1","week_start":"2026-11-23","week_end":"2026-11-29",
         "income_total":0.0,"expense_total":3456.78,"net":-3456.78,
         "category_breakdown":[{"category_name":"Yemek","total":1234.56,"transaction_count":9,"pct_of_expense":35.71}],
         "vs_last_week":{"expense_delta":-300.0,"expense_delta_pct":-7.98,"income_delta":0.0},
         "anomaly":null,
         "budget_status":{"reference_type":"limit","reference_amount":20000.0,"month_expense_so_far":12500.0,"pct_used":62.5},
         "goals_snapshot":[],
         "savings_suggestion":{"category_name":"Yemek","current_weekly_spend":1234.56,"suggested_cut_pct":10.0,"suggested_savings_try":123.46},
         "some_future_field":42}
    """.trimIndent()

    private fun report(
        id: String = "r1",
        narration: String? = "Bu hafta 3.456,78 TL harcadın.",
        contract: String = "v1",
        json: String = factsJson,
    ) = WeeklyReportEntity(
        id = id,
        userId = "u1",
        weekStart = LocalDate.of(2026, 11, 23),
        weekEnd = LocalDate.of(2026, 11, 29),
        contractVersion = contract,
        factsJson = json,
        narration = narration,
        coachToneUsed = CoachTone.BALANCED,
        profileSnapshotJson = "{}",
        createdAt = Instant.EPOCH,
        updatedAt = Instant.EPOCH,
    )

    @Test
    fun `non-Pro users get the paywall state even with a report`() {
        assertEquals(CoachReportState.NotPro, coachReportState(isPro = false, latest = report(), lastSeenReportId = null))
    }

    @Test
    fun `Pro user before the first Monday`() {
        assertEquals(CoachReportState.NoReportYet, coachReportState(isPro = true, latest = null, lastSeenReportId = null))
    }

    @Test
    fun `ready report carries parsed facts`() {
        val ready = coachReportState(true, report(), null) as CoachReportState.Ready
        val facts = ready.report.facts!!
        assertEquals(3456.78, facts.expenseTotal, 0.001)
        assertEquals("Yemek", facts.categoryBreakdown.single().categoryName)
        assertEquals(62.5, facts.budgetStatus!!.pctUsed, 0.001)
        assertEquals(123.46, facts.savingsSuggestion!!.suggestedSavingsTry, 0.001)
        assertNull(facts.anomaly)
    }

    @Test
    fun `new until seen`() {
        assertTrue((coachReportState(true, report(id = "r2"), "r1") as CoachReportState.Ready).report.isNew)
        assertFalse((coachReportState(true, report(id = "r2"), "r2") as CoachReportState.Ready).report.isNew)
    }

    @Test
    fun `missing or blank narration reads as still being prepared`() {
        assertNull((coachReportState(true, report(narration = null), null) as CoachReportState.Ready).report.narration)
        assertNull((coachReportState(true, report(narration = "  "), null) as CoachReportState.Ready).report.narration)
    }

    @Test
    fun `unknown contract or broken facts never get misread`() {
        assertNull((coachReportState(true, report(contract = "v2"), null) as CoachReportState.Ready).report.facts)
        assertNull((coachReportState(true, report(json = "{not json"), null) as CoachReportState.Ready).report.facts)
    }
}
