# Online play in the app (patch 196)

Home > **Online play** opens `OnlineFlow` (package `com.cricketsim.online`). The server is `https://cricket-hello.onrender.com` (`OnlineConfig.BASE_URL`); it is free hosting that sleeps when idle, so the first call after a quiet time can take about 20 seconds and the pages say so.

## Pages
- **Sign in / Create an account / I forgot my password.** Username (3 to 20 letters, numbers, underscore, starting with a letter) and password (8 or more). A new account shows a **recovery code once**; the player writes it down. The code resets a forgotten password and a new code replaces it. The session token is kept in the app's private preferences (`OnlineSession`).
- **Online play menu:** return to a match in progress, Play a random match, Practice against the computer, Friends, Challenges, Leaderboard, My profile, Sign out.
- **Choosing a match:** format (T20, T10, five overs, one over), then your team (any team in the game; an opponent must use a different team).
- **Random match:** waits in the queue (announces every 20 seconds; after 40 seconds it offers to play the computer instead).
- **Practice against the computer:** starts at once, not rated. One phone can try the whole flow.
- **Friends:** requests for you (accept or decline), your friends with online or offline, requests you sent (cancel), Find a player (search by the start of a username, send or accept a request), a friend's options (challenge, remove, block; remove and block ask first).
- **Challenges:** challenges for you (accept by choosing a team, or decline) and the ones you sent. A challenge lasts 3 minutes.
- **Leaderboard** and **My profile:** rating, rank, wins, losses, ties.

## Notifications
`OnlineEventWatcher` asks the server for events every 4.5 seconds on every online page. A new event plays a sound (menu sound for friend requests and answers, the appeal sound for a challenge, the coin for a match found, the celebration or the loss sound for a result), then after a short pause the sentence is announced for TalkBack. A match found opens the match. Not possible while the app is closed (that needs Google's push service); it waits until the app is opened.

## The live match (`OnlineMatchScreen`)
It asks the server for the match state about once a second and shows what this player must do:
- toss winner: Bat first or Bowl first; start of every over (bowling side): Keep the bowler or choose another;
- **bowling:** the ordinary bowling screen (`PitchingScreen`) with the new `onRawBowl` hook; the raw choices go to the server;
- **batting:** the ordinary batting screen (`BattingScreen`) with the new `onTimingStarted` and `onTimingResult` hooks: the shot is sent the moment the swing timer starts, and the signed error of the tap is sent when you tap. Leaving the ball is sent at once. Batting without gestures (the menu mode in Settings) works too;
- waiting: what the other player is doing, the last ball, the score; batters pick front or back foot for the next ball here; Leave match (asks first, and loses the match).
Each ball's description is announced. A finished match announces the result and the rating change.

## Not in this version
Choosing your own eleven, setting the field, reviews and appeals, rain, a rematch button, notifications with the app closed, changing a password while signed in.
