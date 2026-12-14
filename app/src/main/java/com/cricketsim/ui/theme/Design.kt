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
 * THE SCALE IS WHAT THE APP ACTUALLY USES, not what it ought to use. There are nineteen spacing steps below, because the app
 * really does use nineteen - including five different gaps between 2 and 8 dp, and both 36 and 44. Naming them all is what
 * makes that visible in one place. Folding them into a smaller scale would change how the app looks, so it waits for a
 * decision about the look rather than happening inside a refactor.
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
    val s2 = 2.dp
    val s3 = 3.dp
    val s4 = 4.dp
    val s5 = 5.dp
    val s6 = 6.dp
    val s8 = 8.dp
    val s10 = 10.dp
    val s12 = 12.dp
    val s14 = 14.dp
    val s16 = 16.dp
    val s18 = 18.dp
    val s20 = 20.dp
    val s22 = 22.dp
    val s24 = 24.dp
    val s28 = 28.dp
    val s32 = 32.dp
    val s36 = 36.dp
    val s44 = 44.dp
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
