package com.cricketsim.ui.theme

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Patch 396: the numbers the app's layout is made of, in one place.
 *
 * WHY THIS FILE EXISTS. Theme.kt already decided every colour and every text size. Everything else - the gap under a
 * heading, the height of a button, the rounding of a card, the width a page is allowed to reach - was written as a literal
 * in whichever screen happened to need it: 1430 of them across 73 files, in 34 different values. Changing how the app looks
 * meant finding all of them first.
 *
 * Now each of those values has a name here, and the screens use the name. To make the app roomier, change one step in
 * [Space] and every screen that uses that step moves with it. Nothing else has to be found, and nothing else can drift.
 *
 * THE OTHER HALF. Colours and text sizes are in Theme.kt, in this same package. Between the two files, every colour, every
 * text size, every spacing value, every corner, every line width and every minimum touch target in the app is decided here
 * and nowhere else. No screen writes a raw .dp or .sp any more.
 *
 * THE SCALE IS EIGHT STEPS (patch 402). It used to be nineteen, because that is how many the app really used: five different
 * gaps between 2 and 8 dp, and both 36 and 44 for the same section break. Naming them all is what made that visible, and he
 * has since said he does not mind how it looks as long as nothing is harder to use, so they are collapsed onto 4, 8, 12, 16,
 * 24, 32, 40 and 48. Every step moved UP to the next one and never down, so nothing is tighter than it was: 2, 3 and 4 became
 * 4; 5, 6 and 8 became 8; 10 and 12 became 12; 14 and 16 became 16; 18, 20, 22 and 24 became 24; 28 and 32 became 32; 36 became
 * 40; 44 became 48. The three steps that carried most of the app - 8, 12 and 16, nine hundred places between them - did not
 * move at all. Rounding up rather than down is deliberate: a page that is slightly roomier is easier to read than one that is
 * slightly tighter, and this app is read by ear and by low vision.
 *
 * THE NAMES. Space and Touch are safe to import anywhere. The others are deliberately not called Stroke, Size, Measure,
 * Radius or Type, because Compose and Java already own all five of those names and one of them - Stroke, in HomeScreen -
 * was already imported in a file that draws. A token that cannot collide cannot break a file that adds a Compose import later.
 *
 * TOUCH TARGETS. [Touch.minimum] is 48 dp, the smallest a target may be: WCAG 2.5.5 asks for 44, Android's own guidance for
 * 48. [Touch.comfortable] is 56 dp, which is what nearly every button in the app already used, so naming it changes nothing
 * on screen. Material's own controls carry a 48 dp touch area whether or not they look that tall.
 *
 * WHY dp AND NOT sp. Spacing in dp does not grow when the phone's font size is turned up, which is the right behaviour for
 * gaps: text grows, the space around it stays predictable, and a container sized by its content grows with its text. The
 * places where that matters - buttons that must stay tappable at any font size - are sized with heightIn(min = ...), never
 * with a fixed height, so a large font makes them taller rather than clipping them.
 */

/** Every gap, padding and spacer in the app. The name is the step; the value is what the step is worth today. */
object Space {
    val s0 = 0.dp
    val s4 = 4.dp
    val s8 = 8.dp
    val s12 = 12.dp
    val s16 = 16.dp
    val s24 = 24.dp
    val s32 = 32.dp
    val s40 = 40.dp
    val s48 = 48.dp
}

/**
 * The smallest a thing a finger or a TalkBack cursor has to hit may be, and the heights the app's buttons use.
 * minimum = 48 dp is the floor; everything else is a deliberate step above it.
 */
object Touch {
    val minimum = 48.dp
    val medium = 52.dp
    val comfortable = 56.dp
    val large = 64.dp
    val huge = 72.dp
}

/** Corner rounding. */
object Corners {
    val medium = 12.dp
    val large = 16.dp
    val xlarge = 20.dp
}

/** Line widths: a hairline rule, and the border drawn around a card. */
object LineWidth {
    val hairline = 1.dp
    val medium = 1.5.dp
}

/** How wide a page is allowed to get on a tablet, where a full-width line of text would be unreadable. */
object PageWidth {
    val narrow = 520.dp
    val reading = 560.dp
}

/** Sizes of things that are pictures rather than space: the app's ball mark, a team logo, a profile photo. */
object PictureSize {
    val mark = 56.dp
    val logo = 96.dp
    val photo = 120.dp
}

/** Text settings the app sets for itself rather than taking from the type scale in Theme.kt. */
object Tracking {
    /** Wide letter spacing, used on the short all-capitals headings. */
    val wide = 3.sp
}
