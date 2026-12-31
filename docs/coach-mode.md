# Coach mode

Coach mode is a second career in the game: instead of one player, you are the coach of a club side. You pick the eleven, set the batting order and name a captain, take the toss, watch and call the match ball by ball, work the week between fixtures, buy and sell players, hire a staff, and answer to a board that judges your season.

It is built to be played **by ear**. Every page has Back as its first control, one heading, and one choice per row with the title and the description read together. Messages are live regions, so they are spoken when they appear rather than waiting to be found.

## What it must never do

Two rules hold over every part of this mode, and every change to a shared file is defaulted so they cannot be broken by accident:

1. **Career mode is untouched.** A coach's data lives in its own files (`coaches.json`, `coach_season_<id>_<season>_<competition>.json`). Nothing in coach mode reads or writes `careers.json`, nothing in it touches the player's Resume slot, and every shared class gains its coach fields with a default (`MatchState.coachMode`, `CareerGenerator.generateClubs(user = null)`, `MatchScreen.weatherOverride`, `TournamentFixture.weather`).
2. **Nothing is decided where he cannot see it.** Every number that moves a rating, a mood or a result is said out loud on the page before it can bite, and no single thing is big enough to settle a match on its own.

## The shape of a career

- **Start**: a name, an age, a country and a state. He begins at club level, which is where career mode starts at school.
- **A season**: three competitions - a T20 league, a 50-over league and a three-day competition - against the other clubs of his state. Each fixture is made once, with its ground and its weather.
- **A match**: the card, the nets, the plan and the field plan, the toss, then the match itself. The match plays every ball itself; his page is the coach's panel, with the aggression dial and its per-player overrides.
- **The week**: training with one man on one part of his game (four points a season, more with a specialist coach), and the nets before a match.
- **The end of a season**: the board's verdict, jobs that come to him - a step up, a sideways move, a way back - a press conference, and the turn of the season, where the squad ages a year.
- **Between seasons**: the market (scouting real players from other clubs of his state, a trial, a signing, letting a man go), the staff (assistant, batting, bowling and fielding coaches), the auction, retentions and the right to match.

## The dugout

- **The dossier**: the side he plays next, read from the season - their record, their danger with the bat, their man with the ball, and the end to attack.
- **The plan**: one thing the side is trying to do for a match, judged afterwards against the competition's own average innings. A plan that comes off is worth one point of board confidence and one of reputation.
- **The field plan for a batter**: what the side does about one of their men, judged on what that man actually scored. It moves no rating, and the patch that adds it says so: the game keeps one field per side and gives a fielder's reach to that fielder, not to the man facing him.
- **Morale**: the dressing room, moved by results and by the one word he has with them before a match, worth one point of fielding at the extremes and said with its number every time.
- **Relationships**: each player's trust in him, moved by what he actually does - a week of training, a place in the eleven, being left out, being signed, a match won - worth one point either way.
- **The analyst** and **the workload book**: the season's own numbers, in sentences.

## Where it lives

| File | What it holds |
| --- | --- |
| `logic/Coach.kt` | the coach's profile and its repair |
| `logic/CoachSeason.kt` | the season's competitions, fixtures, table and record |
| `logic/CoachSelection.kt` | the eleven, the order and the captain |
| `logic/CoachTactics.kt` | the aggression dial and the per-player overrides |
| `logic/CoachProgress.kt` | reputation, the board, the objectives, the verdict |
| `logic/CoachOffers.kt` | the jobs that come to him |
| `logic/CoachPress.kt` | the coach's press conference |
| `logic/CoachRollover.kt` | the turn of a season and the ageing squad |
| `logic/CoachTraining.kt`, `CoachNets.kt` | the week and the session before a match |
| `logic/CoachWeather.kt` | the weather of a fixture |
| `logic/CoachDossier.kt`, `CoachPlan.kt`, `CoachFieldPlan.kt` | the dugout |
| `logic/CoachMorale.kt`, `CoachRelations.kt` | the room and the men in it |
| `logic/CoachAnalyst.kt`, `CoachWorkload.kt` | the numbers |
| `logic/CoachMarket.kt`, `CoachStaff.kt`, `CoachAuction.kt`, `CoachLeagueRules.kt` | the squad, the staff and the market |
| `ui/coach/` | the hub, the picking pages, match day, the nets, the market, the staff, the auction |

## The honest limits

- **The word at the break is the word in the dressing room before the match.** The match has no interval the coach can be handed, and changing the game's own match flow to invent one is not worth it.
- **The field plan per batter moves no rating**, for the reason above.
- **The nets and the plan are worth one point and nothing more.** That is the size they are on purpose: a session tilts a match, it does not settle it.
