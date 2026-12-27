# Golden files of the Libre 2 decoding

These files hold inputs of the Libre 2 decoding and the results that the C++ code of Juggluco gave for them, with the
fixes in `SOURCE.md`. The Kotlin decoding must give the same results. All inputs are made up: no sensor uid and no glucose
value is from a real sensor.

| File | What it has | Test |
|---|---|---|
| `libre2-calls.txt` | The calls the app makes: scans, frames, commands, and the state they carry on | `Libre2DecoderGoldenTest` |
| `libre2-gen2.txt` | The Gen 2 logins: accepted ones, refused ones, the key table of the C++ code | `Libre2Gen2GoldenTest` |
| `libre2-steps.txt` | The single steps of the calculation. They show where a difference starts | `Libre2StepsGoldenTest` |

## Do not write these files again

They are the only record of what the C++ code gave, and the C++ code is not in the app any more. A new file from the
Kotlin code would only show that the Kotlin code is the same as itself.

When the decoding changes on purpose, change only the lines that the new rule touches, and say in the commit which rule it
is. The program that wrote the files (`src/golden/cpp/golden.cpp`) and the C++ code are in the history of pull request
5769, last in commit `81e84c35ee`. The files come from an Android emulator, so they have the results of Android's own
maths library.

## Format

One call in each line: `name arguments = result`. `#` starts a comment.

- Bytes are hex. `-` is null and `.` is an empty array.
- A float in `libre2-steps.txt` is the hex of its 32 bits, so the comparison is exact.
- `scan` and `stream` use the state of the call before, and their new state replaces it. A refused call (`-`) keeps it.
- `state -`, `save`, `load`, `resize` and `poke` change the state: none, keep it in a slot, take it back, cut it, and
  write bytes at a place.
- The result of `scan` and `stream` starts with 22 bytes, little endian: status (32 bits), start (32 bits), then 16 bits
  each for minute, glucose, quality, rate in hundredths, rate quality, trend and the number of history points. Then come
  FNV-1a checksums (32 bit) of the history points and of four parts of the state: bytes 0-415, 416-895, 896-1259 and the
  rest. A history point is minute, quality and glucose, 16 bits each.
- In `libre2-gen2.txt` a session has a name. The last argument of `result` is the 7 random bytes the phone uses, or
  `none` when it has no random numbers.
