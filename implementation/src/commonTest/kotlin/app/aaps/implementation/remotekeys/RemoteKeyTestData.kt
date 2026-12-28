package app.aaps.implementation.remotekeys

import kotlin.io.encoding.Base64

/**
 * Test files for the remote key code. Made up content, not a real key.
 *
 * Made with Python's `lzma` module:
 * `lzma.compress(PAYLOAD, format=lzma.FORMAT_XZ, check=<check>, preset=6)`.
 */
internal object RemoteKeyTestData {

    val PAYLOAD: ByteArray =
        "{\"format\":1,\"kind\":\"remote-key-test\",\"identities\":[{\"label\":\"test\",\"valueHex\":\"00112233\"}]}\n"
            .encodeToByteArray()

    const val PAYLOAD_SHA256 = "391c13181a590456244d774d70ba574dbc7f4af3f7990717d4ce797ad07cd898"

    /** CRC32 check. */
    val XZ_CRC32: ByteArray = b64(
        "/Td6WFoAAAFpIt42AgAhARYAAAB0L+Wj4ABbAFddAD2IiMc0K23NZCeYZ2cx8MsLJ8LXTic9WopbRLyrcAtdthQS2zs1j9gOQFjiNeh8YNd+" +
            "We7+FOL5o0+l/X/AIhZF7mvJ+0iLQkwBiDQ06rqIPNckUowAAAAA8ZlJhAABb1yc3z6gkEKZDQEAAAAAAVla"
    )

    /** CRC64 check, what the `xz` command line tool uses when nothing else is asked. */
    val XZ_CRC64: ByteArray = b64(
        "/Td6WFoAAATm1rRGAgAhARYAAAB0L+Wj4ABbAFddAD2IiMc0K23NZCeYZ2cx8MsLJ8LXTic9WopbRLyrcAtdthQS2zs1j9gOQFjiNeh8YNd+" +
            "We7+FOL5o0+l/X/AIhZF7mvJ+0iLQkwBiDQ06rqIPNckUowAAAAAYuF07iRYCjUAAXNcwYJJRh+2830BAAAAAARZWg=="
    )

    /** SHA-256 check. */
    val XZ_SHA256: ByteArray = b64(
        "/Td6WFoAAArh+wyhAgAhARYAAAB0L+Wj4ABbAFddAD2IiMc0K23NZCeYZ2cx8MsLJ8LXTic9WopbRLyrcAtdthQS2zs1j9gOQFjiNeh8YNd+" +
            "We7+FOL5o0+l/X/AIhZF7mvJ+0iLQkwBiDQ06rqIPNckUowAAAAAORwTGBpZBFYkTXdNcLpXTbx/SvP3mQcX1M55etB82JgAAYsBXAAAAGyp" +
            "mQu26d8cAgAAAAAKWVo="
    )

    /** An `.xz` file of an empty input. */
    val XZ_EMPTY: ByteArray = b64("/Td6WFoAAAFpIt42AAAAABzfRCGQQpkNAQAAAAABWVo=")

    private fun b64(text: String): ByteArray = Base64.decode(text)
}
