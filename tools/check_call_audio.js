#!/usr/bin/env node
// The voice codec's own guard. Patch 524.
//
//   node tools/check_call_audio.js
//
// The call carries the microphone as four-bit IMA ADPCM (app/.../online/Adpcm.kt). That codec has one property that no test on this side of the
// phone can watch: its encoder and its decoder have to move their state in exactly the same way, or the voice coming back is not the voice that
// went out and the call is noise. There is no way to run Kotlin here, and no way to hear a call in CI, so the tables and the mirror operations are
// checked in the source itself, on every patch, the same way the online guards are (tools/check_online_guards.js).
//
// Exit 0 = the codec is the standard one and the two directions still mirror each other. Exit 1 = one of them has drifted, and the message says which.
// It reads a file only; it never writes and never needs the network.

const fs = require("fs");
const path = require("path");

const FILE = path.join(__dirname, "..", "app", "src", "main", "java", "com", "cricketsim", "online", "Adpcm.kt");

// The IMA step table, as the standard publishes it. Written out here so a tidy-up in the Kotlin cannot quietly change the codec.
const STEP = [
  7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
  130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282,
  1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493,
  10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
];
const INDEX = [-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8];

const problems = [];
let source = "";
try {
  source = fs.readFileSync(FILE, "utf8");
} catch (e) {
  console.log("CALL AUDIO: Adpcm.kt could not be read (" + (e.code || e.message) + "), so the codec cannot be checked.");
  process.exit(1);
}

function numbers(name) {
  const at = source.indexOf(name);
  if (at < 0) return null;
  const open = source.indexOf("intArrayOf(", at);
  const close = source.indexOf(")", open);
  if (open < 0 || close < 0) return null;
  return source
    .slice(open + "intArrayOf(".length, close)
    .split(",")
    .map(s => s.trim())
    .filter(s => s.length > 0)
    .map(s => Number(s));
}

function same(a, b) {
  return a.length === b.length && a.every((v, i) => v === b[i]);
}

const step = numbers("private val STEP");
if (step === null) problems.push("the step table (STEP) is gone from Adpcm.kt; the codec cannot be a codec without it.");
else if (!same(step, STEP)) problems.push("the step table (STEP) no longer matches the IMA table: " + step.length + " entries, expected " + STEP.length + " of the standard's own values.");

const index = numbers("private val INDEX");
if (index === null) problems.push("the index table (INDEX) is gone from Adpcm.kt.");
else if (!same(index, INDEX)) problems.push("the index table (INDEX) no longer matches the IMA table.");

if (!/MAX_INDEX\s*=\s*88/.test(source)) problems.push("MAX_INDEX is no longer 88, which is the last entry of the step table.");
if (!/HEADER\s*=\s*3/.test(source)) problems.push("HEADER is no longer three bytes (the predicted sample and the step index), so a chunk cannot be decoded on its own.");

// The two directions have to move the state the same way: step>>3 always, then step, step>>1 and step>>2 for the three low bits, the sign on the
// fourth, and the index moved by INDEX[the three low bits].
function body(name) {
  const at = source.indexOf(name);
  if (at < 0) return null;
  const open = source.indexOf("{", at);
  let depth = 0;
  for (let i = open; i < source.length; i++) {
    if (source[i] === "{") depth++;
    else if (source[i] === "}") {
      depth--;
      if (depth === 0) return source.slice(open, i + 1);
    }
  }
  return null;
}

for (const [name, label] of [["private fun encodeOne", "the encoder"], ["private fun decodeOne", "the decoder"]]) {
  const b = body(name);
  if (b === null) {
    problems.push(label + " (" + name.trim() + ") is gone from Adpcm.kt.");
    continue;
  }
  if (!/step\s+shr\s+3/.test(b)) problems.push(label + " no longer starts its step movement from step shr 3.");
  if (!/moved\s*\+=\s*step\b/.test(b) && !/moved\s*\+=\s*\(step\)/.test(b)) problems.push(label + " no longer adds a whole step for the top low bit.");
  if (!/step\s+shr\s+1/.test(b)) problems.push(label + " no longer adds half a step for the middle bit.");
  if (!/step\s+shr\s+2/.test(b)) problems.push(label + " no longer adds a quarter step for the bottom bit.");
  if (!/\(code\s+and\s+8\)/.test(b)) problems.push(label + " no longer takes the sign from bit 8 of the code.");
  if (!/32767/.test(b) || !/-32768/.test(b)) problems.push(label + " no longer clamps the predicted sample, so a loud chunk can wrap round into noise.");
  if (!/INDEX\[/.test(b)) problems.push(label + " no longer moves its step index through the INDEX table.");
}

// Patch 666: a batch of voice is a two byte big endian length and then the chunk, written and read on the phone (Adpcm.kt, CallFrames) and written and
// read on the server (CallMix.frame and unframe). Two implementations of one format in two languages, so the check is that both are still there and both
// still say two bytes, with the high byte first. A phone and a server that disagree about this turn a call into noise.
const SERVER_MIX = path.join(__dirname, "..", "tools", "server", "src", "CallMix.kt");
let mix = "";
try {
  mix = fs.readFileSync(SERVER_MIX, "utf8");
} catch (e) {
  problems.push("CallMix.kt could not be read (" + (e.code || e.message) + "), so the batch format cannot be checked.");
}
const frames = body("internal object CallFrames");
if (frames === null) {
  problems.push("CallFrames is gone from Adpcm.kt, so a phone can no longer read a batch of voice.");
} else {
  if (!/const\s+val\s+HEADER\s*=\s*2\b/.test(frames)) problems.push("CallFrames no longer writes a two byte length in front of each chunk.");
  if (!/shr\s+8/.test(frames)) problems.push("CallFrames no longer writes the high byte of a length first, so the server would read it backwards.");
  if (!/unframe/.test(frames)) problems.push("CallFrames no longer reads a batch back, so a phone would hear the frames as noise.");
}
if (mix.length > 0 && !/const\s+val\s+FRAME_HEADER\s*=\s*2\b/.test(mix)) {
  problems.push("CallMix no longer writes a two byte length in front of each chunk, so the phone and the server disagree about a batch.");
}

if (problems.length > 0) {
  console.log("CALL AUDIO: the voice codec has drifted from the standard:");
  for (const p of problems) console.log("  - " + p);
  process.exit(1);
}
console.log("CALL AUDIO: the step and index tables are the standard's own, and the encoder and the decoder still mirror each other.");
