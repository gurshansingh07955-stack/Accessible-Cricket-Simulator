# Career: Resume my match did nothing (patch 180)

**Cause.** "Resume my match" found the competition by comparing the saved match's name with each competition's name. But the match screen is given the competition's name with ", match N, stage" added for every stage except the league stage (a knockout, a group or a domestic round), and that longer name is what the save keeps, so the names did not match. The code then used competition 0, found no fixture between the two teams there, and did nothing at all (no message, no screen). It showed whenever the half-played match was not in the first competition of the season, or not in its league stage.

**Fix.** `CareerSeason.resumeTarget` finds the competition and fixture: first the exact name the match screen was given (competition name plus the match suffix of each unplayed fixture between the two teams), then the competition whose name the saved name starts with, then any competition with an unplayed fixture between them. If none is found the Game play tab now says why ("This half-played match does not belong to a match left in your season... Use Discard the half-played match") instead of doing nothing. The saved match itself is unchanged, so a match saved earlier resumes now.

Not changed: the CrashGuard (a resumed match that crashes the game is discarded on the next start), the tournament's own resume.
