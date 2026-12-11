// Does the difficulty a match is played at actually reach the engine?
//
// The bug this guards against is the one we shipped once already: a setting is read from the
// phone, parsed on the server, stored on the match, and then the ball is simulated at a fixed
// MEDIUM anyway. Nothing complains, because a value nobody reads looks exactly like a value
// that is honoured.
//
// Patch 275 moved where the level comes from. A match between two people has no single difficulty: each
// seat carries his own, and every ball is played at the striker's own level, applied in the batting
// direction, so his setting governs his own innings and nobody else's. Practice is untouched and still
// runs at the match's single level, applied to the side the person is on (patch 263).
//
// So this reads the three files and fails if any of the chain is broken:
//   1. tools/server/src/MatchApi.kt   the practice request's difficulty is parsed and handed to createMatch,
//                                     and a phone can set its own level through the "difficulty" action
//   2. tools/server/src/OnlineMatch.kt each seat keeps his own level, and levelFor() picks the striker's
//                                     in a match between two people and the match's level otherwise
//   3. tools/server/src/OnlineMatch.kt every engine call uses levelFor(), never the match's DIFFICULTY and
//                                     never a difficulty literal, and every simulateOneBall passes the flag
//                                     that makes the striker's level apply
//   4. app/.../online/OnlineMatchScreen.kt the phone actually sends its own level
//
//   node tools/check_online_difficulty.js     exit 0 when the chain is whole, 1 with the line that broke it
//
// Run by tools/build_server.sh, so it costs nothing extra on a server build.

const fs = require("fs");

const API = "tools/server/src/MatchApi.kt";
const MATCH = "tools/server/src/OnlineMatch.kt";
const PHONE = "app/src/main/java/com/cricketsim/online/OnlineMatchScreen.kt";
const ENGINE_CALLS = ["MatchSimulation.simulateOneBall(", "MatchSimulation.overturnDismissal(", "MatchSimulation.forceLbw("];
const LITERALS = ["Difficulty.EASY", "Difficulty.MEDIUM", "Difficulty.HARD", "Difficulty.HARDEST"];

const problems = [];
const say = s => console.log(s);

function read(path) {
  try {
    return fs.readFileSync(path, "utf8");
  } catch (e) {
    problems.push(`${path}: cannot be read (${e.message})`);
    return "";
  }
}

// The text of the call whose "(" is at open, up to its matching ")".
function callText(s, open) {
  let depth = 0;
  for (let i = open; i < s.length; i++) {
    const c = s[i];
    if (c === '"') {
      i++;
      while (i < s.length && s[i] !== '"') { if (s[i] === "\\") i++; i++; }
      continue;
    }
    if (c === "/" && s[i + 1] === "/") { const e = s.indexOf("\n", i); i = e < 0 ? s.length : e; continue; }
    if (c === "(") depth++;
    else if (c === ")") { depth--; if (depth === 0) return s.slice(open, i + 1); }
  }
  return s.slice(open);
}

const lineOf = (s, at) => s.slice(0, at).split("\n").length;

// 1. The request's difficulty is parsed and given to the match.
const api = read(API);
if (api) {
  const parse = /val\s+difficulty\s*=\s*when\s*\(([^)]*difficulty[^)]*)\)/.exec(api);
  if (!parse) {
    problems.push(`${API}: the practice request's difficulty is not parsed into a val difficulty (expected "val difficulty = when (... difficulty ...)")`);
  }
  let handedOn = 0;
  for (let at = api.indexOf("Matches.createMatch("); at >= 0; at = api.indexOf("Matches.createMatch(", at + 1)) {
    const open = api.indexOf("(", at);
    const text = callText(api, open);
    // A practice match has one seat that is a computer. A match between two people has no single
    // setting to apply, so it is allowed to take the default.
    if (!text.includes("botSeat(")) continue;
    if (!/\bdifficulty\b/.test(text)) {
      problems.push(`${API}:${lineOf(api, at)}: the practice match is created without the request's difficulty, so the level goes no further than the request`);
    } else handedOn++;
  }
  if (handedOn === 0 && problems.length === 0) {
    problems.push(`${API}: no practice match creation was found (Matches.createMatch with a bot seat), so this check cannot say the difficulty is handed on`);
  }
}

// 2 and 3. The match keeps it, and every engine call uses it.
const match = read(MATCH);
if (match) {
  if (!/val\s+DIFFICULTY\s*:\s*Difficulty\s*=\s*matchDifficulty/.test(match)) {
    problems.push(`${MATCH}: there is no "val DIFFICULTY: Difficulty = matchDifficulty", so the engine calls cannot be reading the match's level`);
  }
  let calls = 0;
  for (const name of ENGINE_CALLS) {
    for (let at = match.indexOf(name); at >= 0; at = match.indexOf(name, at + 1)) {
      const open = at + name.length - 1;
      const text = callText(match, open);
      const line = lineOf(match, at);
      calls++;
      const literal = LITERALS.find(l => text.includes(l));
      if (literal) {
        problems.push(`${MATCH}:${line}: ${name}...) is played at ${literal} instead of the match's own DIFFICULTY, so the level is fixed and the setting does nothing`);
      } else if (!/\blevelFor\(/.test(text)) {
        problems.push(`${MATCH}:${line}: ${name}...) does not say what difficulty the ball is played at (expected levelFor(...))`);
      } else if (/\bDIFFICULTY\b/.test(text)) {
        problems.push(`${MATCH}:${line}: ${name}...) is played at the match's own DIFFICULTY, so in a match between two people neither man's own level is used`);
      }
      // Patch 275: a level passed in is not a level applied. simulateOneBall needs the flag that makes the striker's level act.
      if (name === ENGINE_CALLS[0] && !text.includes("difficultyAppliesToBatter")) {
        problems.push(`${MATCH}:${line}: simulateOneBall(...) does not pass difficultyAppliesToBatter, so the striker's level is handed in and never applied`);
      }
    }
  }
  if (calls === 0) problems.push(`${MATCH}: no engine call was found to check (expected at least one of ${ENGINE_CALLS.join(", ")})`);
  else say(`Engine calls checked: ${calls}, all at levelFor(...), the level of the man who is batting.`);
}

// 2b. Each seat carries his own level, and levelFor picks the striker's in a match between two people.
if (match) {
  if (!/@Volatile\s+var\s+difficulty\s*:\s*Difficulty/.test(match)) {
    problems.push(`${MATCH}: a Seat has no "var difficulty: Difficulty", so there is no per-player level to apply`);
  }
  const levelFor = /private\s+fun\s+levelFor\([^)]*\)\s*:\s*Difficulty\s*=\s*([^\n]*)/.exec(match);
  if (!levelFor) {
    problems.push(`${MATCH}: there is no "private fun levelFor(...)", so nothing decides which level a ball is played at`);
  } else {
    if (!/battingSeat\(/.test(levelFor[1])) {
      problems.push(`${MATCH}: levelFor does not read the batting seat, so the striker's own level is not the one used`);
    }
    if (!/perPlayerDifficulty/.test(levelFor[1])) {
      problems.push(`${MATCH}: levelFor does not check perPlayerDifficulty, so a practice match would lose patch 263's behaviour`);
    }
  }
  if (!/private\s+val\s+perPlayerDifficulty\s*:\s*Boolean\s*=\s*!seatA\.bot\s*&&\s*!seatB\.bot/.test(match)) {
    problems.push(`${MATCH}: perPlayerDifficulty is not "!seatA.bot && !seatB.bot", so a per-player level could be applied to a match against a computer`);
  }
}

// 4. The phone sends its own level.
if (api && !/"difficulty"\s*->\s*m\.setDifficulty\(/.test(api)) {
  problems.push(`${API}: no "difficulty" action calls setDifficulty, so a phone cannot set its own level`);
}
const phone = read(PHONE);
if (phone && !phone.includes("/api/match/difficulty")) {
  problems.push(`${PHONE}: the phone never sends its own difficulty, so the seat keeps the default and the setting does nothing`);
}

if (problems.length) {
  say("DIFFICULTY REACHES THE ENGINE: NO");
  problems.forEach(p => say("  " + p));
  process.exit(1);
}
say("DIFFICULTY REACHES THE ENGINE: yes (request parsed, each seat keeps his own level, levelFor picks the striker's, every engine call uses it, the phone sends it).");
