# Net practice (patches 135, 136 and 668)

Home > Net practice (placed before Settings). Batting practice (patch 135), bowling practice (patch 136) and fielding practice (patch 668).

## Batting practice
Net practice > Batting practice > Spin or Fast. Fast asks for a speed band (110 to 120, 120 to 130, 130 to 140, 140 to 150, 150 and above). Then the first and second batsman, chosen from the game's batsmen rated 90 or more (read live from the squads, so rating edits count). Then the instructions page, then the session.

- Spin bowlers: Kuldeep Yadav, Ravindra Jadeja, Rashid Khan, Sikandar Raza, Nathan Lyon, Adam Zampa. Fast bowlers: every pace bowler rated 90 or more. A bowler is chosen at random each over, never the same twice running.
- The batsmen take turns, an over each (six legal balls). Wides and no-balls do not count towards the six.
- Balls are real: footwork on "Face next ball" (or the Settings alternatives), then the real BattingScreen, then MatchEngine.simulateBall at the Settings difficulty. The state given to the engine never advances: a wicket is counted and the batter carries on.
- After every ball the coach speaks: the match's own ball summary, then footwork, shot choice and a timing fix (early or late). Before every ball, with "Coach tips" on, he names the foot and the shots that suit the ball.
- Stop practice gives a summary: runs, balls, outs, fours, sixes, perfect timings, shots that suited the ball, early or late habit.

## Bowling practice
Net practice > Bowling practice > Fast or Spin > choose the bowler (fast: every pace bowler rated 90 or more; spin: the six spinners above) > instructions > the session.

- The batsman is chosen at random from the 90-and-over batsmen, a new one every over (six legal balls). The computer batter plays exactly as in a T20 match (`BattingSystem.generateAiBattingDecision`, never leaving).
- The ball is bowled on the real PitchingScreen and resolved by MatchEngine.simulateBall at the Settings difficulty (so the Easy and Medium bad-shot wicket help applies).
- The user sets the field with the real FieldingScreen (presets, then moves). The Field rules button switches the practice between normal rules (at most 5 in the deep) and powerplay rules (at most 3). An illegal field makes every ball a no ball with a free hit after it, exactly as in a match, and the coach says so.
- While dragging the length, with "Coach tips" on, the game says the ball quality as it changes (Perfect Ball, Ideal Ball, Good Ball, Bad Ball, Very Bad Ball), and says it again when the length is set (it uses the speed on the slider at that moment). `PitchingScreen` has a new parameter `coach` (false in a match, so a match is unchanged).
- After every ball the coach gives the ball's quality, the length aimed for and the length bowled, and the two biggest losses of quality the game scores: where the drag ended (length), an overshoot pulled back (smoothness), a speed too high to control (speed). The summary names the bowler's biggest loss across the session.

## Fielding practice
Net practice > Fielding practice > Catches, Run outs, Stumpings or All three > choose your fielder (stumpings: your wicketkeeper) > instructions > the session.

- **It is the match's own chance page.** Each chance is the `CatchChance` the manual fielding already uses, so the phone's voice (who, where, his fielding rating, which way the ball comes), the buzzes, the swipe and the judgement are exactly a match's (`ui/match/ManualFieldingScreens.kt` `CatchScreen`, `logic/ManualFielding.kt`, `logic/FullFielding.kt`). Practice does not invent a second timing game.
- **A catch:** swipe up if it comes from straight on, left from the left, right from the right, on the last buzz. Three, four or five buzzes depending on how well the shot was timed.
- **A run out:** swipe down twice within a second, the first swipe on the last buzz.
- **A stumping:** swipe down once, on the last buzz.
- The gap between the buzzes follows the speed of the ball (105 to 150 kilometres an hour here), and the two-second grace after the last buzz is the match's (`ManualCatch.LATE_GRACE_MS`).
- **The fielder you pick takes every chance**, so a session is about the timing rather than about who the ball went to. A better fielder forgives more: the allowed distance from the last buzz is 0.30 + 0.004 x his fielding rating of one gap, the match's own window.
- **All three** deals catches, run outs and stumpings in one session: catches three times in six, run outs twice, stumpings once, never the same chance twice running. Stumpings in a mixed session go to the wicketkeeper of the chosen fielder's own side.
- After every chance the coach says whether it was taken, which way it came, the swipe it wanted, and whether the swipe was early, late, the wrong way or not there. Stop practice gives the tally by chance and the habit across the session (early, late, wrong way, no swipe).
- The chance page's way out is **Skip this one** (a match's is "Let the computer take it"); a skipped chance is counted as skipped and in nothing else.
- These chances come in a match only with Settings > Manual fielding on Half or Full manual; practice works whatever that setting says.

## Where things are
- `logic/NetPractice.kt`: the lists, the practice states, the deliveries (`deliveryFor`), the coach (`coachTip`, `feedback`, `bowlFeedback`) and the summaries.
- `ui/practice/NetPracticeScreens.kt`: `NetPracticeFlow` and every page.
- `logic/FieldingPractice.kt`: the fielding drills, the chances it deals, the coach and the summary. `ui/practice/FieldingPracticeScreens.kt`: its pages and its session.
- `NetPractice.NET_PRACTICE_ENABLED` switches the Home button off. `NetPractice.MIN_RATING` is the 90.

## Known limits
- Batting: the coach's tip is delivered through the "Field changes" slot of the delivery announcement, so the screen reader says "Field changes: Coach tip: ..." (a later patch can give it its own label).
- Fast bands use a stock delivery only (a slower ball would not fit a fast band).
- The practice ground is a balanced pitch with the bowler's national side in the field. Bowling practice has no powerplay switch other than the Field rules button.
- The live ball quality while dragging is the quality the ball would have at the length and speed at that moment; changing the speed afterwards can change it.
- Fielding practice deals no ball to stop (the stop is a Full manual chance in a match, not one of the three drills asked for).
- Fielding practice does not change Settings > Manual fielding; it always gives you the chance.
