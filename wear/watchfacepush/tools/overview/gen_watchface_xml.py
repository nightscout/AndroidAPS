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

The age of the reading ("3m ago") is not in the picture: the face writes it under the reading, from a count the
watch keeps, in both modes. So it is right at the moment the watch wakes; an age in the picture was as old as the
picture, because the wear app does not run while the watch sleeps.

In ambient mode the picture is hidden. In its place the reading is shown as text, in white, inside the same ring
as a picture: the ring, the trend mark, the running-mode arrow, the SMB mark and the delta
(GlucoseCircleAmbientComplication sends them, and the age). IOB, COB and the insulin-now line stay, each unless the
wearer switched it off in the watch face editor (AOD_IOB_COB, AOD_INSULIN_NOW). The side slots go.
"""
import math
import sys

FACE = 450

# The circle picture. The renderer draws the ring 126 units across in a square of 150 units.
CIRCLE = 260
CX, CY = 225, 192
SX, SY = CX - CIRCLE // 2, CY - CIRCLE // 2
# The ring picture of the ambient mode is dimmer than the awake circle: the screen is on all the time
AMBIENT_RING_ALPHA = 200
# The reading the face writes inside the ring in ambient mode: the font size for a short reading and for a longer
# one, and the middle of its line from the top of the circle slot. OverviewFace in the wear app has the same numbers.
# The middle is where the picture has the reading while the watch is awake, and the sizes are the picture's: its
# reading is 50 overview dp (87 px here), and a reading of four signs, as 10.4, shrinks to about 75 px to stay
# clear of the ring.
READING_SHORT_MAX, READING_SHORT_SIZE, READING_LONG_SIZE, READING_MIDDLE_Y = 3, 87, 75, 127
# Half the height of the reading's line, for a font size
READING_HALF = lambda size: round(size * 0.59)
# The age of the reading, written by the face in both modes: the third line of the circle, under the reading. The
# picture keeps this room free (GlucoseCircleRenderer.drawTexts): its lines are 17 overview dp, and one dp is
# CIRCLE / 150 px. The colour is the renderer's MUTED.
AGE_Y, AGE_H, AGE_SIZE = 171, 34, 29
AGE_COLOR = "#ffcac4d0"
# A long age has a smaller font, so it stays clear of the ring. The system writes the count in the language of the
# watch, and its length is not the same in each language: "15m ago" is 7 signs, the Norwegian "15 m siden" is 10 and
# the Danish "15 min. siden" is 13. On a Galaxy Watch5, 9 signs at 29 px are 121 px wide, and the ring leaves about
# 148 px at this line. Each pair is (more signs than, font size), the longest first: the face takes the first rule
# that is true.
AGE_SMALLER = ((11, 23), (9, 26))

# The tap area over the running-mode arrow and the SMB mark, on the left of the ring (140° to 215° at 59 units)
MODE_X, MODE_Y, MODE_W, MODE_H = 104, 122, 58, 152

# The rows under the circle
ROW_Y = 306
IOB_X, COB_X, ROW_W = 70, 230, 150
NOW_W, NOW_H = 290, 36          # InsulinNowRenderer.WIDTH, HEIGHT
NOW_X, NOW_Y = (FACE - NOW_W) // 2, 385

# The side bars, out at the edge as on Samsung's own faces: a thick arc filled from the bottom up, the icon just
# above its top end and the value along the edge under its bottom end. Angles clockwise from 12 o'clock, as Watch
# Face Format counts them. A little shorter and thinner than the bars of Samsung's faces: the arc 32° long around
# 3 and 9 o'clock (right 69° to 101°, left 259° to 291°) and 16 px thick, its outer side 215.5 px from the centre.
# The icon and the value are close to its ends. A complication with a title (the target complication with a temp
# target: the time that is left) shows the title in the place of the icon, along the edge as the value.
BAR_R, BAR_THICK = 207.5, 16
RIGHT_BAR, LEFT_BAR = (69, 101), (259, 291)
# The icon's outer side 220 px from the centre, 5 px inside the screen: further out a round screen cuts it
BAR_ICON, BAR_ICON_R, BAR_ICON_GAP = 24, 208, 8.5
BAR_TEXT_R, BAR_TEXT_SPAN, BAR_TEXT_GAP = 208, 36, 5.5
# The room for the title over the bar: it ends before the time at the top of the face
BAR_TITLE_SPAN = 30
# The tap area: a box with round ends at each side of the face, from the title or the icon over the bar to the value
# under it. It was a band along the edge, 56 px thick. Taps sent to a Galaxy Watch5 showed that the band took the
# taps from the edge to 50 px in, about 25 dp, and that the next 45 px in, to the BG circle, took none. That was
# hard to hit on a 40 mm watch. The box is as wide as that free room: it ends 1 px before the slot of the circle.
# At its lower end it lies over the empty margin of IOB and COB, as the band did, and not over their numbers.
BAR_TAP_W = SX - 1
BAR_TAP_Y, BAR_TAP_H = 70, 300
BAR_TAP_ROUND = BAR_TAP_W // 2
BAR_TRACK = "#ff262626"
BAR_FILL = "#ffbdbdbd"
# The side bar values are secondary: grey and lighter than IOB and COB
BAR_TEXT = "#ffb0b0b0"
RANGE = ("clamp(([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) / "
         "([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN]), 0, 1)")
GOAL = "clamp([COMPLICATION.GOAL_PROGRESS_VALUE] / [COMPLICATION.GOAL_PROGRESS_TARGET_VALUE], 0, 1)"

IOB_COLOR = "#ff64b5f6"     # GeneralColors.iobPrediction, dark
COB_COLOR = "#ffffa74d"     # the carbs colour of the overview, dark
# The side bar icon: a little darker than its value
BAR_ICON_COLOR = "#ffa8a8a8"
TEXT = "#ffffffff"
TEXT_AMBIENT = "#ffbdbdbd"

# The name over the IOB and COB value
LABEL_H = 24
LABEL_SIZE = 19
# The unit after the IOB and COB value: smaller, grey and not bold, as on the phone's overview (valueWithSmallUnit).
# Watch Face Format does not put two font sizes in one Text on the same baseline (a smaller unit stood higher than
# the bottom of the number), so the number and the unit are two texts side by side. The unit's box is placed so
# that both baselines meet: a text sits in the middle of its box, and with Roboto the baseline is about 0.34 x the
# font size below the middle (ascent 0.93, descent 0.24).
VALUE_SIZE = 38
VALUE_H = 44
UNIT_SIZE = 22
UNIT_H = 28
UNIT_COLOR = BAR_TEXT
UNIT_Y = round(VALUE_H / 2 + 0.34 * VALUE_SIZE - UNIT_H / 2 - 0.34 * UNIT_SIZE)
# The number and the unit are centred together under the name. Watch Face Format cannot measure a text, so the place
# where the number ends and the unit starts is worked out from the number of characters (see split): a digit of the
# bold 38 px font is about 21.5 px wide (measured on a Galaxy Watch5), the decimal mark about 8 px, and the unit
# about 14 px. Between the number and the unit a fixed gap, as on the phone. UNIT_X is that place before the watch
# has worked it out.
DIGIT_W = 21.5
MARK_W = 8
UNIT_W = 14
UNIT_GAP = 3
UNIT_X = 100
NUMBER = "[COMPLICATION.TEXT]"
LENGTH = f"textLength({NUMBER})"


def split(number_width):
    """Where a number [number_width] wide ends, so that it is centred together with its unit."""
    return f"clamp({ROW_W / 2} + ({number_width} - {UNIT_GAP + UNIT_W}) / 2, 0, {ROW_W - UNIT_GAP - UNIT_W})"


# IOB always has one decimal mark ("1.86"), COB has none ("53")
IOB_SPLIT = split(f"{DIGIT_W} * ({LENGTH} - 1) + {MARK_W}")
COB_SPLIT = split(f"{DIGIT_W} * {LENGTH}")
# The IOB unit is translated and can be longer ("IE"), so its provider sends it apart, in the title. The COB provider
# sends only the COB number; its unit is "g" as the phone sends it (not translated), and its title is the carbs for
# later ("45 g later"), shown in the place of the "COB" name as on the phone.
IOB_UNIT = '%s<Parameter expression="[COMPLICATION.TITLE]" />'
COB_UNIT = "g"

# In ambient mode IOB, COB and insulin now stay, but dimmer: the screen is on all the time
AMBIENT_ALPHA = 165

# What the always-on screen shows besides the time and the BG circle: two on/off switches in the watch face editor,
# which a watch shows in its own editor (a list choice it showed without its options). The side bars never show
# there. (id, string resource, default)
AOD_IOB_COB = ("aodIobCob", "aod_iob_cob", "TRUE")
AOD_INSULIN_NOW = ("aodInsulinNow", "aod_insulin_now", "TRUE")

PROVIDER = "AAPS_WEAR_APP_ID/app.aaps.wear.complications."
# The screen that a tap on the time opens. The build puts the id of the wear app in the place of AAPS_WEAR_APP_ID,
# as for the complications.
SCENE_PICKER = "AAPS_WEAR_APP_ID/app.aaps.wear.interaction.actions.ScenePickerActivity"


def text(x, y, w, h, size, color, expression, weight="NORMAL"):
    return f'''                <PartText x="{x}" y="{y}" width="{w}" height="{h}">
                    <Text align="CENTER" ellipsis="TRUE">
                        <Font family="SYNC_TO_DEVICE" size="{size}" weight="{weight}" slant="NORMAL" color="{color}">
                            <Template>%s<Parameter expression="{expression}" /></Template>
                        </Font>
                    </Text>
                </PartText>'''


def age_rules():
    """One rule for each smaller font size of the age, see [AGE_SMALLER]."""
    return "\n".join(
        f'                        <Expression name="ageOver{signs}"><![CDATA[textLength([COMPLICATION.TITLE]) > {signs}]]></Expression>'
        for signs, _ in AGE_SMALLER)


def age_texts():
    """The age in each smaller font size, see [AGE_SMALLER]."""
    return "\n".join(f'''                    <Compare expression="ageOver{signs}">
{text(40, AGE_Y, CIRCLE - 80, AGE_H, size, AGE_COLOR, "[COMPLICATION.TITLE]")}
                    </Compare>''' for signs, size in AGE_SMALLER)


def value_with_unit(unit, split):
    """A value and its unit: the number white and bold, right aligned up to [split], and the unit smaller and grey
    [UNIT_GAP] after it, on the same baseline. [unit] is words, or a Parameter; a Template must hold a Parameter, so
    words go straight into the Font, on its line: Watch Face Format keeps the spaces around words (a "g" after the
    indent of a new line became too long for its box and showed as "...")."""
    unit_content = f"<Template>{unit}</Template>" if "<Parameter" in unit else unit
    return f'''                <PartText x="0" y="0" width="{UNIT_X}" height="{VALUE_H}">
                    <Transform target="width" value="{split}" />
                    <Text align="END" ellipsis="TRUE">
                        <Font family="SYNC_TO_DEVICE" size="{VALUE_SIZE}" weight="BOLD" slant="NORMAL" color="{TEXT}">
                            <Template>%s<Parameter expression="{NUMBER}" /></Template>
                        </Font>
                    </Text>
                </PartText>
                <PartText x="{UNIT_X}" y="{UNIT_Y}" width="{ROW_W - UNIT_X}" height="{UNIT_H}">
                    <Transform target="x" value="{split} + {UNIT_GAP}" />
                    <Text align="START" ellipsis="TRUE">
                        <Font family="SYNC_TO_DEVICE" size="{UNIT_SIZE}" weight="NORMAL" slant="NORMAL" color="{UNIT_COLOR}">{unit_content}</Font>
                    </Text>
                </PartText>'''


def aod_choice(config, name, x, y, w, h, inner):
    """[inner] as it is while awake, and in ambient mode as the wearer chose: dimmer ([AMBIENT_ALPHA]) or hidden.
    Watch Face Format has no expression for a choice, so the parts are there twice, once in each option. The group
    is at [x], [y]; the options inside it at 0, 0, as a group's place counts from its parent."""
    def option(value, alpha):
        return f'''<BooleanOption id="{value}">
                    <Group name="{name}{value.title()}" x="0" y="0" width="{w}" height="{h}">
                        <Variant mode="AMBIENT" target="alpha" value="{alpha}" />
{inner}
                    </Group>
                </BooleanOption>'''
    # In a group: a complication may hold a group, but not a choice itself
    return f'''                <Group name="{name}" x="{x}" y="{y}" width="{w}" height="{h}">
                <BooleanConfiguration id="{config[0]}">
                {option("TRUE", AMBIENT_ALPHA)}
                {option("FALSE", 0)}
                </BooleanConfiguration>
                </Group>'''


def label(color, words, x=0, y=0, indent=16):
    """The name over a value, in the value's colour. [words] is the name, or a Template."""
    pad = " " * indent
    return f'''{pad}<PartText x="{x}" y="{y}" width="{ROW_W}" height="{LABEL_H}">
{pad}    <Text align="CENTER" ellipsis="TRUE">
{pad}        <Font family="SYNC_TO_DEVICE" size="{LABEL_SIZE}" weight="BOLD" slant="NORMAL" color="{color}">{words}</Font>
{pad}    </Text>
{pad}</PartText>'''


def cob_label():
    """"COB", or in its place the carbs for later ("45 g later") as on the phone: the title of the COB provider."""
    return f'''                <Condition>
                    <Expressions>
                        <Expression name="later"><![CDATA[textLength([COMPLICATION.TITLE]) > 0]]></Expression>
                    </Expressions>
                    <Compare expression="later">
{label(COB_COLOR, '<Template>%s<Parameter expression="[COMPLICATION.TITLE]" /></Template>')}
                    </Compare>
                    <Default>
{label(COB_COLOR, "COB")}
                    </Default>
                </Condition>'''


def cob_slot(slot_id):
    """COB: as [iob_slot], but the name is in the slot, as the provider's title can take its place."""
    return f'''        <!-- COB -->
        <ComplicationSlot
            name="COB"
            slotId="{slot_id}"
            displayName="COB"
            isCustomizable="FALSE"
            supportedTypes="SHORT_TEXT EMPTY"
            x="{COB_X}" y="{ROW_Y}" width="{ROW_W}" height="{LABEL_H + VALUE_H}">
            <DefaultProviderPolicy
                primaryProvider="{PROVIDER}OverviewCobComplication"
                primaryProviderType="SHORT_TEXT"
                defaultSystemProvider="EMPTY"
                defaultSystemProviderType="EMPTY" />
            <BoundingBox x="0" y="0" width="{ROW_W}" height="{LABEL_H + VALUE_H}" />
            <Complication type="SHORT_TEXT">
{aod_choice(AOD_IOB_COB, "COBLabel", 0, 0, ROW_W, LABEL_H, cob_label())}
{aod_choice(AOD_IOB_COB, "COBValue", 0, LABEL_H, ROW_W, VALUE_H, value_with_unit(COB_UNIT, COB_SPLIT))}
            </Complication>
            <Complication type="EMPTY">
{aod_choice(AOD_IOB_COB, "COBLabelEmpty", 0, 0, ROW_W, LABEL_H, label(COB_COLOR, "COB"))}
            </Complication>
        </ComplicationSlot>'''


def iob_slot(slot_id):
    """IOB: a coloured name and the value with its unit, fixed. The phone's overview shows them the same way. The
    name is always "IOB", so it is a part of the face, over the slot."""
    return f'''        <!-- IOB -->
{aod_choice(AOD_IOB_COB, "IOBLabel", 0, 0, FACE, FACE, label(IOB_COLOR, "IOB", x=IOB_X, y=ROW_Y, indent=8))}
        <ComplicationSlot
            name="IOB"
            slotId="{slot_id}"
            displayName="IOB"
            isCustomizable="FALSE"
            supportedTypes="SHORT_TEXT EMPTY"
            x="{IOB_X}" y="{ROW_Y + LABEL_H}" width="{ROW_W}" height="{VALUE_H}">
            <DefaultProviderPolicy
                primaryProvider="{PROVIDER}OverviewIobComplication"
                primaryProviderType="SHORT_TEXT"
                defaultSystemProvider="EMPTY"
                defaultSystemProviderType="EMPTY" />
            <BoundingBox x="0" y="0" width="{ROW_W}" height="{VALUE_H}" />
            <Complication type="SHORT_TEXT">
{aod_choice(AOD_IOB_COB, "IOBValue", 0, 0, ROW_W, VALUE_H, value_with_unit(IOB_UNIT, IOB_SPLIT))}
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
    d = round(2 * BAR_R)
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


def edge_text(arc, expression, indent):
    """A text along the edge, on the circle of the side bars. [arc] is where it starts and ends, and its direction."""
    pad = " " * indent
    return f'''{pad}<PartText x="0" y="0" width="{FACE}" height="{FACE}">
{pad}    <TextCircular centerX="{CX}" centerY="{FACE // 2}" width="{2 * BAR_TEXT_R}" height="{2 * BAR_TEXT_R}" {arc} ellipsis="TRUE">
{pad}        <Font family="SYNC_TO_DEVICE" size="21" weight="MEDIUM" slant="NORMAL" color="{BAR_TEXT}">
{pad}            <Template>%s<Parameter expression="{expression}" /></Template>
{pad}        </Font>
{pad}    </TextCircular>
{pad}</PartText>'''


def side_slot(slot_id, name, display, bar, left, policy):
    """A side bar at the edge: the arc for a value with a range, the icon or the title over it, the value along the
    edge under it. The slot covers the face, so the arc and the texts can use the face's centre. Hidden in ambient
    mode."""
    a0, a1 = bar
    tap_x = 0 if left else FACE - BAR_TAP_W
    if left:
        bottom, top = a0, a1
        icon_at = top + BAR_ICON_GAP
        # Counter-clockwise as text on the lower half of a circle, so the letters stand upright: read from the top
        # down on this side. Clockwise would set them on their heads here.
        text_arc = f'startAngle="{bottom - BAR_TEXT_GAP}" endAngle="{bottom - BAR_TEXT_GAP - BAR_TEXT_SPAN}" direction="COUNTER_CLOCKWISE" align="START"'
        # The title is on the upper half of the circle, where clockwise text stands upright: read from the bar up
        title_arc = f'startAngle="{top + BAR_TEXT_GAP}" endAngle="{top + BAR_TEXT_GAP + BAR_TITLE_SPAN}" direction="CLOCKWISE" align="START"'
    else:
        bottom, top = a1, a0
        icon_at = top - BAR_ICON_GAP
        # Read from the bottom up: counter-clockwise on the right side. The text runs toward the bar, so it is
        # aligned to its end: a short value then stands right under the bar, not at the far end of its room.
        text_arc = f'startAngle="{bottom + BAR_TEXT_GAP + BAR_TEXT_SPAN}" endAngle="{bottom + BAR_TEXT_GAP}" direction="COUNTER_CLOCKWISE" align="END"'
        # Read down to the bar, and aligned to that end as the value is
        title_arc = f'startAngle="{top - BAR_TEXT_GAP - BAR_TITLE_SPAN}" endAngle="{top - BAR_TEXT_GAP}" direction="CLOCKWISE" align="END"'
    ix, iy = polar(BAR_ICON_R, icon_at)
    body = f'''                <Condition>
                    <Expressions>
                        <Expression name="hasTitle"><![CDATA[[COMPLICATION.TITLE] != null]]></Expression>
                        <Expression name="hasIcon"><![CDATA[[COMPLICATION.MONOCHROMATIC_IMAGE] != null]]></Expression>
                    </Expressions>
                    <Compare expression="hasTitle">
{edge_text(title_arc, "[COMPLICATION.TITLE]", 24)}
                    </Compare>
                    <Compare expression="hasIcon">
                        <PartImage x="{round(ix - BAR_ICON / 2)}" y="{round(iy - BAR_ICON / 2)}" width="{BAR_ICON}" height="{BAR_ICON}" tintColor="{BAR_ICON_COLOR}">
                            <Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]" />
                        </PartImage>
                    </Compare>
                </Condition>
{edge_text(text_arc, "[COMPLICATION.TEXT]", 16)}'''
    return f'''        <ComplicationSlot
            name="{name}"
            slotId="{slot_id}"
            displayName="@string/{display}"
            isCustomizable="TRUE"
            supportedTypes="RANGED_VALUE GOAL_PROGRESS SHORT_TEXT EMPTY"
            x="0" y="0" width="{FACE}" height="{FACE}">
            <Variant mode="AMBIENT" target="alpha" value="0" />
            <DefaultProviderPolicy {policy} />
            <BoundingRoundBox x="{tap_x}" y="{BAR_TAP_Y}" width="{BAR_TAP_W}" height="{BAR_TAP_H}" cornerRadius="{BAR_TAP_ROUND}" />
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

        <!-- Time, also in ambient mode. A tap on it opens the scene picker of the wear app: the face has no free
             complication slot for that, and a group can start an app without one. -->
        <Group name="Time" x="75" y="12" width="300" height="58">
            <Launch target="{SCENE_PICKER}" />
            <DigitalClock x="0" y="0" width="300" height="58">
                <TimeText align="CENTER" format="hh:mm" hourFormat="SYNC_TO_DEVICE"
                    x="0" y="0" width="300" height="58">
                    <Font color="#ffffffff" family="SYNC_TO_DEVICE" size="48" slant="NORMAL" weight="MEDIUM" />
                </TimeText>
            </DigitalClock>
        </Group>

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

        <!-- The age of the reading in both modes, and the ambient reading with its ring. It also gets the taps on
             the circle. After the circle picture, so the age is drawn over it. -->
        <ComplicationSlot
            name="GlucoseCircleAmbient"
            slotId="1"
            displayName="Glucose circle always-on"
            isCustomizable="FALSE"
            supportedTypes="LONG_TEXT EMPTY"
            x="{SX}" y="{SY}" width="{CIRCLE}" height="{CIRCLE}">
            <DefaultProviderPolicy
                primaryProvider="{PROVIDER}circle.GlucoseCircleAmbientComplication"
                primaryProviderType="LONG_TEXT"
                defaultSystemProvider="EMPTY"
                defaultSystemProviderType="EMPTY" />
            <BoundingOval x="0" y="0" width="{CIRCLE}" height="{CIRCLE}" />
            <Complication type="LONG_TEXT">
                <!-- Only in ambient mode: the ring and the reading. -->
                <Group name="ambientCircle" x="0" y="0" width="{CIRCLE}" height="{CIRCLE}" alpha="0">
                <Variant mode="AMBIENT" target="alpha" value="255" />
                <!-- The ring of the circle as a picture without the reading: the same ring, trend mark, running-mode
                     arrow, SMB mark and delta as while awake. It comes with the reading, as the complication's small
                     image. A long text, not a short one: Watch Face Format gives a face the small image of a long
                     text, and of a short text only a one-colour icon. The icon is named here too: a Galaxy Watch5
                     drew the small image only in the build that had both, and it draws the picture, not the icon. -->
                <PartImage x="0" y="0" width="{CIRCLE}" height="{CIRCLE}" tintColor="{TEXT_AMBIENT}">
                    <Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]" />
                </PartImage>
                <PartImage x="0" y="0" width="{CIRCLE}" height="{CIRCLE}" alpha="{AMBIENT_RING_ALPHA}">
                    <Image resource="[COMPLICATION.SMALL_IMAGE]" />
                </PartImage>
                <!-- A short reading (6.6, 120) as large as in the awake picture; a long one (10.6) at the size
                     the picture shrinks it to, so it still fits the ring. The
                     wear app draws the line through an old reading into the ring picture, at this place and for
                     these sizes: OverviewFace in the wear app has the same numbers. -->
                <Condition>
                    <Expressions>
                        <Expression name="shortReading"><![CDATA[textLength([COMPLICATION.TEXT]) <= {READING_SHORT_MAX}]]></Expression>
                    </Expressions>
                    <Compare expression="shortReading">
{text(25, READING_MIDDLE_Y - READING_HALF(READING_SHORT_SIZE), CIRCLE - 50, 2 * READING_HALF(READING_SHORT_SIZE), READING_SHORT_SIZE, TEXT, "[COMPLICATION.TEXT]", weight="BOLD")}
                    </Compare>
                    <Default>
{text(30, READING_MIDDLE_Y - READING_HALF(READING_LONG_SIZE), CIRCLE - 60, 2 * READING_HALF(READING_LONG_SIZE), READING_LONG_SIZE, TEXT, "[COMPLICATION.TEXT]", weight="BOLD")}
                    </Default>
                </Condition>
                </Group>
                <!-- In both modes: the age of the reading, as the watch counts it. Not before the first reading.
                     A long age, as "15 min. siden", has a smaller font: the first rule that is true is used.
                     The rules for the length are in a group of their own, with the usual size as their default.
                     In one list with "hasAge" a Galaxy Watch5 showed no age at all after the face was loaded
                     with a short age: it then took no rule. So a rule that is not ready gives the usual size. -->
                <Condition>
                    <Expressions>
                        <Expression name="hasAge"><![CDATA[[COMPLICATION.TITLE] != null]]></Expression>
                    </Expressions>
                    <Compare expression="hasAge">
                <Group name="age" x="0" y="0" width="{CIRCLE}" height="{CIRCLE}">
                <Condition>
                    <Expressions>
{age_rules()}
                    </Expressions>
{age_texts()}
                    <Default>
{text(40, AGE_Y, CIRCLE - 80, AGE_H, AGE_SIZE, AGE_COLOR, "[COMPLICATION.TITLE]")}
                    </Default>
                </Condition>
                </Group>
                    </Compare>
                </Condition>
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

{iob_slot(2)}

{cob_slot(3)}

        <!-- Insulin now, or why the loop gives none: the line of the overview's insulin-now chip, as a centred
             picture the wear app draws, with the SMB in the insulin colour; Watch Face Format cannot centre an icon
             with a text, nor give a text two colours. In ambient mode the face dims it, as IOB and COB: a picture
             that the wear app drew again in dimmer colours came a moment after the other parts had dimmed. One
             picture for both modes: a face has 8 slots at most. -->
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
                </PartImage>''')}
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
