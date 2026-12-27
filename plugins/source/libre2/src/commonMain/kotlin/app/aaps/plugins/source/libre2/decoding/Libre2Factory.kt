/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/processing/factory_lookup.hpp`, `factory_activation.hpp` and `recovered_components.hpp` of Juggluco,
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

/** The factory calibration of a sensor: glucose = signal / [divisor] + [offset]. */
internal class FactoryCoefficients(val divisor: Float, val offset: Float)

/** The factory data in the memory of a sensor. */
internal class FactoryData(
    val adcUpper: Int,
    val adcLower: Int,
    val temperatureReference: Int,
    val index: Int,
    val factoryDay: Int,
    val correctionCode: Int,
    val averageDelta: Int,
    val peakDelta: Int
)

internal fun factoryData(fram: ByteArray): FactoryData {
    val lower = fram.u8(0x150)
    return FactoryData(
        adcUpper = fram.u8(0x151) or (fram.u8(0x152) and 0x3f shl 8),
        adcLower = if (fram.u8(0x154) and 2 != 0) -lower else lower,
        temperatureReference = (fram.u8(0x156) shr 4) or (fram.u8(0x157) shl 4),
        index = fram.u16(2) shr 3 and 1023,
        factoryDay = fram.u16(0x144),
        correctionCode = fram.u8(2) and 7,
        averageDelta = fram.u8(0x14e) and 31,
        peakDelta = fram.u8(0x14f) and 63
    )
}

/** [storageDays] is the time from the factory to the start of the sensor: it changes a little on the shelf. */
internal fun factoryCoefficients(index: Int, storageDays: Int, correctionCode: Int): FactoryCoefficients {
    if (index == 0 || index > FACTORY_VALUES) return FactoryCoefficients(0f, 0f)
    val sensitivity = Float.fromBits(SENSITIVITIES[FACTORY_ROWS[index - 1]])
    val bias = FACTORY_BIASES[index - 1]
    val base = 1000f * sensitivity * (10500544f / 10000000f) + (-965071f / 1000000f)
    val intercept = bias.toFloat() * 250f * (13193833f / 10000000f) + (-1469174f / 1000f)
    val adjustment = if (storageDays > 180) minOf((correctionCode * 2 * (storageDays - 180)).toFloat() / 30000f, 0.1f) else 0f
    return FactoryCoefficients((1f - adjustment) * base, -intercept / base)
}

/** The days that a sensor was stored when it starts at [unixSeconds], 0 when it was made later than that. */
internal fun storageDays(factoryDay: Int, unixSeconds: UInt): Int {
    // The sensor code keeps the day in 16 bits with a sign.
    val startDay = ((unixSeconds / 86400u).toInt() - 15706).signed16()
    return if (startDay > factoryDay) (startDay - factoryDay).low16() else 0
}

private const val FACTORY_VALUES = 1023

/** The bits of the 124 sensitivities. The index of a sensor chooses one, see [FACTORY_ROWS]. */
private val SENSITIVITIES = intArrayOf(
    0x3d1a99aa, 0x3d1c2580, 0x3d1db538, 0x3d1f48eb, 0x3d20e0b6, 0x3d227c97, 0x3d241c90, 0x3d25c09f,
    0x3d2768fb, 0x3d291588, 0x3d2ac662, 0x3d2c7b89, 0x3d2e3517, 0x3d2ff328, 0x3d31b585, 0x3d337c7f,
    0x3d3547fb, 0x3d371815, 0x3d38eccb, 0x3d3ac61f, 0x3d3ca446, 0x3d3e873f, 0x3d406ef0, 0x3d425b8f,
    0x3d444d37, 0x3d4643b1, 0x3d483f34, 0x3d4a3fda, 0x3d4c45a3, 0x3d4e5090, 0x3d5060bb, 0x3d52763f,
    0x3d549101, 0x3d56b11c, 0x3d58d6c6, 0x3d5b01e4, 0x3d5d3290, 0x3d5f68cc, 0x3d61a4b0, 0x3d63e659,
    0x3d662dc7, 0x3d687b14, 0x3d6ace40, 0x3d6d274b, 0x3d6f866b, 0x3d71eba0, 0x3d7456ea, 0x3d76c864,
    0x3d794028, 0x3d7bbe37, 0x3d7e42c6, 0x3d8066d0, 0x3d81af8b, 0x3d82fb85, 0x3d844adb, 0x3d859d7e,
    0x3d86f38a, 0x3d884d0b, 0x3d89a9f5, 0x3d8b0a62, 0x3d8c6e53, 0x3d8dd5d4, 0x3d8f40f3, 0x3d90afa3,
    0x3d92220c, 0x3d93982e, 0x3d9511fb, 0x3d968f9c, 0x3d981111, 0x3d999659, 0x3d9b1f83, 0x3d9caca9,
    0x3d9e3dbe, 0x3d9fd2ce, 0x3da16bf6, 0x3da30934, 0x3da4aa97, 0x3da6501e, 0x3da7f9e4, 0x3da9a7ea,
    0x3dab5a3c, 0x3dad10e8, 0x3daecbee, 0x3db08b68, 0x3db24f66, 0x3db417d8, 0x3db5e4e7, 0x3db7b685,
    0x3db98cdc, 0x3dbb67dd, 0x3dbd4797, 0x3dbf2c30, 0x3dc1158f, 0x3dc303db, 0x3dc4f715, 0x3dc6ef58,
    0x3dc8ec96, 0x3dcaeef7, 0x3dccf67b, 0x3dcf0330, 0x3dd11523, 0x3dd32c62, 0x3dd548fa, 0x3dd76b06,
    0x3dd99278, 0x3ddbbf79, 0x3dddf209, 0x3de02a35, 0x3de2680a, 0x3de4aba4, 0x3de6f50f, 0x3de9444c,
    0x3deb9976, 0x3dedf49a, 0x3df055c6, 0x3df2bd07, 0x3df52a77, 0x3df79e17, 0x3dfa17f4, 0x3dfc9837,
    0x3dff1edf, 0x3e00d5fd, 0x3e021fcb, 0x3e036ced
)

/** The first rows stand for 8 values of the index each, rows 64 to 86 and from 116 on for 9. */
private fun valuesInRow(row: Int): Int = if (row in 64 until 87 || row >= 116) 9 else 8

private val FACTORY_ROWS: IntArray = SENSITIVITIES.indices.flatMap { row -> List(valuesInRow(row)) { row } }.toIntArray()

/** Inside a row the bias goes up by one for each value. It starts at 3, and at 4 from row 87 on. */
private val FACTORY_BIASES: IntArray =
    SENSITIVITIES.indices.flatMap { row -> List(valuesInRow(row)) { it + if (row < 87) 3 else 4 } }.toIntArray()
