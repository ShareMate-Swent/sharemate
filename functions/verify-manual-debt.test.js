// Co-authored-by: OpenAI Codex <noreply@openai.com>
const assert = require("node:assert/strict");
const { execFile } = require("node:child_process");
const { once } = require("node:events");
const { createServer } = require("node:http");
const path = require("node:path");
const { test } = require("node:test");
const { promisify } = require("node:util");

const run = promisify(execFile);
const script = path.join(__dirname, "scripts", "verify-manual-debt.js");
const basePath = "/demo-sharemate/europe-west6";
const recordPath = `${basePath}/recordManualDebt`;
const changePath = `${basePath}/changeManualDebt`;

function reply(response, code, payload) {
  response.writeHead(code, { "content-type": "application/json" });
  response.end(JSON.stringify(payload));
}

async function assertProbeFailure(t, firstResponse, expectedError) {
  const requests = [];
  const server = createServer((request, response) => {
    requests.push(request.url);
    if (request.url === recordPath) {
      firstResponse(response);
    } else {
      reply(response, 401, { error: { status: "UNAUTHENTICATED" } });
    }
  });
  t.after(() => new Promise((resolve, reject) => {
    server.close((error) => error ? reject(error) : resolve());
    server.closeAllConnections();
  }));
  const listening = once(server, "listening");
  server.listen(0, "127.0.0.1");
  await listening;
  const baseUrl = `http://127.0.0.1:${server.address().port}${basePath}`;

  await assert.rejects(run(process.execPath, [script, baseUrl], { timeout: 10_000 }), (error) => {
    assert.equal(error.code, 1);
    assert.match(error.stderr, /^recordManualDebt at /);
    assert.match(error.stderr, expectedError);
    assert.equal(error.stdout.trim(), "changeManualDebt is reachable and requires authentication.");
    return true;
  });
  assert.deepEqual(requests, [recordPath, changePath]);
}

test("a missing callable (404) fails and the other callable is still probed", async (t) => {
  await assertProbeFailure(t, (response) => reply(response, 404, {}),
    /expected HTTP 401, got 404/);
});

test("a 401 with a different error status fails", async (t) => {
  await assertProbeFailure(t, (response) => reply(response, 401, { error: { status: "INTERNAL" } }),
    /expected the Firebase callable error UNAUTHENTICATED/);
});

test("a 200 response fails", async (t) => {
  await assertProbeFailure(t, (response) => reply(response, 200, { result: {} }),
    /expected HTTP 401, got 200/);
});

test("a dropped connection fails", async (t) => {
  await assertProbeFailure(t, (response) => response.destroy(), /fetch failed/);
});

test("a missing base URL exits with a usage error", async () => {
  await assert.rejects(run(process.execPath, [script], { timeout: 10_000 }), {
    code: 1,
    stderr: /Pass the Firebase Functions base URL after --\./,
    stdout: "",
  });
});
