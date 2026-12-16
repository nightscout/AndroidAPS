# Overview face: layout and pictures

`gen_watchface_xml.py` writes `src/overview/template/watchface.xml`: positions, slots and colours.
Change the tool, not its output. Run it from the repository root (Python 3):

```
python3 wear/watchfacepush/tools/overview/gen_watchface_xml.py wear/watchfacepush/src/overview/template/watchface.xml
```

The BG circle itself is not in the face: the wear app draws it as a picture (`GlucoseCircleRenderer`,
with the running-mode arrow and the SMB mark of the overview's `RunningModeRing`).

## Preview picture

The preview is a screenshot of the face on a Galaxy Watch5: 450 x 450 pixels, with transparent
corners outside the round screen. To make a new one, install the face, take a screenshot on the watch
and copy it to all four places:

```
adb pull "/sdcard/DCIM/Screenshots/<screenshot>.png" preview.png
for f in wear/watchfacepush/src/overview/res/drawable-nodpi/preview.png \
         wear/watchfacepush/src/overview/res/drawable-nodpi/preview_circular.png \
         wear/src/main/res/drawable-nodpi/watchface_overview.png \
         plugins/sync/src/androidMain/res/drawable-nodpi/overview_watchface_preview.png; do
    cp preview.png "$f"
done
```

Take it when the face shows most of what it can: an SMB, some IOB and COB, and both side bars.

## Notes

The wearer chooses in the watch face editor what the always-on screen shows besides the time and the
BG circle, with two switches, both on by default: IOB and COB, and insulin now. Switches, as a watch
shows them in its own editor; a list choice it showed without its options. The side bars never show
there. Watch Face Format has no expression for such a switch, and a complication cannot hold one
directly: `aod_choice` puts the parts in a group, twice, once for on and once for off.

Watch Face Format allows 8 complication slots in a face, and this face uses all 8.

The face uses Watch Face Format 2; `src/overview/AndroidManifest.xml` sets that for this face only.

Watch Face Format wants whole numbers for the position and size of a part (`PartImage`,
`PartText`, `PartDraw`); the validator in the wear build fails otherwise.

The first version of this face was Magnus Reintz's glucose circle face. The circle picture, its
ambient reading and the build of a third face come from his work.
