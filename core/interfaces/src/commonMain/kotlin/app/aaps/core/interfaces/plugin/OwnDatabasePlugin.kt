package app.aaps.core.interfaces.plugin

interface OwnDatabasePlugin {

    suspend fun clearAllTables()
}