# Online friends, blocking and notifications (patch 194)

Server side only so far (the app screens come next). Everything needs a signed-in player: header `Authorization: Bearer <token>`. Answers are JSON, `{"ok":true,...}` or `{"ok":false,"error":"code","message":"words the app can read out"}`.

| Call | Sends | Gets back |
|---|---|---|
| GET /api/friends | nothing | friends (id, username, displayName, online), incoming (requests to you), outgoing (requests you sent) |
| POST /api/friends/request | username | result "requested" or "accepted" (if they had already asked you), message |
| POST /api/friends/accept | username | message (the sender gets a "request_accepted" event) |
| POST /api/friends/decline | username | message (the sender is not told) |
| POST /api/friends/cancel | username | message |
| POST /api/friends/remove | username | message |
| POST /api/block, /api/unblock | username | message; blocking also ends a friendship; a blocked player cannot find you, ask you or challenge you |
| GET /api/blocks | nothing | blocked usernames |
| GET /api/users/search?q=ab | q (2 letters at least) | up to 10 players starting with it, each with relation: none, friend, requested, incoming |
| GET /api/events?after=N | after (last event number the phone has seen; -1 = just tell me the latest number) | lastId, events: id, kind, from (a username), createdAt |

Error codes: user_not_found (404), that_is_you (400), cannot_request (403, also used when blocked, so a block is not revealed), already_friends (409), already_requested (409), no_request (404), not_friends (404), search_too_short (400), too_many_requests (429), not_signed_in (401).
Limits: 120 calls a minute per player; 20 friend requests an hour.

## Notifications (how the phone will speak and play a sound)
`events` rows are kept for 14 days. Kinds so far: `friend_request` (someone asked you), `request_accepted` (someone accepted you). Match kinds (a challenge, a match found) come with matches.
The phone asks `GET /api/events?after=<last id it saw>` every 4 or 5 seconds while the Online screens are open. For each new event it shows a message, speaks it for TalkBack (an announcement, not a focus change) and plays a short sound (a different one for a match event). The first time, it asks with `after=-1` to learn the latest number so old events are not announced again.
Not possible without a Firebase project: a notification when the app is closed (that needs Google's push service). It will arrive the next time the app is opened.

## Presence
`users.last_seen` is updated on every signed-in call (at most every 30 seconds). A friend is "online" if seen within the last 2 minutes.

## Tables made automatically
`friendships` (user_a < user_b, status pending or accepted, requested_by), `blocks`, `events`.

## Planned next: matches and random matchmaking
- Challenge a friend: an event `match_challenge` is sent; they accept or decline; when accepted the server creates the match.
- Random matchmaking: a player joins a queue for a format; the server pairs the two longest-waiting players (by rating once there is one); both get a `match_found` event and a match id.
- The match itself runs on the server (same engine), with the protocol in ONLINE_MODE_PLAN.md.
