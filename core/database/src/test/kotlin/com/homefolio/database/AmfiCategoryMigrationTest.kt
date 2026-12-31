package com.homefolio.database

import androidx.sqlite.db.SupportSQLiteDatabase
import java.lang.reflect.Proxy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** v1 -> v2 adds instruments.amfi_category for MF tax classification. */
class AmfiCategoryMigrationTest {

    @Test
    fun `migration 1 to 2 adds nullable amfi category column only`() {
        assertEquals(7, HomefolioDatabase.VERSION)
        assertTrue(ALL_MIGRATIONS.any { it.startVersion == 1 && it.endVersion == 2 })

        val executed = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL") executed += args[0] as String
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        MIGRATION_1_2.migrate(db)
        assertEquals(
            listOf("ALTER TABLE instruments ADD COLUMN amfi_category TEXT"),
            executed,
        )
    }

    @Test
    fun `migration 2 to 3 adds nullable prev close column only`() {
        assertTrue(ALL_MIGRATIONS.any { it.startVersion == 2 && it.endVersion == 3 })
        val executed = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL") executed += args[0] as String
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase
        MIGRATION_2_3.migrate(db)
        assertEquals(
            listOf("ALTER TABLE prices ADD COLUMN prev_close TEXT"),
            executed,
        )
    }

    @Test
    fun `migration 3 to 4 adds feed state table and symbol exchange`() {
        assertTrue(ALL_MIGRATIONS.any { it.startVersion == 3 && it.endVersion == 4 })
        val executed = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL") executed += args[0] as String
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase
        MIGRATION_3_4.migrate(db)
        assertEquals(2, executed.size)
        assertTrue(executed[0].contains("CREATE TABLE IF NOT EXISTS `feed_state`"), executed[0])
        assertTrue(executed[0].contains("PRIMARY KEY(`key`)"), executed[0])
        assertEquals(
            "ALTER TABLE instruments ADD COLUMN symbol_exchange TEXT",
            executed[1],
        )
    }

    @Test
    fun `migration 4 to 5 adds cancelled legs and parser version`() {
        assertTrue(ALL_MIGRATIONS.any { it.startVersion == 4 && it.endVersion == 5 })
        val executed = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL") executed += args[0] as String
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase
        MIGRATION_4_5.migrate(db)
        assertEquals(3, executed.size)
        assertEquals(
            "ALTER TABLE imports ADD COLUMN parser_version TEXT",
            executed[0],
        )
        assertTrue(
            executed[1].contains(
                "CREATE TABLE IF NOT EXISTS `import_cancelled_legs`",
            ),
            executed[1],
        )
        assertTrue(executed[1].contains("PRIMARY KEY(`id`)"), executed[1])
        assertTrue(
            executed[2].contains("index_import_cancelled_legs_import_id"),
            executed[2],
        )
    }

    @Test
    fun `migration 5 to 6 adds reinvest type value with no DDL or rewrite`() {
        // ledger_events.type is TEXT with no CHECK and the reinvest
        // payload reuses the BUY columns, so v6 needs no DDL. Legacy
        // reinvestments stored as BUY are indistinguishable from
        // purchases and must NOT be rewritten by guessing.
        assertTrue(ALL_MIGRATIONS.any { it.startVersion == 5 && it.endVersion == 6 })
        val executed = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL") executed += args[0] as String
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase
        MIGRATION_5_6.migrate(db)
        assertEquals(emptyList<String>(), executed)
    }
}

class BulkMigrationTest {
    @Test
    fun `migration 6 to 7 adds bulk tables and sector cap columns`() {
        assertTrue(ALL_MIGRATIONS.any { it.startVersion == 6 && it.endVersion == 7 })
        val executed = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL") executed += args[0] as String
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase
        MIGRATION_6_7.migrate(db)
        assertTrue(executed.any { it == "ALTER TABLE instruments ADD COLUMN sector TEXT" })
        assertTrue(executed.any { it == "ALTER TABLE instruments ADD COLUMN market_cap TEXT" })
        assertTrue(executed.any { it.contains("CREATE TABLE IF NOT EXISTS `mf_portfolio_holdings`") })
        assertTrue(executed.any { it.contains("CREATE TABLE IF NOT EXISTS `isin_registry`") })
        assertTrue(executed.none { it.contains("DROP") })
    }
}
