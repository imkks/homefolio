package com.homefolio.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migration policy (locked):
 *
 * 1. Every shipped schema version has a hand-written migration path to
 *    current, covered by Room migration tests (MigrationTestHelper)
 *    running from each shipped version, with golden ledger fixtures
 *    replayed after migration to prove figures did not change.
 * 2. `fallbackToDestructiveMigration` (and its on-downgrade variant) is
 *    FORBIDDEN in every build type, debug included — debug habits leak
 *    into release, and in V1 this database is the user's only copy
 *    (allowBackup=false, backup is later). A missing migration must fail
 *    loudly in development, never wipe a household ledger in production.
 * 3. Migrations are additive where possible (new table / nullable column
 *    / index). Money columns stay TEXT decimal; unknown stays NULL — a
 *    migration must never backfill 0 or epoch for unknown cost/date.
 *    Enum renames are data migrations (UPDATE ... SET x = 'NEW' WHERE
 *    x = 'OLD'), never silent code renames.
 * 4. Downgrades are not supported: installing an older build over a
 *    newer database fails rather than guessing. (Play updates are
 *    forward-only in practice.)
 * 5. A halted release's schema change stays forward-fixable: once a
 *    version ships to anyone, its migration is immutable; fixes ship as
 *    the next version.
 *
 * Room AutoMigration may be used for purely additive changes in future,
 * but only with the same migration tests; anything touching
 * ledger_events payload semantics gets a manual migration like below.
 */

/**
 * PLACEHOLDER for the first schema change. The database is still at
 * version 1, so this migration never runs today. Before bumping
 * [HomefolioDatabase.VERSION] to 2:
 *
 * 1. Replace the body with the real DDL (CREATE TABLE / ALTER TABLE /
 *    CREATE INDEX) matching the new entities exactly — Room validates
 *    the post-migration schema against the entities and fails on drift.
 * 2. Check in the exported v1 and v2 schema JSON (room.schemaLocation).
 * 3. Add a MigrationTestHelper test: create v1, insert golden-fixture
 *    rows (including NULL cost/date, a reversal, a dedup pair), migrate,
 *    assert rows and replayed figures are unchanged.
 * 4. Keep this object in [ALL_MIGRATIONS]; never edit it after v2 ships.
 *
 * It throws rather than no-ops so that bumping the version without
 * writing the migration fails immediately in development instead of
 * corrupting the identity hash / silently losing data.
 */
val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        throw IllegalStateException(
            "MIGRATION_1_2 is a placeholder: write the real migration and its " +
                "MigrationTestHelper test before bumping HomefolioDatabase.VERSION to 2. " +
                "fallbackToDestructiveMigration is forbidden (see Migrations.kt).",
        )
    }
}

/** Every migration, in order. Passed to Room.databaseBuilder.addMigrations. */
val ALL_MIGRATIONS: Array<Migration> = arrayOf(
    // MIGRATION_1_2 is registered now so the wiring is exercised from day
    // one; Room only invokes it when opening a v1 database with code whose
    // VERSION is 2, which must not ship until the placeholder is replaced.
    MIGRATION_1_2,
)
