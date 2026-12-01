package com.karinca.app.ui.report

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.karinca.app.data.local.CoachTone
import com.karinca.app.data.local.entity.WeeklyReportEntity
import com.karinca.app.data.report.ReportFacts
import com.karinca.app.data.repository.AuthRepository
import com.karinca.app.data.repository.EntitlementRepository
import com.karinca.app.data.repository.WeeklyReportRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

// State for the weekly coach report — shared by the (not yet designed) report screen
// and Home's coach card, which only differ in how much of it they show.
sealed interface CoachReportState {
    data object Loading : CoachReportState

    // The report is a Pro feature: the screen shows the paywall instead.
    data object NotPro : CoachReportState

    // Pro, but no report has been generated yet (first Monday hasn't come).
    data object NoReportYet : CoachReportState

    data class Ready(val report: CoachReport) : CoachReportState
}

data class CoachReport(
    val id: String,
    val weekStart: LocalDate,
    val weekEnd: LocalDate,
    // Null while the narration is still being written (or was rejected for using a
    // number the engine didn't compute — see ai-service narration_check). The facts
    // are already final either way.
    val narration: String?,
    // The numbers behind the narration, for the "bu sayılar nereden?" section. Null if
    // this build can't read the report's facts contract.
    val facts: ReportFacts?,
    val tone: CoachTone,
    // Not opened yet — drives the one-time "new report" reveal.
    val isNew: Boolean,
)

// Pure so it can be unit-tested without Room or a ViewModel.
fun coachReportState(isPro: Boolean, latest: WeeklyReportEntity?, lastSeenReportId: String?): CoachReportState = when {
    !isPro -> CoachReportState.NotPro
    latest == null -> CoachReportState.NoReportYet
    else -> CoachReportState.Ready(
        CoachReport(
            id = latest.id,
            weekStart = latest.weekStart,
            weekEnd = latest.weekEnd,
            narration = latest.narration?.takeIf { it.isNotBlank() },
            facts = ReportFacts.parse(latest.factsJson, latest.contractVersion),
            tone = latest.coachToneUsed,
            isNew = latest.id != lastSeenReportId,
        ),
    )
}

@HiltViewModel
class CoachReportViewModel @Inject constructor(
    authRepository: AuthRepository,
    entitlementRepository: EntitlementRepository,
    private val weeklyReportRepository: WeeklyReportRepository,
) : ViewModel() {

    // The last report the user has opened (lives in DataStore). Null = not read yet —
    // distinct from LastSeen(null), "never opened one" — so an already-seen report never
    // flashes as new while the read is in flight. markSeen() updates it directly.
    private data class LastSeen(val reportId: String?)
    private val lastSeen = MutableStateFlow<LastSeen?>(null)

    val state: StateFlow<CoachReportState> = run {
        val uid = authRepository.currentUserIdOrNull()
        if (uid == null) {
            flowOf(CoachReportState.NotPro)
        } else {
            viewModelScope.launch { lastSeen.value = LastSeen(weeklyReportRepository.lastSeenReportId()) }
            combine(
                entitlementRepository.observeIsPro(uid),
                weeklyReportRepository.observeLatest(uid),
                lastSeen,
            ) { isPro, latest, seen ->
                if (seen == null) CoachReportState.Loading else coachReportState(isPro, latest, seen.reportId)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CoachReportState.Loading)

    // Call once the report has actually been shown, so the "new" reveal plays only once.
    fun markSeen(reportId: String) {
        viewModelScope.launch {
            weeklyReportRepository.markSeen(reportId)
            lastSeen.value = LastSeen(reportId)
        }
    }
}
