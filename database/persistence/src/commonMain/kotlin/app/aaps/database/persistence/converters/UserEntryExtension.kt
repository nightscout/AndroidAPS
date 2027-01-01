package app.aaps.database.persistence.converters

import app.aaps.core.data.model.UE
import app.aaps.core.data.ue.LogSource
import app.aaps.database.entities.UserEntry

fun UserEntry.fromDb(): UE =
    UE(
        id = this.id,
        timestamp = this.timestamp,
        utcOffset = this.utcOffset,
        action = this.action.fromDb(),
        source = LogSource.fromName(this.source),
        note = this.note,
        values = this.values.fromDb()
    )

fun UE.toDb(): UserEntry =
    UserEntry(
        id = this.id,
        timestamp = this.timestamp,
        utcOffset = this.utcOffset,
        action = this.action.toDb(),
        source = this.source.name,
        note = this.note,
        values = this.values.toDb()
    )
