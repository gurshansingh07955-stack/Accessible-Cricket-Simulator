// Does the difficulty a match is played at actually reach the engine?
//
// The bug this guards against is the one we shipped once already: a setting is read from the
// phone, parsed on the server, stored on the match, and then the ball is simulated at a fixed
// MEDIUM anyway. Nothing complains, because a value nobody reads looks exactly like a value
// that is honoured.
//
// So this reads the two server files and fails if any of the chain is broken:
//   1. tools/server/src/MatchApi.kt   the practice request's difficulty is parsed and handed to createMatch
//   2. tools/server/src/OnlineMatch.kt the match keeps it (DIFFICULTY = matchDifficulty)
//   3. tools/server/src/OnlineMatch.kt every engine call uses that value, never a difficulty literal
//
//   node tools/check_online_difficulty.js     exit 0 when the chain is whole, 1 with the line that broke it
//
// Run by tools/build_server.sh, so it costs nothing extra on a server build.

const fs = require("fs");

const API = "tools/server/src/MatchApi.kt";
const MATCH = "tools/server/src/OnlineMatch.kt";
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
      } else if (!/\bDIFFICULTY\b/.test(text)) {
        problems.push(`${MATCH}:${line}: ${name}...) does not say what difficulty the ball is played at`);
      }
    }
  }
  if (calls === 0) problems.push(`${MATCH}: no engine call was found to check (expected at least one of ${ENGINE_CALLS.join(", ")})`);
  else say(`Engine calls checked: ${calls}, all at the match's own difficulty.`);
}

if (problems.length) {
  say("DIFFICULTY REACHES THE ENGINE: NO");
  problems.forEach(p => say("  " + p));
  process.exit(1);
}
say("DIFFICULTY REACHES THE ENGINE: yes (request parsed, match keeps it, every engine call uses it).");
