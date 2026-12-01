package com.karinca.app.data.report

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Client mirror of ai-service/app/models.py's ReportFacts, contract "v1" — the exact
// numbers the narration was written from. The report screen shows these next to the
// narration ("bu sayılar nereden?"), so every number the coach says can be checked
// against the deterministic engine's output. Keep in step with models.py; a renamed
// or reinterpreted field there means a contract_version bump, see parse().

@Serializable
data class ReportFacts(
    @SerialName("contract_version") val contractVersion: String = "v1",
    @SerialName("week_start") val weekStart: String,
    @SerialName("week_end") val weekEnd: String,
    @SerialName("income_total") val incomeTotal: Double,
    @SerialName("expense_total") val expenseTotal: Double,
    val net: Double,
    @SerialName("category_breakdown") val categoryBreakdown: List<CategoryBreakdownItem> = emptyList(),
    @SerialName("vs_last_week") val vsLastWeek: WeekComparison? = null,
    val anomaly: AnomalyFlag? = null,
    @SerialName("budget_status") val budgetStatus: BudgetStatus? = null,
    @SerialName("goals_snapshot") val goalsSnapshot: List<GoalSnapshot> = emptyList(),
    @SerialName("savings_suggestion") val savingsSuggestion: SavingsSuggestion? = null,
) {
    companion object {
        const val SUPPORTED_CONTRACT = "v1"

        private val json = Json { ignoreUnknownKeys = true }

        // Null when the payload is from a contract this build doesn't understand (or
        // is malformed) — the screen then shows the narration alone rather than
        // risking a misread number.
        fun parse(factsJson: String, contractVersion: String): ReportFacts? {
            if (contractVersion != SUPPORTED_CONTRACT) return null
            return runCatching { json.decodeFromString<ReportFacts>(factsJson) }.getOrNull()
        }
    }
}

@Serializable
data class CategoryBreakdownItem(
    @SerialName("category_name") val categoryName: String,
    val total: Double,
    @SerialName("transaction_count") val transactionCount: Int,
    @SerialName("pct_of_expense") val pctOfExpense: Double,
)

@Serializable
data class WeekComparison(
    @SerialName("expense_delta") val expenseDelta: Double,
    @SerialName("expense_delta_pct") val expenseDeltaPct: Double,
    @SerialName("income_delta") val incomeDelta: Double,
)

@Serializable
data class AnomalyFlag(
    @SerialName("category_name") val categoryName: String,
    @SerialName("this_week_total") val thisWeekTotal: Double,
    @SerialName("trailing_avg") val trailingAvg: Double,
    @SerialName("pct_above_avg") val pctAboveAvg: Double,
)

@Serializable
data class BudgetStatus(
    @SerialName("reference_type") val referenceType: String,
    @SerialName("reference_amount") val referenceAmount: Double,
    @SerialName("month_expense_so_far") val monthExpenseSoFar: Double,
    @SerialName("pct_used") val pctUsed: Double,
)

@Serializable
data class GoalSnapshot(
    val name: String,
    @SerialName("target_amount") val targetAmount: Double,
    @SerialName("current_amount") val currentAmount: Double,
    @SerialName("target_date") val targetDate: String,
    @SerialName("pct_complete") val pctComplete: Double,
)

@Serializable
data class SavingsSuggestion(
    @SerialName("category_name") val categoryName: String,
    @SerialName("current_weekly_spend") val currentWeeklySpend: Double,
    @SerialName("suggested_cut_pct") val suggestedCutPct: Double,
    @SerialName("suggested_savings_try") val suggestedSavingsTry: Double,
)
