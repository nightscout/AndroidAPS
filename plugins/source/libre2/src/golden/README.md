# Golden files of the Libre 2 decoding

These files hold inputs of the Libre 2 decoding and the results that the C++ code gives for them. A Kotlin decoding must
give the same results. All inputs are made up: no sensor uid and no glucose value is from a real sensor.

| File | What it has |
|---|---|
| `resources/libre2-calls.txt` | The calls the app makes: scans, frames, commands, and the state they carry on |
| `resources/libre2-gen2.txt` | The Gen 2 sessions: logins, refused logins, the key table |
| `resources/libre2-steps.txt` | The single steps of the calculation. They show where a difference starts |
| `cpp/golden.cpp` | The program that writes the files. It includes the shipped C++ sources |

## Format

One call in each line: `name arguments = result`. `#` starts a comment.

- Bytes are hex. `-` is null and `.` is an empty array.
- A float in `libre2-steps.txt` is the hex of its 32 bits, so the comparison is exact.
- `scan` and `stream` use the state of the call before, and their new state replaces it. A refused call (`-`) keeps it.
- `state -`, `save`, `load`, `resize` and `poke` change the state: none, keep it in a slot, take it back, cut it, and
  write bytes at a place.
- The result of `scan` and `stream` is the 22 byte header of `Libre2Result`, then FNV-1a checksums (32 bit) of the
  history points and of four parts of the state: bytes 0-415, 416-895, 896-1259 and the rest.
- In `libre2-gen2.txt` a session has a name, because its number is not part of the contract. The last argument of
  `result` is the 7 random bytes the phone uses, or `none` when it has no random numbers.

## How to write the files again

Do this only when the C++ code changes on purpose. The files must come from Android's own maths library, so the program
runs on an emulator or a phone. Use the NDK of the project (`$NDK` is its `toolchains/llvm/prebuilt/<host>/bin`):

```
$NDK/clang++ --target=x86_64-linux-android31 -x c++ -std=c++20 -O2 -ffp-contract=off -fno-fast-math -static-libstdc++ \
  -I plugins/source/libre2/src/main/cpp plugins/source/libre2/src/golden/cpp/golden.cpp -o golden
adb push golden /data/local/tmp/
adb shell "cd /data/local/tmp && chmod 755 golden && ./golden ."
adb pull /data/local/tmp/libre2-calls.txt plugins/source/libre2/src/golden/resources/
```

Pull the other two files in the same way.

## When the C++ code is removed

Keep the text files: they are the only record of what the C++ gave. Then `golden.cpp` cannot be built any more, so remove
it in the same change.
