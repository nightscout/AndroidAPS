# Overview face: layout and pictures

`gen_watchface_xml.py` writes `src/overview/template/watchface.xml`: positions, slots and colours.
Change the tool, not its output. Run it from the repository root (Python 3):

```
python3 wear/watchfacepush/tools/overview/gen_watchface_xml.py wear/watchfacepush/src/overview/template/watchface.xml
```

The BG circle itself is not in the face: the wear app draws it as a picture (`GlucoseCircleRenderer`,
with the running-mode arrow and the SMB mark of the overview's `RunningModeRing`).

The age of the reading ("3m ago") is not in the picture. The wear app does not run while the watch
sleeps, so an age in a picture is as old as the picture: it was wrong for a moment each time the watch
woke. The face writes the age itself, in both modes, from a count that the watch keeps
(`GlucoseCircleAmbientComplication` sends it as its title). The picture keeps the room of that line
free, and its lines do not move with what they hold.

The system writes the count in the language of the watch, and its length is not the same in each
language: "15m ago" in English, "15 m siden" in Norwegian, "15 min. siden" in Danish. A long age has a
smaller font, so it stays clear of the ring (`AGE_SMALLER` in the tool).

On the always-on screen the face also writes the reading itself, in white, and the wear app sends the
ring as a picture without the reading: the same ring, trend mark, running-mode arrow, SMB mark and
delta (`GlucoseCircleAmbientComplication`). It is a long text complication with a small image. A short
text gives a face only a one-colour icon. The data also has the ring as its icon: a Galaxy Watch5 drew
the small image only then.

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

## Adding another face

This face is also the example of how a pushed Watch Face Format face is added. Be careful with the
number of faces: each one is one more face to keep working on every watch and with every change of
the data. A wearer who wants an own design can make it as a Custom watchface, with no change to
the app.

A face has an id, such as `overview`. These places name it; the tests in brackets fail when one is
missed:

1. `core/keys`: the id in `PushedWatchfaceId` and in `ALL`, and its name in the entries of
   `StringKey.WearPushedWatchface`.
2. `wear/watchfacepush`: a product flavour with `applicationIdSuffix = ".watchfacepush.<id>"` in
   `build.gradle.kts`, and the face in `src/<id>/` (`AndroidManifest.xml`, `template/watchface.xml`,
   the preview pictures in `res/drawable-nodpi`).
3. `wear/build.gradle.kts`: the face in `faceApkConfigurations` and in `EmbedWatchFaceTask`, which
   puts the face packages into the wear app.
4. `wear`: the face in the enum `PushedFace` (`WatchFacePushHelper.kt`). In `AndroidManifest.xml`
   its package under `<queries>` and in every `SAFE_WATCH_FACES` list (`PushedFaceManifestTest`).
   Its picture for the watch menu in `MainMenuActivity`.
5. `plugins/sync`: the card on the Wear screen in `WearScreen.kt`: name, summary and preview picture.
6. A complication made only for the face is `HIDDEN` in the wear manifest, and in the list in
   `DataHandlerWear` that is asked for new data with each status. A face names its complications
   and sizes as text, so tie them to the code with a test (`OverviewFaceTemplateTest`).

The phone offers a face only to a watch whose wear app has it: the watch reports its faces
(`WatchFacePushStatus.knownFaces`), so an older wear app is not asked for a face it does not know.

## Notes

The wearer chooses in the watch face editor what the always-on screen shows besides the time and the
BG circle, with two switches, both on by default: IOB and COB, and insulin now. Switches, as a watch
shows them in its own editor; a list choice it showed without its options. The side bars never show
there. Watch Face Format has no expression for such a switch, and a complication cannot hold one
directly: `aod_choice` puts the parts in a group, twice, once for on and once for off.

A side bar takes a complication with a short text or with a value in a range: the value under the bar,
the icon over it. A complication with a title shows the title in the place of the icon. The target
complication uses this: without a temp target the bar is empty, with the icon over it and the target
under it. With a temp target the time that is left is over the bar, and the bar is the share of that
time, so it empties to the end of the temp target.

Watch Face Format allows 8 complication slots in a face, and this face uses all 8.

A tap on the time opens the scene picker of the wear app. It uses no slot: a `Group` can hold a `Launch`
with the activity as `package/class`, and the time is in such a group. The activity must be exported,
because the face is another package than the wear app (`OverviewFaceTemplateTest`).

The face uses Watch Face Format 2; `src/overview/AndroidManifest.xml` sets that for this face only.

Watch Face Format wants whole numbers for the position and size of a part (`PartImage`,
`PartText`, `PartDraw`); the validator in the wear build fails otherwise.

The first version of this face was Magnus Reintz's glucose circle face. The circle picture, its
ambient reading and the build of a third face come from his work.
