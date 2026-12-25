/*
 * Writes the golden files of the Libre 2 decoding: made-up inputs, and what the C++ code gives for them.
 * The Kotlin decoding must give the same. See ../README.md for how to run it.
 *
 * It includes the shipped sources themselves, with a stand-in for Java, so it cannot differ from what the app runs.
 * No input comes from a real sensor: the uids, the factory data and the glucose are all made up here.
 */
#include <jni.h>
#include <cerrno>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <fcntl.h>
#include <functional>
#include <map>
#include <mutex>
#include <string>
#include <unistd.h>
#include <vector>

namespace fake {
std::vector<std::uint8_t> random_bytes;
bool random_fails = false;
inline int open_random() { return random_fails ? -1 : 77; }
inline ssize_t read_random(void *out, size_t n) {
    if (random_bytes.size() < n) return 0;
    std::copy_n(random_bytes.begin(), n, static_cast<std::uint8_t *>(out));
    return ssize_t(n);
}
}
#define open(...) fake::open_random()
#define read(fd, out, n) fake::read_random(out, n)
#define close(fd) ((void) 0)
#include "libre2_jni.cpp"
#undef open
#undef read
#undef close
#include "libre2_imp/gen2/legacy.cpp"
#include "libre2_imp/gen2/protocol.c"

using Bytes = std::vector<std::uint8_t>;

// ---------------------------------------------------------------------------------------------- stand-in for Java

struct FakeArray {
    Bytes bytes;
    std::vector<jint> ints;
};
std::vector<FakeArray *> arrays;

FakeArray *as_fake(jarray a) { return reinterpret_cast<FakeArray *>(a); }

template<typename T>
T make_array(Bytes b) {
    arrays.push_back(new FakeArray{std::move(b), {}});
    return reinterpret_cast<T>(arrays.back());
}

JNINativeInterface functions{};
JNIEnv environment{};
JNIEnv *env = &environment;

void init_java() {
    functions.GetArrayLength = [](JNIEnv *, jarray a) { return jsize(as_fake(a)->bytes.size()); };
    functions.NewByteArray = [](JNIEnv *, jsize n) { return make_array<jbyteArray>(Bytes(size_t(n))); };
    functions.GetByteArrayRegion = [](JNIEnv *, jbyteArray a, jsize at, jsize n, jbyte *out) {
        std::memcpy(out, as_fake(a)->bytes.data() + at, size_t(n));
    };
    functions.SetByteArrayRegion = [](JNIEnv *, jbyteArray a, jsize at, jsize n, const jbyte *in) {
        std::memcpy(as_fake(a)->bytes.data() + at, in, size_t(n));
    };
    functions.NewIntArray = [](JNIEnv *, jsize) { return make_array<jintArray>({}); };
    functions.SetIntArrayRegion = [](JNIEnv *, jintArray a, jsize, jsize n, const jint *in) {
        as_fake(a)->ints.assign(in, in + n);
    };
    functions.ExceptionCheck = [](JNIEnv *) -> jboolean { return JNI_FALSE; };
    environment.functions = &functions;
}

void free_arrays() {
    for (auto *a: arrays) delete a;
    arrays.clear();
}

jbyteArray java(const Bytes &b) { return make_array<jbyteArray>(b); }

struct Maybe {
    bool present{};
    Bytes bytes;
};
Maybe cpp(jbyteArray a) { return a ? Maybe{true, as_fake(a)->bytes} : Maybe{}; }

// ------------------------------------------------------------------------------------------------------- output

FILE *out_file = nullptr;

void line(const char *format, ...) __attribute__((format(printf, 1, 2)));
void line(const char *format, ...) {
    va_list args;
    va_start(args, format);
    vfprintf(out_file, format, args);
    va_end(args);
    fputc('\n', out_file);
}

std::string hex(const std::uint8_t *p, size_t n) {
    static const char digits[] = "0123456789abcdef";
    std::string s;
    for (size_t i = 0; i < n; ++i) {
        s += digits[p[i] >> 4];
        s += digits[p[i] & 15];
    }
    return s;
}
template<typename C>
std::string hex(const C &c) { return hex(c.data(), c.size()); }
/** "-" is null and "." is an empty array. */
std::string text(const Maybe &m) { return !m.present ? "-" : m.bytes.empty() ? "." : hex(m.bytes); }
std::string text(const Bytes &b) { return b.empty() ? "." : hex(b); }

std::uint32_t fnv(const std::uint8_t *p, size_t n) {
    std::uint32_t h = 0x811c9dc5u;
    for (size_t i = 0; i < n; ++i) h = (h ^ p[i]) * 0x01000193u;
    return h;
}

// ------------------------------------------------------------------------------------------------ random numbers

/** Our own generator, so that a run always writes the same files. */
struct Rng {
    std::uint64_t s;
    std::uint32_t next() {
        s += 0x9e3779b97f4a7c15ull;
        std::uint64_t z = s;
        z = (z ^ (z >> 30)) * 0xbf58476d1ce4e5b9ull;
        z = (z ^ (z >> 27)) * 0x94d049bb133111ebull;
        return std::uint32_t((z ^ (z >> 31)) >> 16);
    }
    /** from..to, both included. */
    int in(int from, int to) { return from + int(next() % std::uint32_t(to - from + 1)); }
    bool chance(int percent) { return in(1, 100) <= percent; }
    float real(float from, float to) { return from + (to - from) * (float(next() >> 8) / 16777216.f); }
    Bytes bytes(int n) {
        Bytes b;
        for (int i = 0; i < n; ++i) b.push_back(std::uint8_t(next()));
        return b;
    }
};

// ----------------------------------------------------------------------------------------------- calls to the code

/** The state of the run, as the reader of the golden file also keeps it. */
Maybe state;
Bytes to_info(int type, Rng &r) {
    auto b = r.bytes(6);
    b[2] = std::uint8_t(type);
    return b;
}

/** Header, number of history points and their checksum, then the checksums of four parts of the state. */
std::string summary(const Maybe &m) {
    if (!m.present) return "-";
    const auto &b = m.bytes;
    const size_t count = b[20] | (b[21] << 8), at = 22 + 6 * count;
    const auto *s = b.data() + at;
    char tail[80];
    std::snprintf(tail, sizeof tail, " %08x %08x %08x %08x %08x", fnv(b.data() + 22, 6 * count), fnv(s, 12 + 0x194),
                  fnv(s + 12 + 0x194, 0x1e0), fnv(s + 12 + 0x374, 0x4e0 - 0x374), fnv(s + 12 + 0x4e0, ar::state_size - 12 - 0x4e0));
    return hex(b.data(), 22) + tail;
}
void keep_state(const Maybe &m) {
    if (!m.present) return;
    const size_t count = m.bytes[20] | (m.bytes[21] << 8);
    state = {true, Bytes(m.bytes.begin() + long(22 + 6 * count), m.bytes.end())};
}

bool scan(const Bytes &info, const Bytes &fram, std::uint32_t now, std::uint32_t start) {
    const auto r = cpp(FUNC(processScan)(env, nullptr, java(info), java(fram), state.present ? java(state.bytes) : nullptr, jint(now), jint(start)));
    line("scan %s %s %d %d = %s", text(info).c_str(), text(fram).c_str(), jint(now), jint(start), summary(r).c_str());
    keep_state(r);
    free_arrays();
    return r.present;
}
bool stream(const Bytes &uid, const Bytes &info, const Bytes &frame, std::uint32_t now, bool plain) {
    const auto r = cpp(FUNC(processStream)(env, nullptr, java(uid), java(info), java(frame), state.present ? java(state.bytes) : nullptr, jint(now), plain));
    line("stream %s %s %s %d %d = %s", text(uid).c_str(), text(info).c_str(), text(frame).c_str(), jint(now), plain, summary(r).c_str());
    keep_state(r);
    free_arrays();
    return r.present;
}
void no_state() {
    state = {};
    line("state -");
}
std::map<int, Maybe> saved;
void save(int slot) {
    saved[slot] = state;
    line("save %d", slot);
}
void load(int slot) {
    state = saved[slot];
    line("load %d", slot);
}
void resize_state(size_t n) {
    state.bytes.resize(n);
    line("resize %zu", n);
}
void poke(size_t at, const Bytes &b) {
    std::copy(b.begin(), b.end(), state.bytes.begin() + long(at));
    line("poke %zu %s", at, hex(b).c_str());
}
/** Changes the configuration and makes its checksum right again. */
void poke_config(size_t at, const Bytes &b) {
    poke(12 + at, b);
    const auto crc = ar::state_crc(View(state.bytes).subspan(12, 0x4de));
    poke(ar::state_checksum_offset, {std::uint8_t(crc), std::uint8_t(crc >> 8)});
}
Maybe decrypt(const Bytes &uid, const Bytes &info, const Bytes &fram) {
    const auto r = cpp(FUNC(decryptFram)(env, nullptr, java(uid), java(info), java(fram)));
    line("decryptFram %s %s %s = %s", text(uid).c_str(), text(info).c_str(), text(fram).c_str(), text(r).c_str());
    free_arrays();
    return r;
}
void needs_activation(const Bytes &fram) {
    line("needsActivation %s = %d", text(fram).c_str(), FUNC(needsActivation)(env, nullptr, java(fram)));
    free_arrays();
}
void info_calls(const Bytes &info) {
    line("generation %s = %d", text(info).c_str(), FUNC(securityGeneration)(env, nullptr, java(info)));
    const auto m = FUNC(patchMetadata)(env, nullptr, java(info));
    if (!m) line("metadata %s = -", text(info).c_str());
    else {
        const auto &v = as_fake(m)->ints;
        line("metadata %s = %d %d %d %d", text(info).c_str(), v[0], v[1], v[2], v[3]);
    }
    free_arrays();
}
void payload_calls(const Bytes &uid, const Bytes &info, std::uint32_t code, std::uint32_t count) {
    const auto u = text(uid), i = text(info);
    line("activation %s %s = %s", u.c_str(), i.c_str(), text(cpp(FUNC(activationPayload)(env, nullptr, java(uid), java(info)))).c_str());
    line("enable %s %s %d = %s", u.c_str(), i.c_str(), jint(code),
         text(cpp(FUNC(enableStreamingPayload)(env, nullptr, java(uid), java(info), jint(code)))).c_str());
    line("unlock %s %s %d %d = %s", u.c_str(), i.c_str(), jint(code), jint(count),
         text(cpp(FUNC(streamingUnlockPayload)(env, nullptr, java(uid), java(info), jint(code), jint(count)))).c_str());
    free_arrays();
}

// ------------------------------------------------------------------------------------------------ made-up sensor

struct Record {
    int adc, temperature, flags, high, delta;
};

void put_word(Bytes &b, size_t at, unsigned v) {
    b[at] = std::uint8_t(v);
    b[at + 1] = std::uint8_t(v >> 8);
}

struct Sensor {
    Rng rng;
    Bytes uid, info;
    int index = 512, code = 3, factory_day = 5000, average_delta = 13, peak_delta = 38;
    int upper = 13000, lower = 60, thermistor = 2000, type_byte = 0x31, clock_word = 15 * 1440;
    /** Glucose in mg/dL before the curves, and skin temperature, for a minute. */
    std::function<float(int)> glucose = [](int m) { return 130.f + 60.f * std::sin(float(m) / 47.f) + 15.f * std::sin(float(m) / 11.f); };
    std::function<float(int)> temperature = [](int m) { return 32.f + 3.f * std::sin(float(m) / 90.f); };
    /** Changes a record after it was made: errors and extreme values. */
    std::function<void(int, bool, Record &)> change = [](int, bool, Record &) {};
    std::uint32_t start = 530000000;

    Sensor(std::uint64_t seed, int type) : rng{seed}, uid(rng.bytes(8)), info(to_info(type, rng)) {
        uid[6] = 0x07;
        uid[7] = 0xe0;
        clock_word = ar::nominal_wear_minutes(std::uint8_t(type));
        type_byte = type;
    }

    std::uint32_t at(int minute, int second = 20) const { return start + std::uint32_t(minute * 60 + second); }

    Record record(int minute, bool history) const {
        Rng noise{std::uint64_t(minute) * 7919 + (history ? 13 : 0) + uid[0]};
        const auto f = ar::calculate_factory_coefficients(std::uint16_t(index), 0, std::uint8_t(code));
        const float t = temperature(minute);
        const double signal = (glucose(minute) - f.offset) * f.divisor / std::pow(1.045, 32.5 - double(t));
        Record r{};
        r.adc = int(signal * (upper - lower) / 65000.0) + lower + noise.in(-3, 3);
        r.delta = noise.in(-30, 30);
        // The resistance for this temperature: the sensor formula, solved in steps.
        double low = 5, high = 16;
        for (int i = 0; i < 40; ++i) {
            const double x = (low + high) / 2;
            const double c = 5.283566e-8 * x * x * x + 7.061775e-7 * x * x + 0.0001964561 * x + 0.0009180023;
            (1.0 / c - 273.15 > double(t) ? low : high) = x;
        }
        r.temperature = int((std::exp(low) + 1000.0) / 72500.0 * (thermistor + r.delta) + 0.5);
        change(minute, history, r);
        r.adc = std::clamp(r.adc, 0, 0x3fff);
        r.temperature = std::clamp(r.temperature, 0, 0xfff);
        return r;
    }

    static void seal_fram(Bytes &f) {
        put_word(f, 0, ar::state_crc(View(f).subspan(2, 22)));
        put_word(f, 24, ar::state_crc(View(f).subspan(26, 294)));
        put_word(f, 320, ar::state_crc(View(f).subspan(322, 22)));
    }

    /** Plain memory. [lag] is how many minutes the clock is ahead of the newest trend record. */
    Bytes fram(int age, int phase = 3, int lag = 0) {
        Rng fill{rng.s ^ std::uint64_t(age)};
        auto f = fill.bytes(344);
        put_word(f, 2, unsigned(index << 3 | code));
        f[4] = std::uint8_t(phase);
        const int shown = clock_word && age >= clock_word ? clock_word : age;
        const int newest = shown - lag, last = ar::completed_history_index(std::uint16_t(std::max(0, newest)));
        f[26] = std::uint8_t(newest & 15);
        f[27] = std::uint8_t(last % 32);
        auto pack = [&](size_t at, int minute, bool history) {
            const auto r = record(minute, history);
            const std::uint64_t bits = std::uint64_t(r.adc) | std::uint64_t(r.flags & 0x3ff) << 14 | std::uint64_t(r.high & 3) << 24 |
                                       std::uint64_t(r.temperature) << 26 | std::uint64_t(std::abs(r.delta) & 0x1ff) << 38 |
                                       std::uint64_t(r.delta < 0) << 47;
            for (int i = 0; i < 6; ++i) f[at + size_t(i)] = std::uint8_t(bits >> (8 * i));
        };
        for (int m = std::max(1, newest - 15); m <= newest; ++m) pack(size_t(28 + 6 * ((m - 1) & 15)), m, false);
        for (int h = std::max(1, last - 31); h <= last; ++h) pack(size_t(124 + 6 * ((h - 1) % 32)), 15 * h, true);
        put_word(f, 316, unsigned(age));
        f[0x142] = std::uint8_t(type_byte);
        put_word(f, 0x144, unsigned(factory_day));
        put_word(f, 0x146, unsigned(clock_word));
        f[0x14e] = std::uint8_t((f[0x14e] & 0xe0) | average_delta);
        f[0x14f] = std::uint8_t((f[0x14f] & 0xc0) | peak_delta);
        f[0x150] = std::uint8_t(std::abs(lower));
        f[0x151] = std::uint8_t(upper);
        f[0x152] = std::uint8_t((f[0x152] & 0xc0) | (upper >> 8 & 0x3f));
        f[0x154] = std::uint8_t((f[0x154] & ~2) | (lower < 0 ? 2 : 0));
        f[0x156] = std::uint8_t((f[0x156] & 15) | (thermistor << 4));
        f[0x157] = std::uint8_t(thermistor >> 4);
        seal_fram(f);
        return f;
    }

    /** The 44 plain bytes of a frame. */
    Bytes payload(int minute) const {
        Bytes p(44);
        static const int lags[]{0, 2, 4, 6, 7, 12, 15};
        const int last = ar::completed_history_index(std::uint16_t(minute));
        for (int i = 0; i < 10; ++i) {
            const bool history = i >= 7;
            const int m = history ? 15 * (last - (i - 7)) : minute - lags[i];
            std::uint32_t bits = 0;
            if (m > 0) {
                const auto r = record(m, history);
                // A frame has no error bits: a record with an error is sent as adc 0 with the error in its place.
                bits = r.flags ? std::uint32_t(r.flags & 0xfff) << 14
                               : std::uint32_t(r.adc) | std::uint32_t(r.temperature) << 14 | std::uint32_t(std::abs(r.delta) & 31) << 26 |
                                 std::uint32_t(r.delta < 0) << 31;
            }
            for (int j = 0; j < 4; ++j) p[size_t(4 * i + j)] = std::uint8_t(bits >> (8 * j));
        }
        put_word(p, 40, unsigned(minute));
        put_word(p, 42, ar::state_crc(View(p).first(42)));
        return p;
    }
    Bytes plain_frame(int minute) {
        Bytes f = rng.bytes(2);
        const auto p = payload(minute);
        f.insert(f.end(), p.begin(), p.end());
        return f;
    }
    Bytes encrypted_frame(int minute) {
        const auto p = payload(minute);
        ar::SensorUid u{};
        std::copy_n(uid.begin(), 8, u.begin());
        const auto e = ar::encrypt_ble_eu(u, std::span<const std::uint8_t, 44>(p.data(), 44), std::uint16_t(rng.next()));
        return {e.begin(), e.end()};
    }
    bool gen2() const { return ar::libre_security_generation(info[2]) == 2; }

    bool scan_at(int minute, bool with_start = true, int lag = 0, int phase = 3) {
        return scan(info, fram(minute, phase, lag), at(minute), with_start ? start : 0);
    }
    bool stream_at(int minute, int clock_shift = 0) {
        return stream(uid, info, gen2() ? plain_frame(minute) : encrypted_frame(minute), at(minute) + std::uint32_t(clock_shift), gen2());
    }
    void minutes(int from, int to, int step = 1) {
        for (int m = from; m <= to; m += step) stream_at(m);
    }
};

void section(const char *name) { line("# %s", name); }

// ------------------------------------------------------------------------------------------- the calls of the app

void small_calls() {
    Rng r{1};
    section("every sensor type");
    for (int type = 0; type < 256; ++type) info_calls(to_info(type, r));
    for (int n: {0, 5, 7}) info_calls(r.bytes(n));

    section("commands to the sensor");
    for (int type: {0x00, 0x04, 0x05, 0x10, 0x30, 0x31, 0x38, 0x39, 0x70, 0x73, 0x74, 0x78, 0x79, 0x9d, 0xe5})
        payload_calls(r.bytes(8), to_info(type, r), r.next(), std::uint32_t(r.in(1, 3000)));
    for (int i = 0; i < 40; ++i) payload_calls(r.bytes(8), to_info(0x30, r), r.next(), std::uint32_t(r.in(1, 3000)));
    for (std::uint32_t count: {0u, 0xffffu, 0x10000u, 0x12345u, 0xffffffffu})
        for (std::uint32_t code: {0u, 0xffffu, 0xffff0001u, 0xffffffffu, 530000000u}) payload_calls(r.bytes(8), to_info(0x31, r), code, count);
    payload_calls(r.bytes(7), to_info(0x30, r), 5, 1);
    payload_calls(r.bytes(8), r.bytes(5), 5, 1);

    section("sensor memory");
    for (int type: {0x00, 0x03, 0x04, 0x0f, 0x10, 0x30, 0x38, 0x39, 0x70, 0x78, 0x79}) {
        Sensor s(std::uint64_t(100 + type), type);
        const auto plain = s.fram(3000 + type);
        ar::SensorUid u{};
        ar::PatchInfo p{};
        ar::Fram f{};
        std::copy_n(s.uid.begin(), 8, u.begin());
        std::copy_n(s.info.begin(), 6, p.begin());
        std::copy_n(plain.begin(), 344, f.begin());
        const auto wire = ar::classic_payload_cipher(std::uint8_t(type)) ? ar::crypt_nfc(u, p, f)
                          : ar::encrypted_scan_only(std::uint8_t(type))  ? ar::crypt_nfc(u, p, f, ar::NfcCipher::libre_us14day)
                                                                         : f;
        decrypt(s.uid, s.info, Bytes(wire.begin(), wire.end()));
        for (int at: {0, 30, 330}) {
            auto bad = Bytes(wire.begin(), wire.end());
            bad[size_t(at)] ^= 0x10;
            decrypt(s.uid, s.info, bad);
        }
    }
    Sensor s(2, 0x39);
    for (auto [trend, history]: {std::pair{16, 0}, {0, 32}, {255, 255}, {9, 3}}) {
        auto f = s.fram(3000);
        f[26] = std::uint8_t(trend);
        f[27] = std::uint8_t(history);
        Sensor::seal_fram(f);
        decrypt(s.uid, s.info, f);
        no_state();
        scan(s.info, f, s.at(3000), s.start);
    }
    for (int age: {3008, 3009, 3013, 3014}) for (auto [trend, history]: {std::pair{16, 0}, {0, 32}, {15, 31}, {0, 31}}) {
        auto f = s.fram(age);
        f[26] = std::uint8_t(trend);
        f[27] = std::uint8_t(history);
        Sensor::seal_fram(f);
        decrypt(s.uid, s.info, f);
    }
    decrypt(s.uid, s.info, r.bytes(343));
    decrypt(r.bytes(9), s.info, s.fram(100));
    decrypt(s.uid, r.bytes(4), s.fram(100));

    section("is the sensor new");
    for (int age: {0, 1, 60}) for (int phase: {0, 1, 2, 3}) needs_activation(s.fram(age, phase));
    auto bad = s.fram(0, 1);
    bad[200] ^= 1;
    needs_activation(bad);
    bad = s.fram(0, 1);
    bad[26] = 40;
    Sensor::seal_fram(bad);
    needs_activation(bad);
    needs_activation(r.bytes(12));
}

/** One sensor from its first scan until after its end. */
void whole_life(std::uint64_t seed, int type) {
    Sensor s(seed, type);
    char name[60];
    std::snprintf(name, sizeof name, "whole life of a sensor of type %02x", type);
    section(name);
    s.index = s.rng.in(150, 900);
    s.code = s.rng.in(0, 7);
    s.lower = s.rng.in(-50, 120);
    s.upper = s.rng.in(9000, 16000);
    s.factory_day = 6134 - 300;
    const bool has_stream = ar::libre_security_generation(std::uint8_t(type)) != 0;
    const int wear = ar::nominal_wear_minutes(std::uint8_t(type));
    no_state();
    s.scan_at(4, false);
    no_state();
    s.scan_at(4);
    if (!has_stream) {
        s.stream_at(5);
        for (int m: {10, 16, 17, 30, 47, 48, 61, 62, 63, 77, 100, 230, 480, 481, 482, 483, 497, 700, 2000, 5761, 9000, 11530, 15000, wear - 5, wear, wear + 400})
            s.scan_at(m);
        return;
    }
    s.minutes(5, 80);
    s.scan_at(81);
    s.minutes(82, 98);
    s.minutes(112, 130);
    s.minutes(146, 170);
    s.scan_at(200, true, 1);
    s.minutes(201, 220);
    s.minutes(290, 700, 7);
    s.minutes(701, 733);
    s.scan_at(1400, true, 2);
    s.minutes(1401, 1420);
    s.minutes(1500, wear - 60, 397);
    s.scan_at(wear - 40);
    s.minutes(wear - 30, wear + 4);
    s.scan_at(wear + 10);
    s.minutes(wear + 100, wear + 800, 53);
    for (int late: {719, 720, 721, 900, 1439, 1440, 1441, 3000}) s.scan_at(wear + late, true, 0, 5 - (late < 2000));
}

/** Clock, order and state problems. */
void odd_cases() {
    Sensor s(31, 0x31);
    section("time and order");
    no_state();
    s.scan_at(500);
    save(1);
    s.stream_at(505);
    s.stream_at(505);
    s.stream_at(504);
    s.stream_at(506, 3600);
    s.stream_at(507, -3600);
    s.stream_at(508, -508 * 60 - 21);
    s.stream_at(509, 40 * 86400);
    s.scan_at(503);
    s.scan_at(520, true, 5);
    s.scan_at(521, true, 6);
    s.scan_at(530, true, -1);
    s.scan_at(530, true, 0, 1);
    s.scan_at(530, true, 0, 2);
    s.scan_at(530, true, 0, 4);
    s.scan_at(530, true, 0, 5);
    s.stream_at(65535);
    s.stream_at(0);

    section("the phase of the sensor, without a state");
    for (int phase = 0; phase < 8; ++phase) for (bool with_start: {false, true}) {
        no_state();
        s.scan_at(600, with_start, 0, phase);
    }

    section("scans after the end");
    for (int type: {0x31, 0x30}) for (int late: {0, 1, 13, 14, 15, 16, 30, 700, 719, 720, 721, 1425, 1439, 1440, 1441, 1499, 1500}) {
        Sensor e(std::uint64_t(600 + type), type);
        const int wear = e.clock_word;
        no_state();
        e.scan_at(wear - 100);
        e.stream_at(wear - 30);
        e.scan_at(wear + late, true, 0, 4);
    }

    section("frames after the end");
    for (int late: {1, 14, 15, 16, 29, 30, 31, 200, 719, 720, 721}) {
        Sensor e(699, 0x34);
        no_state();
        e.scan_at(e.clock_word - 100);
        e.stream_at(e.clock_word + late);
        e.stream_at(e.clock_word + late + 1);
    }

    section("the clock of the phone is not the clock of the sensor");
    for (int shift: {-20, -16, -14, -7, -1, 1, 7, 13, 14, 15, 16, 20, 47, 200}) {
        Sensor c(std::uint64_t(700 + shift), 0x31);
        no_state();
        c.scan_at(33);
        for (int m: {44, 45, 46, 47, 59, 60, 61, 62, 76, 77, 78, 92, 107, 300}) c.stream_at(m, shift * 60);
        scan(c.info, c.fram(330), c.at(330 + shift), c.start);
    }

    section("no state");
    no_state();
    s.stream_at(600);
    scan(s.info, s.fram(600), s.start - 1, s.start);
    scan(s.info, s.fram(600), s.start, s.start);
    scan(s.info, s.fram(600), 600 * 60, 1);
    no_state();
    scan(s.info, s.fram(600), 94694400u + 600 * 60, 94694400u);
    no_state();
    scan(s.info, s.fram(600), 94694400u + 86400u + 600 * 60, 94694400u + 86400u);
    for (int wear: {0, 1, 10 * 1440, 14 * 1440, 15 * 1440, 21 * 1440, 30 * 1440, 13000}) {
        // The start is worked out from the sensor clock, which depends on the type in the memory and the clock word.
        for (int type: {0x00, 0x31, 0x32, 0x33, 0x34}) {
            Sensor c(std::uint64_t(wear + type), 0x31);
            c.clock_word = wear;
            c.type_byte = type;
            no_state();
            c.scan_at(c.rng.in(1, 9000), false);
        }
    }

    section("the first minutes, and a sensor without a clock word");
    for (int minute: {0, 1, 2, 16, 17}) {
        no_state();
        s.scan_at(minute, true, 0, 2);
        s.scan_at(minute, true, 0, 2);
    }
    Sensor unclocked(77, 0x31);
    unclocked.clock_word = 0;
    no_state();
    unclocked.scan_at(300);
    unclocked.stream_at(301);
    unclocked.scan_at(330);

    section("an old state that reports the history without delay");
    for (int minute: {510, 511, 512, 513}) {
        load(1);
        poke_config(0x193, {0});
        s.scan_at(minute);
    }

    section("wrong inputs");
    load(1);
    stream(s.rng.bytes(7), s.info, s.encrypted_frame(510), s.at(510), false);
    stream(s.uid, s.rng.bytes(5), s.encrypted_frame(510), s.at(510), false);
    stream(s.uid, s.info, s.rng.bytes(45), s.at(510), false);
    stream(s.uid, s.info, s.rng.bytes(46), s.at(510), false);
    stream(s.uid, s.info, s.plain_frame(510), s.at(510), false);
    stream(s.uid, s.info, s.encrypted_frame(510), s.at(510), true);
    stream(s.uid, s.info, s.plain_frame(510), s.at(510), true);
    auto broken = s.plain_frame(511);
    broken[20] ^= 4;
    stream(s.uid, s.info, broken, s.at(511), true);
    scan(s.rng.bytes(5), s.fram(512), s.at(512), s.start);
    scan(s.info, s.rng.bytes(100), s.at(512), s.start);
    scan(s.info, s.rng.bytes(344), s.at(512), s.start);

    section("a state that does not fit");
    for (int step = 0; step < 6; ++step) {
        load(1);
        if (step == 0) resize_state(13663);
        if (step == 1) poke(3, {0x15});
        if (step == 2) poke(500, {std::uint8_t(state.bytes[500] ^ 1)});
        if (step == 3) poke_config(0, {0, 0, 0, 0});
        if (step == 4) poke_config(0x14, {0x80, 0x43});
        if (step == 5) resize_state(0);
        save(2);
        s.stream_at(530);
        s.scan_at(530, false);
        load(2);
        s.scan_at(530);
    }

    section("options in the state");
    for (int step = 0; step < 14; ++step) {
        load(1);
        if (step < 8) poke_config(0x193, {std::uint8_t(step)});
        if (step == 8) poke_config(0x30, {0});
        if (step == 9) poke_config(0x30, {4});
        if (step == 10) poke_config(0x30, {8});
        if (step == 11) poke_config(0x12, {0xe8, 0x03});
        if (step == 12) poke_config(0x16, {0x80, 0, 0x90, 0});
        if (step == 13) poke_config(0x1c, {0x90, 0, 0x7c, 0});
        s.minutes(501, 520, step < 8 ? 2 : 4);
        s.scan_at(530);
        s.minutes(531, 540, 3);
    }

    section("options late in the life");
    for (int bits = 0; bits < 16; bits += 2) for (int minute: {3000, 13000}) {
        Sensor o(810, 0x31);
        no_state();
        o.scan_at(minute);
        poke_config(0x30, {std::uint8_t(bits)});
        o.stream_at(minute + 1);
        o.scan_at(minute + 16);
    }

    section("a frame that may be plain or encrypted");
    for (int type: {0x39, 0x3a, 0x74, 0x76, 0x78, 0x79}) {
        Sensor g(std::uint64_t(400 + type), type);
        no_state();
        g.scan_at(700);
        stream(g.uid, g.info, g.plain_frame(701), g.at(701), false);
        stream(g.uid, g.info, g.encrypted_frame(702), g.at(702), false);
        stream(g.uid, g.info, g.rng.bytes(46), g.at(703), false);
        stream(g.uid, g.info, g.plain_frame(704), g.at(704), true);
    }
}

/** Runs where one thing about the readings is special. */
void special_readings() {
    using Set = std::function<void(Sensor &)>;
    const std::vector<std::pair<const char *, Set>> cases{
            {"very low", [](Sensor &s) { s.glucose = [](int m) { return 30.f - float(m % 60) * 0.7f; }; }},
            {"around zero", [](Sensor &s) { s.glucose = [](int m) { return 3.f * std::sin(float(m) / 9.f); }; }},
            {"below the baseline", [](Sensor &s) { s.lower = 200; s.glucose = [](int m) { return m % 40 < 20 ? -60.f : 60.f; }; }},
            {"very high", [](Sensor &s) { s.glucose = [](int m) { return 440.f + float(m % 100); }; }},
            {"around the low and high limits", [](Sensor &s) { s.glucose = [](int m) { return m / 40 % 2 ? 72.f + 6.f * std::sin(float(m) / 5.f) : 240.f + 8.f * std::sin(float(m) / 5.f); }; }},
            {"rises fast", [](Sensor &s) { s.glucose = [](int m) { return 60.f + float(m % 90) * 4.f; }; }},
            {"falls fast", [](Sensor &s) { s.glucose = [](int m) { return 400.f - float(m % 90) * 4.f; }; }},
            {"rises slowly", [](Sensor &s) { s.glucose = [](int m) { return 60.f + float(m % 200) * 1.5f; }; }},
            {"falls slowly", [](Sensor &s) { s.glucose = [](int m) { return 380.f - float(m % 200) * 1.5f; }; }},
            {"jumps", [](Sensor &s) { s.glucose = [](int m) { return m / 23 % 2 ? 90.f : 330.f; }; }},
            {"history jumps", [](Sensor &s) { s.glucose = [](int m) { return m / 15 % 2 ? 60.f : 480.f; }; }},
            {"small steps, tight noise limits", [](Sensor &s) { s.average_delta = 1; s.peak_delta = 2; s.glucose = [](int m) { return 120.f + float(m % 3) * 3.f; }; }},
            {"skin too cold and too warm", [](Sensor &s) { s.temperature = [](int m) { return 30.f + 14.f * std::sin(float(m) / 40.f); }; }},
            {"skin far too cold and too warm", [](Sensor &s) { s.temperature = [](int m) { return 25.f + 35.f * std::sin(float(m) / 40.f); }; }},
            {"no temperature", [](Sensor &s) { s.change = [](int m, bool, Record &r) { if (m % 30 > 20) r.temperature = 0; }; }},
            {"little temperature", [](Sensor &s) { s.change = [](int m, bool, Record &r) { if (m % 30 > 20) r.temperature = 20; }; }},
            {"thermistor zero", [](Sensor &s) { s.thermistor = 0; s.change = [](int m, bool, Record &r) { r.temperature = 800; r.delta = m % 5 ? r.delta : 0; }; }},
            {"thermistor at its limit", [](Sensor &s) { s.thermistor = 4095; }},
            {"adc zero", [](Sensor &s) { s.change = [](int m, bool, Record &r) { if (m % 25 > 21) r.adc = 0; }; }},
            {"adc at its limit", [](Sensor &s) { s.change = [](int m, bool, Record &r) { if (m % 25 > 10) r.adc = 0x3fff; }; }},
            {"error bits one at a time", [](Sensor &s) { s.change = [](int m, bool, Record &r) { if (m % 20 == 0) r.flags = 1 << (m / 20 % 10); }; }},
            {"error bits in the history", [](Sensor &s) { s.change = [](int m, bool h, Record &r) { if (h && m / 15 % 4 == 0) r.flags = 1 << (m / 60 % 10); }; }},
            {"high bits of a record", [](Sensor &s) { s.change = [](int m, bool, Record &r) { if (m % 20 == 0) { r.high = 1 + m / 20 % 3; r.flags = m & 0x3ff; } }; }},
            {"every second record is bad", [](Sensor &s) { s.change = [](int m, bool, Record &r) { if (m % 2) r.flags = 0x20; }; }},
            {"nearly all history is bad", [](Sensor &s) { s.change = [](int m, bool h, Record &r) { if (h && m / 15 % 7) r.flags = 0x20; }; }},
            {"factory values equal", [](Sensor &s) { s.lower = 100; s.upper = 100; }},
            {"factory values one apart", [](Sensor &s) { s.lower = 100; s.upper = 101; s.change = [](int m, bool, Record &r) { r.adc = 100 + m % 3000; }; }},
            {"factory values the wrong way", [](Sensor &s) { s.lower = 250; s.upper = 20; s.change = [](int m, bool, Record &r) { r.adc = 200 + m % 300; }; }},
            {"factory index zero", [](Sensor &s) { s.index = 0; }},
            {"factory index at its limit", [](Sensor &s) { s.index = 1023; s.code = 7; s.factory_day = 100; }},
            {"made after its start", [](Sensor &s) { s.factory_day = 6134 + 400; }},
            {"an old sensor", [](Sensor &s) { s.factory_day = 6134 - 460; s.code = 5; }},
            {"factory day above the signed limit", [](Sensor &s) { s.factory_day = 40000; }},
    };
    std::uint64_t seed = 5000;
    for (const auto &[name, set]: cases) {
        section(name);
        ++seed;
        Sensor s(seed, seed % 3 == 0 ? 0x39 : seed % 3 == 1 ? 0x31 : 0x30);
        set(s);
        no_state();
        s.scan_at(40);
        s.minutes(58, 100, 2);
        s.minutes(101, 118);
        s.scan_at(400);
        s.minutes(401, 432);
        s.scan_at(3000);
        s.minutes(3001, 3018);
        s.scan_at(12000, true, 1);
        s.minutes(12001, 12012);
        // The same memory on a Libre 1: other places of the error bits.
        Sensor one(seed, 0x9d);
        set(one);
        no_state();
        one.scan_at(700);
        one.scan_at(760);
    }
}

/** Everything at random: the parts that the cases above do not think of. */
void random_runs() {
    for (int run = 0; run < 40; ++run) {
        Rng r{std::uint64_t(9000 + run)};
        static const int types[]{0x30, 0x31, 0x32, 0x34, 0x39, 0x3a, 0x3b, 0x71, 0x74, 0x7a, 0x9d};
        Sensor s(r.next(), types[r.in(0, 10)]);
        section("random run");
        s.index = r.in(1, 1023);
        s.code = r.in(0, 7);
        s.factory_day = r.in(5400, 6200);
        s.average_delta = r.in(0, 31);
        s.peak_delta = r.in(0, 63);
        s.lower = r.in(-255, 255);
        s.upper = r.in(5000, 16383);
        s.thermistor = r.in(700, 2200);
        const float middle = r.real(50, 350), swing = r.real(5, 200), period = r.real(8, 160);
        s.glucose = [=](int m) { return middle + swing * std::sin(float(m) / period); };
        const float warm = r.real(22, 38), change = r.real(0, 6);
        s.temperature = [=](int m) { return warm + change * std::sin(float(m) / 70.f); };
        const int errors = r.in(0, 12), spikes = r.in(0, 8);
        s.change = [=](int m, bool h, Record &x) {
            Rng e{std::uint64_t(m) * 31 + std::uint64_t(run) * 1000003 + h};
            if (e.chance(errors)) x.flags = 1 << e.in(0, 9);
            if (e.chance(spikes)) x.adc += e.in(-900, 900);
            if (e.chance(spikes / 2)) x.temperature += e.in(-500, 500);
            if (e.chance(errors / 4)) x.high = e.in(1, 3);
        };
        int minute = r.in(3, 900);
        no_state();
        s.scan_at(minute);
        for (int i = 0; i < 70; ++i) {
            minute += r.chance(75) ? 1 : r.chance(80) ? r.in(2, 40) : r.in(41, 2500);
            if (r.chance(6) || !ar::libre_security_generation(s.info[2])) s.scan_at(minute, true, r.in(0, 3));
            else s.stream_at(minute, r.in(-90, 90));
        }
    }
}

// ------------------------------------------------------------------------------------------------------ Libre 2 Gen 2

/** Sessions have a name in the file, as the number itself is not part of the contract. */
struct Gen2 {
    Rng rng{77};
    std::map<std::string, int> handles;

    int handle(const std::string &name) { return handles.count(name) ? handles[name] : 987654; }
    int open_as(const std::string &name, int root, const Bytes &uid) {
        const int h = FUNC(protocolControl)(env, nullptr, 0x7120, root, java(uid), nullptr);
        if (h > 0) handles[name] = h;
        line("open %s %d %s = %s", name.c_str(), root, text(uid).c_str(), h > 0 ? "ok" : std::to_string(h).c_str());
        free_arrays();
        return h;
    }
    int control(int op, const std::string &name, const Bytes &a, const Bytes &b) {
        const int r = FUNC(protocolControl)(env, nullptr, op, handle(name), java(a), java(b));
        line("control %d %s %s %s = %d", op, name.c_str(), text(a).c_str(), text(b).c_str(), r);
        free_arrays();
        return r;
    }
    Maybe result(int op, const std::string &name, const Bytes &a, const Bytes &b, const char *random = "-") {
        const auto r = cpp(FUNC(protocolResult)(env, nullptr, op, handle(name), java(a), java(b)));
        line("result %d %s %s %s %s = %s", op, name.c_str(), text(a).c_str(), text(b).c_str(), random, text(r).c_str());
        free_arrays();
        return r;
    }
    void close_as(const std::string &name) {
        control(0x9218, name, {}, {});
        handles.erase(name);
    }
    Bytes uid() {
        auto u = rng.bytes(8);
        u[6] = 0x07;
        u[7] = 0xe0;
        return u;
    }
    static void seal(Bytes &b) {
        const auto crc = l2g2_crc16(b.data(), b.size());
        b.push_back(std::uint8_t(crc));
        b.push_back(std::uint8_t(crc >> 8));
    }

    /** The sensor's side of a login. */
    struct Login {
        L2Gen2Challenge exchange{};
        std::array<std::uint8_t, 16> key{};
        Bytes challenge, provisioning;
    };
    Login login(int root, const Bytes &uid, bool ble) {
        Login l;
        l2g2_derive_sensor_key(root, uid.data(), uid.size(), l.key.data());
        l.provisioning = rng.bytes(10);
        l.challenge = rng.bytes(ble ? 14 : 23);
        if (!ble) seal(l.challenge);
        return l;
    }
    Maybe request(const std::string &name, Login &l, bool ble, std::uint8_t command) {
        fake::random_bytes = rng.bytes(7);
        const auto random = hex(fake::random_bytes);
        Bytes second = ble ? l.provisioning : Bytes{};
        second.insert(second.end(), l.challenge.begin(), l.challenge.end());
        std::uint8_t unused[19];
        if (ble) l2g2_build_ble_auth_request(&l.exchange, l.key.data(), command, l.provisioning.data(), l.challenge.data(), fake::random_bytes.data(), unused);
        else l2g2_build_nfc_auth_request(&l.exchange, l.key.data(), command, l.challenge.data(), fake::random_bytes.data(), unused);
        return result(ble ? 0x1969 : 0x1928, name, {std::uint8_t(ble), command}, second, random.c_str());
    }
    /** An answer of the sensor: [plain] encrypted with the next counter, with its checksum. */
    Bytes answer(const Login &l, bool ble, const Bytes &plain) {
        std::uint8_t nonce[8];
        make_auth_nonce(&l.exchange, ble, 1, nonce);
        Bytes wire(plain.size());
        crypt_ctr(l.key.data(), nonce, plain.data(), wire.data(), plain.size());
        seal(wire);
        if (!ble) {
            auto head = rng.bytes(8);
            wire.insert(wire.begin(), head.begin(), head.end());
        }
        return wire;
    }
    std::array<std::uint8_t, 16> accept(const std::string &name, const Login &l, int root, bool ble) {
        Bytes plain(l.exchange.host_random, l.exchange.host_random + 7);
        const auto context = rng.bytes(16);
        plain.insert(plain.end(), context.begin(), context.end());
        control(0x7319, name, {std::uint8_t(ble)}, answer(l, ble, plain));
        std::array<std::uint8_t, 16> key{};
        derive_key(session_roots[root - 1], session_label, context.data(), 16, key.data());
        return key;
    }
    Bytes reply(const Login &l, bool ble, int size) {
        Bytes plain(l.exchange.sensor_random, l.exchange.sensor_random + 7);
        const auto body = rng.bytes(size);
        plain.insert(plain.end(), body.begin(), body.end());
        plain.insert(plain.end(), l.exchange.host_random, l.exchange.host_random + 7);
        return answer(l, ble, plain);
    }

    void full_session(int root, bool ble) {
        const auto u = uid();
        const std::string name = "s";
        open_as(name, root, u);
        const int used = root < 0 ? 1 : root;
        auto l = login(used, u, ble);
        request(name, l, ble, 0x1f);
        for (int size: {0, 1, 7, 12, 40, 200, 255})
            result(0x5731, name, {std::uint8_t(ble), std::uint8_t(size)}, reply(l, ble, size));
        accept(name, l, used, ble);
        for (int n: {0, 8, 9, 13, 255}) result(0x1801, name, {std::uint8_t(n)}, {});
        result(0x1801, name, {}, {});
        for (auto [first, count]: {std::pair{0, 1}, {0, 3}, {3, 40}, {250, 10}, {0, 0}, {5, 44}})
            result(0x1978, name, {std::uint8_t(first), std::uint8_t(count)}, rng.bytes(8 * count));
        result(0x1978, name, {0, 3}, rng.bytes(23));
        result(0x1978, name, {0}, rng.bytes(24));
        result(0x3101, name, {2, 3}, rng.bytes(32));
        result(0x3101, name, {2, 3}, rng.bytes(31));
        for (int n: {0, 45, 46, 47, 60, 2100}) result(0x0305, name, rng.bytes(n), {});
        close_as(name);
    }

    void run() {
        section("gen 2: sessions");
        for (int op: {0, 1, 2, 0x1234}) control(op, "none", {}, {});
        for (int root: {1, 2, -1}) for (bool ble: {false, true}) full_session(root, ble);

        section("gen 2: open that is refused");
        open_as("x", 0, uid());
        open_as("x", 3, uid());
        open_as("x", 1, {});
        open_as("x", 1, {1});
        open_as("x", 1, {1, 2});
        close_as("x");
        for (int n: {3, 4, 5, 9, 10, 12, 30}) {
            const auto u = rng.bytes(n);
            open_as("x", 2, u);
            auto l = login(2, u, true);
            request("x", l, true, 1);
            close_as("x");
        }

        section("gen 2: login that is refused");
        for (bool ble: {false, true}) {
            const auto u = uid();
            open_as("s", 1, u);
            auto l = login(1, u, ble);
            result(0x0305, "s", rng.bytes(46), {});
            result(0x1978, "s", {0, 1}, rng.bytes(8));
            result(0x1801, "s", {9}, {});
            request("s", l, ble, 0x20);
            auto wire = reply(l, ble, 9);
            wire[12] ^= 1;
            result(0x5731, "s", {std::uint8_t(ble), 9}, wire);
            result(0x5731, "s", {std::uint8_t(ble), 8}, reply(l, ble, 9));
            result(0x5731, "s", {std::uint8_t(ble)}, reply(l, ble, 9));
            // The first and the last bytes are the two echoes: each must be checked.
            for (int part: {0, 1}) {
                Bytes plain(l.exchange.sensor_random, l.exchange.sensor_random + 7);
                const auto body = rng.bytes(4);
                plain.insert(plain.end(), body.begin(), body.end());
                plain.insert(plain.end(), l.exchange.host_random, l.exchange.host_random + 7);
                plain[part ? 14 : 3] ^= 0x40;
                result(0x5731, "s", {std::uint8_t(ble), 4}, answer(l, ble, plain));
            }
            Bytes plain = rng.bytes(23);
            control(0x7319, "s", {std::uint8_t(ble)}, answer(l, ble, plain));
            control(0x7319, "s", {std::uint8_t(ble)}, rng.bytes(ble ? 25 : 33));
            control(0x7319, "s", {std::uint8_t(ble)}, rng.bytes(24));
            control(0x7319, "s", {}, rng.bytes(25));
            control(0x7319, "gone", {std::uint8_t(ble)}, answer(l, ble, plain));
            control(0x7319, "gone", {std::uint8_t(ble)}, rng.bytes(ble ? 25 : 33));
            auto bad = l;
            bad.challenge[4] ^= 1;
            request("s", bad, ble, 0x21);
            bad.challenge.pop_back();
            result(ble ? 0x1969 : 0x1928, "s", {std::uint8_t(ble), 1}, bad.challenge);
            result(ble ? 0x1969 : 0x1928, "s", {std::uint8_t(ble)}, l.challenge);
            // No random numbers on the phone.
            fake::random_fails = true;
            Bytes second = ble ? l.provisioning : Bytes{};
            second.insert(second.end(), l.challenge.begin(), l.challenge.end());
            result(ble ? 0x1969 : 0x1928, "s", {std::uint8_t(ble), 1}, second, "none");
            fake::random_fails = false;
            // After all that a right login still works.
            request("s", l, ble, 0x22);
            accept("s", l, 1, ble);
            result(0x0305, "s", rng.bytes(46), {});
            result(4, "s", rng.bytes(46), {});
            close_as("s");
            result(0x0305, "s", rng.bytes(46), {});
        }

        section("gen 2: the counter of a login wraps");
        for (std::uint8_t top: {0xff, 0x7f}) {
            const auto u = uid();
            open_as("s", 2, u);
            auto l = login(2, u, true);
            for (int i = 0; i < 4; ++i) l.challenge[size_t(7 + i)] = i == 3 ? top : 0xff;
            request("s", l, true, 0x1f);
            accept("s", l, 2, true);
            result(0x0305, "s", rng.bytes(46), {});
            close_as("s");
        }

        section("gen 2: many sessions, the key table");
        std::vector<Bytes> uids;
        for (int i = 0; i < 14; ++i) uids.push_back(uid());
        auto name = [](int i) { return "k" + std::to_string(i); };
        auto check = [&](int i, int root = 1) {
            auto l = login(root, uids[size_t(i)], true);
            request(name(i), l, true, 0x1f);
            accept(name(i), l, root, true);
            result(0x0305, name(i), rng.bytes(46), {});
        };
        for (int i = 0; i < 12; ++i) open_as(name(i), 1, uids[size_t(i)]);
        for (int i = 0; i < 12; ++i) check(i);
        for (int i = 0; i < 6; ++i) close_as(name(i));
        for (int i = 6; i < 9; ++i) check(i);
        for (int i = 6; i < 9; ++i) check(i);
        for (int i = 9; i < 14; ++i) open_as(name(i), 1, uids[size_t(i)]);
        for (int i = 6; i < 14; ++i) check(i);
        // A key that is still kept is used again, also when the root is another one.
        close_as(name(7));
        open_as(name(7), 2, uids[7]);
        check(7);
        check(7, 2);
        // The same sensor twice at once.
        open_as("twice", 1, uids[8]);
        close_as(name(8));
        control(1, "none", {}, {});
        for (int i = 6; i < 14; ++i) close_as(name(i));
        close_as("twice");
        close_as("twice");
        for (int i = 0; i < 14; ++i) {
            open_as(name(i), 1, uids[size_t(i)]);
            check(i);
            close_as(name(i));
        }
    }
};

// ----------------------------------------------------------------------------------------------- the single steps

std::string f(float v) {
    char b[12];
    std::snprintf(b, sizeof b, "%08x", std::bit_cast<std::uint32_t>(v));
    return b;
}
template<typename C>
std::string floats(const C &c, size_t n) {
    std::string s;
    for (size_t i = 0; i < n; ++i) s += (i ? "," : "") + f(c[i]);
    return s;
}
template<typename C>
std::string ints(const C &c, size_t n) {
    std::string s;
    for (size_t i = 0; i < n; ++i) s += (i ? "," : "") + std::to_string(int(c[i]));
    return s;
}

/** Each step of the calculation on its own, floats as their bits, so a difference shows where it starts. */
void steps() {
    Rng r{4242};
    section("factory values");
    for (int index = 0; index <= 1024; ++index) {
        const int days = r.in(0, 900), code = r.in(0, 7);
        const auto c = ar::calculate_factory_coefficients(std::uint16_t(index), std::uint16_t(days), std::uint8_t(code));
        line("factory %d %d %d = %s %s", index, days, code, f(c.divisor).c_str(), f(c.offset).c_str());
    }
    for (int days: {0, 179, 180, 181, 1000, 40000, 65535}) for (int code: {0, 1, 7}) {
        const auto c = ar::calculate_factory_coefficients(512, std::uint16_t(days), std::uint8_t(code));
        line("factory 512 %d %d = %s %s", days, code, f(c.divisor).c_str(), f(c.offset).c_str());
    }
    for (int i = 0; i < 60; ++i) {
        ar::FactoryMetadata m{};
        m.index = std::uint16_t(r.in(1, 1023));
        m.factory_day = std::uint16_t(i % 4 ? r.in(4000, 7000) : r.in(0, 65535));
        m.correction_code = std::uint8_t(r.in(0, 7));
        const std::uint32_t unix = i % 5 ? 1700000000u + std::uint32_t(r.in(0, 90000000)) : r.next();
        const auto a = ar::derive_factory_activation(m, unix);
        line("factoryActivation %d %d %d %u = %d %d %s %s", m.index, m.factory_day, m.correction_code, unix, a.activation_day,
             a.storage_days, f(a.coefficients.divisor).c_str(), f(a.coefficients.offset).c_str());
    }

    section("corrections");
    for (int age: {0, 59, 60, 61, 100, 200, 400, 800, 1000, 1500, 2000, 3000, 4000, 5000, 5759, 5760, 5761, 11519, 11520, 11521, 15000, 20160, 24479, 24480, 24481, 65535})
        line("ageCorrection %d = %s %s", age, f(ar::age_correction(std::uint16_t(age), true)).c_str(), f(ar::late_age_correction(std::uint16_t(age), true)).c_str());
    for (int i = 0; i < 150; ++i) {
        const int age = r.in(0, 26000);
        line("ageCorrection %d = %s %s", age, f(ar::age_correction(std::uint16_t(age), true)).c_str(), f(ar::late_age_correction(std::uint16_t(age), true)).c_str());
    }
    for (int i = 0; i < 150; ++i) {
        static const int edges[]{0, 3, 4, 5, 95, 96, 97};
        const int index = i < 28 ? edges[i % 7] : r.in(0, 110);
        const float now = i % 9 ? r.real(60, 400) : 0.f, then = r.real(20, 300);
        line("earlyCorrection %d %s %s = %s", index, f(now).c_str(), f(then).c_str(), f(ar::early_signal_correction(std::uint16_t(index), now, then, true)).c_str());
    }
    for (int i = 0; i < 300; ++i) {
        const float x = i < 60 ? float(i * 10 - 50) : r.real(-40, 520);
        line("curve %s = %s", f(x).c_str(), f(ar::scan_curve(x)).c_str());
    }
    for (int i = 0; i < 200; ++i) {
        const float signal = r.real(0, 40000), t = r.real(15, 45);
        line("warmth %s %s = %s", f(signal).c_str(), f(t).c_str(), f(ar::compensate_temperature(signal, t, 1045, true)).c_str());
    }
    for (int i = 0; i < 400; ++i) {
        const int a = i % 40 ? r.in(300, 3500) : r.in(-5, 60), b = i % 41 ? r.in(700, 2300) : r.in(-3, 3), status = i % 50 ? 0 : 0x20;
        const auto t = ar::convert_raw_temperature(std::uint16_t(a), std::uint16_t(b), std::uint16_t(status));
        const auto c = ar::classify_temperature(t.temperature, t.status);
        line("temperature %d %d %d = %s %d %d", a, b, status, f(t.temperature).c_str(), t.status, c.status);
    }

    section("rounding, rates and limits");
    std::vector<float> values{-1.5f, -0.5f, -0.49f, 0.f, 0.49f, 0.5f, 1.5f, 2.5f, 39.49f, 39.5f, 40.f, 499.5f, 500.49f, 500.5f, 501.f, 65535.f, 65536.f, 70000.f};
    for (int i = 0; i < 60; ++i) values.push_back(r.real(-20, 560));
    for (float v: values) line("round %s = %d %d", f(v).c_str(), ar::round_unclipped_glucose(v), ar::round_reported_glucose(v, 500, 40));
    // A half goes away from zero, also below zero. Kotlin's roundToInt() takes it up instead.
    for (float v: {-250.5f, -12.5f, -2.5f, -1.5f, -0.5f, -0.49f, 0.f, 0.49f, 0.5f, 1.5f, 2.5f, 12.5f, 250.5f, 0.49999997f, -0.49999997f})
        line("wholeNumber %s = %ld", f(v).c_str(), std::lround(double(v)));
    values = {-6.f, -2.f, -1.99f, -1.25f, -1.24f, -1.f, -0.f, 0.f, 1.f, 1.24f, 1.25f, 1.26f, 1.99f, 2.f, 2.01f, 5.f};
    for (int i = 0; i < 80; ++i) values.push_back(r.real(-3, 3));
    for (float v: values) line("rate %s = %s %u", f(v).c_str(), f(ar::compress_rate(v)).c_str(), ar::trend_arrow(v));
    for (int i = 0; i < 120; ++i) {
        const float g = r.real(30, 300), rate = r.real(-5, 5);
        const int shown = ar::round_unclipped_glucose(g), quality = i % 6 ? 0 : 0x8000;
        line("range %s %s %d %d = %u", f(g).c_str(), f(rate).c_str(), shown, quality,
             ar::projected_range_category(g, rate, std::uint16_t(shown), std::uint16_t(quality), 70, 240));
    }
    for (int gap = 0; gap < 18; ++gap) {
        const auto w = ar::temporal_filter_weights(std::uint32_t(gap));
        line("weights %d = %s %s", gap, f(w.current).c_str(), f(w.previous).c_str());
    }
    for (int i = 0; i < 40; ++i) {
        std::array<float, 3> a{};
        for (auto &v: a) v = r.chance(30) ? 4294967296.f : r.real(60, 170);
        line("reference %s = %s", floats(a, 3).c_str(), f(ar::reference_glucose(a)).c_str());
    }
    for (int i = 0; i < 300; ++i) {
        const bool history = i % 2;
        const int latest = r.in(0, history ? 31 : 15), minute = i % 3 ? r.in(0, 25000) : r.in(0, 100), wear = r.in(0, 2) ? 21600 : 720;
        const int elapsed = std::max(0, minute + (i % 7 ? r.in(-3, 3) : r.in(-60, 900)));
        const auto w = ar::eligible_input_window(history, unsigned(latest), std::uint16_t(minute), std::uint32_t(elapsed), std::uint16_t(wear));
        line("window %d %d %d %d %d = %u %u", history, latest, minute, elapsed, wear, w.first, w.last);
    }
    for (int latest: {0, 5, 31}) for (int elapsed: {40, 60, 70, 100}) for (int history: {0, 1}) {
        const auto w = ar::eligible_input_window(history != 0, unsigned(latest), 60, std::uint32_t(elapsed), 20);
        line("window %d %d 60 %d 20 = %u %u", history, latest, elapsed, w.first, w.last);
    }
    for (int i = 0; i < 200; ++i) {
        static const int wears[]{0, 14400, 20160, 21600, 30240, 43200};
        const int minute = r.in(0, 65535), clock = i % 10 ? wears[r.in(1, 5)] : r.in(0, 65535), wear = wears[r.in(0, 5)];
        line("elapsed %d %d %d = %u", minute, clock, wear, ar::sensor_elapsed_seconds_eu(std::uint16_t(minute), std::uint16_t(clock), std::uint16_t(wear)));
    }

    for (int wear: {200, 215}) for (int minute = 30; minute < 80; ++minute) for (int latest: {4, 20}) for (int history: {0, 1}) for (int late: {0, 1}) {
        const int age = minute + late * (wear - 35), first = history ? latest : 15;
        const auto w = ar::eligible_input_window(history != 0, unsigned(first), std::uint16_t(age), std::uint32_t(age + minute % 3), std::uint16_t(wear));
        line("window %d %d %d %d %d = %u %u", history, first, age, age + minute % 3, wear, w.first, w.last);
    }

    section("history that jumps");
    for (int i = 0; i < 400; ++i) {
        std::array<float, 32> v{};
        std::array<std::uint16_t, 32> q{};
        // One big jump somewhere in a flat line, with gaps: refused or not depends on where it is.
        const int at = r.in(0, 14), first = r.in(0, 4), last = i % 4 ? 31 : r.in(0, 31);
        const float jump = r.real(300, 1300);
        for (int k = 0; k < 32; ++k) {
            v[size_t(k)] = (k > at ? jump : 0.f) + 100.f + r.real(-5, 5);
            q[size_t(k)] = std::uint16_t(k < first || r.chance(i % 3 * 25) ? 0x8000 : 0);
        }
        line("historyJumps %s %s %d = %d", floats(v, 32).c_str(), ints(q, 32).c_str(), last, ar::reject_history_changes(v.data(), q.data(), unsigned(last)));
    }

    section("current value with errors in single places");
    for (int i = 0; i < 240; ++i) {
        std::array<float, 16> t{};
        std::array<std::uint16_t, 16> tq{};
        std::array<ar::TemporalSample, 32> h{};
        const float level = r.real(20, 460), slope = r.real(-7, 7), turn = i % 3 ? 0.f : r.real(-3, 3);
        for (int k = 0; k < 16; ++k) t[size_t(k)] = level + slope * float(k - 15) + r.real(-1, 1);
        for (int k = 0; k < 32; ++k) h[size_t(k)] = {level + (slope + turn) * 15.f * float(k - 31) + r.real(-1, 1), 0, 0};
        const int ti = i % 4 ? 15 : r.in(0, 15), hi = i % 5 ? 31 : r.in(0, 4);
        const int trend_error = r.in(-15, 15), history_error = r.in(-2, 4);
        if (trend_error >= 0) tq[size_t(trend_error)] = 0x20;
        if (history_error >= 0 && history_error <= hi) h[size_t(hi - history_error)] = {0.f, 0x8000, 0};
        const int age = r.in(60, 20000), needed = r.in(0, 1);
        std::vector<float> hv;
        std::vector<int> hq;
        for (const auto &x: h) {
            hv.push_back(x.glucose);
            hq.push_back(x.status);
        }
        const auto q = ar::current_quality(t.data(), tq.data(), h.data(), unsigned(age), ti, hi, needed != 0);
        const auto e = ar::combine_current_projections(t.data(), tq.data(), h.data(), unsigned(age), ti, hi, 0.f, 0.f, 1, 0.f, 0);
        line("current %s %s %s %s %d %d %d %s %s 1 %s 0 %d = %s %s %d %d %s %s %s %s %s", floats(t, 16).c_str(), ints(tq, 16).c_str(),
             floats(hv, 32).c_str(), ints(hq, 32).c_str(), age, ti, hi, f(0.f).c_str(), f(0.f).c_str(), f(0.f).c_str(), needed,
             floats(q.rate, 4).c_str(), ints(q.rate_status, 4).c_str(), q.glucose_status, q.rate_disagreement, f(e.projected_glucose).c_str(),
             f(e.projected_rate).c_str(), f(e.filtered_glucose).c_str(), f(e.filtered_rate).c_str(), f(e.reported_rate).c_str());
    }

    section("records to glucose, then the history and the current value");
    for (int i = 0; i < 90; ++i) {
        ar::CalibrationParameters p{};
        p.adc_upper = std::int16_t(i % 15 ? r.in(8000, 16000) : 50);
        p.adc_lower = std::int16_t(i % 15 ? r.in(-200, 250) : 50);
        p.temperature_coefficient_milli = 1045;
        p.signal_average_delta = std::uint8_t(r.in(0, 31));
        p.signal_peak_delta = std::uint8_t(r.in(0, 63));
        p.glucose = i % 16 ? ar::calculate_factory_coefficients(std::uint16_t(r.in(1, 1023)), std::uint16_t(r.in(0, 500)), std::uint8_t(r.in(0, 7))) : ar::FactoryCoefficients{0.f, 0.f};
        const int errors = i % 3 * 12, level = r.in(300, 3000), noise = i % 4 ? 40 : 700, slope = r.in(-40, 40);
        std::array<std::vector<float>, 2> glucose;
        std::array<std::vector<std::uint16_t>, 2> flags;
        for (int part = 0; part < 2; ++part) {
            const int count = part ? 32 : 16, radius = part ? 1 : 3;
            std::vector<std::uint16_t> raw(size_t(count * 5));
            for (int k = 0; k < count; ++k) {
                raw[size_t(5 * k)] = std::uint16_t(std::max(0, level + slope * k * (part ? 1 : 0) + r.in(-noise, noise)));
                raw[size_t(5 * k + 3)] = std::uint16_t(r.in(1900, 2100));
                raw[size_t(5 * k + 1)] = std::uint16_t(r.chance(errors / 4) ? r.in(0, 4095) : r.in(1600, 2700));
                raw[size_t(5 * k + 4)] = std::uint16_t(r.chance(errors) ? 1 << r.in(0, 15) : 0);
            }
            const auto before = raw;
            std::vector<float> work(size_t(count * 5));
            glucose[size_t(part)].resize(size_t(count));
            ar::calibrate_raw_records(unsigned(count), unsigned(radius), work.data(), raw.data(), glucose[size_t(part)].data(), p);
            flags[size_t(part)].clear();
            for (int k = 0; k < count; ++k) flags[size_t(part)].push_back(raw[size_t(5 * k + 4)]);
            line("calibrate %d %d %d %d %d %s %s %s = %s %s %s", count, p.adc_upper, p.adc_lower, p.signal_average_delta, p.signal_peak_delta,
                 f(p.glucose.divisor).c_str(), f(p.glucose.offset).c_str(), ints(before, before.size()).c_str(),
                 floats(glucose[size_t(part)], size_t(count)).c_str(), ints(flags[size_t(part)], size_t(count)).c_str(), floats(work, work.size()).c_str());
        }
        const auto history = ar::filter_calibrated_history(glucose[1].data(), flags[1].data());
        std::vector<float> filtered;
        std::vector<int> status;
        for (const auto &h: history) {
            filtered.push_back(h.glucose);
            status.push_back(h.status);
        }
        line("filterHistory %s %s = %s %s %d", floats(glucose[1], 32).c_str(), ints(flags[1], 32).c_str(), floats(filtered, 32).c_str(),
             ints(status, 32).c_str(), ar::reject_history_changes(glucose[1].data(), flags[1].data(), 31));
        const int ti = i % 5 ? 15 : r.in(0, 15), hi = i % 7 ? 31 : r.in(0, 31), age = r.in(60, 20000), gap = r.in(0, 20), rate_quality = i % 6 ? 0 : 0x8000;
        const float previous = i % 8 ? r.real(50, 300) : 0.f, previous_rate = r.real(-3, 3), correction = r.real(0, 20);
        const auto q = ar::current_quality(glucose[0].data(), flags[0].data(), history.data(), unsigned(age), ti, hi, i % 2);
        const auto e = ar::combine_current_projections(glucose[0].data(), flags[0].data(), history.data(), unsigned(age), ti, hi, previous,
                                                       previous_rate, std::uint16_t(gap), correction, std::uint16_t(rate_quality));
        line("current %s %s %s %s %d %d %d %s %s %d %s %d %d = %s %s %d %d %s %s %s %s %s", floats(glucose[0], 16).c_str(), ints(flags[0], 16).c_str(),
             floats(filtered, 32).c_str(), ints(status, 32).c_str(), age, ti, hi, f(previous).c_str(), f(previous_rate).c_str(), gap,
             f(correction).c_str(), rate_quality, i % 2, floats(q.rate, 4).c_str(), ints(q.rate_status, 4).c_str(), q.glucose_status,
             q.rate_disagreement, f(e.projected_glucose).c_str(), f(e.projected_rate).c_str(), f(e.filtered_glucose).c_str(),
             f(e.filtered_rate).c_str(), f(e.reported_rate).c_str());
        std::array<float, 32> corrections{};
        for (auto &c: corrections) c = r.real(0, 12);
        const auto reported = ar::project_reported_history(history.data(), corrections.data());
        std::vector<float> values31;
        std::vector<int> status31;
        for (const auto &h: reported) {
            values31.push_back(h.glucose);
            status31.push_back(h.status);
        }
        line("reportHistory %s %s %s = %s %s", floats(filtered, 32).c_str(), ints(status, 32).c_str(), floats(corrections, 32).c_str(),
             floats(values31, 31).c_str(), ints(status31, 31).c_str());
    }

    section("ciphers");
    for (int i = 0; i < 60; ++i) {
        const ar::CryptoWords w{std::uint16_t(r.next()), std::uint16_t(r.next()), std::uint16_t(r.next()), std::uint16_t(r.next())};
        line("cryptoRound %s = %s", ints(w, 4).c_str(), ints(ar::eu_crypto_round(w), 4).c_str());
    }
    for (int i = 0; i < 20; ++i) {
        const auto uid = r.bytes(8);
        const auto nonce = std::uint16_t(r.next());
        line("bleKey %s %d = %s", hex(uid).c_str(), nonce, hex(ar::eu_ble_key(std::span<const std::uint8_t, 8>(uid.data(), 8), nonce)).c_str());
    }
    for (int n: {0, 1, 2, 7, 22, 42, 43, 100, 294}) {
        const auto b = r.bytes(n);
        line("crc %s = %d %d", text(b).c_str(), ar::state_crc(b), l2g2_crc16(b.data(), b.size()));
    }
    for (int i = 0; i < 20; ++i) {
        const auto key = r.bytes(16), block = r.bytes(8);
        std::uint32_t round_keys[SPECK_ROUNDS];
        std::uint8_t out[8];
        expand_key(key.data(), round_keys);
        encrypt_block(round_keys, block.data(), out);
        line("speck %s %s = %s", hex(key).c_str(), hex(block).c_str(), hex(out, 8).c_str());
    }
}

int main(int argc, char **argv) {
    if (argc != 2) return 2;
    init_java();
    auto write_file = [&](const char *name, const std::function<void()> &body) {
        out_file = std::fopen((std::string(argv[1]) + "/" + name).c_str(), "wb");
        if (!out_file) std::exit(3);
        line("# Written by golden.cpp, do not change by hand. All inputs are made up.");
        body();
        std::fclose(out_file);
    };
    write_file("libre2-calls.txt", [] {
        small_calls();
        whole_life(11, 0x30);
        whole_life(12, 0x31);
        whole_life(13, 0x3a);
        whole_life(14, 0x9d);
        whole_life(15, 0x04);
        odd_cases();
        special_readings();
        random_runs();
    });
    write_file("libre2-gen2.txt", [] { Gen2{}.run(); });
    write_file("libre2-steps.txt", steps);
    return 0;
}
