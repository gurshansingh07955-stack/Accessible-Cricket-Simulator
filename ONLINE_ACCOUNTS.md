# Online accounts (patch 193)

Players have their own username and password, because Google sign-in (Google Cloud and Firebase) asked for a payment card. The database has a spare place for a Google link
(`users.google_sub`), so Google sign-in can be added later without losing accounts.

## What is stored (Neon Postgres, tables made automatically at server start)
- `users`: id, username (as typed), username_lower (unique), display_name, pass_hash, recovery_hash, google_sub, banned, created_at, last_seen.
- `sessions`: token_hash (SHA-256 of the token; the phone keeps the token), user_id, device, created_at, last_used. A session lasts 90 days.
- A password is never stored: only `pbkdf2_sha256$iterations$salt$hash` (120,000 rounds by default; the environment variable PBKDF2_ITERATIONS changes it; every stored hash remembers its own number).
- The recovery code is stored only as its SHA-256.

## Rules
- Username: 3 to 20 letters, numbers or underscores, starting with a letter; not case sensitive when checking for duplicates; a few names are reserved (admin, support, and so on).
- Password: 8 to 128 characters, not the same as the username.
- Recovery code: shown once when the account is made, like `ABCD-EFGH-JKLM-NPQR` (no 0, 1, I or O). The player must write it down. Using it to reset a password gives a NEW code and signs out every other session.
- Limits (in the server's memory): 30 register, login or recover calls per 10 minutes per address; 8 wrong tries per username per 15 minutes.

## API (all answers are JSON: `{"ok":true,...}` or `{"ok":false,"error":"code","message":"words the app can read out"}`)
| Call | Sends | Gets back |
|---|---|---|
| POST /api/register | username, password, device (optional) | token, user, recoveryCode |
| POST /api/login | username, password, device (optional) | token, user |
| POST /api/recover | username, recoveryCode, newPassword | token, user, a new recoveryCode |
| POST /api/logout | header `Authorization: Bearer <token>` | ok |
| GET /api/me | header `Authorization: Bearer <token>` | user |
| GET /api/dbcheck | nothing | ok, databaseMs, accounts |

Error codes: bad_username, username_reserved, bad_password, username_taken (409), wrong_login (401), wrong_recovery (401), banned (403), not_signed_in (401), too_many_requests (429), database_unavailable and database_not_configured (503), not_found (404), server_error (500).

## Where the code is
`tools/server/src/`: `Api.kt` (the calls), `Db.kt` (the database and its tables), `Passwords.kt`, `RateLimit.kt`, `Server.kt` (routing). Built into the server by `tools/build_server.sh` (the "Build server" workflow), which also packs the Postgres driver.
Render needs the environment variable `DATABASE_URL` (already set; the password inside it is a secret and is never written in the repo).

## Not built yet
Friends and friend requests, matches, leaderboards, changing a password or username while signed in, blocking and reporting, an admin way to ban an account.
