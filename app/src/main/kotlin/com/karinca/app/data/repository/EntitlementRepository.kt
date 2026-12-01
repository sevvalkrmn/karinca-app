package com.karinca.app.data.repository

import com.karinca.app.data.local.dao.EntitlementDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

// Read-only: entitlements are written only server-side (RevenueCat webhook) and pulled
// down by sync. No row means not Pro.
@Singleton
class EntitlementRepository @Inject constructor(
    private val entitlementDao: EntitlementDao,
) {
    fun observeIsPro(userId: String): Flow<Boolean> =
        entitlementDao.observe(userId).map { it?.isPro == true }
}
