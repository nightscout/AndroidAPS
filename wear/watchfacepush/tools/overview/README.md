# Overview face: layout and pictures

The face in `src/overview` is written by these two tools. Change the tools, not their output.

- `gen_watchface_xml.py` writes `src/overview/template/watchface.xml`: positions, slots and colours.
- `FacePreview.java` draws `preview.png`: the whole face with sample values, for the face pickers on the
  watch and the phone.

Both use the same layout numbers. If you move something, change both.

The BG circle itself is not in the face: the wear app draws it as a picture (`GlucoseCircleRenderer`,
with the running-mode arrow and the SMB mark of the overview's `RunningModeRing`). `FacePreview.java`
draws it the same way for the preview only.

Run from the repository root (Python 3 and JDK 17 or newer):

```
python3 wear/watchfacepush/tools/overview/gen_watchface_xml.py wear/watchfacepush/src/overview/template/watchface.xml
java -Djava.awt.headless=true wear/watchfacepush/tools/overview/FacePreview.java /tmp/overview-art
for f in wear/watchfacepush/src/overview/res/drawable-nodpi/preview.png \
         wear/watchfacepush/src/overview/res/drawable-nodpi/preview_circular.png \
         wear/src/main/res/drawable-nodpi/watchface_overview.png \
         plugins/sync/src/androidMain/res/drawable-nodpi/overview_watchface_preview.png; do
    cp /tmp/overview-art/preview.png "$f"
done
```

The face uses Watch Face Format 2; `src/overview/AndroidManifest.xml` sets that for this face only.

Watch Face Format wants whole numbers for the position and size of a part (`PartImage`,
`PartText`, `PartDraw`); the validator in the wear build fails otherwise.

The first version of this face was Magnus Reintz's glucose circle face. The circle picture, its
ambient reading and the build of a third face come from his work.
