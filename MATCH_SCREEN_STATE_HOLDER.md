# The match screen's state: known debt, and the plan if it is ever paid

**Status: not started, on purpose. Do not start this until there is a reason.**

Written 10 December 2026, measured on commit a0b9ae58 (the commit that made the
match screen's split compile and build green). Re-checked 11 December 2026 at
head 5794863e: `ui/match/MatchScreen.kt` has not changed since a0b9ae58, so the
measurements below still describe the file.

Read this before touching `ui/match/MatchScreen.kt`'s parameter lists. It records
what is wrong with them, what fixing it would take, and what would be risked by
fixing it. Nothing here is a bug report: the screen works today.

## What is there now

`MatchScreen` holds 32 values with `by remember` (the match state, the commentary
list, the pending catch / run / appeal / review gates, the show flags, the notices)
and hands them, plus callbacks, to 11 composables of its own. Each is called once:

| composable | parameters |
| --- | --- |
| MatchTopPanels | 32 |
| MatchBody | 25 |
| MatchInningsPanels | 18 |
| MatchEndPanels | 16 |
| MatchGestureSurfaces | 15 |
| AppealGate | 9 |
| MatchFieldGate | 7 |
| CatchGate | 6 |
| RunGate | 5 |
| DrsReviewGate | 5 |
| FieldingReviewGate | 4 |

142 arguments per composition, and the same values are handed down again inside
each of them. Adding one piece of state means editing every composable that needs
it, in two places: the declaration and the call site.

## The second problem: reads from the last composition

It is not a remembered lambda; no `remember` block in the app stores one. It is
that the children compute the next state from the value they were composed with,
and hand the result back through a setter. Two updates landing in the same frame
therefore lose one, because the second is computed from the state before the first
was applied.

Places that do this, as they stood at a0b9ae58 (line numbers drift; the shape does
not):

- `onMatchState(MatchStateMachine.setOpeners(matchState, striker, nonStriker))` (1845)
- `onMatchState(MatchSimulation.completeWicketReplacement(matchState, batsman, stadium))` (1868)
- `onMatchState(MatchStateMachine.changeBowlerBeforeFirstBall(matchState, bowler))` (1882)
- `onMatchState(MatchStateMachine.selectBowler(matchState, bowler))` (1898)
- `onMatchState(MatchStateMachine.setFieldPlacements(matchState, placements))` (2001)
- `onMatchState(MatchStateMachine.resumeFromRainDelay(matchState))` (1752)
- `onMatchState(TestMatch.takeNewBall(matchState))` (1648)
- `onRecentCommentary((recentCommentary + line).takeLast(6))` (1642, and three siblings)

Those seven state paths and the commentary append are the whole of it.

## If it is ever paid: four stages, in this order

**Stage 1, the holder.** A `MatchScreenState` class holding those 32 values as
mutable state, built once in `remember`. Nothing uses it yet. Provably neutral,
because no call site changes. Proof: build green, structure check unchanged. No
device test needed.

**Stage 2, reads move onto the holder, one composable per patch,** smallest first
(FieldingReviewGate 4 up to MatchTopPanels 32). Mechanical: `matchState` plus
`onMatchState` become one `state` parameter, and `onMatchState(x)` becomes
`state.matchState = x`. Eleven small patches, each building on its own.

**Stage 3, the live read.** The snapshot computations above become holder methods
that read the live value when called, done in families (openers, bowler change,
field placements, wicket replacement, rain resume, new ball, commentary append).
This is the behaviour change. It is not neutral and must not be described as
neutral.

**Stage 4, cleanup.** Remove the setter plumbing stage 2 leaves behind, if stage 3
makes it dead.

## The risks, so they are not discovered late

1. `tools/check_match_screen.js` records the arguments each page is given. Stage 2
   changes what it records (32 named arguments become a holder), so each stage 2
   patch has to rewrite `tools/match_screen_snapshot.json` with `--write`. That
   means the structure check is not checking those patches. The substitute is to
   print the snapshot diff per patch and show that only argument names changed,
   with page order and words untouched. That is weaker than the check, and it
   should be said out loud rather than assumed.
2. Whether the lost update has a symptom in play is not known. If it does not, then
   stage 3 fixes something nobody can hear, and the cost of getting its semantics
   wrong is real. If a symptom does turn up, it will look like a state that
   reverted, or a screen that stayed on a stale value for one frame.

## When to do it

Only if a player-visible symptom appears on one of those seven paths, or a feature
needs to read the live state from inside one of those composables anyway. Stages 1
and 2 on their own make the file easier to change and are safe; stage 3 is a
decision, not a cleanup.
