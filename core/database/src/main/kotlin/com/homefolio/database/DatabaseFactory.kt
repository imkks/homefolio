package com.homefolio.database

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * Builds the SQLCipher-encrypted [HomefolioDatabase].
 *
 * Dependency note for the foundation build: this targets the current
 * `net.zetetic:sqlcipher-android` artifact, whose Room factory is
 * [SupportOpenHelperFactory] and which requires `System.loadLibrary("sqlcipher")`
 * before first use (done in [create]). The legacy
 * `net.sqlcipher:android-database-sqlcipher` artifact exposes the same
 * wiring as `net.sqlcipher.database.SupportFactory` without the explicit
 * loadLibrary call; if the foundation pins the legacy artifact instead,
 * only this file changes. Pin whichever is chosen, verify its 16 KB
 * page-size native-library compatibility, and keep it updated
 * (threat model: parser/native supply chain).
 *
 * Hard rules enforced here:
 * - No `fallbackToDestructiveMigration`, ever (see Migrations.kt).
 * - No `allowMainThreadQueries`: all access is suspend/Flow off the main
 *   thread; cold-start budget assumes it.
 * - The app manifest must set `android:allowBackup="false"` (and no
 *   device-transfer extraction) until real backup ships. V1 has no
 *   backup and no sync; that trade-off is disclosed to the user, and the
 *   schema (UUID PKs, append-only events) is designed not to block a
 *   future encrypted export/backup. The wrapped key additionally lives
 *   in noBackupFilesDir as defence in depth.
 * - No PAN, amount, or statement content in logs or filenames. The
 *   database name is neutral; this factory logs nothing.
 */
object DatabaseFactory {

    /**
     * Create (but do not yet open) the database. Opening happens lazily on
     * first DAO access, off the main thread.
     *
     * @throws DatabaseKeyUnavailableException if an existing database's
     *   key cannot be recovered. The app must surface this as honest
     *   data-loss copy with a re-import path — never delete-and-retry
     *   silently.
     */
    fun create(
        context: Context,
        checkpoint: (String) -> Unit = {},
    ): HomefolioDatabase {
        val appContext = context.applicationContext
        // Delete-all pending wipe: the previous process wiped the
        // tables, wrote this marker and restarted; destroy the
        // database files + wrapped key BEFORE anything opens them, so
        // deleted rows are not recoverable from freed SQLCipher pages
        // and the old key cannot decrypt a leftover file. Every entry
        // point (UI holder, price worker) funnels through create().
        consumePendingWipe(appContext)
        checkpoint("before_loadlibrary")
        System.loadLibrary("sqlcipher")
        checkpoint("after_loadlibrary")

        val keyManager = DatabaseKeyManager(appContext)
        val databaseFile = appContext.getDatabasePath(HomefolioDatabase.DATABASE_NAME)
        checkpoint("before_keystore")
        val passphrase = keyManager.getOrCreatePassphrase(
            databaseFileExists = databaseFile.exists(),
        )
        checkpoint("after_keystore")
        checkpoint("before_room_build")
        try {
            // The factory retains its own copy for reopening; zero ours.
            val factory = SupportOpenHelperFactory(passphrase.copyOf())
            return Room.databaseBuilder(
                appContext,
                HomefolioDatabase::class.java,
                HomefolioDatabase.DATABASE_NAME,
            )
                .openHelperFactory(factory)
                // The WorkManager price-refresh worker opens its own
                // instance in the same process; without multi-instance
                // invalidation its writes never re-emit the UI's Flows.
                .enableMultiInstanceInvalidation()
                .addMigrations(*ALL_MIGRATIONS)
                // WAL: import/refresh writes don't block UI Flow reads.
                // The -wal/-shm sidecars are SQLCipher-encrypted too.
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                .addCallback(SeedSettingsCallback)
                .addCallback(SecureDeleteCallback)
                // FORBIDDEN: .fallbackToDestructiveMigration(...)
                // FORBIDDEN: .allowMainThreadQueries()
                .build()
                .also { checkpoint("after_room_build") }
        } finally {
            passphrase.fill(0)
        }
    }

    /**
     * Create AND force-open the database (real first query) so any
     * SQLCipher/Keystore/schema failure surfaces here, inside the
     * caller's try/catch — never later inside a Flow collector.
     * Blocking: call on an IO dispatcher.
     *
     * Fresh-install retry: if neither a database file nor a wrapped key
     * existed before this launch, a failed first open cannot lose user
     * data, so wipe the partial files and retry exactly once. If either
     * existed, the failure is rethrown untouched — existing data is
     * never silently deleted.
     */
    fun createVerified(
        context: Context,
        checkpoint: (String) -> Unit = {},
    ): HomefolioDatabase {
        val appContext = context.applicationContext
        val dbExisted = appContext.getDatabasePath(HomefolioDatabase.DATABASE_NAME).exists()
        val keyExisted = DatabaseKeyManager(appContext).hasWrappedPassphrase()
        var failed: HomefolioDatabase? = null
        try {
            val db = create(appContext, checkpoint)
            failed = db
            checkpoint("before_first_query")
            // Force open: creates schema + seed row on first run, verifies
            // the passphrase against an existing database otherwise.
            db.openHelper.writableDatabase
                .query("SELECT count(*) FROM settings").use { it.moveToFirst() }
            checkpoint("after_first_query")
            return db
        } catch (t: Throwable) {
            if (!shouldRetryFreshInstall(dbExisted, keyExisted)) throw t
            // Close the failed instance first: deleting the files under
            // an open SQLCipher connection leaks the handle and can
            // leave WAL sidecars that the retry then reopens.
            deleteDatabaseAndKey(appContext, failed)
            val db = create(appContext, checkpoint)
            checkpoint("before_first_query")
            db.openHelper.writableDatabase
                .query("SELECT count(*) FROM settings").use { it.moveToFirst() }
            checkpoint("after_first_query")
            return db
        }
    }

    /**
     * Delete-everything: close the database, delete its files (including
     * WAL sidecars), then destroy the wrapped passphrase + Keystore key.
     * Only for the user-confirmed full-wipe step of the delete-data plan.
     * Partial category deletes use the DAO `wipe*` methods instead and
     * keep the database/key alive.
     *
     * The caller must ensure no DAO work is in flight and must drop its
     * [HomefolioDatabase] reference afterwards; a later [create] starts a
     * genuinely fresh, empty database with a fresh key.
     */
    private const val PENDING_WIPE_FILE = "pending-full-wipe"

    /**
     * Mark that the next [create] must destroy database + key first.
     * Written by delete-all just before it restarts the process; if
     * the restart never happens, the next cold start still honours it.
     */
    fun requestPendingWipe(context: Context) {
        val marker = java.io.File(
            context.applicationContext.noBackupFilesDir, PENDING_WIPE_FILE,
        )
        runCatching { marker.writeText("wipe") }
    }

    /** True when a delete-all wipe is waiting for the next [create]. */
    fun hasPendingWipe(context: Context): Boolean =
        java.io.File(
            context.applicationContext.noBackupFilesDir, PENDING_WIPE_FILE,
        ).isFile

    private fun consumePendingWipe(context: Context) {
        // Serialised: UI and worker creates racing on cold start must
        // not delete files under each other's open instance. The
        // first caller wipes; later callers see no marker.
        synchronized(PENDING_WIPE_LOCK) {
            val marker = java.io.File(
                context.noBackupFilesDir, PENDING_WIPE_FILE,
            )
            if (!marker.isFile) return
            marker.delete()
            deleteDatabaseAndKey(context, null)
        }
    }

    private val PENDING_WIPE_LOCK = Any()

    fun deleteDatabaseAndKey(context: Context, database: HomefolioDatabase?) {
        val appContext = context.applicationContext
        database?.close()
        // deleteDatabase removes the db file plus journal/WAL sidecars on
        // current Android; remove any stragglers explicitly as well.
        appContext.deleteDatabase(HomefolioDatabase.DATABASE_NAME)
        val dbFile = appContext.getDatabasePath(HomefolioDatabase.DATABASE_NAME)
        listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
            val file = java.io.File(dbFile.path + suffix)
            if (file.exists()) file.delete()
        }
        DatabaseKeyManager(appContext).destroyKeyMaterial()
    }

    /**
     * PRAGMA secure_delete=ON: freed pages are zeroed instead of
     * lingering in the encrypted file, so wiped holdings/prices are
     * not recoverable by anyone who later obtains the key. Per-
     * connection pragma, so it is set on every open.
     */
    private object SecureDeleteCallback : RoomDatabase.Callback() {
        override fun onOpen(db: SupportSQLiteDatabase) {
            super.onOpen(db)
            runCatching { db.execSQL("PRAGMA secure_delete = ON") }
        }
    }

    /**
     * Seed the singleton settings row at creation so consent state
     * (NOT_ASKED — zero network before explicit consent), app-lock
     * defaults, and the ledger-version counter always exist. Timestamps
     * are epoch millis, matching the Instant converter.
     */
    private object SeedSettingsCallback : RoomDatabase.Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            super.onCreate(db)
            val now = System.currentTimeMillis()
            db.execSQL(
                """
                INSERT OR IGNORE INTO settings (
                    id, feed_consent_state, feed_consent_decided_at,
                    app_lock_method, auto_lock_seconds, hide_in_recents,
                    mask_amounts_while_locked, ledger_version,
                    created_at, updated_at
                ) VALUES (1, 'NOT_ASKED', NULL,
                    'BIOMETRIC_OR_DEVICE_CREDENTIAL', 60, 1, 1, 0, $now, $now)
                """.trimIndent(),
            )
        }
    }
}

/**
 * Fresh-install retry is only safe when neither a database nor a wrapped
 * key existed before this launch — then a failed first open cannot lose
 * user data. If either existed, the failure must surface untouched.
 */
internal fun shouldRetryFreshInstall(
    databaseExisted: Boolean,
    wrappedKeyExisted: Boolean,
): Boolean = !databaseExisted && !wrappedKeyExisted
