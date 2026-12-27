package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TE
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.nssdk.localmodel.clientcontrol.BatchActionDto
import app.aaps.core.objects.extensions.fromJsonObject
import app.aaps.core.objects.extensions.toJsonObject
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.ionspin.kotlin.bignum.decimal.RoundingMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Domain [BatchAction] → wire [BatchActionDto] (client send side). */
internal fun BatchAction.toDto(): BatchActionDto = when (this) {
    is BatchAction.Bolus               -> BatchActionDto(
        type = BatchActionDto.TYPE_BOLUS,
        insulin = insulin, carbs = carbs, carbsTimeOffsetMinutes = carbsTimeOffsetMinutes,
        carbsDurationHours = carbsDurationHours, recordOnly = recordOnly, notes = notes, timestamp = timestamp,
        iCfgJson = iCfg?.toJsonObject()?.toString(),
        eCarbsGrams = eCarbsGrams, eCarbsDelayMinutes = eCarbsDelayMinutes, eCarbsDurationHours = eCarbsDurationHours,
        quickWizardGuid = quickWizardGuid, alarm = alarm
    )

    is BatchAction.TempTarget          -> BatchActionDto(
        type = BatchActionDto.TYPE_TEMP_TARGET,
        reason = reason, lowMgdl = lowMgdl, highMgdl = highMgdl, durationMinutes = durationMinutes, startOffsetMinutes = startOffsetMinutes,
        notes = notes ?: ""
    )

    is BatchAction.ProfileSwitch       -> BatchActionDto(
        type = BatchActionDto.TYPE_PROFILE_SWITCH,
        percentage = percentage, timeShiftHours = timeShiftHours, durationMinutes = durationMinutes,
        profileName = profileName, notes = notes ?: "",
        // Only set when the client already asked the user (fill/prime, activation). Null → the master
        // resolves the insulin in force itself, or refuses the batch when there is none.
        iCfgJson = iCfg?.toJsonObject()?.toString(),
        // The time the user picked on the client; 0 → the master stamps now. The master bounds it
        // against its own clock, so a client with a wrong clock cannot place a switch days away.
        timestamp = timestamp
    )

    is BatchAction.RunningMode         -> BatchActionDto(
        type = BatchActionDto.TYPE_RUNNING_MODE,
        runningMode = mode.name, durationMinutes = durationMinutes
    )

    is BatchAction.TempBasal           -> BatchActionDto(
        type = BatchActionDto.TYPE_TEMP_BASAL,
        rate = rate, isPercent = isPercent, durationMinutes = durationMinutes
    )

    is BatchAction.ExtendedBolus       -> BatchActionDto(
        type = BatchActionDto.TYPE_EXTENDED_BOLUS,
        insulin = insulin, durationMinutes = durationMinutes
    )

    is BatchAction.CancelTempBasal     -> BatchActionDto(type = BatchActionDto.TYPE_CANCEL_TEMP_BASAL)
    is BatchAction.CancelExtendedBolus -> BatchActionDto(type = BatchActionDto.TYPE_CANCEL_EXTENDED_BOLUS)

    is BatchAction.InsulinActivate     -> BatchActionDto(type = BatchActionDto.TYPE_INSULIN_ACTIVATE, iCfgJson = iCfg.toJsonObject().toString())

    is BatchAction.TherapyEvent        -> BatchActionDto(
        type = BatchActionDto.TYPE_THERAPY_EVENT,
        teType = teType.name, timestamp = timestamp, glucoseMgdl = glucoseMgdl, meterType = glucoseType?.name,
        durationMinutes = durationMinutes, notes = note ?: "", location = location?.name, arrow = arrow?.name, source = source.name
    )

    is BatchAction.TherapyEventEdit    -> BatchActionDto(
        type = BatchActionDto.TYPE_THERAPY_EVENT_EDIT,
        teType = teType.name, timestamp = timestamp, notes = note ?: "", location = location?.name, arrow = arrow?.name, source = source.name
    )

    // Only the Nightscout ids travel: a local database id means nothing on the master. A record without one is
    // only on this device, so the master has nothing to remove for it; it only learns how many there are.
    is BatchAction.Remove              -> BatchActionDto(
        type = BatchActionDto.TYPE_REMOVE, recordKind = kind.name,
        nsIds = records.mapNotNull { it.nsId }, localOnlyCount = records.count { it.nsId == null }
    )

    is BatchAction.RemoveStartEvents   -> BatchActionDto(type = BatchActionDto.TYPE_REMOVE_START_EVENTS)
    is BatchAction.Calibration         -> BatchActionDto(type = BatchActionDto.TYPE_CALIBRATION, glucoseMgdl = glucoseMgdl)

    // Only the Nightscout id of a changed food travels, as for a removal. A food without one is only on this phone:
    // the master cannot find it, so the change arrives there as a new food.
    is BatchAction.FoodSave            -> BatchActionDto(
        type = BatchActionDto.TYPE_FOOD_SAVE, nsIds = listOfNotNull(food?.nsId),
        foodName = name, foodBrand = brand, foodCategory = category, foodSubCategory = subCategory, portion = portion, unit = unit,
        carbs = carbs.toLegacyFoodInt(), foodCarbs = carbs,
        fat = fat?.toLegacyFoodInt(), foodFat = fat,
        protein = protein?.toLegacyFoodInt(), foodProtein = protein,
        energy = energy, energyKcal = energyKcal,
        sugars = sugars?.toLegacyFoodInt(), foodSugars = sugars,
        foodBarcode = barcode
    )
}

private fun BigDecimal.toLegacyFoodInt(): Int =
    roundToDigitPositionAfterDecimalPoint(0, RoundingMode.ROUND_HALF_CEILING).toStringExpanded().toInt()

/** Upper bound for [BatchActionDto.localOnlyCount] on the master side. */
private const val MAX_LOCAL_ONLY = 10_000

/** Parse the shared, type-gated [BatchActionDto.iCfgJson] slot; null when absent or unparseable. */
private fun String?.toICfgOrNull(): ICfg? =
    this?.let { j -> runCatching { (Json.parseToJsonElement(j) as? JsonObject)?.let { ICfg.fromJsonObject(it) } }.getOrNull() }

/** Wire [BatchActionDto] → domain [BatchAction] (master receive side); null if the type is unknown. */
internal fun BatchActionDto.toDomain(): BatchAction? = when (type) {
    BatchActionDto.TYPE_BOLUS                 -> BatchAction.Bolus(
        insulin = insulin, carbs = carbs, carbsTimeOffsetMinutes = carbsTimeOffsetMinutes,
        carbsDurationHours = carbsDurationHours, recordOnly = recordOnly, notes = notes, timestamp = timestamp,
        iCfg = iCfgJson.toICfgOrNull(),
        eCarbsGrams = eCarbsGrams, eCarbsDelayMinutes = eCarbsDelayMinutes, eCarbsDurationHours = eCarbsDurationHours,
        quickWizardGuid = quickWizardGuid, alarm = alarm
    )

    BatchActionDto.TYPE_TEMP_TARGET           -> reason?.let { BatchAction.TempTarget(it, lowMgdl, highMgdl, durationMinutes, startOffsetMinutes, notes.ifEmpty { null }) }
    // An unparseable iCfg degrades to null (the master then resolves the in-force insulin or refuses) rather
    // than dropping the action — unlike INSULIN_ACTIVATE, the switch is still meaningful without it.
    BatchActionDto.TYPE_PROFILE_SWITCH        -> BatchAction.ProfileSwitch(percentage, timeShiftHours, durationMinutes, profileName, notes.ifEmpty { null }, iCfgJson.toICfgOrNull(), timestamp)
    BatchActionDto.TYPE_RUNNING_MODE          -> runningMode?.let { name -> runCatching { RM.Mode.valueOf(name) }.getOrNull()?.let { BatchAction.RunningMode(it, durationMinutes) } }
    BatchActionDto.TYPE_TEMP_BASAL            -> BatchAction.TempBasal(rate, isPercent, durationMinutes)
    BatchActionDto.TYPE_EXTENDED_BOLUS        -> BatchAction.ExtendedBolus(insulin, durationMinutes)
    BatchActionDto.TYPE_CANCEL_TEMP_BASAL     -> BatchAction.CancelTempBasal
    BatchActionDto.TYPE_CANCEL_EXTENDED_BOLUS -> BatchAction.CancelExtendedBolus
    // null (unparseable iCfg) drops the action — prepareBatch's no-action guard then rejects an insulin-only batch.
    BatchActionDto.TYPE_INSULIN_ACTIVATE      -> iCfgJson.toICfgOrNull()?.let { BatchAction.InsulinActivate(it) }
    // Unknown/unparseable teType drops the action (the master's no-action guard then rejects an empty batch).
    BatchActionDto.TYPE_THERAPY_EVENT         -> teType?.let { runCatching { TE.Type.valueOf(it) }.getOrNull() }?.let { type ->
        BatchAction.TherapyEvent(
            teType = type, timestamp = timestamp, glucoseMgdl = glucoseMgdl,
            glucoseType = meterType?.let { runCatching { TE.MeterType.valueOf(it) }.getOrNull() },
            durationMinutes = durationMinutes, note = notes.ifEmpty { null },
            location = location?.let { runCatching { TE.Location.valueOf(it) }.getOrNull() },
            arrow = arrow?.let { runCatching { TE.Arrow.valueOf(it) }.getOrNull() },
            source = source?.let { runCatching { Sources.valueOf(it) }.getOrNull() } ?: Sources.NSClient
        )
    }
    // Unknown/unparseable teType drops the action (the master's no-action guard then rejects an empty batch).
    BatchActionDto.TYPE_THERAPY_EVENT_EDIT    -> teType?.let { runCatching { TE.Type.valueOf(it) }.getOrNull() }?.let { type ->
        BatchAction.TherapyEventEdit(
            teType = type, timestamp = timestamp, note = notes.ifEmpty { null },
            location = location?.let { runCatching { TE.Location.valueOf(it) }.getOrNull() },
            arrow = arrow?.let { runCatching { TE.Arrow.valueOf(it) }.getOrNull() },
            source = source?.let { runCatching { Sources.valueOf(it) }.getOrNull() } ?: Sources.NSClient
        )
    }
    // An unknown record type drops the action, like an unknown teType. The client-only records come back as refs
    // without any id: the master finds nothing for them and counts them in its confirmation. The count is bounded
    // so a bad value cannot make the master build a huge list.
    BatchActionDto.TYPE_REMOVE                -> recordKind?.let { runCatching { BatchAction.Remove.Kind.valueOf(it) }.getOrNull() }?.let { kind ->
        BatchAction.Remove(kind, nsIds.map { BatchAction.Remove.Ref(nsId = it) } + List(localOnlyCount.coerceIn(0, MAX_LOCAL_ONLY)) { BatchAction.Remove.Ref(nsId = null) })
    }
    BatchActionDto.TYPE_REMOVE_START_EVENTS   -> BatchAction.RemoveStartEvents
    BatchActionDto.TYPE_CALIBRATION           -> glucoseMgdl?.let { BatchAction.Calibration(it) }
    // A food without a name, or with more than one target, drops the action (the master then rejects an empty batch).
    BatchActionDto.TYPE_FOOD_SAVE             -> foodName?.takeIf { it.isNotBlank() && nsIds.size <= 1 }?.let { name ->
        BatchAction.FoodSave(
            food = nsIds.firstOrNull()?.let { BatchAction.Remove.Ref(nsId = it) },
            name = name, brand = foodBrand, category = foodCategory, subCategory = foodSubCategory, portion = portion, unit = unit ?: "g",
            carbs = foodCarbs ?: BigDecimal.fromInt(carbs), fat = foodFat ?: fat?.let(BigDecimal::fromInt),
            protein = foodProtein ?: protein?.let(BigDecimal::fromInt),
            energy = energy, energyKcal = energyKcal, sugars = foodSugars ?: sugars?.let(BigDecimal::fromInt),
            barcode = foodBarcode
        )
    }

    else                                      -> null
}
