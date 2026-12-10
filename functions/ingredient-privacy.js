// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { MAX_INGREDIENT_NAME_LENGTH } = require("./ingredient-limits");

const UNSAFE_NAME = /[,\u0000-\u001f\u007f]/;
const PERSONAL_CONTENT = /@|:\/\/|www\.|[()[\]{}]|\p{Nd}{5}|(?:\p{Nd}[ +.\p{Pd}]*){6}\p{Nd}/u;

function isGroqFoodName(name) {
  if (typeof name !== "string" || !name.trim() || name.length > MAX_INGREDIENT_NAME_LENGTH ||
      UNSAFE_NAME.test(name)) return false;
  const checked = name.normalize("NFKC").toLowerCase();
  return !UNSAFE_NAME.test(checked) && !PERSONAL_CONTENT.test(checked);
}

module.exports = { isGroqFoodName };
