#!/usr/bin/env python3
"""Writes src/overview/template/watchface.xml, the simple face that looks like the AAPS overview.

Usage: python3 gen_watchface_xml.py <path of watchface.xml>

Layout on the 450 px face, from the design that was agreed:
- the time at the top,
- the overview's BG circle in the middle: a picture the wear app draws (GlucoseCircleComplication) with the BG,
  delta, age, trend, running-mode arrow and SMB mark,
- IOB and COB, large, under the circle,
- one line under them that says what the loop does with insulin (InsulinNowComplication), or why it does not,
- two optional slots, one on each side of the circle: the reservoir and the phone battery by default.

In ambient mode the picture is hidden (the wear app does not run then, so its age would stop) and a thin ring with
the reading as text is shown, whose age the watch counts. IOB, COB and the insulin-now line stay, the side slots go.
"""
import sys

FACE = 450

# The circle picture. The renderer draws the ring 126 units across in a square of 150 units.
CIRCLE = 260
CX, CY = 225, 192
SX, SY = CX - CIRCLE // 2, CY - CIRCLE // 2
UNIT = CIRCLE / 150
RING_D = round(126 * UNIT - 8 * UNIT)          # the ring's centre line, across
RING_XY = round(CIRCLE / 2 - RING_D / 2)

# The tap area over the running-mode arrow and the SMB mark, on the left of the ring (140° to 215° at 59 units)
MODE_X, MODE_Y, MODE_W, MODE_H = 104, 122, 58, 152

# The rows under the circle
ROW_Y = 306
IOB_X, COB_X, ROW_W = 70, 230, 150
NOW_W, NOW_H = 290, 36          # InsulinNowRenderer.WIDTH, HEIGHT
NOW_X, NOW_Y = (FACE - NOW_W) // 2, 385

# The side slots
SIDE_W, SIDE_H, SIDE_Y = 84, 74, CY - 37
LEFT_X, RIGHT_X = 10, FACE - 10 - 84

IOB_COLOR = "#ff64b5f6"     # GeneralColors.iobPrediction, dark
COB_COLOR = "#ffffa74d"     # the carbs colour of the overview, dark
LABEL_GREY = "#ffa8a8a8"
TEXT = "#ffffffff"
TEXT_AMBIENT = "#ffbdbdbd"

# In ambient mode IOB, COB and insulin now stay, but dimmer: the screen is on all the time
AMBIENT_ALPHA = 165

PROVIDER = "AAPS_WEAR_APP_ID/app.aaps.wear.complications."


def text(x, y, w, h, size, color, expression, weight="NORMAL", align="CENTER", ambient_alpha=None):
    variant = f'\n                    <Variant mode="AMBIENT" target="alpha" value="{ambient_alpha}" />' if ambient_alpha is not None else ""
    return f'''                <PartText x="{x}" y="{y}" width="{w}" height="{h}">{variant}
                    <Text align="{align}" ellipsis="TRUE">
                        <Font family="SYNC_TO_DEVICE" size="{size}" weight="{weight}" slant="NORMAL" color="{color}">
                            <Template>%s<Parameter expression="{expression}" /></Template>
                        </Font>
                    </Text>
                </PartText>'''


def label(x, y, w, h, size, color, words):
    return f'''        <PartText x="{x}" y="{y}" width="{w}" height="{h}">
            <Variant mode="AMBIENT" target="alpha" value="{AMBIENT_ALPHA}" />
            <Text align="CENTER" ellipsis="TRUE">
                <Font family="SYNC_TO_DEVICE" size="{size}" weight="BOLD" slant="NORMAL" color="{color}">{words}</Font>
            </Text>
        </PartText>'''


def value_slot(slot_id, name, provider, x, color):
    """IOB or COB: a coloured label and the value, fixed. The phone's overview shows them the same way."""
    return f'''        <!-- {name} -->
{label(x, ROW_Y, ROW_W, 24, 19, color, name)}
        <ComplicationSlot
            name="{name}"
            slotId="{slot_id}"
            displayName="{name}"
            isCustomizable="FALSE"
            supportedTypes="SHORT_TEXT EMPTY"
            x="{x}" y="{ROW_Y + 24}" width="{ROW_W}" height="44">
            <DefaultProviderPolicy
                primaryProvider="{PROVIDER}{provider}"
                primaryProviderType="SHORT_TEXT"
                defaultSystemProvider="EMPTY"
                defaultSystemProviderType="EMPTY" />
            <BoundingBox x="0" y="0" width="{ROW_W}" height="44" />
            <Complication type="SHORT_TEXT">
{text(0, 0, ROW_W, 44, 38, TEXT, "[COMPLICATION.TEXT]", weight="BOLD", ambient_alpha=AMBIENT_ALPHA)}
            </Complication>
            <Complication type="EMPTY" />
        </ComplicationSlot>'''


def side_slot(slot_id, name, display, x, policy):
    """An optional slot beside the circle: an icon over one value. Hidden in ambient mode."""
    body = f'''                <Condition>
                    <Expressions>
                        <Expression name="hasIcon"><![CDATA[[COMPLICATION.MONOCHROMATIC_IMAGE] != null]]></Expression>
                    </Expressions>
                    <Compare expression="hasIcon">
                        <PartImage x="{SIDE_W // 2 - 13}" y="4" width="26" height="26" tintColor="{LABEL_GREY}">
                            <Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]" />
                        </PartImage>
                    </Compare>
                </Condition>
{text(0, 34, SIDE_W, 36, 26, TEXT, "[COMPLICATION.TEXT]", weight="SEMI_BOLD")}'''
    return f'''        <ComplicationSlot
            name="{name}"
            slotId="{slot_id}"
            displayName="@string/{display}"
            isCustomizable="TRUE"
            supportedTypes="SHORT_TEXT RANGED_VALUE EMPTY"
            x="{x}" y="{SIDE_Y}" width="{SIDE_W}" height="{SIDE_H}">
            <Variant mode="AMBIENT" target="alpha" value="0" />
            <DefaultProviderPolicy {policy} />
            <BoundingBox x="0" y="0" width="{SIDE_W}" height="{SIDE_H}" />
            <Complication type="SHORT_TEXT">
{body}
            </Complication>
            <Complication type="RANGED_VALUE">
{body}
            </Complication>
            <Complication type="EMPTY" />
        </ComplicationSlot>'''


def face():
    return f'''<WatchFace clipShape="CIRCLE" height="{FACE}" width="{FACE}">
    <Metadata key="CLOCK_TYPE" value="DIGITAL" />

    <!-- The overview face. Written by wear/watchfacepush/tools/overview/gen_watchface_xml.py: change the
         layout there, see the README. Black, with as little as possible and large text. -->

    <Scene backgroundColor="#ff000000">

        <!-- Time, also in ambient mode -->
        <DigitalClock x="75" y="12" width="300" height="58">
            <TimeText align="CENTER" format="hh:mm" hourFormat="SYNC_TO_DEVICE"
                x="0" y="0" width="300" height="58">
                <Font color="#ffffffff" family="SYNC_TO_DEVICE" size="48" slant="NORMAL" weight="MEDIUM" />
            </TimeText>
        </DigitalClock>

        <!-- Ambient ring, at the radius of the ring in the picture -->
        <PartDraw x="{SX}" y="{SY}" width="{CIRCLE}" height="{CIRCLE}" alpha="0">
            <Variant mode="AMBIENT" target="alpha" value="255" />
            <Ellipse x="{RING_XY}" y="{RING_XY}" width="{RING_D}" height="{RING_D}">
                <Stroke color="#ff5f8f63" thickness="3" />
            </Ellipse>
        </PartDraw>

        <!-- The circle picture. Tapping it opens the BG graph. -->
        <ComplicationSlot
            name="GlucoseCircle"
            slotId="0"
            displayName="Glucose circle"
            isCustomizable="FALSE"
            supportedTypes="SMALL_IMAGE EMPTY"
            x="{SX}" y="{SY}" width="{CIRCLE}" height="{CIRCLE}">
            <DefaultProviderPolicy
                primaryProvider="{PROVIDER}circle.GlucoseCircleComplication"
                primaryProviderType="SMALL_IMAGE"
                defaultSystemProvider="EMPTY"
                defaultSystemProviderType="EMPTY" />
            <BoundingOval x="0" y="0" width="{CIRCLE}" height="{CIRCLE}" />
            <Complication type="SMALL_IMAGE">
                <PartImage x="0" y="0" width="{CIRCLE}" height="{CIRCLE}">
                    <Variant mode="AMBIENT" target="alpha" value="0" />
                    <Image resource="[COMPLICATION.SMALL_IMAGE]" />
                </PartImage>
            </Complication>
            <Complication type="EMPTY" />
        </ComplicationSlot>

        <!-- The ambient reading. Invisible while awake, but it gets the taps on the circle. -->
        <ComplicationSlot
            name="GlucoseCircleAmbient"
            slotId="1"
            displayName="Glucose circle always-on"
            isCustomizable="FALSE"
            supportedTypes="SHORT_TEXT EMPTY"
            alpha="0"
            x="{SX}" y="{SY}" width="{CIRCLE}" height="{CIRCLE}">
            <Variant mode="AMBIENT" target="alpha" value="255" />
            <DefaultProviderPolicy
                primaryProvider="{PROVIDER}circle.GlucoseCircleAmbientComplication"
                primaryProviderType="SHORT_TEXT"
                defaultSystemProvider="EMPTY"
                defaultSystemProviderType="EMPTY" />
            <BoundingOval x="0" y="0" width="{CIRCLE}" height="{CIRCLE}" />
            <Complication type="SHORT_TEXT">
{text(30, 82, CIRCLE - 60, 76, 62, TEXT, "[COMPLICATION.TEXT]", weight="BOLD")}
{text(40, 160, CIRCLE - 80, 34, 26, TEXT_AMBIENT, "[COMPLICATION.TITLE]")}
            </Complication>
            <Complication type="EMPTY" />
        </ComplicationSlot>

        <!-- The running-mode arrow opens the running mode, as a tap on it does on the phone. Invisible: the arrow
             is in the circle picture. After the circle's slots, so it gets the tap there. -->
        <ComplicationSlot
            name="RunningMode"
            slotId="8"
            displayName="Running mode"
            isCustomizable="FALSE"
            supportedTypes="MONOCHROMATIC_IMAGE EMPTY"
            alpha="0"
            x="{MODE_X}" y="{MODE_Y}" width="{MODE_W}" height="{MODE_H}">
            <DefaultProviderPolicy
                primaryProvider="{PROVIDER}RunningModeComplication"
                primaryProviderType="MONOCHROMATIC_IMAGE"
                defaultSystemProvider="EMPTY"
                defaultSystemProviderType="EMPTY" />
            <BoundingBox x="0" y="0" width="{MODE_W}" height="{MODE_H}" />
            <Complication type="MONOCHROMATIC_IMAGE">
                <PartImage x="0" y="0" width="{MODE_W}" height="{MODE_W}">
                    <Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]" />
                </PartImage>
            </Complication>
            <Complication type="EMPTY" />
        </ComplicationSlot>

{value_slot(2, "IOB", "IobIconComplication", IOB_X, IOB_COLOR)}

{value_slot(3, "COB", "CobIconComplication", COB_X, COB_COLOR)}

        <!-- Insulin now, or why the loop gives none: the line of the overview's insulin-now chip, as a centred
             picture the wear app draws, with the SMB in the insulin colour; Watch Face Format cannot centre an icon
             with a text, nor give a text two colours. In ambient mode the wear app draws it dimmer. One picture for
             both: a face has 8 slots at most. -->
        <ComplicationSlot
            name="InsulinNow"
            slotId="4"
            displayName="Insulin now"
            isCustomizable="FALSE"
            supportedTypes="SMALL_IMAGE EMPTY"
            x="{NOW_X}" y="{NOW_Y}" width="{NOW_W}" height="{NOW_H}">
            <DefaultProviderPolicy
                primaryProvider="{PROVIDER}InsulinNowComplication"
                primaryProviderType="SMALL_IMAGE"
                defaultSystemProvider="EMPTY"
                defaultSystemProviderType="EMPTY" />
            <BoundingBox x="0" y="0" width="{NOW_W}" height="{NOW_H}" />
            <Complication type="SMALL_IMAGE">
                <PartImage x="0" y="0" width="{NOW_W}" height="{NOW_H}">
                    <Image resource="[COMPLICATION.SMALL_IMAGE]" />
                </PartImage>
            </Complication>
            <Complication type="EMPTY" />
        </ComplicationSlot>

        <!-- Optional: the reservoir on the left, the phone battery on the right -->
{side_slot(5, "SideLeft", "side_left", LEFT_X, f'primaryProvider="{PROVIDER}ReservoirComplication" primaryProviderType="SHORT_TEXT" defaultSystemProvider="EMPTY" defaultSystemProviderType="EMPTY"')}

{side_slot(6, "SideRight", "side_right", RIGHT_X, f'primaryProvider="{PROVIDER}UploaderBatteryComplication" primaryProviderType="SHORT_TEXT" defaultSystemProvider="EMPTY" defaultSystemProviderType="EMPTY"')}

    </Scene>
</WatchFace>
'''


if __name__ == "__main__":
    with open(sys.argv[1], "w", encoding="utf-8", newline="\n") as f:
        f.write(face())
