package com.homefolio.app.data.chavannicopy

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import java.io.File

/**
 * Read-only reader for a Chavanni SQLite database file.
 *
 * The picked file is first copied into app-private cache (the
 * importer owns that), then opened here with
 * [SQLiteDatabase.OPEN_READONLY]. Only allowlisted tables are
 * SELECTed ([ChavanniTableRegistry.readableTables]); secret/auth/
 * token/plugin/review tables are never queried, so their contents
 * cannot leak into a report, a log or the preserved tenant.
 *
 * Validation is honest and staged: not SQLite, wrong/newer schema,
 * missing core tables and a failed integrity check each refuse
 * with their own plain-language message and change nothing.
 * Schemas 1..18 are accepted (11 = early numbering of 1): later
 * migrations only added tables/columns, and every read is by
 * column name from `SELECT *`, so an older database simply has
 * fewer tables to copy. A schema newer than 18 is refused rather
 * than guessed at.
 */
object ChavanniSourceReader {

    private val SQLITE_MAGIC = "SQLite format 3\u0000"
        .toByteArray(Charsets.US_ASCII)

    fun looksLikeSqlite(head: ByteArray): Boolean =
        head.size >= SQLITE_MAGIC.size &&
            SQLITE_MAGIC.indices.all { head[it] == SQLITE_MAGIC[it] }

    /**
     * Pure validation of (stored user_version, table names), split
     * out so refusal behaviour is unit-testable without Android.
     * Returns the effective schema version or throws.
     */
    fun validateSchema(
        storedUserVersion: Int,
        presentTables: Set<String>,
    ): Int {
        val version =
            ChavanniTableRegistry.effectiveSchemaVersion(storedUserVersion)
        when {
            version > ChavanniTableRegistry.MAX_SCHEMA_VERSION ->
                throw ChavanniCopyException(
                    "That database is from a newer Chavanni " +
                        "(schema $version) than this copy understands " +
                        "(${ChavanniTableRegistry.MAX_SCHEMA_VERSION}). " +
                        "Update Homefolio, or copy from a database " +
                        "this version knows. Nothing was changed.",
                )
            version < 1 -> throw ChavanniCopyException(
                "That file has no Chavanni schema version, so it " +
                    "is not a Chavanni database. Nothing was changed.",
            )
        }
        val missing = ChavanniTableRegistry.requiredTables - presentTables
        if (missing.isNotEmpty()) {
            throw ChavanniCopyException(
                "That database is missing core Chavanni tables " +
                    "(${missing.sorted().joinToString()}). " +
                    "Nothing was changed.",
            )
        }
        return version
    }

    /**
     * Read [file] (a cache copy) into a snapshot. [fileSha256] is
     * the hash of the database bytes; [fromEncryptedBackup] marks
     * provenance for the report.
     */
    fun read(
        file: File,
        fileSha256: String,
        fromEncryptedBackup: Boolean,
        onProgress: (ChavanniCopyProgress) -> Unit = {},
    ): ChavanniSourceSnapshot {
        val db = try {
            SQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY,
            )
        } catch (e: SQLiteException) {
            throw ChavanniCopyException(
                "That file could not be opened as a database. " +
                    "It may be damaged. Nothing was changed.",
            )
        }
        try {
            onProgress(
                ChavanniCopyProgress(ChavanniCopyStage.CHECKING_DATABASE),
            )
            val presentTables = queryStrings(
                db,
                "SELECT name FROM sqlite_master WHERE type = 'table'",
            ).toSet()
            val storedVersion = queryLong(db, "PRAGMA user_version")
                ?.toInt() ?: 0
            val version = validateSchema(storedVersion, presentTables)

            val integrity = queryStrings(
                db, "PRAGMA integrity_check(5)",
            )
            if (integrity != listOf("ok")) {
                throw ChavanniCopyException(
                    "That database failed its integrity check, so " +
                        "copying it could carry damaged rows. " +
                        "Nothing was changed.",
                )
            }

            val readable = ChavanniTableRegistry.readableTables
                .intersect(presentTables)
                .sorted()
            val rows = mutableMapOf<String, List<ChavanniRow>>()
            readable.forEachIndexed { index, table ->
                onProgress(
                    ChavanniCopyProgress(
                        ChavanniCopyStage.CHECKING_DATABASE,
                        done = index,
                        total = readable.size,
                    ),
                )
                rows[table] = queryRows(db, table)
            }
            return ChavanniSourceSnapshot(
                schemaVersion = version,
                presentTables = presentTables,
                rows = rows,
                fileSha256 = fileSha256,
                fromEncryptedBackup = fromEncryptedBackup,
            )
        } catch (e: ChavanniCopyException) {
            throw e
        } catch (e: SQLiteException) {
            throw ChavanniCopyException(
                "That database could not be read. It may be " +
                    "damaged or from a different app. " +
                    "Nothing was changed.",
            )
        } finally {
            db.close()
        }
    }

    private fun queryStrings(
        db: SQLiteDatabase,
        sql: String,
    ): List<String> {
        val out = mutableListOf<String>()
        db.rawQuery(sql, null).use { cursor ->
            while (cursor.moveToNext()) {
                cursor.getString(0)?.let { out += it }
            }
        }
        return out
    }

    private fun queryLong(db: SQLiteDatabase, sql: String): Long? {
        db.rawQuery(sql, null).use { cursor ->
            return if (cursor.moveToFirst() && !cursor.isNull(0)) {
                cursor.getLong(0)
            } else {
                null
            }
        }
    }

    /**
     * Every value as exact TEXT: integers via their decimal string,
     * decimals already TEXT in Chavanni (STRICT tables), blobs are
     * never in readable tables and become null rather than bytes.
     */
    private fun queryRows(
        db: SQLiteDatabase,
        table: String,
    ): List<ChavanniRow> {
        val out = mutableListOf<ChavanniRow>()
        // Table name comes from the registry allowlist, never input.
        db.rawQuery("SELECT * FROM \"$table\"", null).use { cursor ->
            val columns = cursor.columnNames.toList()
            while (cursor.moveToNext()) {
                val row = LinkedHashMap<String, String?>()
                columns.forEachIndexed { index, column ->
                    row[column] = when (cursor.getType(index)) {
                        android.database.Cursor.FIELD_TYPE_NULL -> null
                        android.database.Cursor.FIELD_TYPE_INTEGER ->
                            cursor.getLong(index).toString()
                        android.database.Cursor.FIELD_TYPE_FLOAT ->
                            // No REAL columns in readable tables; if
                            // one appears, keep the printed form
                            // rather than inventing precision.
                            cursor.getDouble(index).toString()
                        android.database.Cursor.FIELD_TYPE_BLOB -> null
                        else -> cursor.getString(index)
                    }
                }
                out += row
            }
        }
        return out
    }
}
