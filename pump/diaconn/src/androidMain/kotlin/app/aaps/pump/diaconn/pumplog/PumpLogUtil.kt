package app.aaps.pump.diaconn.pumplog

import app.aaps.pump.diaconn.common.LeBuffer
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format.char
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/*
 * 디아콘 G8 펌프 로그 유틸리티 클래스
 */
@Suppress("SpellCheckingInspection")
object PumpLogUtil {

    /**
     * The time of a log record from the next 4 bytes of [buffer], see [dttm].
     */
    fun getDttm(buffer: LeBuffer): String = dttm(buffer.get(), buffer.get(), buffer.get(), buffer.get())

    /**
     * The time of a log record from the first 4 bytes of the record [data] in hex, see [dttm].
     */
    fun getDttm(data: String): String {
        val bytes: ByteArray = hexStringToByteArray(data)
        return dttm(bytes[0], bytes[1], bytes[2], bytes[3])
    }

    /** As the log writes it: "2026-11-11 18:55:12". */
    private val DTTM_FORMAT = LocalDateTime.Format {
        year(); char('-'); monthNumber(); char('-'); day(); char(' ')
        hour(); char(':'); minute(); char(':'); second()
    }

    /**
     * The time of a log record: 4 bytes, little-endian, the wall clock of the pump as seconds since 1970 read as UTC
     * (a real G8 logged a stop at 18:55:12 local time as `10 ba f4 6a`, 2026-11-11 18:55:12 read as UTC).
     */
    private fun dttm(b0: Byte, b1: Byte, b2: Byte, b3: Byte): String {
        val seconds = (b0.toLong() and 0xFF) or ((b1.toLong() and 0xFF) shl 8) or ((b2.toLong() and 0xFF) shl 16) or ((b3.toLong() and 0xFF) shl 24)
        return DTTM_FORMAT.format(Instant.fromEpochSeconds(seconds).toLocalDateTime(TimeZone.UTC))
    }

    /**
     * 바이트버퍼에서 1바이트를 구한다.
     * @param buffer 바이트버퍼
     * @return byte
     */
    fun getByte(buffer: LeBuffer): Byte {
        return buffer.get()
    }

    /**
     * 바이트버퍼에서 2바이트를 구한다.
     * @param buffer 바이트버퍼
     * @return short
     */
    fun getShort(buffer: LeBuffer): Short {
        return buffer.getShort()
    }

    /**
     * 로그데이터에서 로그 타입 바이트를 구한다.
     * @param data 로그데이터
     * @return byte
     */
    fun getType(data: String): Byte {
        val bytes: ByteArray = hexStringToByteArray(data)
        return getType(bytes[4])
    }

    /**
     * 로그데이터에서 로그 종류 바이트를 구한다.
     * @param data 로그데이터
     * @return byte
     */
    fun getKind(data: String): Byte {
        val bytes: ByteArray = hexStringToByteArray(data)
        //System.out.println("byte=" + Arrays.toString(bytes));
        return getKind(bytes[4])
    }

    /**
     * 바이트 데이터에서 로그 타입 부분을 추출 한다.
     * @param b 바이트
     * @return byte
     */
    fun getType(b: Byte): Byte {
        return ((b.toInt() shr 6) and 3).toByte() // 상위 2비트 추출
    }

    /**
     * 바이트 데이터에서 로그 종류 부분을 추출 한다.
     * @param b 바이트
     * @return byte
     */
    fun getKind(b: Byte): Byte {
        return (b.toInt() and 63).toByte() // 하위 6비트 추출
    }

    /**
     * 16진수 표기 문자열을 바이트 배열로 변환한다.
     * @param s 16진수 표기 문자열
     * @return byte[]
     */
    fun hexStringToByteArray(s: String): ByteArray {
        val len = s.length
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            data[i / 2] = ((s[i].digitToInt(16) shl 4) + s[i + 1].digitToInt(16)).toByte()
            i += 2
        }
        return data
    }

    /**
     * 펌프 버전이 해당 버전보다 크거나 같은지 여부 확인(새로운 기능이 추가된 버전을 체크하기 위함)
     */
    fun isPumpVersionGe(pumpVersion: String?, major: Int, minor: Int): Boolean {
        // The digits and dots only, split at the dots, with no empty parts (as Apache's StringUtils.split did)
        val parts = pumpVersion.orEmpty().replace(Regex("[^\\d.]"), "").split('.').filter { it.isNotEmpty() }
        val pumpMajor = parts[0].toInt()
        val pumpMinor = parts[1].toInt()
        return if (pumpMajor > major) { // 메이저 버전이 클 때
            true
        } else if (pumpMajor < major) { // 메이저 버전이 작을 때
            false
        } else { // 메이저 버전이 같다면 마이너 버전이 같거나 클 때
            pumpMinor >= minor
        }
    }
}