// Co-authored-by: OpenAI Codex <noreply@openai.com>
const MANUAL_DEBT_CALLABLES = ["recordManualDebt", "changeManualDebt"];
const CALLABLE_METHOD = "POST";
const CONTENT_TYPE_HEADER = "content-type";
const JSON_CONTENT_TYPE = "application/json";
const REDIRECT_POLICY = "error";
const EMPTY_CALLABLE_REQUEST = JSON.stringify({ data: {} });
const UNAUTHENTICATED_HTTP_STATUS = 401;
const UNAUTHENTICATED_CALLABLE_STATUS = "UNAUTHENTICATED";
const ERROR_FIELD = "error";
const STATUS_FIELD = "status";
const PROBE_TIMEOUT_MS = 45_000;
const FAILURE_EXIT_CODE = 1;
const URL_PATH_SEPARATOR = "/";
const FIRST_USER_ARG_INDEX = 2;
const MESSAGES = {
  unexpectedHttpStatus: (status) => `expected HTTP ${UNAUTHENTICATED_HTTP_STATUS}, got ${status}`,
  unexpectedCallableStatus: `expected the Firebase callable error ${UNAUTHENTICATED_CALLABLE_STATUS}`,
  missingBaseUrl: "Pass the Firebase Functions base URL after --.",
  reachable: (name) => `${name} is reachable and requires authentication.`,
  failed: (name, origin, message) => `${name} at ${origin}: ${message}`,
};

// Both functions check authentication before touching the ledger.
async function verifyCallable(baseUrl, name) {
  const url = new URL(name, baseUrl);
  const response = await fetch(url, {
    method: CALLABLE_METHOD,
    headers: { [CONTENT_TYPE_HEADER]: JSON_CONTENT_TYPE },
    body: EMPTY_CALLABLE_REQUEST,
    signal: AbortSignal.timeout(PROBE_TIMEOUT_MS),
    redirect: REDIRECT_POLICY,
  });
  if (response.status !== UNAUTHENTICATED_HTTP_STATUS) {
    throw new Error(MESSAGES.unexpectedHttpStatus(response.status));
  }
  const result = await response.json();
  if (result?.[ERROR_FIELD]?.[STATUS_FIELD] !== UNAUTHENTICATED_CALLABLE_STATUS) {
    throw new Error(MESSAGES.unexpectedCallableStatus);
  }
}

async function main(endpoint) {
  if (!endpoint) {
    throw new Error(MESSAGES.missingBaseUrl);
  }
  const baseUrl = new URL(endpoint.endsWith(URL_PATH_SEPARATOR)
    ? endpoint
    : `${endpoint}${URL_PATH_SEPARATOR}`);
  for (const name of MANUAL_DEBT_CALLABLES) {
    try {
      await verifyCallable(baseUrl, name);
      console.log(MESSAGES.reachable(name));
    } catch (error) {
      console.error(MESSAGES.failed(name, baseUrl.origin, error.message));
      process.exitCode = FAILURE_EXIT_CODE;
    }
  }
}

if (require.main === module) {
  const [baseUrl] = process.argv.slice(FIRST_USER_ARG_INDEX);
  main(baseUrl).catch((error) => {
    console.error(error.message);
    process.exitCode = FAILURE_EXIT_CODE;
  });
}

module.exports = { MANUAL_DEBT_CALLABLES };
