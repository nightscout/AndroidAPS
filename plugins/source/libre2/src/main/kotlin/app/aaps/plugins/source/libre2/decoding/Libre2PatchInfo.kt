/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/processing/patch_profile.hpp` of Juggluco,
 * https://github.com/j-kaltes/Juggluco, commit 81f5968. See SOURCE.md in the module for what is changed.
 *
 * Copyright (C) 2021 Jaap Korthals Altes <jaapkorthalsaltes@gmail.com>
 *
 * Juggluco is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 *
 * Juggluco is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with Juggluco. If not, see
 * <https://www.gnu.org/licenses/>.
 */
package app.aaps.plugins.source.libre2.decoding

/** What the patch info of a sensor tells about its type. */
class Libre2PatchMetadata(val family: Int, val activationCommand: Int, val warmupMinutes: Int, val wearMinutes: Int)

internal const val PATCH_INFO_SIZE = 6
internal const val MINUTES_PER_DAY = 24 * 60
internal const val LIBRE_WEAR_MINUTES = 14 * MINUTES_PER_DAY
internal const val LIBRE_PLUS_WEAR_MINUTES = 15 * MINUTES_PER_DAY

/** The byte of the patch info that holds the sensor type. */
internal fun sensorType(info: ByteArray): Int = info.u8(2)

/** Which NFC and Bluetooth exchange a sensor type uses: 1 = Gen 1, 2 = Gen 2, 0 = no Libre 2. */
internal fun generationOf(type: Int): Int = when (type shr 4) {
    3    -> if (type and 15 < 9) 1 else 2
    7    -> if (type and 15 < 4) 1 else 2
    else -> 0
}

internal fun encryptedScanOnly(type: Int): Boolean = type in 3..15

/** True for the types whose memory and frames use the cipher of Gen 1. */
internal fun classicPayloadCipher(type: Int): Boolean = type in 0x30..0x38 || type in 0x70..0x78

internal fun nominalWearMinutes(type: Int): Int = when (type) {
    4, 0x31, 0x36, 0x3a, 0x71, 0x7a       -> LIBRE_PLUS_WEAR_MINUTES
    6, 0x32, 0x37, 0x3b, 0x72, 0x7b       -> 21 * MINUTES_PER_DAY
    0x33                                  -> 30 * MINUTES_PER_DAY
    5, 0x34, 0x38, 0x3c, 0x74, 0x7c       -> 10 * MINUTES_PER_DAY
    else                                  -> LIBRE_WEAR_MINUTES
}

internal fun metadataOf(info: ByteArray): Libre2PatchMetadata {
    val type = sensorType(info)
    val family = type shr 4
    val signedActivation = encryptedScanOnly(type) || classicPayloadCipher(type)
    return Libre2PatchMetadata(
        family = if (family == 3 || family == 7) family else 0,
        activationCommand = if (signedActivation) 0xa1 else 0xa0,
        warmupMinutes = 60,
        wearMinutes = nominalWearMinutes(type)
    )
}
