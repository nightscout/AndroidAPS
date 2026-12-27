package app.aaps.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.aaps.database.di.databaseMigrations
import app.aaps.database.entities.TABLE_FOODS
import com.google.common.truth.Truth.assertThat
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test

class FoodDecimalMigrationTest {

    private val directory = createTempDirectory("aaps-food-migration-test")
    private val connection: SQLiteConnection = BundledSQLiteDriver().open("$directory/aaps.db")

    @AfterTest
    fun tearDown() {
        connection.close()
        directory.toFile().deleteRecursively()
    }

    @Test
    fun `migration keeps food rows and stores decimal nutrients`() {
        connection.execSQL("PRAGMA foreign_keys = ON")
        createVersion37FoodTable()
        connection.execSQL(
            "INSERT INTO `$TABLE_FOODS` (id, version, dateCreated, isValid, name, portion, carbs, sugars, fat, protein, unit) " +
                "VALUES (1, 1, 0, 1, 'Rice', 100, 30, 10, 4, 8, 'g')"
        )
        connection.execSQL(
            "INSERT INTO `$TABLE_FOODS` (id, version, dateCreated, isValid, referenceId, name, portion, carbs, unit) " +
                "VALUES (2, 1, 0, 1, 1, 'Rice history', 100, 30, 'g')"
        )

        connection.execSQL("BEGIN")
        databaseMigrations.single { it.startVersion == 37 && it.endVersion == 38 }.migrate(connection)
        databaseMigrations.single { it.startVersion == 38 && it.endVersion == 39 }.migrate(connection)
        connection.execSQL("COMMIT")

        assertThat(readValues(1)).isEqualTo(listOf("30.0", "10.0", "4.0", "8.0"))
        assertThat(readReference(2)).isEqualTo(1L)

        connection.execSQL(
            "INSERT INTO `$TABLE_FOODS` (id, version, dateCreated, isValid, name, portion, carbs, sugars, fat, protein, unit) " +
                "VALUES (3, 1, 0, 1, 'Decimal food', 100, '30.9', '10.6', '4.3', '8.7', 'g')"
        )
        assertThat(readValues(3)).isEqualTo(listOf("30.9", "10.6", "4.3", "8.7"))
    }

    private fun readValues(id: Long): List<String?> =
        connection.prepare("SELECT carbs, sugars, fat, protein FROM `$TABLE_FOODS` WHERE id = $id").use { statement ->
            check(statement.step()) { "food $id is missing" }
            (0..3).map { index -> if (statement.isNull(index)) null else statement.getText(index) }
        }

    private fun readReference(id: Long): Long? =
        connection.prepare("SELECT referenceId FROM `$TABLE_FOODS` WHERE id = $id").use { statement ->
            check(statement.step()) { "food $id is missing" }
            statement.getLong(0).takeIf { !statement.isNull(0) }
        }

    private fun createVersion37FoodTable() {
        connection.execSQL(
            """CREATE TABLE `$TABLE_FOODS` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `version` INTEGER NOT NULL,
                `dateCreated` INTEGER NOT NULL,
                `isValid` INTEGER NOT NULL,
                `referenceId` INTEGER,
                `name` TEXT NOT NULL,
                `brand` TEXT,
                `category` TEXT,
                `subCategory` TEXT,
                `portion` REAL NOT NULL,
                `carbs` INTEGER NOT NULL,
                `sugars` INTEGER,
                `fat` INTEGER,
                `protein` INTEGER,
                `energy` INTEGER,
                `energyKcal` INTEGER,
                `barcode` TEXT,
                `unit` TEXT NOT NULL,
                `gi` INTEGER,
                `nightscoutSystemId` TEXT,
                `nightscoutId` TEXT,
                `pumpType` TEXT,
                `pumpSerial` TEXT,
                `temporaryId` INTEGER,
                `pumpId` INTEGER,
                `startId` INTEGER,
                `endId` INTEGER,
                FOREIGN KEY(`referenceId`) REFERENCES `$TABLE_FOODS`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION
            )"""
        )
        connection.execSQL("CREATE INDEX `index_${TABLE_FOODS}_nightscoutId` ON `$TABLE_FOODS` (`nightscoutId`)")
        connection.execSQL("CREATE INDEX `index_${TABLE_FOODS}_referenceId` ON `$TABLE_FOODS` (`referenceId`)")
    }
}
