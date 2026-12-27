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
        assertEquals(2, HomefolioDatabase.VERSION)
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
}
