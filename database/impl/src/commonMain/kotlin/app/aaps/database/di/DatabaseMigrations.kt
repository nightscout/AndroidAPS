package app.aaps.database.di

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import app.aaps.database.entities.TABLE_APS_RESULTS
import app.aaps.database.entities.TABLE_BOLUSES
import app.aaps.database.entities.TABLE_CALIBRATION_ENTRIES
import app.aaps.database.entities.TABLE_EFFECTIVE_PROFILE_SWITCHES
import app.aaps.database.entities.TABLE_FOODS
import app.aaps.database.entities.TABLE_GLUCOSE_VALUES
import app.aaps.database.entities.TABLE_HEART_RATE
import app.aaps.database.entities.TABLE_PREFERENCE_CHANGES
import app.aaps.database.entities.TABLE_PROFILE_SWITCHES
import app.aaps.database.entities.TABLE_RUNNING_MODE
import app.aaps.database.entities.TABLE_STEPS_COUNT
import app.aaps.database.entities.TABLE_TEMPORARY_BASALS
import app.aaps.database.entities.TABLE_THERAPY_EVENTS
import app.aaps.database.entities.TABLE_TOTAL_DAILY_DOSES
import app.aaps.database.entities.TABLE_USER_ENTRY

/*
 * The database migrations, shared by every platform. The list itself is `databaseMigrations` at the
 * foot of this file, because a top level property can only read the ones declared above it.
 *
 * They used to live in the Android builder, and iOS passed none, because an iOS install could only
 * ever create a fresh database at the current version. That stops being true the moment an iOS build
 * reaches a user: from then on their database sits at the version that shipped, and the next schema
 * change needs a path for them like any other. Copying the list would be worse than sharing it,
 * because two histories drift, and a schema that differs by platform corrupts data instead of
 * failing loudly.
 *
 * So every migration belongs here, not in a platform source set. Room runs only the steps it needs,
 * so the older entries are harmless on a database that was created later.
 *
 * Each migration ends with `dropCustomIndexes`. Room checks the schema after an upgrade, and the
 * indexes in `createCustomIndexes` are not part of the schema it knows, so they have to go and are
 * then put back when the database is opened.
 */

/**
 * Indexes over an expression, which Room cannot declare, so both platforms add them by hand when the
 * database is opened.
 */
internal fun createCustomIndexes(connection: SQLiteConnection) {
    connection.execSQL("CREATE INDEX IF NOT EXISTS `index_temporaryBasals_end` ON `temporaryBasals` (`timestamp` + `duration`)")
    connection.execSQL("CREATE INDEX IF NOT EXISTS `index_extendedBoluses_end` ON `extendedBoluses` (`timestamp` + `duration`)")
    connection.execSQL("CREATE INDEX IF NOT EXISTS `index_temporaryTargets_end` ON `temporaryTargets` (`timestamp` + `duration`)")
    connection.execSQL("CREATE INDEX IF NOT EXISTS `index_carbs_end` ON `carbs` (`timestamp` + `duration`)")
    connection.execSQL("CREATE INDEX IF NOT EXISTS `index_runningModes_end` ON `runningModes` (`timestamp` + `duration`)")
}

private fun dropCustomIndexes(connection: SQLiteConnection) {
    connection.execSQL("DROP INDEX IF EXISTS `index_temporaryBasals_end`")
    connection.execSQL("DROP INDEX IF EXISTS `index_extendedBoluses_end`")
    connection.execSQL("DROP INDEX IF EXISTS `index_temporaryTargets_end`")
    connection.execSQL("DROP INDEX IF EXISTS `index_carbs_end`")
    connection.execSQL("DROP INDEX IF EXISTS `index_runningModes_end`")
}

private val migration22to23 = object : Migration(22, 23) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `deviceStatus` ADD COLUMN `isCharging` INTEGER")
        dropCustomIndexes(connection)
    }
}

private val migration23to24 = object : Migration(23, 24) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            """CREATE TABLE IF NOT EXISTS `$TABLE_HEART_RATE` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `duration` INTEGER NOT NULL,
                    `timestamp` INTEGER NOT NULL,
                    `beatsPerMinute` REAL NOT NULL,
                    `device` TEXT NOT NULL,
                    `utcOffset` INTEGER NOT NULL,
                    `version` INTEGER NOT NULL,
                    `dateCreated` INTEGER NOT NULL,
                    `isValid` INTEGER NOT NULL,
                    `referenceId` INTEGER,
                    `nightscoutSystemId` TEXT,
                    `nightscoutId` TEXT,
                    `pumpType` TEXT,
                    `pumpSerial` TEXT,
                    `temporaryId` INTEGER,
                    `pumpId` INTEGER, `startId` INTEGER,
                    `endId` INTEGER)""".trimIndent()
        )
        connection.execSQL("""CREATE INDEX IF NOT EXISTS `index_heartRate_id` ON `$TABLE_HEART_RATE` (`id`)""")
        connection.execSQL("""CREATE INDEX IF NOT EXISTS `index_heartRate_timestamp` ON `$TABLE_HEART_RATE` (`timestamp`)""")
        dropCustomIndexes(connection)
    }
}

private val migration24to25 = object : Migration(24, 25) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `${TABLE_STEPS_COUNT}` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `duration` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, `steps5min` INTEGER NOT NULL, `steps10min` INTEGER NOT NULL, `steps15min` INTEGER NOT NULL, `steps30min` INTEGER NOT NULL, `steps60min` INTEGER NOT NULL, `steps180min` INTEGER NOT NULL, `device` TEXT NOT NULL, `utcOffset` INTEGER NOT NULL, `version` INTEGER NOT NULL, `dateCreated` INTEGER NOT NULL, `isValid` INTEGER NOT NULL, `referenceId` INTEGER, `nightscoutSystemId` TEXT, `nightscoutId` TEXT, `pumpType` TEXT, `pumpSerial` TEXT, `temporaryId` INTEGER, `pumpId` INTEGER, `startId` INTEGER, `endId` INTEGER)"
        )
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_stepsCount_id` ON `${TABLE_STEPS_COUNT}` (`id`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_stepsCount_timestamp` ON `${TABLE_STEPS_COUNT}` (`timestamp`)")
        dropCustomIndexes(connection)
    }
}

private val migration25to26 = object : Migration(25, 26) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("DROP TABLE IF EXISTS $TABLE_APS_RESULTS")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `${TABLE_APS_RESULTS}` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `version` INTEGER NOT NULL, `dateCreated` INTEGER NOT NULL, `isValid` INTEGER NOT NULL, `referenceId` INTEGER, `timestamp` INTEGER NOT NULL, `utcOffset` INTEGER NOT NULL, `algorithm` TEXT NOT NULL, `glucoseStatusJson` TEXT NOT NULL, `currentTempJson` TEXT NOT NULL, `iobDataJson` TEXT NOT NULL, `profileJson` TEXT NOT NULL, `autosensDataJson` TEXT, `mealDataJson` TEXT NOT NULL, `resultJson` TEXT NOT NULL, `nightscoutSystemId` TEXT, `nightscoutId` TEXT, `pumpType` TEXT, `pumpSerial` TEXT, `temporaryId` INTEGER, `pumpId` INTEGER, `startId` INTEGER, `endId` INTEGER, FOREIGN KEY(`referenceId`) REFERENCES `apsResults`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_apsResults_referenceId` ON `${TABLE_APS_RESULTS}` (`referenceId`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_apsResults_timestamp` ON `${TABLE_APS_RESULTS}` (`timestamp`)")
        connection.execSQL("DROP TABLE IF EXISTS apsResultLinks")
        connection.execSQL("DROP TABLE IF EXISTS multiwaveBolusLinks")
        dropCustomIndexes(connection)
    }
}

private val migration26to27 = object : Migration(26, 27) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("DROP TABLE IF EXISTS $TABLE_APS_RESULTS")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `${TABLE_APS_RESULTS}` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `version` INTEGER NOT NULL, `dateCreated` INTEGER NOT NULL, `isValid` INTEGER NOT NULL, `referenceId` INTEGER, `timestamp` INTEGER NOT NULL, `utcOffset` INTEGER NOT NULL, `algorithm` TEXT NOT NULL, `glucoseStatusJson` TEXT, `currentTempJson` TEXT, `iobDataJson` TEXT, `profileJson` TEXT, `autosensDataJson` TEXT, `mealDataJson` TEXT, `resultJson` TEXT NOT NULL, `nightscoutSystemId` TEXT, `nightscoutId` TEXT, `pumpType` TEXT, `pumpSerial` TEXT, `temporaryId` INTEGER, `pumpId` INTEGER, `startId` INTEGER, `endId` INTEGER, FOREIGN KEY(`referenceId`) REFERENCES `apsResults`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_apsResults_referenceId` ON `${TABLE_APS_RESULTS}` (`referenceId`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_apsResults_timestamp` ON `${TABLE_APS_RESULTS}` (`timestamp`)")
        dropCustomIndexes(connection)
    }
}

private val migration27to28 = object : Migration(27, 28) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("DELETE FROM $TABLE_APS_RESULTS")
        dropCustomIndexes(connection)
    }
}

private val migration28to29 = object : Migration(28, 29) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("DROP TABLE IF EXISTS $TABLE_PREFERENCE_CHANGES")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `$TABLE_PREFERENCE_CHANGES` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, `utcOffset` INTEGER NOT NULL, `key` TEXT NOT NULL, `value` TEXT NOT NULL)")
        connection.execSQL("DROP TABLE IF EXISTS $TABLE_USER_ENTRY")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `$TABLE_USER_ENTRY` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, `utcOffset` INTEGER NOT NULL, `action` TEXT NOT NULL, `source` TEXT NOT NULL, `note` TEXT NOT NULL, `values` TEXT NOT NULL)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_userEntry_source` ON `$TABLE_USER_ENTRY` (`source`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_userEntry_timestamp` ON `$TABLE_USER_ENTRY` (`timestamp`)")
        dropCustomIndexes(connection)
    }
}

private val migration29to30 = object : Migration(29, 30) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("DROP TABLE IF EXISTS `offlineEvents`")

        connection.execSQL("CREATE TABLE IF NOT EXISTS `$TABLE_RUNNING_MODE` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `version` INTEGER NOT NULL, `dateCreated` INTEGER NOT NULL, `isValid` INTEGER NOT NULL, `referenceId` INTEGER, `timestamp` INTEGER NOT NULL, `utcOffset` INTEGER NOT NULL, `mode` TEXT NOT NULL, `duration` INTEGER NOT NULL, `autoForced` INTEGER NOT NULL, `reasons` TEXT, `nightscoutSystemId` TEXT, `nightscoutId` TEXT, `pumpType` TEXT, `pumpSerial` TEXT, `temporaryId` INTEGER, `pumpId` INTEGER, `startId` INTEGER, `endId` INTEGER, FOREIGN KEY(`referenceId`) REFERENCES `runningModes`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_runningModes_id` ON `$TABLE_RUNNING_MODE` (`id`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_runningModes_nightscoutId` ON `$TABLE_RUNNING_MODE` (`nightscoutId`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_runningModes_referenceId` ON `$TABLE_RUNNING_MODE` (`referenceId`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_runningModes_timestamp` ON `$TABLE_RUNNING_MODE` (`timestamp`)")
        dropCustomIndexes(connection)
    }
}

private val migration30to31 = object : Migration(30, 31) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `$TABLE_THERAPY_EVENTS` ADD COLUMN `location` TEXT")
        connection.execSQL("ALTER TABLE `$TABLE_THERAPY_EVENTS` ADD COLUMN `arrow` TEXT")
        dropCustomIndexes(connection)
    }
}

private val migration31to32 = object : Migration(31, 32) {
    override fun migrate(connection: SQLiteConnection) {
        // Add carbInsulin column to TDD table — cached data, old rows get default 0 and will be recalculated
        connection.execSQL("DELETE FROM $TABLE_TOTAL_DAILY_DOSES")
        connection.execSQL("ALTER TABLE `$TABLE_TOTAL_DAILY_DOSES` ADD COLUMN `carbInsulin` REAL NOT NULL DEFAULT 0")
        dropCustomIndexes(connection)
    }
}

/**
 * Insulin configuration columns: `peak` becomes `insulinPeakTime` and `concentration` is added.
 *
 * The three old columns are CARRIED ACROSS, not replaced by the sentinel. v3 already stored the insulin
 * on every profile switch record - `ProfileFunctionImpl.buildProfileSwitch` wrote the insulin plugin's
 * label and peak together with `insulinEndTime = pureProfile.dia * 3600 * 1000`, and `ProfileSealed.PS.dia`
 * read the DIA back out of it. So the row itself knows which insulin delivered it, per record. This used to
 * write `'', -1, -1, 1.0` over all three and leave `MainApp` to reconstruct ONE insulin from the dead
 * insulin-plugin preferences and stamp it over the whole history - which loses every other profile's DIA and,
 * when the reconstruction cannot find a DIA, substitutes the hard-limit maximum of 9 h. It is also one-way:
 * the sentinel is consumed, so a wrong value is never revisited.
 *
 * `carryInsulinColumns` keeps a usable value and writes the sentinel only where there is none, so
 * `MainApp` still stamps the rows that really have nothing. `concentration` is 1.0 by construction: these
 * records predate concentration entirely, and 1.0 is the identity that leaves historical doses unscaled.
 *
 * A row with a DIA but no peak keeps its DIA, and only the peak is marked missing with -1. That is how a 3.x
 * AAPSClient stored every profile switch it got from Nightscout: `ProfileSealed.Pure` built the insulin as
 * `ICfg("", dia, 0)`. The DIA is the one the master dosed with, and turning the row into the sentinel threw
 * it away, so the client was later stamped with a guess (#5625). `MainApp.dataMigrations` fills the peak
 * from the v3 insulin selection before anything reads these rows, and until then `ICfg.isUsable` rejects
 * them, so no IOB is computed from half a curve.
 *
 * `boluses` goes through the same expression and in practice always lands on the sentinel: `BS.icfg` is
 * null by default and no v3 code ever assigned it, so those three columns are NULL on every v3 bolus row.
 * The expression is shared anyway - one rule, and it picks a value up if one is ever there.
 */
private val migration32to33 = object : Migration(32, 33) {

    /**
     * `insulinLabel, insulinEndTime, insulinPeakTime, concentration` read out of the v32 columns.
     *
     * The label and the peak are taken only together with a DIA. A DIA is taken on its own too, with the peak
     * marked missing (-1), because the DIA is the part a peak cannot be rebuilt from: see the KDoc above. Such
     * a row is not an insulin yet, and `ICfg.isUsable` says so until `MainApp` fills the peak. A NULL compares
     * as neither `> 0`, so a NULL column falls to the sentinel on its own.
     *
     * One line on purpose. The statements below are `trimIndent()`ed after interpolation, so a value with
     * its own line breaks would decide their common indent.
     */
    private val carryInsulinColumns =
        "CASE WHEN insulinEndTime > 0 AND peak > 0 THEN insulinLabel ELSE '' END, " +
            "CASE WHEN insulinEndTime > 0 THEN insulinEndTime ELSE -1 END, " +
            "CASE WHEN insulinEndTime > 0 AND peak > 0 THEN peak ELSE -1 END, " +
            "1.0"

    override fun migrate(connection: SQLiteConnection) {
        // Migration of boluses table (v3 never stamped a bolus, so these always take the sentinel)
        connection.execSQL("CREATE TABLE IF NOT EXISTS new_boluses (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `version` INTEGER NOT NULL, `dateCreated` INTEGER NOT NULL, `isValid` INTEGER NOT NULL, `referenceId` INTEGER, `timestamp` INTEGER NOT NULL, `utcOffset` INTEGER NOT NULL, `amount` REAL NOT NULL, `type` TEXT NOT NULL, `notes` TEXT, `isBasalInsulin` INTEGER NOT NULL, `nightscoutSystemId` TEXT, `nightscoutId` TEXT, `pumpType` TEXT, `pumpSerial` TEXT, `temporaryId` INTEGER, `pumpId` INTEGER, `startId` INTEGER, `endId` INTEGER, `insulinLabel` TEXT NOT NULL, `insulinEndTime` INTEGER NOT NULL, `insulinPeakTime` INTEGER NOT NULL, `concentration` REAL NOT NULL, FOREIGN KEY(`referenceId`) REFERENCES `boluses`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )")
        connection.execSQL(
            """
                INSERT INTO new_boluses (id, version, dateCreated, isValid, referenceId, timestamp, utcOffset, amount, type, notes, isBasalInsulin, nightscoutSystemId, nightscoutId, pumpType, pumpSerial, temporaryId, pumpId, startId, endId, insulinLabel, insulinEndTime, insulinPeakTime, concentration)
                SELECT id, version, dateCreated, isValid, referenceId, timestamp, utcOffset, amount, type, notes, isBasalInsulin, nightscoutSystemId, nightscoutId, pumpType, pumpSerial, temporaryId, pumpId, startId, endId,
                $carryInsulinColumns
                FROM `$TABLE_BOLUSES`
                """.trimIndent()
        )
        connection.execSQL("DROP TABLE `$TABLE_BOLUSES`")
        connection.execSQL("ALTER TABLE new_boluses RENAME TO `$TABLE_BOLUSES`")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_boluses_id` ON `$TABLE_BOLUSES` (`id`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_boluses_pumpId` ON `$TABLE_BOLUSES` (`pumpId`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_boluses_referenceId` ON `$TABLE_BOLUSES` (`referenceId`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_boluses_timestamp` ON `$TABLE_BOLUSES` (`timestamp`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_boluses_nightscoutId` ON `$TABLE_BOLUSES` (`nightscoutId`)")

        // Migration of effectiveProfileSwitches table (the v3 insulin is carried across, see above)
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS new_effectiveProfileSwitches (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `version` INTEGER NOT NULL, `dateCreated` INTEGER NOT NULL, `isValid` INTEGER NOT NULL, `referenceId` INTEGER, `timestamp` INTEGER NOT NULL, `utcOffset` INTEGER NOT NULL, `basalBlocks` TEXT NOT NULL, `isfBlocks` TEXT NOT NULL, `icBlocks` TEXT NOT NULL, `targetBlocks` TEXT NOT NULL, `glucoseUnit` TEXT NOT NULL, `originalProfileName` TEXT NOT NULL, `originalCustomizedName` TEXT NOT NULL, `originalTimeshift` INTEGER NOT NULL, `originalPercentage` INTEGER NOT NULL, `originalDuration` INTEGER NOT NULL, `originalEnd` INTEGER NOT NULL, `nightscoutSystemId` TEXT, `nightscoutId` TEXT, `pumpType` TEXT, `pumpSerial` TEXT, `temporaryId` INTEGER, `pumpId` INTEGER, `startId` INTEGER, `endId` INTEGER, `insulinLabel` TEXT NOT NULL, `insulinEndTime` INTEGER NOT NULL, `insulinPeakTime` INTEGER NOT NULL, `concentration` REAL NOT NULL, FOREIGN KEY(`referenceId`) REFERENCES `effectiveProfileSwitches`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )"
        )
        connection.execSQL(
            """
                INSERT INTO new_effectiveProfileSwitches (id, version, dateCreated, isValid, referenceId, timestamp, utcOffset, basalBlocks, isfBlocks, icBlocks, targetBlocks, glucoseUnit, originalProfileName, originalCustomizedName, originalTimeshift, originalPercentage, originalDuration, originalEnd, nightscoutSystemId, nightscoutId, pumpType, pumpSerial, temporaryId, pumpId, startId, endId, insulinLabel, insulinEndTime, insulinPeakTime, concentration)
                SELECT id, version, dateCreated, isValid, referenceId, timestamp, utcOffset, basalBlocks, isfBlocks, icBlocks, targetBlocks, glucoseUnit, originalProfileName, originalCustomizedName, originalTimeshift, originalPercentage, originalDuration, originalEnd, nightscoutSystemId, nightscoutId, pumpType, pumpSerial, temporaryId, pumpId, startId, endId,
                $carryInsulinColumns
                FROM `$TABLE_EFFECTIVE_PROFILE_SWITCHES`
                """.trimIndent()
        )
        connection.execSQL("DROP TABLE `$TABLE_EFFECTIVE_PROFILE_SWITCHES`")
        connection.execSQL("ALTER TABLE new_effectiveProfileSwitches RENAME TO `$TABLE_EFFECTIVE_PROFILE_SWITCHES`")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_effectiveProfileSwitches_id` ON `$TABLE_EFFECTIVE_PROFILE_SWITCHES` (`id`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_effectiveProfileSwitches_referenceId` ON `$TABLE_EFFECTIVE_PROFILE_SWITCHES` (`referenceId`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_effectiveProfileSwitches_timestamp` ON `$TABLE_EFFECTIVE_PROFILE_SWITCHES` (`timestamp`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_effectiveProfileSwitches_nightscoutId` ON `$TABLE_EFFECTIVE_PROFILE_SWITCHES` (`nightscoutId`)")

        // Migration of profileSwitches table (the v3 insulin is carried across, see above)
        connection.execSQL("CREATE TABLE IF NOT EXISTS new_profileSwitches (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `version` INTEGER NOT NULL, `dateCreated` INTEGER NOT NULL, `isValid` INTEGER NOT NULL, `referenceId` INTEGER, `timestamp` INTEGER NOT NULL, `utcOffset` INTEGER NOT NULL, `basalBlocks` TEXT NOT NULL, `isfBlocks` TEXT NOT NULL, `icBlocks` TEXT NOT NULL, `targetBlocks` TEXT NOT NULL, `glucoseUnit` TEXT NOT NULL, `profileName` TEXT NOT NULL, `timeshift` INTEGER NOT NULL, `percentage` INTEGER NOT NULL, `duration` INTEGER NOT NULL, `nightscoutSystemId` TEXT, `nightscoutId` TEXT, `pumpType` TEXT, `pumpSerial` TEXT, `temporaryId` INTEGER, `pumpId` INTEGER, `startId` INTEGER, `endId` INTEGER, `insulinLabel` TEXT NOT NULL, `insulinEndTime` INTEGER NOT NULL, `insulinPeakTime` INTEGER NOT NULL, `concentration` REAL NOT NULL, FOREIGN KEY(`referenceId`) REFERENCES `profileSwitches`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )")
        connection.execSQL(
            """
                INSERT INTO new_profileSwitches (id, version, dateCreated, isValid, referenceId, timestamp, utcOffset, basalBlocks, isfBlocks, icBlocks, targetBlocks, glucoseUnit, profileName, timeshift, percentage, duration, nightscoutSystemId, nightscoutId, pumpType, pumpSerial, temporaryId, pumpId, startId, endId, insulinLabel, insulinEndTime, insulinPeakTime, concentration)
                SELECT id, version, dateCreated, isValid, referenceId, timestamp, utcOffset, basalBlocks, isfBlocks, icBlocks, targetBlocks, glucoseUnit, profileName, timeshift, percentage, duration, nightscoutSystemId, nightscoutId, pumpType, pumpSerial, temporaryId, pumpId, startId, endId,
                $carryInsulinColumns
                FROM `$TABLE_PROFILE_SWITCHES`
                """.trimIndent()
        )
        connection.execSQL("DROP TABLE `$TABLE_PROFILE_SWITCHES`")
        connection.execSQL("ALTER TABLE new_profileSwitches RENAME TO `$TABLE_PROFILE_SWITCHES`")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_profileSwitches_id` ON `$TABLE_PROFILE_SWITCHES` (`id`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_profileSwitches_referenceId` ON `$TABLE_PROFILE_SWITCHES` (`referenceId`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_profileSwitches_timestamp` ON `$TABLE_PROFILE_SWITCHES` (`timestamp`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_profileSwitches_nightscoutId` ON `$TABLE_PROFILE_SWITCHES` (`nightscoutId`)")

        dropCustomIndexes(connection)
    }
}

private val migration33to34 = object : Migration(33, 34) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `$TABLE_EFFECTIVE_PROFILE_SWITCHES` ADD COLUMN `originalPsId` INTEGER DEFAULT NULL")
        // Remove redundant indexes on primary key columns
        connection.execSQL("DROP INDEX IF EXISTS `index_effectiveProfileSwitches_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_boluses_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_bolusCalculatorResults_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_bolusCalculatorResults_isValid`")
        connection.execSQL("DROP INDEX IF EXISTS `index_carbs_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_carbs_isValid`")
        connection.execSQL("DROP INDEX IF EXISTS `index_extendedBoluses_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_extendedBoluses_isValid`")
        connection.execSQL("DROP INDEX IF EXISTS `index_extendedBoluses_pumpSerial`")
        connection.execSQL("DROP INDEX IF EXISTS `index_extendedBoluses_pumpType`")
        connection.execSQL("DROP INDEX IF EXISTS `index_glucoseValues_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_glucoseValues_sourceSensor`")
        connection.execSQL("DROP INDEX IF EXISTS `index_profileSwitches_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_temporaryBasals_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_temporaryBasals_isValid`")
        connection.execSQL("DROP INDEX IF EXISTS `index_temporaryBasals_pumpType`")
        connection.execSQL("DROP INDEX IF EXISTS `index_temporaryBasals_pumpSerial`")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_temporaryBasals_pumpId` ON `$TABLE_TEMPORARY_BASALS` (`pumpId`)")
        connection.execSQL("DROP INDEX IF EXISTS `index_temporaryTargets_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_temporaryTargets_isValid`")
        connection.execSQL("DROP INDEX IF EXISTS `index_therapyEvents_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_therapyEvents_isValid`")
        connection.execSQL("DROP INDEX IF EXISTS `index_totalDailyDoses_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_totalDailyDoses_isValid`")
        connection.execSQL("DROP INDEX IF EXISTS `index_totalDailyDoses_pumpType`")
        connection.execSQL("DROP INDEX IF EXISTS `index_totalDailyDoses_pumpSerial`")
        connection.execSQL("DROP INDEX IF EXISTS `index_foods_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_foods_isValid`")
        connection.execSQL("DROP INDEX IF EXISTS `index_deviceStatus_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_runningModes_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_heartRate_id`")
        connection.execSQL("DROP INDEX IF EXISTS `index_stepsCount_id`")
        dropCustomIndexes(connection)
    }
}

private val migration34to35 = object : Migration(34, 35) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("DROP TABLE IF EXISTS `$TABLE_CALIBRATION_ENTRIES`")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `$TABLE_CALIBRATION_ENTRIES` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `version` INTEGER NOT NULL, `dateCreated` INTEGER NOT NULL, `isValid` INTEGER NOT NULL, `referenceId` INTEGER, `timestamp` INTEGER NOT NULL, `utcOffset` INTEGER NOT NULL, `fingerstickMgdl` REAL NOT NULL, `sensorMgdlAtPairing` REAL NOT NULL, `nightscoutSystemId` TEXT, `nightscoutId` TEXT, `pumpType` TEXT, `pumpSerial` TEXT, `temporaryId` INTEGER, `pumpId` INTEGER, `startId` INTEGER, `endId` INTEGER, FOREIGN KEY(`referenceId`) REFERENCES `$TABLE_CALIBRATION_ENTRIES`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_calibrationEntries_nightscoutId` ON `$TABLE_CALIBRATION_ENTRIES` (`nightscoutId`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_calibrationEntries_referenceId` ON `$TABLE_CALIBRATION_ENTRIES` (`referenceId`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_calibrationEntries_timestamp` ON `$TABLE_CALIBRATION_ENTRIES` (`timestamp`)")
        dropCustomIndexes(connection)
    }
}


/**
 * `SourceSensor` used to hold one entry per app or bridge that delivered a reading, so one sensor had
 * several entries. They were merged into one entry per sensor, which renames the value stored in the
 * `sourceSensor` column.
 *
 * The column has to be rewritten, not just translated on read. Three queries compare the stored
 * value as text - `findByTimestampAndSensor`, which is how a re-delivered reading is recognised, and
 * the two pump id lookups - and a bound parameter carries the new name. Without this, every
 * re-delivered reading older than the upgrade would miss its own row and be inserted a second time,
 * losing the Nightscout id and the invalidated flag with it, so a reading the user had deleted would
 * come back.
 *
 * The pairs are written out here rather than read from `LEGACY_SOURCE_SENSOR_NAMES`, because a
 * migration has to keep doing the same thing forever while that map may grow. The map stays as the
 * safety net for a row this missed.
 */
/**
 * The names `migration35to36` rewrites, and what each one becomes.
 *
 * Spelled out here and deliberately not read from `LEGACY_SOURCE_SENSOR_NAMES`: a migration has to
 * keep doing the same thing forever, while that map grows whenever entries are merged again. A test
 * checks that the two still agree, so they cannot drift apart unnoticed.
 */
internal val MIGRATION_35_TO_36_PAIRS: Map<String, String> = mapOf(
    "DEXCOM_NATIVE_UNKNOWN" to "DEXCOM_UNKNOWN",
    "DEXCOM_G6_NATIVE" to "DEXCOM_G6",
    "DEXCOM_G6_NATIVE_XDRIP" to "DEXCOM_G6",
    "DEXCOM_G7_NATIVE" to "DEXCOM_G7",
    "DEXCOM_G7_NATIVE_XDRIP" to "DEXCOM_G7",
    "DEXCOM_G7_XDRIP" to "DEXCOM_G7",
    "LIBRE_1_OTHER" to "LIBRE_1",
    "LIBRE_1_NET" to "LIBRE_1",
    "LIBRE_1_BLUE" to "LIBRE_1",
    "LIBRE_1_PL" to "LIBRE_1",
    "LIBRE_1_BLUCON" to "LIBRE_1",
    "LIBRE_1_TOMATO" to "LIBRE_1",
    "LIBRE_1_RF" to "LIBRE_1",
    "LIBRE_1_LIMITTER" to "LIBRE_1",
    "LIBRE_1_BUBBLE" to "LIBRE_1",
    "LIBRE_1_ATOM" to "LIBRE_1",
    "LIBRE_1_GLIMP" to "LIBRE_1",
    "LIBRE_2_NATIVE" to "LIBRE_2",
    "SIBIONIC" to "SIBIONIC_UNKNOWN",
    "SINO" to "SINOCARE",
    "OTTAI" to "SYAI_TAG",
)

private val migration35to36 = object : Migration(35, 36) {
    override fun migrate(connection: SQLiteConnection) {
        val cases = MIGRATION_35_TO_36_PAIRS.entries.joinToString(separator = " ") { (old, new) -> "WHEN '$old' THEN '$new'" }
        connection.execSQL("UPDATE `$TABLE_GLUCOSE_VALUES` SET `sourceSensor` = CASE `sourceSensor` $cases ELSE `sourceSensor` END")
        dropCustomIndexes(connection)
    }
}

private val migration36to37 = object : Migration(36, 37) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `$TABLE_FOODS` ADD COLUMN `brand` TEXT")
        connection.execSQL("ALTER TABLE `$TABLE_FOODS` ADD COLUMN `energyKcal` INTEGER")
        connection.execSQL("ALTER TABLE `$TABLE_FOODS` ADD COLUMN `sugars` INTEGER")
        connection.execSQL("ALTER TABLE `$TABLE_FOODS` ADD COLUMN `barcode` TEXT")
        dropCustomIndexes(connection)
    }
}

private val migration37to38 = object : Migration(37, 38) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("PRAGMA defer_foreign_keys = ON")
        connection.execSQL(
            """CREATE TABLE `${TABLE_FOODS}_new` (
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
                `carbs` REAL NOT NULL,
                `sugars` REAL,
                `fat` REAL,
                `protein` REAL,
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
                FOREIGN KEY(`referenceId`) REFERENCES `${TABLE_FOODS}_new`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION
            )"""
        )
        connection.execSQL(
            """INSERT INTO `${TABLE_FOODS}_new` (
                `id`, `version`, `dateCreated`, `isValid`, `referenceId`, `name`, `brand`, `category`, `subCategory`,
                `portion`, `carbs`, `sugars`, `fat`, `protein`, `energy`, `energyKcal`, `barcode`, `unit`, `gi`,
                `nightscoutSystemId`, `nightscoutId`, `pumpType`, `pumpSerial`, `temporaryId`, `pumpId`, `startId`, `endId`
            )
            SELECT
                `id`, `version`, `dateCreated`, `isValid`, `referenceId`, `name`, `brand`, `category`, `subCategory`,
                `portion`, `carbs`, `sugars`, `fat`, `protein`, `energy`, `energyKcal`, `barcode`, `unit`, `gi`,
                `nightscoutSystemId`, `nightscoutId`, `pumpType`, `pumpSerial`, `temporaryId`, `pumpId`, `startId`, `endId`
            FROM `$TABLE_FOODS`"""
        )
        connection.execSQL("DROP TABLE `$TABLE_FOODS`")
        connection.execSQL("ALTER TABLE `${TABLE_FOODS}_new` RENAME TO `$TABLE_FOODS`")
        connection.execSQL("CREATE INDEX `index_${TABLE_FOODS}_nightscoutId` ON `$TABLE_FOODS` (`nightscoutId`)")
        connection.execSQL("CREATE INDEX `index_${TABLE_FOODS}_referenceId` ON `$TABLE_FOODS` (`referenceId`)")
        dropCustomIndexes(connection)
    }
}

private val migration38to39 = object : Migration(38, 39) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("PRAGMA defer_foreign_keys = ON")
        connection.execSQL(
            """CREATE TABLE `${TABLE_FOODS}_new` (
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
                `carbs` TEXT NOT NULL,
                `sugars` TEXT,
                `fat` TEXT,
                `protein` TEXT,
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
                FOREIGN KEY(`referenceId`) REFERENCES `${TABLE_FOODS}_new`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION
            )"""
        )
        connection.execSQL(
            """INSERT INTO `${TABLE_FOODS}_new` (
                `id`, `version`, `dateCreated`, `isValid`, `referenceId`, `name`, `brand`, `category`, `subCategory`,
                `portion`, `carbs`, `sugars`, `fat`, `protein`, `energy`, `energyKcal`, `barcode`, `unit`, `gi`,
                `nightscoutSystemId`, `nightscoutId`, `pumpType`, `pumpSerial`, `temporaryId`, `pumpId`, `startId`, `endId`
            )
            SELECT
                `id`, `version`, `dateCreated`, `isValid`, `referenceId`, `name`, `brand`, `category`, `subCategory`,
                `portion`, CAST(`carbs` AS TEXT), CAST(`sugars` AS TEXT), CAST(`fat` AS TEXT), CAST(`protein` AS TEXT),
                `energy`, `energyKcal`, `barcode`, `unit`, `gi`, `nightscoutSystemId`, `nightscoutId`, `pumpType`,
                `pumpSerial`, `temporaryId`, `pumpId`, `startId`, `endId`
            FROM `$TABLE_FOODS`"""
        )
        connection.execSQL("DROP TABLE `$TABLE_FOODS`")
        connection.execSQL("ALTER TABLE `${TABLE_FOODS}_new` RENAME TO `$TABLE_FOODS`")
        connection.execSQL("CREATE INDEX `index_${TABLE_FOODS}_nightscoutId` ON `$TABLE_FOODS` (`nightscoutId`)")
        connection.execSQL("CREATE INDEX `index_${TABLE_FOODS}_referenceId` ON `$TABLE_FOODS` (`referenceId`)")
        dropCustomIndexes(connection)
    }
}

/** Every migration, in order. Passed to the Room builder by each platform. */
internal val databaseMigrations: Array<Migration> = arrayOf(
    migration22to23,
    migration23to24,
    migration24to25,
    migration25to26,
    migration26to27,
    migration27to28,
    migration28to29,
    migration29to30,
    migration30to31,
    migration31to32,
    migration32to33,
    migration33to34,
    migration34to35,
    migration35to36,
    migration36to37,
    migration37to38,
    migration38to39,
)
