package com.karinca.app.ui

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import java.time.LocalDate

// Today's date, re-emitted when it changes, so a screen left open across midnight
// (or a payday) moves on to the new day instead of showing yesterday's numbers.
// Checked once a minute rather than timed to midnight: a coroutine delay stops
// counting while the phone sleeps, so a single long wait could wake up hours late.
fun currentDateFlow(checkEveryMillis: Long = 60_000L): Flow<LocalDate> = flow {
    while (true) {
        emit(LocalDate.now())
        delay(checkEveryMillis)
    }
}.distinctUntilChanged()
