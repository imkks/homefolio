package com.homefolio.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * Homefolio's single durable store (architecture §4): ledger events,
 * people/accounts/instruments, price observations, import batches, feed
 * consent + request log, and settings — SQLCipher-encrypted at rest
 * (see DatabaseFactory / DatabaseKeyManager).
 *
 * - [exportSchema] is true so every shipped schema is checked in and
 *   migration tests can run from each version to current. The foundation
 *   build must set the Room KSP schema location, e.g.
 *   `ksp { arg("room.schemaLocation", "$projectDir/schemas") }`,
 *   and check the generated `schemas/` JSON into version control.
 * - Version bumps require a hand-written, tested migration in
 *   Migrations.kt. `fallbackToDestructiveMigration` is FORBIDDEN in
 *   every build type: in V1 (no backup, allowBackup=false) this database
 *   is the user's only copy of their ledger.
 */
@Database(
    entities = [
        PersonEntity::class,
        AccountEntity::class,
        InstrumentEntity::class,
        LedgerEventEntity::class,
        PriceEntity::class,
        RequestLogEntity::class,
        ImportEntity::class,
        ImportItemEntity::class,
        ImportCancelledLegEntity::class,
        SettingsEntity::class,
        FeedSourceToggleEntity::class,
        FeedStateEntity::class,
        MfPortfolioHoldingEntity::class,
        IsinRegistryEntity::class,
    ],
    version = HomefolioDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class HomefolioDatabase : RoomDatabase() {

    abstract fun personDao(): PersonDao
    abstract fun accountDao(): AccountDao
    abstract fun instrumentDao(): InstrumentDao
    abstract fun ledgerEventDao(): LedgerEventDao
    abstract fun priceDao(): PriceDao
    abstract fun requestLogDao(): RequestLogDao
    abstract fun importDao(): ImportDao
    abstract fun settingsDao(): SettingsDao
    abstract fun feedStateDao(): FeedStateDao
    abstract fun bulkDao(): BulkDao

    companion object {
        const val VERSION = 7

        /**
         * Neutral filename: no PAN, name, or account detail ever appears
         * in a filename (architecture §7). Lives in app-private storage.
         */
        const val DATABASE_NAME = "homefolio.db"
    }
}
