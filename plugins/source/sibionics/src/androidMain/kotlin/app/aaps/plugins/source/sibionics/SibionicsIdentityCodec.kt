package app.aaps.plugins.source.sibionics

import java.util.Locale
import java.util.Base64

object SibionicsIdentityCodec {
    private const val SIBIONICS_GTIN_PREFIX = "0697283164"
    private val SENSOR_QR_PATTERN = Regex(
        "^\u001D?01(\\d{14})11\\d{6}17\\d{6}10[A-Z0-9]{8,20}\u001D?21([A-Z0-9]{10,20})\u001D?$",
    )

    data class SetupIdentity(
        val sensorId: String,
        val displayName: String,
        val shortCode: String,
        val bleName: String,
        val qrDerived: Boolean,
        val probeCode: String = "",
    )

    internal fun isSupportedQrPayload(source: String?): Boolean {
        return supportedQrMatch(source) != null
    }

    internal fun isSupportedQrPayload(
        source: String?,
        variant: SibionicsConstants.Variant,
    ): Boolean {
        val v120 = qrPayloadIsV120Identity(source) ?: return false
        return acceptsIdentityForm(variant, v120)
    }

    /**
     * Whether a supported QR payload carries the V120 (Sibionics 2) serial form, or null when the
     * payload is not a Sibionics sensor code at all. Lets setup tell "wrong sensor type selected"
     * apart from "this is not a Sibionics code".
     */
    internal fun qrPayloadIsV120Identity(source: String?): Boolean? {
        val ai21 = supportedQrMatch(source)?.groupValues?.get(2) ?: return null
        return isV120IdentityToken(ai21)
    }

    /**
     * Same family check for a hand-typed serial, which never carries the GS1 framing the QR gate
     * validates. Without it, typing a Sibionics 2 serial under a single-piece sensor type (or the
     * reverse) registers the sensor under the wrong variant, and nothing downstream disagrees.
     */
    @JvmStatic
    fun isManualSerialForVariant(serial: String?, variant: SibionicsConstants.Variant): Boolean {
        val normalized = SibionicsConstants.normalizeBleName(serial)
        if (normalized.length !in 10..20) return false
        return acceptsIdentityForm(variant, isV120IdentityToken(normalized))
    }

    private fun acceptsIdentityForm(
        variant: SibionicsConstants.Variant,
        isV120Identity: Boolean,
    ): Boolean =
        when (variant) {
            SibionicsConstants.Variant.SIBIONICS2 -> isV120Identity
            SibionicsConstants.Variant.GS3 -> false
            else -> !isV120Identity
        }

    private fun isV120IdentityToken(value: String): Boolean =
        value.startsWith("P") || value.startsWith("XPT")

    private fun supportedQrMatch(source: String?): MatchResult? {
        val match = SENSOR_QR_PATTERN.matchEntire(cleanQrPayload(source)) ?: return null
        val gtin = match.groupValues[1]
        if (!gtin.startsWith(SIBIONICS_GTIN_PREFIX)) return null
        val body = gtin.dropLast(1)
        val checksum = body.mapIndexed { index, char ->
            val digit = char.digitToInt()
            if ((body.length - index) % 2 == 1) digit * 3 else digit
        }.sum()
        if ((10 - checksum % 10) % 10 != gtin.last().digitToInt()) return null
        if (deriveNativeQrName(source) == null) return null
        return match
    }

    @JvmStatic
    fun buildIdentity(
        rawInput: String?,
        bleName: String?,
        variant: SibionicsConstants.Variant,
    ): SetupIdentity {
        val normalizedBle = SibionicsConstants.normalizeBleName(bleName)
        val normalizedRaw = SibionicsConstants.normalizeBleName(rawInput)
        // The native V120 identity window is defined against the framed QR payload. Keep GS
        // separators here: normalizing first shortens a 65-byte payload and selects the wrong
        // extraction branch, shifting both the leading and trailing identity characters.
        val useStructuredV120Serial = variant == SibionicsConstants.Variant.SIBIONICS2
        val framedQrName = deriveNativeQrName(rawInput, useStructuredV120Serial)
        val source = when {
            normalizedRaw.isNotBlank() -> normalizedRaw
            normalizedBle.isNotBlank() -> normalizedBle
            else -> variant.displayLabel
        }
        val qrName = framedQrName ?: deriveNativeQrName(source, useStructuredV120Serial)
        val qrShortView = qrName?.takeLast(11)?.takeIf { it.length == 11 }
        val resolvedBleName = deriveBleName(normalizedBle.takeIf { it.isNotBlank() } ?: source).orEmpty()
        val display = qrShortView ?: deriveDisplayName(source, variant)
        val fallback = variant.fallbackShortCode
        val shortCode = qrShortView
            ?.take(8)
            ?.takeIf { it.length == 8 }
            ?: SibionicsSensitivity.deriveShortCode(
                resolvedBleName.takeIf { it.isNotBlank() } ?: source.takeIf { it.isNotBlank() } ?: rawInput,
                fallback,
            )
        val idBase = if (display.isNotBlank()) display else shortCode
        return SetupIdentity(
            sensorId = SibionicsConstants.canonicalSensorId(idBase),
            displayName = display.ifBlank { "${variant.displayLabel} $shortCode" },
            shortCode = shortCode,
            bleName = resolvedBleName,
            qrDerived = framedQrName != null,
            probeCode = if (variant == SibionicsConstants.Variant.SIBIONICS2) {
                supportedQrMatch(rawInput)?.groupValues?.get(2)
                    ?.takeIf { SibionicsProbeSensitivity.tryDecode(it) != null }.orEmpty()
            } else "",
        )
    }

    /**
     * @param variantIsUserChoice true only when the caller is the setup flow acting on a type the
     *   user just picked. Every other caller inherits the recorded type: nothing the driver
     *   observes on air may re-type a sensor. See [SibionicsVariantLock].
     */
    @JvmStatic
    @JvmOverloads
    private fun deriveDisplayName(source: String, variant: SibionicsConstants.Variant): String {
        val normalized = SibionicsConstants.normalizeBleName(source)
        if (normalized.isBlank()) return variant.displayLabel
        if (normalized.length <= 18) return normalized
        val magic = "0697283164"
        val magicPos = normalized.indexOf(magic)
        if (magicPos >= 0 && normalized.length >= 17) {
            return normalized.takeLast(17).dropLast(1).takeLast(11).ifBlank { normalized.takeLast(11) }
        }
        return normalized.takeLast(16)
    }

    private fun usableDisplayName(raw: String?): String? {
        val normalized = SibionicsConstants.normalizeBleName(raw)
        if (normalized.isBlank()) return null
        if (deriveNativeQrName(raw) != null) return null
        return normalized.takeIf { it.length <= 18 }
    }

    internal fun deriveBleName(source: String?): String? {
        val compact = SibionicsConstants.normalizeBleName(source)
        if (compact.length in 8..16) return compact
        val ai10 = findBatchAi10(compact)
        if (ai10 < 0) return null
        val start = ai10 + 2
        val nextAi21 = compact.indexOf("21", startIndex = start + 8)
        val end = when {
            nextAi21 > start -> nextAi21
            compact.length - start in 8..16 -> compact.length
            else -> -1
        }
        if (end <= start) return null
        val candidate = compact.substring(start, end)
        return candidate.takeIf { it.length in 8..16 }
    }

    private fun findBatchAi10(compact: String): Int {
        val magic = "0697283164"
        val searchStart = compact.indexOf(magic)
            .takeIf { it >= 0 }
            ?.let { it + magic.length }
            ?: 0
        var pos = compact.indexOf("10", startIndex = searchStart)
        while (pos >= 0) {
            val valueStart = pos + 2
            val nextAi21 = compact.indexOf("21", startIndex = valueStart + 8)
            if (nextAi21 > valueStart && nextAi21 - valueStart in 8..16) return pos
            val tailLength = compact.length - valueStart
            if (tailLength in 8..16) return pos
            pos = compact.indexOf("10", startIndex = pos + 1)
        }
        return -1
    }

    private fun deriveNativeQrName(
        source: String?,
        useStructuredV120Serial: Boolean = false,
    ): String? {
        val payload = cleanQrPayload(source)
        val magic = "0697283164"
        if (!payload.contains(magic) || payload.length < 50) return null

        // V120 AI (21) values beginning with P contain the calibration-bearing
        // serial consumed by the validated local decoder. Some labels use an XPT
        // probe identifier as the entire AI (21) value instead. Keep its native
        // identity window; its calibration is decoded separately from the full
        // probe code, without substituting a different sensor identity.
        if (useStructuredV120Serial) {
            deriveGs1V120CalibrationSerial(payload)?.let { serial ->
                // The legacy/native visible identity excludes the serial check
                // character: its 16-byte end window consists of the final AI digit
                // followed by the first 15 serial characters.
                return "1" + serial.dropLast(1)
            }
        }

        return if (payload.length < 65) {
            val endLen = payload.length - 49
            val startLen = 16 - endLen
            if (endLen <= 0 || startLen < 0 || payload.length < 49 + endLen || payload.length < 22 + startLen) {
                null
            } else {
                (payload.substring(22, 22 + startLen) + payload.substring(49, 49 + endLen))
                    .takeIf { it.length == 16 }
            }
        } else {
            val start = payload.length - 17
            payload.substring(start, start + 16).takeIf { it.length == 16 }
        }?.let { SibionicsConstants.normalizeBleName(it) }
    }

    private fun deriveGs1V120CalibrationSerial(payload: String): String? {
        val magicPos = payload.indexOf(SIBIONICS_GTIN_PREFIX)
        if (magicPos < 0) return null

        val explicitAi21 = payload.indexOf("\u001D21", startIndex = magicPos + 10)
        val valueStart = if (explicitAi21 >= 0) {
            explicitAi21 + 3
        } else {
            // Some scanners omit FNC1/group separators. In that representation,
            // locate AI (21) only after the validated variable-length AI (10)
            // batch field rather than matching an arbitrary "21" in the dates.
            val ai10 = findBatchAi10(payload)
            if (ai10 < 0) return null
            val batchStart = ai10 + 2
            val ai21 = payload.indexOf("21", startIndex = batchStart + 8)
            if (ai21 < 0 || ai21 - batchStart !in 8..16) return null
            ai21 + 2
        }

        // Only the established P-format V120 serial has a validated sensitivity
        // token. XPT is a different AI (21) identifier form, not a P serial with
        // a shifted prefix, so never manufacture calibration data from it.
        if (payload.length - valueStart < 16) return null
        return payload.substring(valueStart, valueStart + 16)
            .takeIf { serial ->
                serial.startsWith('P') && serial.all(Char::isLetterOrDigit)
            }
    }

    private fun cleanQrPayload(source: String?): String =
        source.orEmpty()
            .trim()
            .uppercase(java.util.Locale.US)
            .removePrefix("]D2")
            .replace("^]", "\u001D")
            .filter { it.isLetterOrDigit() || it == '\u001D' }

}
