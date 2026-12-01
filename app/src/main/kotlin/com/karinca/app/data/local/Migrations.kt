package com.karinca.app.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// Real migrations from here on: the app is live, and a destructive fallback wipes the
// outbox too — losing any change the user made offline that hasn't synced yet. Every
// schema bump must add one of these (fallbackToDestructiveMigration in DatabaseModule
// only remains as a last resort for a path with no migration).

// Optional AI-processing consent (consents.llmConsentAt). Local rows get null here; the
// sync re-pull brings each user's real value, backfilled server-side.
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE consents ADD COLUMN llmConsentAt INTEGER")
    }
}

// Payday (profiles.incomeDayOfMonth). Default 1 = the old calendar-month behavior.
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE profiles ADD COLUMN incomeDayOfMonth INTEGER NOT NULL DEFAULT 1")
    }
}

val ALL_MIGRATIONS = arrayOf(MIGRATION_11_12, MIGRATION_12_13)
