package app.aaps.plugins.source.libre2.decoding

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** Each step of the calculation on its own (`libre2-steps.txt`). When a call differs, this shows the step where it starts. */
class Libre2StepsGoldenTest {

    @Test
    fun `every step gives the golden results`() {
        val lines = goldenLines("libre2-steps.txt")

        val differences = lines.mapNotNull { line ->
            val actual = results(line)
            if (actual == line.results) null else "line ${line.number} (${line.section}), ${line.name}: expected ${line.results}, got $actual"
        }

        val summary = differences.groupingBy { it.substringAfter("), ").substringBefore(':') }.eachCount()
        assertThat(summary).isEmpty()
        assertThat(differences.take(5)).isEmpty()
        assertThat(lines.size).isEqualTo(5222)
    }

    private fun results(line: GoldenLine): List<String> {
        fun int(index: Int) = line.arguments[index].toInt()
        fun float(index: Int) = floatOf(line.arguments[index])
        fun samples(at: Int) = Samples(floatsOf(line.arguments[at]), intsOf(line.arguments[at + 1]))
        return when (line.name) {
            "factory"           -> factoryCoefficients(int(0), int(1), int(2)).let { listOf(bits(it.divisor), bits(it.offset)) }
            "factoryActivation" -> {
                val days = storageDays(int(1), line.arguments[3].toUInt())
                val factory = factoryCoefficients(int(0), days, int(2))
                // The first number of the C++ is the day itself. Only the days on the shelf are used.
                listOf(line.results[0], days.toString(), bits(factory.divisor), bits(factory.offset))
            }

            "ageCorrection"     -> listOf(bits(ageCorrection(int(0))), bits(lateAgeCorrection(int(0))))
            "earlyCorrection"   -> listOf(bits(earlySignalCorrection(int(0), float(1), float(2))))
            "curve"             -> listOf(bits(scanCurve(float(0))))
            "warmth"            -> listOf(bits(compensateTemperature(float(0), float(1), 1045)))
            "temperature"       -> {
                val converted = convertTemperature(int(0), int(1), int(2))
                listOf(bits(converted.value), converted.status.toString(), checkTemperature(converted.value, converted.status).status.toString())
            }

            "round"             -> listOf(roundGlucose(float(0)).toString(), roundReported(float(0), 500, 40).toString())
            "wholeNumber"       -> listOf(roundHalfAway(float(0)).toString())
            "rate"              -> listOf(bits(compressRate(float(0))), trendArrow(float(0)).toString())
            "range"             -> listOf(rangeCategory(float(0), float(1), int(2), int(3), 70, 240).toString())
            "weights"           -> filterWeights(int(0)).let { listOf(bits(it.current), bits(it.previous)) }
            "reference"         -> listOf(bits(referenceGlucose(floatsOf(line.arguments[0]))))
            "window"            -> inputWindow(int(0) == 1, int(1), int(2), int(3), int(4)).let { listOf(it.first.toString(), it.last.toString()) }
            "elapsed"           -> listOf(sensorElapsedSeconds(int(0), int(1), int(2)).toUInt().toString())
            "historyJumps"      -> listOf(if (historyJumps(samples(0), int(2))) "1" else "0")
            "filterHistory"     -> {
                val filtered = filterHistory(samples(0))
                listOf(bits(filtered.glucose), ints(filtered.status), if (historyJumps(samples(0), HISTORY_RECORDS - 1)) "1" else "0")
            }

            "reportHistory"     -> projectHistory(samples(0), floatsOf(line.arguments[2])).let { listOf(bits(it.glucose), ints(it.status)) }
            "calibrate"         -> calibrated(line)
            "current"           -> current(line)
            "cryptoRound"       -> listOf(ints(cryptoRound(intsOf(line.arguments[0]))))
            "bleKey"            -> listOf(hex(frameKey(bytesOf(line.arguments[0]), int(1))))
            "crc"               -> bytesOf(line.arguments[0]).let { listOf(crc16(it).toString(), evenCrc16(it).toString()) }
            "speck"             -> listOf(hex(Libre2Speck(bytesOf(line.arguments[0])).encryptBlock(bytesOf(line.arguments[1]))))
            else                -> error("unknown step ${line.name}")
        }
    }

    private fun calibrated(line: GoldenLine): List<String> {
        val words = line.arguments
        val settings = CalibrationSettings(
            adcUpper = words[1].toInt(), adcLower = words[2].toInt(), temperatureCoefficientMilli = 1045,
            factory = FactoryCoefficients(floatOf(words[5]), floatOf(words[6])), averageDelta = words[3].toInt(), peakDelta = words[4].toInt()
        )
        val records = calibrateRecords(intsOf(words[7]), settings)
        // The C++ keeps five floats for each record. The third is not used, and the last is the temperature before the smoothing.
        val work = floatsOf(line.results[2])
        for (i in records.glucose.indices) {
            work[5 * i] = records.signal[i]
            work[5 * i + 1] = records.temperature[i]
            work[5 * i + 3] = records.smoothTemperature[i]
        }
        return listOf(bits(records.glucose), ints(records.status), bits(work))
    }

    private fun current(line: GoldenLine): List<String> {
        val words = line.arguments
        val trend = Samples(floatsOf(words[0]), intsOf(words[1]))
        val history = Samples(floatsOf(words[2]), intsOf(words[3]))
        val (age, trendAt, historyAt) = words.subList(4, 7).map { it.toInt() }
        val quality = currentQuality(trend, history, age, trendAt, historyAt, needsHistory = words[12] == "1")
        val previous = PreviousValue(floatOf(words[7]), floatOf(words[8]), words[11].toInt())
        val estimates = currentEstimates(trend, history, age, trendAt, historyAt, previous, gap = words[9].toInt(), correction = floatOf(words[10]))
        return listOf(
            bits(quality.rate), ints(quality.rateStatus), quality.glucoseStatus.toString(), quality.rateDisagreement.toString(),
            bits(estimates.projectedGlucose), bits(estimates.projectedRate), bits(estimates.filteredGlucose), bits(estimates.filteredRate), bits(estimates.reportedRate)
        )
    }
}
