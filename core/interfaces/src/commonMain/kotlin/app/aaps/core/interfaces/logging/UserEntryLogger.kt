package app.aaps.core.interfaces.logging

import app.aaps.core.data.model.UE
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.LogSource
import app.aaps.core.data.ue.ValueWithUnit

interface UserEntryLogger {

    fun log(action: Action, source: LogSource, note: String? = "", timestamp: Long, listValues: List<ValueWithUnit>)
    fun log(action: Action, source: LogSource, note: String? = "", value: ValueWithUnit)
    fun log(action: Action, source: LogSource, note: String? = "", listValues: List<ValueWithUnit> = listOf())
    fun log(entries: List<UE>)
}