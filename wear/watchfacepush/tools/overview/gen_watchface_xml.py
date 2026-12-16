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
import math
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

# The side bars, out at the edge as on Samsung's own faces: a thick arc filled from the bottom up, the icon just
# above its top end and the value along the edge under its bottom end. Angles clockwise from 12 o'clock, as Watch
# Face Format counts them. About as much of the edge as Samsung's faces take: the arc 38° long around 3 and
# 9 o'clock (right 66° to 104°, left 256° to 294°), the icon and the value close to its ends.
BAR_R, BAR_THICK = 209, 13
RIGHT_BAR, LEFT_BAR = (66, 104), (256, 294)
# The icon's outer side 220 px from the centre, 5 px inside the screen: further out a round screen cuts it
BAR_ICON, BAR_ICON_R, BAR_ICON_GAP = 24, 208, 8.5
BAR_TEXT_R, BAR_TEXT_SPAN, BAR_TEXT_GAP = 208, 36, 5.5
# The tap area: a band along the edge from the icon to the end of the value, so it takes no taps from IOB and COB
BAR_TAP_THICK = 56
BAR_TRACK = "#ff262626"
BAR_FILL = "#ffbdbdbd"
# The side bar values are secondary: grey and lighter than IOB and COB
BAR_TEXT = "#ffb0b0b0"
RANGE = ("clamp(([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) / "
         "([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN]), 0, 1)")
GOAL = "clamp([COMPLICATION.GOAL_PROGRESS_VALUE] / [COMPLICATION.GOAL_PROGRESS_TARGET_VALUE], 0, 1)"

IOB_COLOR = "#ff64b5f6"     # GeneralColors.iobPrediction, dark
COB_COLOR = "#ffffa74d"     # the carbs colour of the overview, dark
LABEL_GREY = "#ffa8a8a8"
TEXT = "#ffffffff"
TEXT_AMBIENT = "#ffbdbdbd"

# In ambient mode IOB, COB and insulin now stay, but dimmer: the screen is on all the time
AMBIENT_ALPHA = 165

# What the always-on screen shows besides the time and the BG circle: two on/off switches in the watch face editor,
# which a watch shows in its own editor (a list choice it showed without its options). The side bars never show
# there. (id, string resource, default)
AOD_IOB_COB = ("aodIobCob", "aod_iob_cob", "TRUE")
AOD_INSULIN_NOW = ("aodInsulinNow", "aod_insulin_now", "TRUE")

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


def aod_choice(config, name, x, y, w, h, inner, on_alpha=AMBIENT_ALPHA):
    """[inner] as it is while awake, and in ambient mode as the wearer chose: dimmer ([on_alpha]) or hidden.
    Watch Face Format has no expression for a choice, so the parts are there twice, once in each option."""
    def option(value, alpha):
        return f'''<BooleanOption id="{value}">
                    <Group name="{name}{value.title()}" x="{x}" y="{y}" width="{w}" height="{h}">
                        <Variant mode="AMBIENT" target="alpha" value="{alpha}" />
{inner}
                    </Group>
                </BooleanOption>'''
    # In a group: a complication may hold a group, but not a choice itself
    return f'''                <Group name="{name}" x="{x}" y="{y}" width="{w}" height="{h}">
                <BooleanConfiguration id="{config[0]}">
                {option("TRUE", on_alpha)}
                {option("FALSE", 0)}
                </BooleanConfiguration>
                </Group>'''


def label(x, y, w, h, size, color, words):
    return f'''        <PartText x="{x}" y="{y}" width="{w}" height="{h}">
            <Text align="CENTER" ellipsis="TRUE">
                <Font family="SYNC_TO_DEVICE" size="{size}" weight="BOLD" slant="NORMAL" color="{color}">{words}</Font>
            </Text>
        </PartText>'''


def value_slot(slot_id, name, provider, x, color):
    """IOB or COB: a coloured label and the value, fixed. The phone's overview shows them the same way."""
    return f'''        <!-- {name} -->
{aod_choice(AOD_IOB_COB, name + "Label", 0, 0, FACE, FACE, label(x, ROW_Y, ROW_W, 24, 19, color, name))}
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
{aod_choice(AOD_IOB_COB, name + "Value", 0, 0, ROW_W, 44, text(0, 0, ROW_W, 44, 38, TEXT, "[COMPLICATION.TEXT]", weight="BOLD"))}
            </Complication>
            <Complication type="EMPTY" />
        </ComplicationSlot>'''


def polar(r, deg):
    """The point [r] from the face's centre at [deg] clockwise from 12 o'clock."""
    a = math.radians(deg)
    return CX + r * math.sin(a), FACE // 2 - r * math.cos(a)


def side_bar_arc(bottom, top, share):
    """The edge arc: a dark track and the fill, from the bottom end up by [share] (an expression from 0 to 1)."""
    lo, hi = min(bottom, top), max(bottom, top)
    span = hi - lo
    d = 2 * BAR_R
    if bottom < top:
        # Left side: the arc runs clockwise from the bottom, so the fill's end moves up
        fill = f'''<Arc centerX="{CX}" centerY="{FACE // 2}" width="{d}" height="{d}" startAngle="{bottom}" endAngle="{bottom}">
                        <Stroke color="{BAR_FILL}" thickness="{BAR_THICK}" cap="ROUND" />
                        <Transform target="endAngle" value="{bottom} + {span} * {share}" />
                    </Arc>'''
    else:
        # Right side: the arc ends at the bottom, so the fill's start moves up
        fill = f'''<Arc centerX="{CX}" centerY="{FACE // 2}" width="{d}" height="{d}" startAngle="{bottom}" endAngle="{bottom}">
                        <Stroke color="{BAR_FILL}" thickness="{BAR_THICK}" cap="ROUND" />
                        <Transform target="startAngle" value="{bottom} - {span} * {share}" />
                    </Arc>'''
    return f'''                <PartDraw x="0" y="0" width="{FACE}" height="{FACE}">
                    <Arc centerX="{CX}" centerY="{FACE // 2}" width="{d}" height="{d}" startAngle="{lo}" endAngle="{hi}">
                        <Stroke color="{BAR_TRACK}" thickness="{BAR_THICK}" cap="ROUND" />
                    </Arc>
                    {fill}
                </PartDraw>'''


def side_slot(slot_id, name, display, bar, left, policy):
    """A side bar at the edge: the arc for a value with a range, the icon over it, the value along the edge under it.
    The slot covers the face, so the arc and the text can use the face's centre. Hidden in ambient mode."""
    a0, a1 = bar
    if left:
        bottom, top = a0, a1
        icon_at = top + BAR_ICON_GAP
        # Counter-clockwise as text on the lower half of a circle, so the letters stand upright: read from the top
        # down on this side. Clockwise would set them on their heads here.
        text = f'startAngle="{bottom - BAR_TEXT_GAP}" endAngle="{bottom - BAR_TEXT_GAP - BAR_TEXT_SPAN}" direction="COUNTER_CLOCKWISE" align="START"'
        tap = f'startAngle="{bottom - BAR_TEXT_GAP - BAR_TEXT_SPAN}" endAngle="{top + 2 * BAR_ICON_GAP}"'
    else:
        bottom, top = a1, a0
        icon_at = top - BAR_ICON_GAP
        # Read from the bottom up: counter-clockwise on the right side. The text runs toward the bar, so it is
        # aligned to its end: a short value then stands right under the bar, not at the far end of its room.
        text = f'startAngle="{bottom + BAR_TEXT_GAP + BAR_TEXT_SPAN}" endAngle="{bottom + BAR_TEXT_GAP}" direction="COUNTER_CLOCKWISE" align="END"'
        tap = f'startAngle="{top - 2 * BAR_ICON_GAP}" endAngle="{bottom + BAR_TEXT_GAP + BAR_TEXT_SPAN}"'
    ix, iy = polar(BAR_ICON_R, icon_at)
    body = f'''                <Condition>
                    <Expressions>
                        <Expression name="hasIcon"><![CDATA[[COMPLICATION.MONOCHROMATIC_IMAGE] != null]]></Expression>
                    </Expressions>
                    <Compare expression="hasIcon">
                        <PartImage x="{round(ix - BAR_ICON / 2)}" y="{round(iy - BAR_ICON / 2)}" width="{BAR_ICON}" height="{BAR_ICON}" tintColor="{LABEL_GREY}">
                            <Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]" />
                        </PartImage>
                    </Compare>
                </Condition>
                <PartText x="0" y="0" width="{FACE}" height="{FACE}">
                    <TextCircular centerX="{CX}" centerY="{FACE // 2}" width="{2 * BAR_TEXT_R}" height="{2 * BAR_TEXT_R}" {text} ellipsis="TRUE">
                        <Font family="SYNC_TO_DEVICE" size="21" weight="MEDIUM" slant="NORMAL" color="{BAR_TEXT}">
                            <Template>%s<Parameter expression="[COMPLICATION.TEXT]" /></Template>
                        </Font>
                    </TextCircular>
                </PartText>'''
    return f'''        <ComplicationSlot
            name="{name}"
            slotId="{slot_id}"
            displayName="@string/{display}"
            isCustomizable="TRUE"
            supportedTypes="RANGED_VALUE GOAL_PROGRESS SHORT_TEXT EMPTY"
            x="0" y="0" width="{FACE}" height="{FACE}">
            <Variant mode="AMBIENT" target="alpha" value="0" />
            <DefaultProviderPolicy {policy} />
            <BoundingArc centerX="{CX}" centerY="{FACE // 2}" width="{FACE}" height="{FACE}" thickness="{BAR_TAP_THICK}" {tap} />
            <Complication type="RANGED_VALUE">
{side_bar_arc(bottom, top, RANGE)}
{body}
            </Complication>
            <Complication type="GOAL_PROGRESS">
{side_bar_arc(bottom, top, GOAL)}
{body}
            </Complication>
            <Complication type="SHORT_TEXT">
{body}
            </Complication>
            <Complication type="EMPTY" />
        </ComplicationSlot>'''


def face():
    return f'''<WatchFace clipShape="CIRCLE" height="{FACE}" width="{FACE}">
    <Metadata key="CLOCK_TYPE" value="DIGITAL" />

    <!-- What the always-on screen shows besides the time and the BG circle, in the watch face editor -->
    <UserConfigurations>
{chr(10).join(f'        <BooleanConfiguration id="{c[0]}" displayName="@string/{c[1]}" defaultValue="{c[2]}" />' for c in (AOD_IOB_COB, AOD_INSULIN_NOW))}
    </UserConfigurations>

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
                <!-- A short reading (6.6→, 120→) larger; a long one (10.6→) at the size that still fits the ring -->
                <Condition>
                    <Expressions>
                        <Expression name="shortReading"><![CDATA[textLength([COMPLICATION.TEXT]) <= 4]]></Expression>
                    </Expressions>
                    <Compare expression="shortReading">
{text(25, 78, CIRCLE - 50, 82, 70, TEXT, "[COMPLICATION.TEXT]", weight="BOLD")}
                    </Compare>
                    <Default>
{text(30, 82, CIRCLE - 60, 76, 62, TEXT, "[COMPLICATION.TEXT]", weight="BOLD")}
                    </Default>
                </Condition>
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
{aod_choice(AOD_INSULIN_NOW, "InsulinNow", 0, 0, NOW_W, NOW_H, f'''                <PartImage x="0" y="0" width="{NOW_W}" height="{NOW_H}">
                    <Image resource="[COMPLICATION.SMALL_IMAGE]" />
                </PartImage>''', on_alpha=255)}
            </Complication>
            <Complication type="EMPTY" />
        </ComplicationSlot>

        <!-- Optional side bars: the phone battery on the left, the reservoir on the right -->
{side_slot(5, "SideLeft", "side_left", LEFT_BAR, True, f'primaryProvider="{PROVIDER}UploaderBatteryComplication" primaryProviderType="RANGED_VALUE" defaultSystemProvider="EMPTY" defaultSystemProviderType="EMPTY"')}

{side_slot(6, "SideRight", "side_right", RIGHT_BAR, False, f'primaryProvider="{PROVIDER}ReservoirComplication" primaryProviderType="RANGED_VALUE" defaultSystemProvider="EMPTY" defaultSystemProviderType="EMPTY"')}

    </Scene>
</WatchFace>
'''


if __name__ == "__main__":
    with open(sys.argv[1], "w", encoding="utf-8", newline="\n") as f:
        f.write(face())
