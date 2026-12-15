/*
 * JNI bridge between AndroidAPS and the Libre 2 processing code taken from Juggluco
 * (https://github.com/j-kaltes/Juggluco, GPL-3.0-or-later, Copyright (C) Jaap Korthals Altes).
 * Modelled on Juggluco's libre2_imp/backend.cpp and libre2_imp/gen2_jni.cpp.
 *
 * Times are "algorithm seconds": seconds since 2010-01-01 UTC.
 */
#include "libre2_imp/processing/activation.hpp"
#include "libre2_imp/processing/ble_processing.hpp"
#include "libre2_imp/gen2/legacy.hpp"

#include <jni.h>
#include <algorithm>
#include <array>
#include <cerrno>
#include <cstring>
#include <fcntl.h>
#include <mutex>
#include <span>
#include <unistd.h>
#include <vector>

namespace ar = libre2_processing;

namespace {
using View = std::span<const std::uint8_t>;

std::vector<std::uint8_t> read_bytes(JNIEnv *env, jbyteArray a) {
    if (!a) return {};
    const jsize length = env->GetArrayLength(a);
    std::vector<std::uint8_t> out(static_cast<std::size_t>(std::max<jsize>(0, length)));
    if (length > 0) env->GetByteArrayRegion(a, 0, length, reinterpret_cast<jbyte *>(out.data()));
    return out;
}

template<std::size_t N>
bool read_array(JNIEnv *env, jbyteArray a, std::array<std::uint8_t, N> &out) {
    if (!a || env->GetArrayLength(a) != jsize(N)) return false;
    env->GetByteArrayRegion(a, 0, N, reinterpret_cast<jbyte *>(out.data()));
    return !env->ExceptionCheck();
}

jbyteArray to_java(JNIEnv *env, const std::uint8_t *data, std::size_t size) {
    auto out = env->NewByteArray(jsize(size));
    if (out && size) env->SetByteArrayRegion(out, 0, jsize(size), reinterpret_cast<const jbyte *>(data));
    return out;
}

template<std::size_t N>
jbyteArray to_java(JNIEnv *env, const std::array<std::uint8_t, N> &a) { return to_java(env, a.data(), N); }

bool compatible_state(View state, unsigned nominal_wear) {
    if (state.size() != ar::state_size || !ar::valid_state(state)) return false;
    const auto *config = state.data() + ar::state_header_size;
    return ar::read_state_u32(config) != 0 && ar::read_state_u16(config + 0x14) == nominal_wear;
}

std::uint32_t state_start(const ar::PersistentState &state) {
    return ar::read_state_u32(state.data() + ar::state_header_size);
}

/*
 * Result layout, little endian, read by Libre2Native.kt:
 *   int32 status (0 ok, 1 initial state only, <0 error)
 *   uint32 start (algorithm seconds)
 *   uint16 minute, uint16 glucose, uint16 quality, int16 rate_hundredths, uint16 rate_quality,
 *   uint16 trend, uint16 history_count, then history_count x (uint16 minute, uint16 quality, uint16 glucose)
 *   then the full state blob (ar::state_size bytes).
 */
void put16(std::vector<std::uint8_t> &out, std::uint32_t v) {
    out.push_back(std::uint8_t(v));
    out.push_back(std::uint8_t(v >> 8));
}

void put32(std::vector<std::uint8_t> &out, std::uint32_t v) {
    put16(out, v & 0xffff);
    put16(out, v >> 16);
}

jbyteArray result(JNIEnv *env, int status, std::uint32_t start, const ar::PersistentState &state, bool initial) {
    const auto r = ar::read_persisted_result(state);
    std::vector<std::uint8_t> out;
    const unsigned count = initial ? 0u : std::min<unsigned>(r.history_count, r.history.size());
    out.reserve(24 + count * 6 + state.size());
    put32(out, std::uint32_t(status));
    put32(out, start);
    put16(out, initial ? 0 : r.minute);
    put16(out, initial ? 0 : r.glucose);
    put16(out, initial ? 0x8000 : r.quality);
    put16(out, std::uint16_t(initial ? 0 : r.rate_hundredths));
    put16(out, initial ? 1 : r.rate_quality);
    put16(out, initial ? 0 : r.trend);
    put16(out, count);
    for (unsigned i = 0; i < count; ++i) {
        put16(out, r.history[i].minute);
        put16(out, r.history[i].quality);
        put16(out, r.history[i].glucose);
    }
    out.insert(out.end(), state.begin(), state.end());
    return to_java(env, out.data(), out.size());
}

bool secure_random(void *, uint8_t out[L2G2_RANDOM_BYTES]) {
    int fd;
    do {
        fd = open("/dev/urandom", O_RDONLY | O_CLOEXEC);
    } while (fd < 0 && errno == EINTR);
    if (fd < 0) return false;
    size_t offset = 0;
    while (offset < L2G2_RANDOM_BYTES) {
        const auto count = read(fd, out + offset, L2G2_RANDOM_BYTES - offset);
        if (count < 0 && errno == EINTR) continue;
        if (count <= 0) {
            close(fd);
            return false;
        }
        offset += size_t(count);
    }
    close(fd);
    return true;
}

std::mutex protocol_mutex;

libre2_gen2::LegacyProtocol &protocol() {
    static libre2_gen2::LegacyProtocol instance(secure_random);
    return instance;
}
} // namespace

#define FUNC(name) Java_app_aaps_cgm_libre2_nativelib_Libre2Native_##name

namespace {
/**
 * Runs [body] and gives [none] when it throws. A C++ exception must not leave a JNI call: that ends the app. For the
 * caller "no result" is a normal answer already, so a bad frame or scan is dropped instead.
 */
template <typename R, typename F>
R guarded(R none, F &&body) noexcept {
    try {
        return body();
    } catch (...) {
        return none;
    }
}
} // namespace

extern "C" {

JNIEXPORT jint JNICALL FUNC(securityGeneration)(JNIEnv *env, jobject, jbyteArray info) {
    ar::PatchInfo p{};
    if (!read_array(env, info, p)) return -1;
    return ar::libre_security_generation(p[2]);
}

/** Returns {family, activationCommand, warmupMinutes, wearMinutes} or null. */
JNIEXPORT jintArray JNICALL FUNC(patchMetadata)(JNIEnv *env, jobject, jbyteArray info) {
    ar::PatchInfo p{};
    if (!read_array(env, info, p)) return nullptr;
    const auto m = ar::patch_metadata(p);
    const jint values[4] = {jint(m.family), jint(m.activation_command), jint(m.warmup_minutes), jint(m.wear_minutes)};
    auto out = env->NewIntArray(4);
    if (out) env->SetIntArrayRegion(out, 0, 4, values);
    return out;
}

/** Decrypts a classic FRAM read when needed. Returns the plain 344 bytes or null if checksums fail. */
JNIEXPORT jbyteArray JNICALL FUNC(decryptFram)(JNIEnv *env, jobject, jbyteArray uid, jbyteArray info, jbyteArray fram) {
    ar::SensorUid u{};
    ar::PatchInfo p{};
    ar::Fram raw{};
    if (!read_array(env, uid, u) || !read_array(env, info, p) || !read_array(env, fram, raw)) return nullptr;
    ar::Fram plain = raw;
    if (ar::classic_payload_cipher(p[2])) plain = ar::crypt_nfc(u, p, raw);
    else if (ar::encrypted_scan_only(p[2])) plain = ar::crypt_nfc(u, p, raw, ar::NfcCipher::libre_us14day);
    const auto format = ar::libre_security_generation(p[2]) == 0 ? ar::NfcRecordFormat::libre1 : ar::NfcRecordFormat::libre2;
    const auto decoded = ar::decode_nfc_payload(plain, format);
    if (!decoded.checksums_valid || !decoded.pointers_valid) return nullptr;
    return to_java(env, plain);
}

/** Sensor state byte (fram[4]): 1 = not activated, 2 = warm up, 3 = ready, 4/5 = expired, 6 = failure. */
JNIEXPORT jboolean JNICALL FUNC(needsActivation)(JNIEnv *env, jobject, jbyteArray plainFram) {
    ar::Fram plain{};
    if (!read_array(env, plainFram, plain) || plain[4] != 1) return JNI_FALSE;
    const auto decoded = ar::decode_nfc_payload(plain);
    return decoded.checksums_valid && decoded.pointers_valid && decoded.fram_age == 0;
}

/** Sensor age in minutes from a plain FRAM. */
JNIEXPORT jint JNICALL FUNC(framAge)(JNIEnv *env, jobject, jbyteArray plainFram) {
    ar::Fram plain{};
    if (!read_array(env, plainFram, plain)) return -1;
    return ar::decode_nfc_payload(plain).fram_age;
}

/**
 * Process a plain FRAM. [state] may be null. [knownStart] is 0 when unknown.
 * Same logic as Juggluco's libre2_imp::scan.
 */
static jbyteArray process_scan(JNIEnv *env, jbyteArray info, jbyteArray plainFram, jbyteArray stateIn, jint now, jint knownStartIn) {
    ar::PatchInfo p{};
    ar::Fram plain{};
    if (!read_array(env, info, p) || !read_array(env, plainFram, plain)) return nullptr;
    const auto format = ar::libre_security_generation(p[2]) == 0 ? ar::NfcRecordFormat::libre1 : ar::NfcRecordFormat::libre2;
    const auto decoded = ar::decode_nfc_payload(plain, format);
    if (!decoded.checksums_valid || !decoded.pointers_valid || !decoded.readable()) return nullptr;
    const auto old = read_bytes(env, stateIn);
    const auto nowU = std::uint32_t(now);
    const auto knownStart = std::uint32_t(knownStartIn);
    const auto meta = ar::patch_metadata(p);
    ar::ActivationOptions options{};
    options.warmup_minutes = std::uint16_t(meta.warmup_minutes);
    options.wear_minutes = std::uint16_t(meta.wear_minutes);
    if (old.empty() && !knownStart) {
        const auto initial = ar::make_initial_state_eu(plain, options);
        if (!initial.accepted) return nullptr;
        return result(env, 1, ar::estimate_activation_start_eu(plain, nowU), initial.state, true);
    }
    ar::PersistentState active{};
    if (!compatible_state(old, options.wear_minutes)) {
        if (!knownStart || nowU < knownStart) return nullptr;
        const auto initial = ar::make_initial_state_eu(plain, options);
        if (!initial.accepted) return nullptr;
        const auto completed = ar::activation_complete_eu(initial.state, ar::activation_day_from_start(knownStart), knownStart);
        if (!completed.accepted) return nullptr;
        active = completed.state;
    } else {
        std::copy(old.begin(), old.end(), active.begin());
    }
    const auto processed = ar::process_active_nfc(plain, active, nowU, format);
    if (!processed.accepted) return nullptr;
    return result(env, 0, state_start(processed.state), processed.state, false);
}

/**
 * Process one 46 byte BLE packet. For a gen 2 sensor pass the frame already decrypted
 * by the gen 2 session and [plaintext] = true. Same logic as Juggluco's libre2_imp::stream.
 */
static jbyteArray process_stream(JNIEnv *env, jbyteArray uid, jbyteArray info, jbyteArray packet, jbyteArray stateIn, jint now,
                                 jboolean plaintext) {
    ar::SensorUid u{};
    ar::PatchInfo p{};
    std::array<std::uint8_t, 46> frame{};
    if (!read_array(env, uid, u) || !read_array(env, info, p) || !read_array(env, packet, frame)) return nullptr;
    if (ar::libre_security_generation(p[2]) == 0) return nullptr;
    const auto old = read_bytes(env, stateIn);
    if (!compatible_state(old, ar::patch_metadata(p).wear_minutes)) return nullptr;
    ar::PersistentState state{};
    std::copy(old.begin(), old.end(), state.begin());
    const bool classic = ar::classic_payload_cipher(p[2]) &&
                         (ar::libre_security_generation(p[2]) == 1 ||
                          ar::state_crc(std::span<const std::uint8_t>(frame).subspan(2, 42)) != ar::read_state_u16(frame.data() + 44));
    const auto processed = !plaintext && classic
                           ? ar::process_active_ble_eu(u, p, frame, state, std::uint32_t(now))
                           : ar::process_active_ble_plain(frame, state, std::uint32_t(now));
    if (!processed.accepted) return nullptr;
    return result(env, 0, state_start(processed.state), processed.state, false);
}

JNIEXPORT jbyteArray JNICALL FUNC(processScan)(JNIEnv *env, jobject, jbyteArray info, jbyteArray plainFram,
                                               jbyteArray stateIn, jint now, jint knownStartIn) {
    return guarded<jbyteArray>(nullptr, [&] { return process_scan(env, info, plainFram, stateIn, now, knownStartIn); });
}

JNIEXPORT jbyteArray JNICALL FUNC(processStream)(JNIEnv *env, jobject, jbyteArray uid, jbyteArray info, jbyteArray packet,
                                                 jbyteArray stateIn, jint now, jboolean plaintext) {
    return guarded<jbyteArray>(nullptr, [&] { return process_stream(env, uid, info, packet, stateIn, now, plaintext); });
}

JNIEXPORT jbyteArray JNICALL FUNC(activationPayload)(JNIEnv *env, jobject, jbyteArray uid, jbyteArray info) {
    ar::SensorUid u{};
    ar::PatchInfo p{};
    if (!read_array(env, uid, u) || !read_array(env, info, p)) return nullptr;
    if (ar::patch_metadata(p).activation_command == 0xa1) return to_java(env, ar::activation_payload_eu(u));
    return to_java(env, std::array<std::uint8_t, 4>{0xc2, 0xad, 0x75, 0x21});
}

JNIEXPORT jbyteArray JNICALL FUNC(enableStreamingPayload)(JNIEnv *env, jobject, jbyteArray uid, jbyteArray info, jint code) {
    ar::SensorUid u{};
    ar::PatchInfo p{};
    if (!read_array(env, uid, u) || !read_array(env, info, p) || !ar::classic_ble_patch(p)) return nullptr;
    return to_java(env, ar::enable_streaming_payload_eu(u, p, std::uint32_t(code)));
}

JNIEXPORT jbyteArray JNICALL FUNC(streamingUnlockPayload)(JNIEnv *env, jobject, jbyteArray uid, jbyteArray info, jint code, jint count) {
    ar::SensorUid u{};
    ar::PatchInfo p{};
    if (!read_array(env, uid, u) || !read_array(env, info, p) || !ar::classic_ble_patch(p)) return nullptr;
    return to_java(env, ar::streaming_unlock_payload_eu(u, p, std::uint32_t(code), std::uint32_t(count)));
}

/** Gen 2 session protocol, same operation codes as Juggluco's Gen2Protocol.java. */
JNIEXPORT jint JNICALL FUNC(protocolControl)(JNIEnv *env, jobject, jint operation, jint argument, jbyteArray first, jbyteArray second) {
    try {
        const auto a = read_bytes(env, first);
        const auto b = read_bytes(env, second);
        std::lock_guard lock(protocol_mutex);
        return protocol().control(static_cast<libre2_gen2::P1Operation>(operation), argument, View(a), View(b));
    } catch (...) {
        return L2G2_AUTHENTICATION_FAILED;
    }
}

JNIEXPORT jbyteArray JNICALL FUNC(protocolResult)(JNIEnv *env, jobject, jint operation, jint argument, jbyteArray first, jbyteArray second) {
    try {
        const auto a = read_bytes(env, first);
        const auto b = read_bytes(env, second);
        std::vector<std::uint8_t> out(std::max<std::size_t>({352, a.size(), b.size()}));
        std::size_t length;
        {
            std::lock_guard lock(protocol_mutex);
            length = protocol().write_result(static_cast<libre2_gen2::P2Operation>(operation), argument, View(a), View(b),
                                             std::span<std::uint8_t>(out));
        }
        if (!length) return nullptr;
        return to_java(env, out.data(), length);
    } catch (...) {
        return nullptr;
    }
}

} // extern "C"
