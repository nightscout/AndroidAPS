# Source of `libre2_imp`

The files in this folder are a copy of the `libre2_imp` folder of Juggluco:

- Repository: https://github.com/j-kaltes/Juggluco
- Commit: `81f5968` (release 12.0.5, 2026-11-15). This is the only Juggluco commit that changes `libre2_imp`.
- Folder: `Common/src/main/cpp/libre2_imp`
- Licence: GPL-3.0-or-later, as the header of each file says.

## What is the same

These files are the same as in Juggluco, byte for byte:

- `gen2/legacy.hpp`, `gen2/protocol.c`, `gen2/protocol.h`
- `processing/activation.hpp`, `processing/ble_processing.hpp`, `processing/decoded_inputs.hpp`,
  `processing/eu_crypto.hpp`, `processing/factory_activation.hpp`, `processing/factory_lookup.hpp`,
  `processing/input_window.hpp`, `processing/nfc_payload.hpp`, `processing/nfc_processing.hpp`,
  `processing/patch_profile.hpp`, `processing/persistent_state.hpp`, `processing/recovered_components.hpp`,
  `processing/reference_cache.hpp`, `processing/temporal_components.hpp`, `processing/temporal_current.hpp`

So the "Native 0x…" comments and the fixed root keys in `gen2/protocol.c` are Juggluco's, as they are there.

## What AAPS changed

Each change is marked in the code with a comment that starts with "From JugglucoNG #937" or that explains the fix.

- `processing/numeric_pipeline.hpp`: decoding fixes of JugglucoNG PR 937 (commits `942e26c632` and `1fe8392e5d`).
  The newest minute keeps its own error flags, its own raw value must be above the baseline, and a negative result
  is no reading.
- `processing/temporal_history.hpp`: decoding fixes of JugglucoNG PR 937 (commits `b5373b86cf` and `1fe8392e5d`).
  Each history point takes the sample of its own minute, and a negative result is no reading.
- `gen2/legacy.cpp`: the key table. When it is full, only a key that no open session uses is removed. A handle that
  is still in use is not given again, and the old data key is removed when a session authenticates again.

The folder has no `backend.cpp`, `backend.hpp` or `gen2_jni.cpp` from Juggluco: AAPS has its own JNI bridge,
`../libre2_jni.cpp`.

## FINDINGS.md

`processing/recovered_components.hpp` says "see FINDINGS.md for the tested scope". That line is Juggluco's own.
FINDINGS.md is not in the Juggluco repository, and it was not in any commit of it. The file is kept as it is, so it
can be compared with Juggluco.

## How to compare

```
git clone https://github.com/j-kaltes/Juggluco
git -C Juggluco checkout 81f5968
git diff --no-index Juggluco/Common/src/main/cpp/libre2_imp plugins/source/libre2/src/main/cpp/libre2_imp
```

The diff shows the three changed files above, this file, and the three Juggluco files that AAPS does not use.
