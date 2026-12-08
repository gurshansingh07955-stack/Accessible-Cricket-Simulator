# Online matches (patch 195, server side)

The SERVER plays every ball with the same engine as the app. The two phones only send choices; the server turns them into outcomes, so nobody can fake a score, a stat or a rating.

## How a match goes
1. **Start:** a challenge accepted by a friend (rated), random matchmaking (rated), or a practice match against the computer (not rated; it needs no second player, so one phone can try the whole flow).
2. **TOSS:** the server flips the coin; the winner chooses bat or bowl (30 s, then it bats).
3. Each ball:
   - **BOWLER** (start of every over, the bowling side only, 20 s): keep the computer's pick or choose another bowler.
   - **DELIVERY** (the bowler, 45 s): angle, line, variation, speed and the length gesture.
   - **SHOT** (the batter, 30 s): sees the delivery, chooses footwork, shot and direction. Leave plays at once.
   - **TAP** (the batter): starts a 5-buzz timer when the shot answer arrives; tap on the fifth buzz.
   - The server resolves both choices with the engine and plays the ball.
4. **End:** the result is recorded; ratings change for rated matches; both players get a "match_result" event.

Every wait has a deadline. When it passes, the server acts for the slow player (an AI delivery, an AI shot, a missed swing) and counts a timeout. **Three timeouts in a row lose the match.** Leaving with the forfeit call loses the match too.

## Kept simple in this first version
Both sides play an automatic best eleven; the field is the computer captain's; no reviews or appeals (every dismissal stands); no rain; a tie stays a tie; formats T20, T10, five overs, one over. Matches live in the server's memory: a server restart ends the matches in progress (no rating change).

## Calls (all need Authorization: Bearer <token>)
| Call | Sends | Gets back |
|---|---|---|
| GET /api/match/teams | | teams (id, name), formats (key, name) |
| GET /api/match/active | | matchId or none |
| POST /api/match/practice | format, teamId, opponentTeamId? | matchId |
| POST /api/match/queue | format, teamId | waiting or matchId; GET /api/match/queue polls; POST /api/match/queue/cancel |
| POST /api/match/challenge | username, format, teamId | challengeId (lasts 3 minutes; the friend gets a match_challenge event) |
| GET /api/match/challenges | | incoming, outgoing |
| POST /api/match/challenge/accept | challengeId, teamId (a different team) | matchId |
| POST /api/match/challenge/decline, /cancel | challengeId | ok |
| GET /api/match/state?id=..&seq=.. | | the view for this player (see below), or changed:false |
| POST /api/match/toss | id, decision "bat"/"bowl" | ok |
| POST /api/match/bowler | id, bowlerId? | ok |
| POST /api/match/bowl | id, angle, line, variation, speedKmh, lengthFraction, maxLengthFraction, curveFraction | ok |
| POST /api/match/shot | id, footwork, shot, intent?, screenReader? | leadInMs, intervalMs, pulses |
| POST /api/match/tap | id, tapMs (from when the shot answer arrived) or missed:true | ok |
| POST /api/match/forfeit | id | ok |
| GET /api/leaderboard?limit=20 | | players: rank, username, rating, wins, losses, ties, matches |
| GET /api/profile?username=.. | | profile (your own if no username) |

Values: angle OVER_THE_WICKET / AROUND_THE_WICKET; line OUTSIDE_OFF, OFF_STUMP, MIDDLE_STUMP, LEG_STUMP, OUTSIDE_LEG; variation as in the app (the view lists the bowler's own, with speed ranges); footwork FRONT_FOOT / BACK_FOOT; shot and direction as the app's NamedShot and IntentDirection names (UP, DOWN, LEFT, RIGHT); lengthFraction 0 to 1 is the finger's place on the length gesture, maxLengthFraction the furthest it went, curveFraction -1 to 1 the swing curve.

## The view (GET /api/match/state)
phase (toss, bowler, delivery, shot, tap, finished), yourTurn, prompt (a sentence to read out), secondsLeft, score {runs, wickets, overs, balls}, target, innings, striker, nonStriker, bowler, lastBall, recent (last 6), role (batting or bowling), and by phase: bowlerOptions; variations (for the bowler's screen); delivery (for the batter, with a summary sentence) and timer {leadInMs, intervalMs, pulses}; result {text, winner, youWon, tie, forfeit, ratingChange} when finished. `seq` changes whenever something changes: poll about once a second and send the last seq to get a short "changed:false" answer.

## Timing without trusting the phone blindly
The phone starts its timer when the shot answer arrives and reports tapMs from there. The server knows how long really passed between sending that answer and getting the tap; the difference is the network trip, which must be small and steady. A report that does not fit is replaced by the server's own estimate, and over many balls a faked report shows as an uneven difference. Matches are checked quietly after they end: an uneven spread, many implausible reports, timing that is perfect almost every ball, or a bowling gesture that is perfect almost every ball are written to the `flags` table for a person to look at. Nothing is blocked automatically. This bounds cheating on timing; it cannot make it impossible, because only the phone knows exactly when the finger came down.

## Ratings
Elo, start 1000, K 32, only rated human matches. A forfeit counts as a loss. The same two players get at most 5 rated matches a day between them. Leaderboard: players with at least one rated match, by rating. Tables: users (rating, wins, losses, ties, matches_played), matches (the record), flags.

## Notifications (events)
match_challenge (data: challengeId, format), match_found (data: matchId), challenge_declined, match_result (data: matchId, text). They are read through GET /api/events like the friend events. Events now carry a `data` object.
