# Source of the Libre 2 decoding

The package `app.aaps.plugins.source.libre2.decoding` is a Kotlin port of the C++ folder `libre2_imp` of Juggluco:

- Repository: https://github.com/j-kaltes/Juggluco
- Commit: `81f5968` (release 12.0.5, 2026-11-15). This is the only Juggluco commit that changes `libre2_imp`.
- Folder: `Common/src/main/cpp/libre2_imp`
- Licence: GPL-3.0-or-later. The header of each ported file says so, and names the C++ files it comes from.

`Libre2Result.kt` is not from Juggluco.

## What AAPS changed

The results differ from those of Juggluco only here:

- **Newest minute** (`Libre2Calculation.kt`): it keeps its own error flags, its own raw value must be above the baseline, and
  a negative result is no reading. From JugglucoNG PR 937, commits `942e26c632` and `1fe8392e5d`.
- **History** (`Libre2History.kt`): each point takes the sample of its own minute, and a negative result is no reading.
  From JugglucoNG PR 937, commits `b5373b86cf` and `1fe8392e5d`.
- **Gen 2 login** (`Libre2Gen2Session.kt`): each login holds its own keys. The C++ code had one table with 9 keys for all
  logins. It refused a login when the table was full. It also used the stored key again when the same sensor came with
  another root key.
- **Wrong lengths**: bytes of a wrong length give null.

The form of the code is new: classes and lists in place of memory offsets. Only the algorithm state keeps the bytes of the
C++ code (`Libre2State.kt`), so a state that the C++ code saved can still be read.

## How it was checked

The C++ code, with the first two changes above, wrote the results for made-up inputs into golden files. The unit tests
compare the Kotlin code with them: 9203 calls of the app and 5222 single steps of the calculation, bit by bit, and the
Gen 2 logins. See `src/commonTest/resources/README.md`.

## How to compare with the C++ code

The last commit with the C++ code, its JNI bridge and the program that wrote the golden files is `81e84c35ee`, in pull
request 5769. The Kotlin code is in that commit too.

```
git show 81e84c35ee:plugins/source/libre2/src/main/cpp/libre2_imp/SOURCE.md
```
