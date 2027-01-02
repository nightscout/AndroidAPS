package app.aaps.implementation.download

import kotlin.io.encoding.Base64

/**
 * Test files for the download code, with made up content.
 *
 * Made with Python's `lzma` module:
 * `lzma.compress(PAYLOAD, format=lzma.FORMAT_XZ, check=<check>, preset=6)`.
 */
internal object VerifiedFileTestData {

    val PAYLOAD: ByteArray =
        "{\"format\":1,\"name\":\"test-file\",\"items\":[{\"label\":\"first\",\"value\":\"00112233\"},{\"label\":\"second\",\"value\":\"made up\"}]}\n"
            .encodeToByteArray()

    const val PAYLOAD_SHA256 = "283b16c5dafaf5d2343caeadf0174deeb6e2e231ba073579b98916edb75a7e81"

    /** CRC32 check. */
    val XZ_CRC32: ByteArray = b64(
        "/Td6WFoAAAFpIt42AgAhARYAAAB0L+Wj4ABzAGBdAD2IiMc0K23NZCeYZ2cx8SH7/4WrMC/NpXNtczZQJShHIwgScaPwUqpjtjMdXQEG9pbSMhTz" +
            "oUQozjmI7mMUlBYXZzWYk0b8SM9B65lYYG/y5wDVfXSPaFI93CNzz/0AAAAIBFHgAAF4dPDzCJCQQpkNAQAAAAABWVo="
    )

    /** The hash of [XZ_CRC32] itself, so before it is unpacked. */
    const val XZ_CRC32_SHA256 = "ebd115b1e6d06827fbc7657e5d2147516aa31b05f07fda800ea853c5dd5652ad"

    /** CRC64 check, what the `xz` command line tool uses when nothing else is asked. */
    val XZ_CRC64: ByteArray = b64(
        "/Td6WFoAAATm1rRGAgAhARYAAAB0L+Wj4ABzAGBdAD2IiMc0K23NZCeYZ2cx8SH7/4WrMC/NpXNtczZQJShHIwgScaPwUqpjtjMdXQEG9pbSMhTz" +
            "oUQozjmI7mMUlBYXZzWYk0b8SM9B65lYYG/y5wDVfXSPaFI93CNzz/0AAACDzJbmYlCa4wABfHT0NmT0H7bzfQEAAAAABFla"
    )

    /** SHA-256 check. */
    val XZ_SHA256: ByteArray = b64(
        "/Td6WFoAAArh+wyhAgAhARYAAAB0L+Wj4ABzAGBdAD2IiMc0K23NZCeYZ2cx8SH7/4WrMC/NpXNtczZQJShHIwgScaPwUqpjtjMdXQEG9pbSMhTz" +
            "oUQozjmI7mMUlBYXZzWYk0b8SM9B65lYYG/y5wDVfXSPaFI93CNzz/0AAAAoOxbF2vr10jQ8rq3wF03utuLiMboHNXm5iRbtt1p+gQABlAF0AAAA" +
            "856fnLbp3xwCAAAAAApZWg=="
    )

    /** An `.xz` file of an empty input. */
    val XZ_EMPTY: ByteArray = b64("/Td6WFoAAAFpIt42AAAAABzfRCGQQpkNAQAAAAABWVo=")

    private fun b64(text: String): ByteArray = Base64.decode(text)
}
