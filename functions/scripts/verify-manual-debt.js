const MANUAL_DEBT_CALLABLES = ["recordManualDebt", "changeManualDebt"];
const CALLABLE_METHOD = "POST";
const JSON_CONTENT_TYPE = "application/json";
const EMPTY_CALLABLE_REQUEST = JSON.stringify({ data: {} });
const UNAUTHENTICATED_HTTP_STATUS = 401;
const UNAUTHENTICATED_CALLABLE_STATUS = "UNAUTHENTICATED";
const PROBE_TIMEOUT_MS = 10_000;
const FAILURE_EXIT_CODE = 1;

// Both functions check authentication before touching the ledger.
async function verifyCallable(baseUrl, name) {
  const url = new URL(name, baseUrl);
  const response = await fetch(url, {
    method: CALLABLE_METHOD,
    headers: { "content-type": JSON_CONTENT_TYPE },
    body: EMPTY_CALLABLE_REQUEST,
    signal: AbortSignal.timeout(PROBE_TIMEOUT_MS),
    redirect: "error",
  });
  if (response.status !== UNAUTHENTICATED_HTTP_STATUS) {
    throw new Error(`expected HTTP ${UNAUTHENTICATED_HTTP_STATUS}, got ${response.status}`);
  }
  const result = await response.json();
  if (result?.error?.status !== UNAUTHENTICATED_CALLABLE_STATUS) {
    throw new Error(`expected the Firebase callable error ${UNAUTHENTICATED_CALLABLE_STATUS}`);
  }
}

async function main(endpoint) {
  if (!endpoint) {
    throw new Error("Pass the Firebase Functions base URL after --.");
  }
  const baseUrl = new URL(endpoint.endsWith("/") ? endpoint : `${endpoint}/`);
  for (const name of MANUAL_DEBT_CALLABLES) {
    try {
      await verifyCallable(baseUrl, name);
      console.log(`${name} is reachable and requires authentication.`);
    } catch (error) {
      console.error(`${name} at ${baseUrl.origin}: ${error.message}`);
      process.exitCode = FAILURE_EXIT_CODE;
    }
  }
}

const [, , baseUrl] = process.argv;
main(baseUrl).catch((error) => {
  console.error(error.message);
  process.exitCode = FAILURE_EXIT_CODE;
});
