# Acknowledgements

## BG alarm sounds

The BG alarm sounds (`core/ui/src/androidMain/res/raw/bg_*.m4a`) come from [Trio](https://github.com/nightscout/Trio).
Trio added them in pull requests [#1645](https://github.com/nightscout/Trio/pull/1645) and
[#1725](https://github.com/nightscout/Trio/pull/1725). Pull request
[#1658](https://github.com/nightscout/Trio/pull/1658) records the licence of the tones.

AAPS converted the files from CAF to AAC (`.m4a`) and renamed them. AAPS did not change their level or their length.

### Acoustic and Electronic (`bg_*_acoustic_*.m4a`, `bg_*_electronic_*.m4a`)

- Author: **An anonymous diabetes dad and Trio user**. The author asked for this credit and wants to stay anonymous.
- Licence: [Creative Commons Zero 1.0 Universal (CC0 1.0)](https://creativecommons.org/publicdomain/zero/1.0/)

### Voice Amy (`bg_*_voice_amy.m4a`)

- Made with [Piper](https://github.com/rhasspy/piper), model `en/en_US/amy/medium` of
  [rhasspy/piper-voices](https://huggingface.co/rhasspy/piper-voices)
- Source dataset: [MycroftAI/mimic3-voices](https://github.com/MycroftAI/mimic3-voices)
- Licence: [Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0)](https://creativecommons.org/licenses/by-sa/4.0/).
  The converted files in AAPS have the same licence. This does not change the licence of AAPS.
- Changes: Trio repeated each phrase to a length of at least five seconds. AAPS converted the files, as above.

### Voice Bryce (`bg_*_voice_bryce.m4a`)

- Made with [Piper](https://github.com/rhasspy/piper), model `en/en_US/bryce/medium` of
  [rhasspy/piper-voices](https://huggingface.co/rhasspy/piper-voices)
- Source: <https://brycebeattie.com>. The speaker released the training data into the public domain.
- Licence: public domain. The credit is a courtesy.
- Changes: as for Amy.
