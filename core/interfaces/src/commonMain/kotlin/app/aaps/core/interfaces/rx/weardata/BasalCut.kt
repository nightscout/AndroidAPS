package app.aaps.core.interfaces.rx.weardata

/*
 * The basal of the watch graph, cut at a time. The phone cuts at now: one part up to now, one part after
 * it. The watch cuts the part after the send at its own now when the data is old.
 */

/** The profile basal pieces that start before [end]. A piece that goes over [end] stops there. */
fun List<EventData.TreatmentData.Basal>.basalsBefore(end: Long): List<EventData.TreatmentData.Basal> =
    filter { it.startTime < end }.map { if (it.endTime > end) it.copy(endTime = end) else it }

/**
 * The temp basal pieces that start before [end]. A piece that goes over [end] stops there, with its own
 * rate as the rate after it: the temp still runs at [end], so a chart draws no riser there.
 */
fun List<EventData.TreatmentData.TempBasal>.tempsBefore(end: Long): List<EventData.TreatmentData.TempBasal> =
    filter { it.startTime < end }.map { if (it.endTime > end) it.copy(endTime = end, endBasal = it.amount) else it }

/** The profile basal pieces that end after [start]. A piece that begins before [start] begins there. */
fun List<EventData.TreatmentData.Basal>.basalsAfter(start: Long): List<EventData.TreatmentData.Basal> =
    filter { it.endTime > start }.map { if (it.startTime < start) it.copy(startTime = start) else it }

/**
 * The temp basal pieces that end after [start]. A piece that begins before [start] begins there, with its
 * own rate as the rate before it: the temp ran already at [start], so a chart draws no riser there.
 */
fun List<EventData.TreatmentData.TempBasal>.tempsAfter(start: Long): List<EventData.TreatmentData.TempBasal> =
    filter { it.endTime > start }.map { if (it.startTime < start) it.copy(startTime = start, startBasal = it.amount) else it }
