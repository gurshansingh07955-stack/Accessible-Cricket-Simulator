#!/usr/bin/env node
// The online guards. Patch 348.
//
//   node tools/check_online_guards.js
//
// Some lines in the online match server are not behaviour that a test can watch; they are the reason the
// behaviour is possible at all. The one this checks is the run page: a ball the batter still owes an answer
// on must stop the match, or the ball is counted without him and thrown away. Patch 340 added that line to
// settle(). Nothing fails if somebody tidies it away later, because no match the phase suite can play ever
// needs it to be there - the suite's opponent is a computer that answers at once. So the line itself is
// checked, in the source, on every patch.
//
// Exit 0 = every guard is where it should be. Exit 1 = one is missing, and the message says which and why
// it matters. It reads files only; it never writes and never needs the network.

const fs = require("fs");
const path = require("path");

const ROOT = path.join(__dirname, "..");
const SERVER = path.join(ROOT, "tools", "server", "src", "OnlineMatch.kt");

const problems = [];

function read(file, what) {
  try {
    return fs.readFileSync(file, "utf8");
  } catch (e) {
    problems.push(`${what} could not be read: ${file} (${e.code || e.message}).`);
    return null;
  }
}

// The window after settle() that the guard has to be in. It is generous on purpose: the guard sits near the top of
// the loop, and the point is to find the line in settle(), not to police where in the function it sits.
const SETTLE_WINDOW = 4000;
const GUARD_WINDOW = 400;

const server = read(SERVER, "the online match server");
if (server) {
  const settleAt = server.indexOf("private fun settle(");
  if (settleAt < 0) {
    problems.push(
      "settle() is no longer in tools/server/src/OnlineMatch.kt. It is the one place that decides whether a match " +
        "may move on, and this check cannot find it."
    );
  } else {
    const body = server.slice(settleAt, settleAt + SETTLE_WINDOW);
    const guardAt = body.indexOf("pendingAppeal != null");
    if (guardAt < 0) {
      problems.push(
        "settle() no longer has the early return that lists what the match is waiting for (the line that names " +
          "pendingAppeal). Without it the match walks past whatever a person still owes."
      );
    } else {
      const guard = body.slice(guardAt, guardAt + GUARD_WINDOW);
      if (!guard.includes("pendingRun != null")) {
        problems.push(
          "settle() no longer treats a run page as something to wait for. A run page is the one phase where the ball " +
            "has not been counted yet, so without that line the match moves on to the next delivery and the ball the " +
            "batter played is thrown away. Patch 340 put it there; if it has gone, put it back."
        );
      }
    }
  }
}

// Patch 418: both review payloads carry the answer, and the watching phone has nothing else to follow.
//
// The side that is not deciding a review used to roll its own answer, and it was wrong half the time for a batting review and always wrong for a
// fielding one, so an opponent's phone announced "No review." over a review that was really happening. The phone now follows the server, which is
// only possible while both of these lines are there. A test can watch the deciding phone's payload; nothing in the suite can see the watching one,
// because a computer partner never watches anything, so the line itself is checked here on every patch.
if (server) {
  for (const [name, line] of [
    ["the batting side's review", 'reviewView["answered"] = answerState(q.answered)'],
    ["the fielding side's review", 'fr["answered"] = answerState(q.answered)']
  ]) {
    if (!server.includes(line)) {
      problems.push(
        name + " no longer sends its answer to the phones (" + line + "). The phone that is only watching a review then has nothing to " +
          "follow and goes back to guessing, which is what made a full review stop playing on the opponent's phone."
      );
    }
  }
}

if (problems.length) {
  for (const p of problems) console.log("ONLINE GUARDS: " + p);
  process.exit(1);
}
console.log("ONLINE GUARDS: the run page is still a wait like any other, both reviews still carry their answer, and the guards that say so are where they belong.");
process.exit(0);
