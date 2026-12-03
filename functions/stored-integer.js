// Co-authored-by: OpenAI Codex <noreply@openai.com>
const INTEGER_TYPES = ["number", "bigint"];
const INVALID_INTEGER = "Invalid stored integer";

/** Normalize primitive Number/BigInt values only when exactly representable as safe integers. */
function storedInteger(value) {
  if (!INTEGER_TYPES.includes(typeof value) || !Number.isSafeInteger(Number(value))) {
    throw new Error(INVALID_INTEGER);
  }
  return Number(value);
}
module.exports = { storedInteger };
