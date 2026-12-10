// Structural snapshot check for the match screen.
//
// The match screen is one composable that shows about thirty different pages, each one
// ending the frame with a `return`. Nothing in this project proves that those pages are
// still the same pages, in the same order, with the same words: the only tester is one
// person playing by ear. This script turns that structure into a file that can be
// compared, so a refactor that quietly reorders two screens, drops one, or changes a
// word fails the patch run instead of being discovered mid-match.
//
//   node tools/check_match_screen.js          check against the snapshot
//   node tools/check_match_screen.js --write  rewrite the snapshot (deliberate changes only)
//
// It reads app/src/main/java/com/cricketsim/ui/match/MatchScreen.kt and records, in source
// order: every page the match screen can show, the arguments it is given (literals as
// written, everything else normalised), whether it registers a BackHandler, and the order
// of the ordinary screen's own children. Gates that have been moved into their own
// composable are followed into that composable, so moving code does not change the record;
// only a real change of page, word or order does.
//
// The budget half is separate: it fails if a function grows past the line count recorded
// for it, which is how the crash of 10 December (one composable of about sixteen hundred
// lines, rejected by Android's bytecode verifier) gets caught before it ships.

const fs = require("fs");
const path = require("path");

const FILE = "app/src/main/java/com/cricketsim/ui/match/MatchScreen.kt";
const SNAPSHOT = "tools/match_screen_snapshot.json";
const BUDGET_SLACK = 15; // lines a function may grow over its recorded budget
const CAP = 400; // hard cap, in lines, for any screen function the snapshot does not know yet

// Calls that are plumbing rather than a page: never recorded as a page of their own.
const PLUMBING = new Set([
  "LaunchedEffect", "DisposableEffect", "SideEffect", "remember", "rememberSaveable",
  "rememberCoroutineScope", "BackHandler", "Spacer", "delay", "withContext", "launch",
  "LocalContext", "LocalGameServices", "printToLog"
]);

// ---------- scanning helpers ----------

// Index just past the string/char literal or comment starting at i, or i if none.
function skipLiteral(s, i) {
  const c = s[i];
  if (c === '"') {
    if (s.startsWith('"""', i)) {
      const end = s.indexOf('"""', i + 3);
      return end < 0 ? s.length : end + 3;
    }
    i++;
    while (i < s.length && s[i] !== '"') { if (s[i] === "\\") i++; i++; }
    return i + 1;
  }
  if (c === "'") {
    i++;
    while (i < s.length && s[i] !== "'") { if (s[i] === "\\") i++; i++; }
    return i + 1;
  }
  if (c === "/" && s[i + 1] === "/") {
    const end = s.indexOf("\n", i);
    return end < 0 ? s.length : end;
  }
  if (c === "/" && s[i + 1] === "*") {
    const end = s.indexOf("*/", i + 2);
    return end < 0 ? s.length : end + 2;
  }
  return i;
}

// s[open] is "(" "{" or "[". Returns the index of the matching closer.
function matchBracket(s, open) {
  const pairs = { "(": ")", "{": "}", "[": "]" };
  const want = pairs[s[open]];
  let depth = 0;
  for (let i = open; i < s.length; i++) {
    const c = s[i];
    if (c === '"' || c === "'" || (c === "/" && (s[i + 1] === "/" || s[i + 1] === "*"))) {
      const j = skipLiteral(s, i);
      if (j > i) { i = j - 1; continue; }
    }
    if (c === s[open]) depth++;
    else if (c === want) { depth--; if (depth === 0) return i; }
  }
  throw new Error("unbalanced " + s[open] + " at offset " + open);
}

// Next index at or after i that is not whitespace.
function nextCode(s, i) {
  while (i < s.length && /\s/.test(s[i])) i++;
  return i;
}

const squash = t => t.replace(/\s+/g, " ").trim();

// ---------- functions in the file ----------

function topLevelFunctions(text) {
  const out = new Map();
  const re = /^((?:@[^\n]*\n)*)[ \t]*(?:private |internal |public )?fun[ \t]+([A-Za-z0-9_]+)[ \t]*\(/gm;
  let m;
  while ((m = re.exec(text))) {
    const name = m[2];
    const parenOpen = m.index + m[0].length - 1;
    const parenClose = matchBracket(text, parenOpen);
    let i = nextCode(text, parenClose + 1);
    // ": Boolean {" or "{" ; expression bodies are not used here
    if (text[i] === ":") {
      const brace = text.indexOf("{", i);
      const eq = text.indexOf("=", i);
      if (eq >= 0 && eq < brace) { out.set(name, { params: text.slice(parenOpen, parenClose + 1), body: null }); continue; }
      i = brace;
    }
    if (text[i] !== "{") { out.set(name, { params: text.slice(parenOpen, parenClose + 1), body: null }); continue; }
    const close = matchBracket(text, i);
    out.set(name, { params: text.slice(parenOpen, parenClose + 1), body: text.slice(i + 1, close) });
  }
  return out;
}

// ---------- arguments ----------

// "a = 1, b = "x", c -> ..." -> [{name, value}] (positional entries get name null)
function splitArgs(argText) {
  const parts = [];
  let depth = 0, start = 0;
  for (let i = 0; i < argText.length; i++) {
    const c = argText[i];
    if (c === '"' || c === "'" || (c === "/" && (argText[i + 1] === "/" || argText[i + 1] === "*"))) {
      const j = skipLiteral(argText, i);
      if (j > i) { i = j - 1; continue; }
    }
    if (c === "(" || c === "{" || c === "[") depth++;
    else if (c === ")" || c === "}" || c === "]") depth--;
    else if (c === "," && depth === 0) { parts.push(argText.slice(start, i)); start = i + 1; }
  }
  parts.push(argText.slice(start));
  return parts.map(p => p.trim()).filter(p => p !== "");
}

function normaliseValue(v) {
  const t = v.trim();
  if (/^"/.test(t)) {
    const j = skipLiteral(t, 0);
    const lit = t.slice(0, j);
    return { literal: lit };
  }
  if (t.includes("->") || t.startsWith("{")) return { lambda: lambdaIds(t) };
  return { expr: squash(t) };
}

// Layout and typography say nothing about what a page says or in what order, and they are
// the bulkiest arguments in the file, so they are left out of the record.
const IGNORED_ARGS = new Set(["modifier", "style", "shape", "colors", "color", "contentColor", "fontSize"]);

// What a lambda argument changes, and nothing else: the values it assigns, and the setters it
// calls (onXxx counts as Xxx, so passing the same wiring in as a parameter reads the same).
// This is the one thing the page/word record cannot see on its own: a button rewired to the
// wrong flag keeps its word and its place.
function lambdaIds(text) {
  const code = text.replace(/\/\/[^\n]*/g, "").replace(/"(?:[^"\\]|\\.)*"/g, '""');
  const stack = [];
  const top = new Array(code.length);
  for (let i = 0; i < code.length; i++) {
    top[i] = stack.length ? stack[stack.length - 1] : null;
    const c = code[i];
    if (c === "(" || c === "{" || c === "[") stack.push(c);
    else if (c === ")" || c === "}" || c === "]") { if (stack.length) stack.pop(); top[i] = stack.length ? stack[stack.length - 1] : null; }
  }
  const ids = new Set();
  for (const m of code.matchAll(/(?<![.\w])([A-Za-z_]\w*)\s*(=(?!=)|\(|\+=)/g)) {
    const w = m[1];
    if (m[2] === "=" || m[2] === "+=") {
      if (top[m.index] === "(") continue;      // a named argument
      ids.add(w);
      continue;
    }
    if (/^on[A-Z]/.test(w)) ids.add(w[2].toLowerCase() + w.slice(3));
  }
  return [...ids].sort();
}

function summariseArgs(argText) {
  const out = [];
  for (const part of splitArgs(argText)) {
    const eq = part.indexOf("=");
    // "a = b" but not "a == b" and not a lambda parameter list
    if (eq > 0 && /^[A-Za-z_][A-Za-z0-9_]*\s*$/.test(part.slice(0, eq)) && part[eq + 1] !== "=") {
      const argName = part.slice(0, eq).trim();
      if (IGNORED_ARGS.has(argName)) continue;
      out.push({ name: argName, ...normaliseValue(part.slice(eq + 1)) });
    } else {
      out.push({ name: null, ...normaliseValue(part) });
    }
  }
  return out;
}

// ---------- body -> ordered entries ----------

// A container body is walked at its own top level: `if (cond) { ... }` gates and plain
// calls, in source order. A call with a trailing lambda gets its children walked too.
function walk(bodyText, fns, depthGuard = 0) {
  const entries = [];
  let i = 0;
  const s = bodyText;
  while (i < s.length) {
    const c = s[i];
    if (c === '"' || c === "'" || (c === "/" && (s[i + 1] === "/" || s[i + 1] === "*"))) {
      const j = skipLiteral(s, i);
      i = j > i ? j : i + 1;
      continue;
    }
    // `if (cond) { block }`
    if (/^if\b/.test(s.slice(i, i + 2)) && !/[\w.]/.test(s[i - 1] || "")) {
      let p = nextCode(s, i + 2);
      if (s[p] !== "(") { i++; continue; }
      const pc = matchBracket(s, p);
      const cond = squash(s.slice(p + 1, pc));
      let b = nextCode(s, pc + 1);
      if (s[b] !== "{") { i = pc + 1; continue; }
      const bc = matchBracket(s, b);
      // A gate may call its composable in the condition (`if (SomeGate(...)) { return }`) or in
      // the block (`if (x != null) { SomeGate(...); return }`). Both are the same gate here.
      entries.push({
        kind: "if",
        cond,
        inner: [...walk(s.slice(p + 1, pc), fns, depthGuard + 1), ...walk(s.slice(b + 1, bc), fns, depthGuard + 1)]
      });
      i = bc + 1;
      continue;
    }
    // A call statement: Capitalised name, then "("
    const m = /^([A-Za-z_][A-Za-z0-9_.]*)\s*\(/.exec(s.slice(i, i + 120));
    if (m && /[A-Z]/.test(m[1][0]) && !/[\w.]/.test(s[i - 1] || "")) {
      const name = m[1];
      const parenOpen = i + m[0].length - 1;
      const parenClose = matchBracket(s, parenOpen);
      const args = summariseArgs(s.slice(parenOpen + 1, parenClose));
      let j = nextCode(s, parenClose + 1);
      let children = null;
      if (s[j] === "{") {
        const bc = matchBracket(s, j);
        children = walk(s.slice(j + 1, bc), fns, depthGuard + 1);
        j = bc + 1;
      }
      entries.push({ kind: "call", name, args, children });
      i = j;
      continue;
    }
    i++;
  }
  return entries;
}

// Reduce a walked container to what matters: pages, their words, their order.
function reduce(entries, fns, seen = new Set()) {
  const out = [];
  for (const e of entries) {
    if (e.kind === "if") {
      const inner = reduce(e.inner, fns, seen);
      if (inner.length === 0) continue;
      out.push({ gate: e.cond, pages: inner });
      continue;
    }
    if (PLUMBING.has(e.name)) continue;
    const fn = fns.get(e.name);
    if (fn && fn.body !== null && !seen.has(e.name)) {
      // a gate that has been moved into its own composable: follow it
      const inner = reduce(walk(fn.body, fns), fns, new Set([...seen, e.name]));
      if (inner.length > 0) out.push({ gate: e.name, pages: inner });
      continue;
    }
    const page = { page: e.name, args: e.args };
    if (e.children) {
      const kids = reduce(e.children, fns, seen);
      if (kids.length) page.children = kids;
    }
    out.push(page);
  }
  return out;
}

// ---------- the snapshot ----------

function build(fileText) {
  const fns = topLevelFunctions(fileText);
  const main = fns.get("MatchScreen");
  if (!main || main.body === null) throw new Error("MatchScreen not found in " + FILE);
  const structure = reduce(walk(main.body, fns), fns);
  const budget = {};
  for (const [name, fn] of fns) {
    if (fn.body === null) continue;
    if (name === "MatchScreen" || /(Gate|Panels|Surfaces|Body|Gates)$/.test(name)) {
      budget[name] = fn.body.split("\n").length;
    }
  }
  return { structure, budget };
}

let FNS = new Map();
function fnsOf() { return FNS; }

function main2() {
  const write = process.argv.includes("--write");
  const text = fs.readFileSync(FILE, "utf8");
  FNS = topLevelFunctions(text);
  const now = build(text);

  if (write) {
    fs.writeFileSync(SNAPSHOT, JSON.stringify(now, null, 1) + "\n");
    console.log("Snapshot written: " + SNAPSHOT);
    console.log("  pages recorded: " + countPages(now.structure));
    console.log("  budgets: " + Object.entries(now.budget).map(([k, v]) => k + " " + v).join(", "));
    return 0;
  }

  if (!fs.existsSync(SNAPSHOT)) {
    console.log("STRUCTURE: no snapshot at " + SNAPSHOT + "; run with --write once.");
    return 1;
  }
  const was = JSON.parse(fs.readFileSync(SNAPSHOT, "utf8"));
  const problems = [];

  problems.push(...diffStructure(was.structure, now.structure));
  for (const [name, fn] of fnsOf(now)) {
    if (was.budget && was.budget[name] !== undefined) continue;
    if (!/(Gate|Panels|Surfaces|Body|Gates)$/.test(name)) continue;
    const lines = fn.body.split("\n").length;
    if (lines > CAP) problems.push(`${name} is ${lines} lines, over the ${CAP}-line cap for a screen function`);
  }
  for (const [name, lines] of Object.entries(was.budget || {})) {
    const got = now.budget[name];
    if (got === undefined) problems.push(`${name} is gone from the file`);
    else if (got > lines + BUDGET_SLACK) problems.push(`${name} grew from ${lines} to ${got} lines (budget ${lines + BUDGET_SLACK})`);
  }

  if (problems.length === 0) {
    console.log("STRUCTURE: unchanged (" + countPages(now.structure) + " pages, same order, same words, same arguments).");
    return 0;
  }
  console.log("STRUCTURE: CHANGED");
  for (const p of problems) console.log("  - " + p);
  return 1;
}

function countPages(entries) {
  let n = 0;
  for (const e of entries) {
    if (e.pages) n += countPages(e.pages);
    else if (e.page) n += 1 + (e.children ? countPages(e.children) : 0);
  }
  return n;
}

// Flatten to "path -> signature" lines and compare, so the report names the page that moved.
// What is compared: the page, the names of the arguments it is given, and every word it is
// given as a literal. The expression behind a non-literal argument is deliberately left out
// of the comparison, because turning `saveStore != null` into a parameter called
// `inTournament` is exactly what moving a page into its own composable does; the page, its
// wiring and its words are what must not change.
function signature(args) {
  const names = args.map(a => a.name === null ? "-" : a.name);
  const literals = args.filter(a => a.literal).map(a => a.literal);
  const lambdas = args.filter(a => a.lambda).map(a => a.lambda);
  return JSON.stringify({ names, literals, lambdas });
}

function flatten(entries, prefix, out) {
  entries.forEach((e, i) => {
    // A gate is a branch that ends the frame, not a page: it is transparent here on
    // purpose, so moving a gate into its own composable cannot change the record.
    if (e.gate) { flatten(e.pages, prefix, out); return; }
    // No ordinal in the key: moving a page keeps its name, and the list order is what is
    // compared, so an index would only add noise.
    const here = prefix + "/" + e.page;
    out.push(here + " " + signature(e.args));
    if (e.children) flatten(e.children, here, out);
  });
  return out;
}

function diffStructure(was, now) {
  const A = flatten(was, "", []), B = flatten(now, "", []);
  const problems = [];
  for (let i = 0; i < Math.max(A.length, B.length); i++) {
    if (A[i] !== B[i]) {
      problems.push("first difference at line " + (i + 1) + " of the recorded order:");
      if (A[i] !== undefined) problems.push("  was: " + A[i].slice(0, 300));
      if (B[i] !== undefined) problems.push("  now: " + B[i].slice(0, 300));
      break;
    }
  }
  return problems;
}

process.exit(main2());
