// Co-authored-by: OpenAI Codex <noreply@openai.com>
const assert = require("node:assert/strict");
const { test } = require("node:test");
const { MAX_INGREDIENTS, MAX_INGREDIENT_NAME_LENGTH } = require("./ingredient-limits");
const { $defs: limits } = require("../docs/recipes/ingredient-normalization-v1.schema.json");

test("ingredient normalization schema stays aligned with callable size limits", () => {
  assert.equal(limits.items.maxItems, MAX_INGREDIENTS);
  assert.equal(limits.decisions.maxItems, MAX_INGREDIENTS);
  assert.equal(limits.matchedIngredientIndexesV1.maxItems, MAX_INGREDIENTS);
  assert.equal(limits.index.maximum, MAX_INGREDIENTS - 1);
  // JSON Schema maxLength counts Unicode code points; the callable checks UTF-16 code units.
  assert.equal(limits.name.maxLength, MAX_INGREDIENT_NAME_LENGTH);
  assert.equal(limits.searchName.maxLength, MAX_INGREDIENT_NAME_LENGTH);
});
