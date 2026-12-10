// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { isGroqFoodName } = require("./ingredient-privacy");
const { addAbortListener } = require("node:events");
const { foods: ingredientLexicon } = require("./catalog/foods-v1.json");

const { MAX_INGREDIENT_NAME_LENGTH } = require("./ingredient-limits");
const MIN_LONG_NAME_LENGTH = 8;
const MAX_PROPOSAL_ITEMS = 8;
const MAX_CANDIDATE_KEYS = 5;
const LEAD_FOR_MULTIPLE_EDITS = 2;
const UNSAFE_QUERY_CHARACTERS = /[,\p{Cc}]/u;
const QUALIFIERS = new Set([
  "black", "demi-ecreme", "douce", "douces", "doux", "dried", "dry", "ecreme",
  "entier", "entiere", "extra", "free", "fresh", "frozen", "green", "heavy", "light",
  "low-fat", "nonfat", "plain", "powdered", "red", "sale", "sales", "salted", "skim",
  "skimmed", "spring", "sweet", "unsalted", "vert", "verte", "verts", "white", "whole", "yellow",
]);

function isQueryName(name) {
  return typeof name === "string" && name.length <= MAX_INGREDIENT_NAME_LENGTH &&
    name.trim().length > 0 && !UNSAFE_QUERY_CHARACTERS.test(name);
}

function comparisonName(name) {
  return name.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "")
    .trim().replace(/\s+/gu, " ");
}

function indexAliases(lexicon) {
  const aliases = new Map();
  for (const entry of lexicon) {
    // Fridge-only rows have no Spoonacular term. Only recipe names enter this index.
    if (entry.searchName == null) continue;
    const names = [entry.searchName, ...(entry.aliases ?? [])].filter(isQueryName).map(comparisonName);
    for (const name of new Set(names)) {
      if (!aliases.has(name)) aliases.set(name, []);
      aliases.get(name).push(entry);
    }
  }
  return aliases;
}

// Values outside the diagonal band cannot be part of a match within the limit.
function boundedDistance(left, right, limit) {
  const outside = limit + 1;
  if (Math.abs(left.length - right.length) > limit) return outside;

  let previous = Array.from({ length: right.length + 1 }, (_, column) => column);
  let current = new Array(right.length + 1);
  for (let row = 1; row <= left.length; row++) {
    const start = Math.max(1, row - limit);
    const end = Math.min(right.length, row + limit);
    current[start - 1] = start === 1 ? row : outside;
    let minimum = current[start - 1];
    for (let column = start; column <= end; column++) {
      const substitution = left[row - 1] === right[column - 1] ? 0 : 1;
      current[column] = Math.min(
        previous[column] + 1,
        current[column - 1] + 1,
        previous[column - 1] + substitution,
      );
      minimum = Math.min(minimum, current[column]);
    }
    if (minimum > limit) return outside;
    current[end + 1] = outside;
    [previous, current] = [current, previous];
  }
  return Math.min(previous[right.length], outside);
}

function preservesFoodAndQualifiers(words, aliasWords, aliases) {
  // A whole word disappearing or being added can change the food's form.
  if (words.length !== aliasWords.length) return false;
  return words.every((word, index) => {
    const target = aliasWords[index];
    if (word === target) return true;
    if (QUALIFIERS.has(word)) return false;
    const food = aliases.get(word);
    if (food?.length === 1) {
      const targetFood = aliases.get(target);
      if (targetFood?.length !== 1 || targetFood[0].ingredientKey !== food[0].ingredientKey) {
        return false;
      }
    }
    if (!QUALIFIERS.has(target)) return true;
    // Allow a small misspelling of a qualifier when the original is not another qualifier.
    return word[0] === target[0] && boundedDistance(word, target, 1) === 1;
  });
}

function rankCandidates(name, aliases, limit) {
  const bestByKey = new Map();
  const words = name.split(" ");
  for (const [alias, entries] of aliases) {
    if (name.length < MIN_LONG_NAME_LENGTH && alias.codePointAt(0) !== name.codePointAt(0)) continue;
    const distance = boundedDistance(name, alias, limit);
    if (distance > limit || !preservesFoodAndQualifiers(words, alias.split(" "), aliases)) continue;
    for (const entry of entries) {
      const best = bestByKey.get(entry.ingredientKey);
      if (!best || distance < best.distance) {
        bestByKey.set(entry.ingredientKey, { entry, distance });
      }
    }
  }
  return [...bestByKey.values()].sort((left, right) => left.distance - right.distance);
}

function resolved(index, { ingredientKey, searchName }) {
  return { index, status: "resolved", ingredientKey, searchName };
}

function resolveName(index, name, aliases) {
  const unknown = { decision: { index, status: "unknown" } };
  if (!isQueryName(name)) return unknown;

  const normalized = comparisonName(name);
  const exact = aliases.get(normalized);
  if (exact?.length > 1) return { decision: { index, status: "ambiguous" } };
  if (exact) return isQueryName(exact[0].searchName) ? { decision: resolved(index, exact[0]) } : unknown;
  if (normalized.length < 5) return unknown;

  const automaticLimit = normalized.length < MIN_LONG_NAME_LENGTH ? 1 : 2;
  const proposalLimit = normalized.length < 12 ? automaticLimit : automaticLimit + 1;
  // Include runners-up just outside the acceptance bound when checking the lead.
  const scanLimit = proposalLimit + LEAD_FOR_MULTIPLE_EDITS - 1;
  const ranked = rankCandidates(normalized, aliases, scanLimit);
  const [best, runnerUp] = ranked;
  if (!best || best.distance > proposalLimit) return unknown;

  // A one-edit candidate needs fewer edits than every other key. Require a wider lead beyond that.
  const minimumLead = best.distance === 1 ? 1 : LEAD_FOR_MULTIPLE_EDITS;
  const clearLead = !runnerUp || runnerUp.distance - best.distance >= minimumLead;
  const safeWinner = isQueryName(best.entry.searchName);
  if (clearLead && !safeWinner) return unknown;
  if (clearLead && best.distance <= automaticLimit) {
    return { decision: resolved(index, best.entry) };
  }

  const candidateKeys = ranked
    .filter(({ entry, distance }) => distance <= proposalLimit && isQueryName(entry.searchName))
    .slice(0, MAX_CANDIDATE_KEYS)
    .map(({ entry }) => entry.ingredientKey);
  if (candidateKeys.length === 0) return unknown;

  return {
    decision: { index, status: "ambiguous" },
    candidateKeys,
    correction: clearLead ? best.entry : null,
  };
}

async function requestProposals(propose, items, signal) {
  if (!signal) return propose(items, { signal });
  let listener;
  const aborted = new Promise((_, reject) => {
    listener = addAbortListener(signal, () => reject(signal.reason));
  });
  try {
    const proposals = Promise.resolve().then(() => {
      signal.throwIfAborted();
      return propose(items, { signal });
    });
    return await Promise.race([aborted, proposals]);
  } finally {
    listener[Symbol.dispose]();
  }
}

function validatedProposals(proposals, pending) {
  if (!Array.isArray(proposals) || proposals.length !== pending.size) return null;
  const validated = new Map();
  for (const proposal of proposals) {
    if (!proposal || typeof proposal !== "object" ||
        Object.keys(proposal).length !== 2 || !Object.hasOwn(proposal, "index") ||
        !Object.hasOwn(proposal, "ingredientKey")) return null;

    const { index, ingredientKey } = proposal;
    const item = pending.get(index);
    if (!item || validated.has(index) ||
        (ingredientKey !== null && !item.candidateKeys.includes(ingredientKey))) return null;

    validated.set(index, ingredientKey);
  }
  return validated;
}

/** Creates a normalizer with an optional V1 propose(items, { signal }) function. */
function createIngredientNormalizer({ lexicon = ingredientLexicon, proposer = null } = {}) {
  const aliases = indexAliases(lexicon);

  function exactIngredientKey(name) {
    if (!isQueryName(name)) return null;
    const entries = aliases.get(comparisonName(name));
    return entries?.length === 1 && isQueryName(entries[0].searchName)
      ? entries[0].ingredientKey
      : null;
  }

  async function normalizeBatch(items, { signal } = {}) {
    signal?.throwIfAborted();
    const pending = new Map();
    const decisions = items.map(({ index, name }) => {
      signal?.throwIfAborted();
      const { decision, candidateKeys, correction } = resolveName(index, name, aliases);
      if (proposer && correction && pending.size < MAX_PROPOSAL_ITEMS && isGroqFoodName(name)) {
        pending.set(index, { name, candidateKeys, correction });
      }
      return decision;
    });
    if (pending.size === 0) return decisions;

    const rows = [...pending].map(([index, { name, candidateKeys }]) => ({
      index, name, candidateKeys: [...candidateKeys],
    }));
    let proposals;
    try {
      proposals = validatedProposals(await requestProposals(proposer, rows, signal), pending);
    } catch {
      // A failed optional provider leaves the deterministic decisions in place.
    }
    signal?.throwIfAborted();
    if (!proposals) return decisions;

    return decisions.map((decision) => {
      const correction = pending.get(decision.index)?.correction;
      // Only independent spelling evidence can establish a food identity.
      return correction && proposals.get(decision.index) === correction.ingredientKey &&
        isQueryName(correction.searchName)
        ? resolved(decision.index, correction)
        : decision;
    });
  }

  return { normalizeBatch, exactIngredientKey };
}

module.exports = { ...createIngredientNormalizer(), createIngredientNormalizer };
