/*
 * KEKS J-PAKE / ExtraData authentication for Dexcom G7 / ONE+.
 *
 * Translated to Kotlin from NightscoutFoundation/xDrip
 *   https://github.com/NightscoutFoundation/xDrip
 *   pin commit 1e86d9a2a52577ed2c30fbf7b69d75fd56e6918f (tag 2026.07.15)
 * See plugins/source/dexcomg7/libkeks/NOTICE.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Part of AndroidAPS (AGPL-3.0-or-later); these KEKS sources retain their
 * upstream GPL-3.0 terms. Free software, distributed WITHOUT ANY WARRANTY.
 * See https://www.gnu.org/licenses/gpl-3.0.html
 */
package jamorham.keks.crypto

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCOptionECBMode
import platform.CoreCrypto.kCCSuccess
import platform.Foundation.NSLog
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSString
import platform.Foundation.create
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault
import platform.posix.size_tVar

/** Throws when the system has no random bytes to give: a login with known numbers would not be a secret one. */
@OptIn(ExperimentalForeignApi::class)
internal actual fun keksRandomBytes(out: ByteArray) {
    if (out.isEmpty()) return
    val status = out.usePinned { SecRandomCopyBytes(kSecRandomDefault, out.size.convert(), it.addressOf(0)) }
    check(status == errSecSuccess) { "No random bytes from the system: $status" }
}

/** CommonCrypto refuses a key of a wrong size and a text that is not whole blocks, as the JVM does: both give null. */
@OptIn(ExperimentalForeignApi::class)
internal actual fun keksAesEcbEncrypt(key: ByteArray, plaintext: ByteArray): ByteArray? {
    if (key.isEmpty()) return null
    if (plaintext.isEmpty()) return ByteArray(0)
    val encrypted = ByteArray(plaintext.size)
    return memScoped {
        val written = alloc<size_tVar>()
        val status = key.usePinned { k ->
            plaintext.usePinned { p ->
                encrypted.usePinned { e ->
                    CCCrypt(
                        kCCEncrypt, kCCAlgorithmAES, kCCOptionECBMode,
                        k.addressOf(0), key.size.convert(), null,
                        p.addressOf(0), plaintext.size.convert(),
                        e.addressOf(0), encrypted.size.convert(), written.ptr,
                    )
                }
            }
        }
        if (status == kCCSuccess && written.value.toLong() == encrypted.size.toLong()) encrypted else null
    }
}

@OptIn(BetaInteropApi::class)
internal actual fun keksLogWrite(tag: String, message: String) {
    // A plain Kotlin String crashes a C function with variable arguments
    NSLog("%@", NSString.create(string = "$tag: $message"))
}

internal actual class KeksLock actual constructor() {

    private val delegate = NSRecursiveLock()
    actual fun lock() = delegate.lock()
    actual fun unlock() = delegate.unlock()
}

actual class KeksSecurityException actual constructor(message: String) : RuntimeException(message)

actual class KeksInvalidParameterException actual constructor(message: String) : IllegalArgumentException(message)

actual class KeksArrayIndexOutOfBoundsException actual constructor(message: String) : IndexOutOfBoundsException(message)
