// Co-authored-by: OpenAI Codex <noreply@openai.com>
const assert = require("node:assert/strict");
const { test } = require("node:test");
const fixtures = require("../docs/recipes/ingredient-normalization-v1.fixtures.json");
const { foods: legacyRecipeFoods } = require("../docs/recipes/ingredient-lexicon-v1.snapshot.json");
const { foods } = require("./catalog/foods-v1.json");
const {
  createIngredientNormalizer, exactIngredientKey, normalizeBatch,
} = require("./ingredient-normalizer");

function items(...names) {
  return names.map((name, index) => ({ index, name }));
}

function entry(ingredientKey, searchName, ...aliases) {
  return { ingredientKey, searchName, aliases };
}

function resolved(index, ingredientKey, searchName = ingredientKey) {
  return { index, status: "resolved", ingredientKey, searchName };
}

function unknown(index) {
  return { index, status: "unknown" };
}

function ambiguous(index) {
  return { index, status: "ambiguous" };
}

for (const batch of fixtures.batches) {
  test(`V1 text fixture: ${batch.case}`, async () => {
    const normalizer = createIngredientNormalizer({ proposer: batch.proposer });
    const decisions = await normalizer.normalizeBatch(batch.items);
    assert.deepEqual(decisions, batch.decisions);
    if (batch.searchNames) {
      assert.deepEqual([...new Set(decisions.map(({ searchName }) => searchName))], batch.searchNames);
    }
  });
}

for (const fixture of fixtures.queryCases) {
  test(`V1 filtered input: ${fixture.case}`, async () => {
    const decisions = await normalizeBatch(fixture.normalizerItems);
    assert.deepEqual(decisions.map(({ index }) => index), fixture.eligibleIndexes);
  });
}

test("the seed uses unique stable keys and safe English search names", () => {
  assert.equal(new Set(foods.map(({ ingredientKey }) => ingredientKey)).size, foods.length);
  for (const { ingredientKey, searchName, aliases } of foods) {
    assert.match(ingredientKey, /^[a-z0-9]+(?:-[a-z0-9]+)*$/);
    if (searchName == null) continue;
    assert.match(searchName, /^[a-z][a-z -]{0,79}$/);
    assert.equal(exactIngredientKey(searchName), ingredientKey);
    assert.ok(aliases.length > 0);
  }
});

test("recipe fields match the 44-entry lexicon shipped by PR #622", () => {
  const recipes = foods.filter(({ searchName }) => searchName != null)
    .map(({ ingredientKey, searchName, aliases }) => ({ ingredientKey, searchName, aliases }));
  assert.deepEqual(recipes, legacyRecipeFoods);
});

test("pilot fridge aliases preserve exact and fuzzy recipe behavior", async () => {
  const names = ["chips salee", "beurre non salé", "beurre au sel", "beurre doux", "beurre salé"];
  assert.deepEqual(names.map(exactIngredientKey), [
    null, null, null, "unsalted-butter", "salted-butter",
  ]);
  assert.deepEqual(await normalizeBatch(items(...names)), [
    resolved(0, "potato-chips", "potato chips"),
    unknown(1), unknown(2),
    resolved(3, "unsalted-butter", "unsalted butter"),
    resolved(4, "salted-butter", "salted butter"),
  ]);
});

test("fridge aliases and fridge-only entries cannot enter the recipe candidate set", async () => {
  const typo = "pommee de tterrre";
  const calls = [];
  const normalizer = createIngredientNormalizer({
    lexicon: [
      ...foods,
      { ...entry("recipe-test", "millet"), fridgeAliases: [typo, "long blue grain"] },
      { ingredientKey: "fridge-test", aliases: [typo], fridgeAliases: ["purple grain"] },
    ],
    proposer: async (rows) => {
      calls.push(...rows);
      return [{ index: 0, ingredientKey: "potato" }];
    },
  });

  const names = [typo, "long blue grain", "purple grain"];
  assert.deepEqual(names.map(normalizer.exactIngredientKey), [null, null, null]);
  assert.deepEqual(await normalizer.normalizeBatch(items(...names)), [
    resolved(0, "potato"), unknown(1), unknown(2),
  ]);
  assert.deepEqual(calls, [{ index: 0, name: typo, candidateKeys: ["potato"] }]);
});

test("the bundled grocery expansion preserves recipe matches and proposer candidates", async () => {
  const recipeLexicon = foods.filter(({ searchName }) => searchName != null)
    .map(({ ingredientKey, searchName, aliases }) => ({ ingredientKey, searchName, aliases }));
  const fridgeOnly = foods.filter(({ searchName }) => searchName == null);
  const fridgeNames = foods.flatMap(({ fridgeAliases = [] }) => fridgeAliases);
  assert.ok(fridgeOnly.length >= 1000);
  for (const food of fridgeOnly) {
    assert.equal(Object.hasOwn(food, "searchName"), false, food.ingredientKey);
    assert.equal(Object.hasOwn(food, "aliases"), false, food.ingredientKey);
  }
  for (const name of fridgeNames) {
    assert.equal(exactIngredientKey(name), null, name);
  }

  function recordingNormalizer(lexicon) {
    const calls = [];
    const normalizer = createIngredientNormalizer({
      lexicon,
      proposer: async (rows) => {
        calls.push(rows);
        return rows.map(({ index }) => ({ index, ingredientKey: null }));
      },
    });
    return { calls, normalizer };
  }

  const bundled = recordingNormalizer(foods);
  const recipeOnly = recordingNormalizer(recipeLexicon);
  const names = [...new Set([
    "pommee de tterrre",
    ...fridgeNames,
    ...fridgeOnly.flatMap(({ ingredientKey, imageSearchName }) => [ingredientKey, imageSearchName]),
  ])];
  for (let start = 0; start < names.length; start += 8) {
    const input = items(...names.slice(start, start + 8));
    assert.deepEqual(
      await bundled.normalizer.normalizeBatch(input),
      await recipeOnly.normalizer.normalizeBatch(input),
      JSON.stringify(input),
    );
  }
  assert.ok(bundled.calls.some((rows) => rows.some(({ candidateKeys }) => candidateKeys.length > 0)));
  assert.deepEqual(bundled.calls, recipeOnly.calls);
});

test("exact keys fold case, accents and whitespace and keep ambiguous aliases unresolved", async () => {
  assert.equal(exactIngredientKey("  PRÉSIDENT  BEURRE  Doux "), "unsalted-butter");
  assert.equal(exactIngredientKey("A\u0308PFEL"), "apple");
  assert.equal(exactIngredientKey("Nutella"), "chocolate-hazelnut-spread");
  assert.equal(exactIngredientKey("CHIPS SALÉES"), "potato-chips");
  assert.equal(exactIngredientKey("lait entir"), null);
  assert.equal(exactIngredientKey("pome de terre"), null);
  assert.equal(exactIngredientKey("tarte aux pommes"), null);
  assert.equal(exactIngredientKey("CRÈME"), null);
  assert.deepEqual(await normalizeBatch(items("CRÈME", "Banane")), [
    ambiguous(0), resolved(1, "banana"),
  ]);
});

test("sparse and out-of-order indexes and duplicate names keep their input order", async () => {
  assert.deepEqual(await normalizeBatch([
    { index: 8, name: "pome de terre" },
    { index: 2, name: "lait entir" },
    { index: 49, name: "pome de terre" },
    { index: 1, name: "zqxvf" },
  ]), [
    resolved(8, "potato"), resolved(2, "whole-milk", "whole milk"),
    resolved(49, "potato"), unknown(1),
  ]);
});

test("the automatic limit at normalized lengths 4, 5, 7 and 8", async () => {
  const normalizer = createIngredientNormalizer({
    lexicon: [entry("test-food", "rice", "bbbbbb", "dddddd", "abcdefg", "hijklmno")],
  });
  assert.deepEqual(await normalizer.normalizeBatch(items(
    "rrce", "riice", "bbbbbaa", "ddddddaa", "dddddadaa", "ddddddaaaa", "xbcdefg", "xijklmno",
  )), [
    unknown(0), resolved(1, "test-food", "rice"), unknown(2),
    resolved(3, "test-food", "rice"), unknown(4), unknown(5),
    unknown(6), resolved(7, "test-food", "rice"),
  ]);
});

test("short fuzzy matches require the same initial after exact lookup", async () => {
  assert.deepEqual(await normalizeBatch(items(
    "  PÊCHE  ", "miso", "ananas", "pomes", "aples", "pome de terre", "lait entir", "leche",
  )), [
    unknown(0), unknown(1), unknown(2), resolved(3, "apple"), resolved(4, "apple"),
    resolved(5, "potato"), resolved(6, "whole-milk", "whole milk"), resolved(7, "milk"),
  ]);
});

test("mole stays unresolved next to an exact apple alias and longer typos", async () => {
  assert.deepEqual(await normalizeBatch(items("mole", "mele", "aples", "pomes")), [
    unknown(0), resolved(1, "apple"), resolved(2, "apple"), resolved(3, "apple"),
  ]);
});

test("sake and its accented spelling resolve before the short-name fallback", async () => {
  const names = ["sake", "saké", "sale"];
  assert.deepEqual(await normalizeBatch(items(...names)), [
    resolved(0, "sake"), resolved(1, "sake"), resolved(2, "salt"),
  ]);
  assert.deepEqual(names.map(exactIngredientKey), ["sake", "sake", "salt"]);
});

test("fuzzy matching cannot replace a known food within a compound name", async () => {
  const calls = [];
  const normalizer = createIngredientNormalizer({ proposer: async (rows) => {
    calls.push(rows);
    return rows.map(({ index }) => ({ index, ingredientKey: "sweet-potato" }));
  } });

  assert.deepEqual(await normalizer.normalizeBatch(items(
    "sweet tomato", "sweett tomato", "sweet potato", "lait entir", "pome de terre",
  )), [
    unknown(0), unknown(1), resolved(2, "sweet-potato", "sweet potato"),
    resolved(3, "whole-milk", "whole milk"), resolved(4, "potato"),
  ]);
  assert.deepEqual(calls, []);
});

test("fuzzy matching can use a different alias for the same known food", async () => {
  const normalizer = createIngredientNormalizer({
    lexicon: [entry("tomato", "tomato", "tomatoes", "roasted tomatoes")],
  });
  assert.deepEqual(await normalizer.normalizeBatch(items("roasted tomato")), [
    resolved(0, "tomato"),
  ]);
});

test("bare latte stays unresolved and qualified Italian milk aliases still match", async () => {
  const names = ["latte", "latte intero", "latte scremato"];
  assert.deepEqual(await normalizeBatch(items(...names)), [
    unknown(0), resolved(1, "whole-milk", "whole milk"), resolved(2, "skim-milk", "skim milk"),
  ]);
  assert.deepEqual(names.map(exactIngredientKey), [null, "whole-milk", "skim-milk"]);
});

test("held-out typos can resolve on both sides of a compound name", async () => {
  const names = ["oignn vert", "lait écrém", "unssalted buttter", "applle sauc", "pommee de tterre"];
  for (const name of names) assert.equal(exactIngredientKey(name), null, name);
  assert.deepEqual(await normalizeBatch(items(...names)), [
    resolved(0, "green-onion", "green onion"),
    resolved(1, "skim-milk", "skim milk"),
    resolved(2, "unsalted-butter", "unsalted butter"),
    resolved(3, "applesauce"),
    resolved(4, "potato"),
  ]);
});

test("the lead is measured between distinct foods and includes near runners-up", async () => {
  const food = entry("test-food", "banana", "abcdefgh", "abxdefgh");
  const rival = entry("rival-food", "potato", "abxduvwi");
  const withoutRival = createIngredientNormalizer({ lexicon: [food] });
  const input = items("abzdefgh", "abxdifgh", "abxdifgi");

  assert.deepEqual(await withoutRival.normalizeBatch(input), [
    resolved(0, "test-food", "banana"), resolved(1, "test-food", "banana"),
    resolved(2, "test-food", "banana"),
  ]);
  const withRival = createIngredientNormalizer({ lexicon: [rival, food] });
  assert.deepEqual(await withRival.normalizeBatch(input), [
    resolved(0, "test-food", "banana"), resolved(1, "test-food", "banana"), ambiguous(2),
  ]);
});

test("preserves form when an edit would remove, add or switch a qualifier", async () => {
  const names = [
    "green onion", "onion", "whole milk", "skim milk", "apple", "applesauce",
    "red onion", "whole", "milk skim", "lait demi-ecreme", "pomme séchée", "fresh rice",
  ];
  assert.deepEqual(await normalizeBatch(items(...names)), [
    resolved(0, "green-onion", "green onion"), resolved(1, "onion"),
    resolved(2, "whole-milk", "whole milk"), resolved(3, "skim-milk", "skim milk"),
    resolved(4, "apple"), resolved(5, "applesauce"),
    unknown(6), unknown(7), unknown(8), unknown(9), unknown(10), unknown(11),
  ]);

  const normalizer = createIngredientNormalizer({ lexicon: [
    entry("dried-basil", "dried basil"), entry("green-beans", "green beans"),
  ] });
  assert.deepEqual(await normalizer.normalizeBatch(items("dry basil", "red beans", "driied basil")), [
    unknown(0), unknown(1), resolved(2, "dried-basil", "dried basil"),
  ]);
});

test("invalid inputs preserve their index and are never handed to the proposer", async () => {
  const invalidNames = [
    ...fixtures.invalidInputCases.flatMap(({ items }) => items.map(({ name }) => name)),
    "", "   ", "a".repeat(81), "😀".repeat(40) + "x", undefined, 12,
    "apple, pear", "apple\u007f", "apple\u0085", "apple\n",
  ];
  let calls = 0;
  const normalizer = createIngredientNormalizer({ proposer: () => { calls++; } });
  assert.deepEqual(await normalizer.normalizeBatch(items(...invalidNames)),
    invalidNames.map((_, index) => unknown(index)));
  for (const name of invalidNames) assert.equal(normalizer.exactIngredientKey(name), null);
  assert.equal(calls, 0);
});

test("checks canonical query terms after exact and fuzzy matching", async () => {
  const validAtLimit = "a".repeat(78) + "😀";
  const lexicon = [
    entry("valid", validAtLimit, "valid term"),
    entry("too-long", "a".repeat(79) + "😀", "long word"),
    entry("comma", "salt, pepper", "mixed spices"),
    entry("control", "tea\u0000", "black tea"),
    entry("blank", " ", "blank food"),
    entry("unsafe-rival", "tea, coffee", "blank mood"),
  ];
  const normalizer = createIngredientNormalizer({ lexicon });
  const names = ["valid term", "long word", "long wor", "mixed spices", "black tea", "blank food", "blank hood"];
  assert.deepEqual(await normalizer.normalizeBatch(items(...names)), [
    resolved(0, "valid", validAtLimit), unknown(1), unknown(2), unknown(3), unknown(4), unknown(5), unknown(6),
  ]);
  assert.equal(normalizer.exactIngredientKey(validAtLimit), "valid");
  assert.equal(normalizer.exactIngredientKey("mixed spices"), null);
});

// The V1 response fixtures use two one-edit inputs that P1 resolves without a proposer.
// Keep their indexes and candidate keys and use three-edit inputs to exercise the boundary.
const fallbackNames = new Map([[3, "pommee de tterrre"], [5, "laiittt entier"]]);
for (const fixture of fixtures.proposerCases) {
  test(`V1 proposal fixture: ${fixture.case}`, async () => {
    const offered = fixture.items.map(row => ({ ...row, name: fallbackNames.get(row.index) }));
    const batch = offered.map(({ index, name }) => ({ index, name }));
    const expected = await normalizeBatch(batch);
    assert.deepEqual(expected, [ambiguous(3), ambiguous(5)]);

    const calls = [];
    const controller = new AbortController();
    const normalizer = createIngredientNormalizer({ proposer: async (rows, { signal }) => {
      calls.push({ rows, signal });
      return [...fixture.response.proposals].reverse();
    } });
    if (fixture.valid) expected[0] = resolved(3, "potato");
    assert.deepEqual(await normalizer.normalizeBatch(batch, { signal: controller.signal }), expected);
    assert.deepEqual(calls, [{ rows: offered, signal: controller.signal }]);
  });
}

test("only eligible rows count toward the eight-item proposer limit", async () => {
  const calls = [];
  const normalizer = createIngredientNormalizer({ proposer: async (rows) => {
    calls.push(rows);
    return rows.map(({ index }) => ({ index, ingredientKey: "potato" }));
  } });

  const name = fallbackNames.get(3);
  const input = items("lait entir", "creem", "zqxvf", ...Array(10).fill(name));
  const eligible = input.slice(3, 11);
  assert.deepEqual(await normalizer.normalizeBatch(input), [
    resolved(0, "whole-milk", "whole milk"), ambiguous(1), unknown(2),
    ...eligible.map(({ index }) => resolved(index, "potato")),
    ambiguous(11), ambiguous(12),
  ]);
  assert.deepEqual(calls, [eligible.map(row => ({ ...row, candidateKeys: ["potato"] }))]);
});

test("a misspelled shared alias stays ambiguous without calling the proposer", async () => {
  let calls = 0;
  const normalizer = createIngredientNormalizer({ proposer: async () => { calls++; } });
  assert.deepEqual(await normalizer.normalizeBatch(items("creem")), [ambiguous(0)]);
  assert.equal(calls, 0);
});

test("eight ambiguous rows leave room for an eligible row at its original index", async () => {
  const calls = [];
  const normalizer = createIngredientNormalizer({ proposer: async (rows) => {
    calls.push(rows);
    return [{ index: 17, ingredientKey: "potato" }];
  } });

  const ambiguousItems = items(...Array(8).fill("creem"));
  const eligible = { index: 17, name: fallbackNames.get(3) };
  assert.deepEqual(await normalizer.normalizeBatch([...ambiguousItems, eligible]), [
    ...ambiguousItems.map(({ index }) => ambiguous(index)),
    resolved(17, "potato"),
  ]);
  assert.deepEqual(calls, [[{ ...eligible, candidateKeys: ["potato"] }]]);
});

test("rejects an entire malformed batch and never accepts a provider search name", async () => {
  const input = [{ index: 3, name: fallbackNames.get(3) }, { index: 5, name: fallbackNames.get(5) }];
  const valid = { index: 3, ingredientKey: "potato" };
  const malformed = [
    undefined,
    [{ ...valid }, { index: 3, ingredientKey: null }],
    [valid, { index: 7, ingredientKey: null }],
    [valid, null],
    [valid, { index: 5, ingredientKey: "whole-milk", searchName: "provider text" }],
    [valid, { missingIndex: 5, ingredientKey: "whole-milk" }],
    [valid, { index: 5, missingKey: "whole-milk" }],
    [valid, { index: 5, ingredientKey: 42 }],
  ];
  for (const response of malformed) {
    const normalizer = createIngredientNormalizer({ proposer: async () => response });
    assert.deepEqual(await normalizer.normalizeBatch(input), [ambiguous(3), ambiguous(5)]);
  }
});

test("a proposer cannot insert its own eligible key or change the row index", async () => {
  const normalizer = createIngredientNormalizer({ proposer: async ([row]) => {
    row.candidateKeys.push("apple");
    row.index = 8;
    return [{ index: 0, ingredientKey: "apple" }];
  } });
  assert.deepEqual(await normalizer.normalizeBatch(items(fallbackNames.get(3))), [ambiguous(0)]);
});

test("canonical terms are checked again before applying a proposal", async () => {
  const potato = entry("potato", "potato", "pomme de terre");
  const normalizer = createIngredientNormalizer({
    lexicon: [potato],
    proposer: async ([{ index }]) => {
      potato.searchName = "potato, pepper";
      return [{ index, ingredientKey: "potato" }];
    },
  });
  assert.deepEqual(await normalizer.normalizeBatch(items(fallbackNames.get(3))), [ambiguous(0)]);
});

test("a proposer failure or provider timeout preserves every prior decision", async () => {
  const input = items("lait entir", fallbackNames.get(3), "zqxvf");
  for (const error of [new Error("provider failed"), new DOMException("deadline", "TimeoutError")]) {
    const normalizer = createIngredientNormalizer({ proposer: () => { throw error; } });
    assert.deepEqual(await normalizer.normalizeBatch(input, { signal: new AbortController().signal }), [
      resolved(0, "whole-milk", "whole milk"), ambiguous(1), unknown(2),
    ]);
  }
});

test("propagates cancellation before resolution", async () => {
  const reason = new Error("caller cancelled");
  const normalizer = createIngredientNormalizer({ proposer: () => assert.fail("aborted input") });
  await assert.rejects(normalizer.normalizeBatch(items(fallbackNames.get(3)), {
    signal: AbortSignal.abort(reason),
  }), (error) => error === reason);
});

test("propagates cancellation while an unresponsive proposer is in flight", { timeout: 1000 }, async () => {
  const controller = new AbortController();
  const reason = new Error("request dropped");
  let started;
  const dispatched = new Promise(resolve => { started = resolve; });
  const normalizer = createIngredientNormalizer({ proposer: () => {
    started();
    return new Promise(() => {});
  } });
  const batch = normalizer.normalizeBatch(items(fallbackNames.get(3)), { signal: controller.signal });
  await dispatched;
  controller.abort(reason);
  await assert.rejects(batch, (error) => error === reason);
});
