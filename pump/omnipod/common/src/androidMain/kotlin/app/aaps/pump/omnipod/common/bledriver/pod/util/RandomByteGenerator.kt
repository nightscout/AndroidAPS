package app.aaps.pump.omnipod.common.bledriver.pod.util

import app.aaps.core.utils.crypto.CryptoRandom


class RandomByteGenerator {

    fun nextBytes(length: Int): ByteArray = CryptoRandom.nextBytes(length)
}
