// Co-authored-by: OpenAI Codex <noreply@openai.com>
const assert = require("node:assert/strict");
const { test } = require("node:test");
const { createGroqProposer } = require("./ingredient-groq");
const { groqCases, invalidInputCases, queryCases } = require("../docs/recipes/ingredient-normalization-v1.fixtures.json");
const { $defs } = require("../docs/recipes/ingredient-normalization-v1.schema.json");

const valid = groqCases.find(fixture => fixture.valid);
const firstRow = valid.items[0];

function completion(content, finishReason = "stop") {
  return { choices: [{ finish_reason: finishReason, message: { content } }] };
}

function jsonResponse(envelope) {
  return { ok: true, json: async () => envelope };
}

function configured(transport) {
  return createGroqProposer({ key: "test-key", transport });
}

test("missing or blank key disables all HTTP calls", async t => {
  const transport = t.mock.fn();
  assert.deepEqual(await createGroqProposer()(valid.items), []);
  for (const key of [undefined, "", " \n", 42]) {
    assert.deepEqual(await createGroqProposer({ key, transport })(valid.items), []);
  }
  assert.equal(transport.mock.callCount(), 0);
});

test("sends only bounded rows to the fixed JSON endpoint and preserves sparse indexes", async t => {
  const { items, response } = valid;
  const transport = t.mock.fn(async (url, request) => {
    assert.equal(url, "https://api.groq.com/openai/v1/chat/completions");
    assert.equal(request.method, "POST");
    assert.equal(request.redirect, "error");
    assert.equal(request.headers.authorization, "Bearer test-key");
    assert.equal(request.headers["content-type"], "application/json");
    assert.equal(request.signal.aborted, false);
    const body = JSON.parse(request.body);
    assert.equal(body.model, "openai/gpt-oss-20b");
    assert.deepEqual(body.response_format, { type: "json_object" });
    assert.equal(Object.hasOwn(body, "tools"), false);
    assert.equal(Object.hasOwn(body, "tool_choice"), false);
    assert.deepEqual(body.messages.map(message => message.role), ["system", "user"]);
    assert.deepEqual(JSON.parse(body.messages[1].content), items);
    assert.equal(request.body.includes("test-key"), false);
    return jsonResponse(completion(JSON.stringify({ proposals: [...response.proposals].reverse() })));
  });
  assert.deepEqual(await createGroqProposer({ key: " test-key ", transport })(items), response.proposals);
  assert.equal(transport.mock.callCount(), 1);
});

for (const { case: name, items, response, valid: accepted } of groqCases) {
  test(`V1 fixture: ${name}`, async () => {
    const propose = configured(async () => jsonResponse(completion(JSON.stringify(response))));
    assert.deepEqual(await propose(items), accepted ? response.proposals : []);
  });
}

test("accepts the V1 batch, index, name and candidate limits inclusively", async () => {
  const items = Array.from({ length: $defs.groqItems.maxItems }, (_, i) => ({
    index: $defs.index.maximum - i,
    name: "é".repeat($defs.searchName.maxLength),
    candidateKeys: Array.from({ length: $defs.groqItems.items.properties.candidateKeys.maxItems },
      (_, n) => "a".repeat($defs.key.maxLength - 1) + n),
  }));
  const proposals = items.map(({ index, candidateKeys }) => ({ index, ingredientKey: candidateKeys[0] }));
  const propose = configured(async () => jsonResponse(completion(JSON.stringify({ proposals }))));
  assert.deepEqual(await propose(items), proposals);
});

test("rejects invalid input before invoking the transport", async t => {
  const transport = t.mock.fn();
  const propose = configured(transport);
  const commas = queryCases[0].items.find(row => row.name.includes(","));
  const invalidRows = [
    null, {}, { ...firstRow, stockId: "private" },
    ...[-1, 50, 1.5, "3"].map(index => ({ ...firstRow, index })),
    ...["", "  ", null, "x".repeat(81), "🍎".repeat(41), commas.name,
      invalidInputCases[0].items[0].name, "lait\u007f"].map(name => ({ ...firstRow, name })),
    ...[null, [], ["apple", "apple"], ["a", "b", "c", "d", "e", "f"], ["Apple"], ["a--b"],
      [""], ["a\n"], ["a".repeat(65)], [null], Array(1)].map(candidateKeys => ({ ...firstRow, candidateKeys })),
  ];
  const batches = [null, [], Array(1), Array.from({ length: 9 }, (_, index) => ({ ...firstRow, index })),
    [firstRow, firstRow], ...invalidRows.map(row => [row])];
  for (const items of batches) {
    assert.deepEqual(await propose(items), [], JSON.stringify(items));
  }
  assert.equal(transport.mock.callCount(), 0);
});

test("every privacy fixture agrees with the adapter's HTTP boundary", async t => {
  const { cases } = require("../docs/recipes/groq-privacy.fixtures.json");
  assert.equal(cases.length, 18);
  for (const { name, eligible } of [...cases,
    { name: "٠٧٩–١٢٣–٤٥–٦٧", eligible: false },
    { name: "milk，cream", eligible: false },
  ]) {
    const items = [{ ...firstRow, name }];
    const proposals = [{ index: firstRow.index, ingredientKey: null }];
    const transport = t.mock.fn(async (_, request) => {
      assert.deepEqual(JSON.parse(JSON.parse(request.body).messages[1].content), items);
      return jsonResponse(completion(JSON.stringify({ proposals })));
    });
    assert.deepEqual(await configured(transport)(items), eligible ? proposals : []);
    assert.equal(transport.mock.callCount(), Number(eligible));
  }
});

test("rejects invalid provider envelopes, completion JSON and proposal rows", async () => {
  const [first, second] = valid.response.proposals;
  const invalidBodies = [
    null, {}, { choices: [] }, { choices: [null] },
    completion(null), completion("{"), completion(JSON.stringify(valid.response), "length"),
    ...[
      null, [], { proposals: {} }, { ...valid.response, text: "extra" },
      ...[
        null, {}, { index: first.index }, { ...first, ingredientKey: 42 },
        { ...first, index: String(first.index) }, { ...first, index: 49 },
        { ...second }, { ...first, searchName: "potato" },
      ].map(row => ({ proposals: [row, second] })),
    ].map(body => completion(JSON.stringify(body))),
  ];
  for (const body of invalidBodies) {
    assert.deepEqual(await configured(async () => jsonResponse(body))(valid.items), [], JSON.stringify(body));
  }
});

test("429, provider errors and unreadable bodies skip the batch without retry", async t => {
  const json = t.mock.fn();
  const transports = [
    async () => ({ ok: false, status: 429, json }),
    async () => ({ ok: false, status: 500, json }),
    async () => { throw new Error("Network failure"); },
    async () => ({ ok: true, json: async () => { throw new SyntaxError("Invalid response"); } }),
  ];
  for (const send of transports) {
    const transport = t.mock.fn(send);
    assert.deepEqual(await configured(transport)(valid.items), []);
    assert.equal(transport.mock.callCount(), 1);
  }
  assert.equal(json.mock.callCount(), 0);
});

test("one HTTP deadline covers the transport and body together", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const headers = Promise.withResolvers();
  const bodyStarted = Promise.withResolvers();
  const body = Promise.withResolvers();
  let requestSignal;
  const pending = configured((_url, { signal }) => {
    requestSignal = signal;
    return headers.promise;
  })(valid.items);
  t.mock.timers.tick(1499);
  headers.resolve({ ok: true, json: () => {
    bodyStarted.resolve();
    return body.promise;
  } });
  await bodyStarted.promise;
  assert.equal(requestSignal.aborted, false);
  t.mock.timers.tick(1);
  assert.deepEqual(await pending, []);
  assert.equal(requestSignal.aborted, true);
  body.resolve(completion(JSON.stringify(valid.response)));
});

test("timing out before headers prevents reading a late response", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const headers = Promise.withResolvers();
  const json = t.mock.fn();
  const pending = configured(() => headers.promise)(valid.items);
  t.mock.timers.tick(1500);
  assert.deepEqual(await pending, []);
  headers.resolve({ ok: true, json });
  await Promise.resolve();
  assert.equal(json.mock.callCount(), 0);
});

test("propagates an already-cancelled caller and never dispatches", async t => {
  const transport = t.mock.fn();
  const reason = new Error("Cancelled before dispatch");
  await assert.rejects(configured(transport)(valid.items, { signal: AbortSignal.abort(reason) }),
    error => error === reason);
  assert.equal(transport.mock.callCount(), 0);
});

for (const stage of ["transport", "body"]) {
  test(`propagates caller cancellation during the ${stage}`, async () => {
    const controller = new AbortController();
    const started = Promise.withResolvers();
    const ignored = new Promise(() => {});
    const propose = configured((_url, { signal }) => {
      if (stage === "transport") {
        started.resolve(signal);
        return ignored;
      }
      return { ok: true, json: () => {
        started.resolve(signal);
        return ignored;
      } };
    });
    const pending = propose(valid.items, { signal: controller.signal });
    const requestSignal = await started.promise;
    const reason = new Error("Caller cancelled");
    controller.abort(reason);
    await assert.rejects(pending, error => error === reason);
    assert.equal(requestSignal.reason, reason);
  });
}
