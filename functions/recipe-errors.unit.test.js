// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { recipeError, withRecipeCooldown, nextUtcDay } = require('./recipe-errors');
const { reserveRecipeRequest, recipeBudgetDocument } = require('./recipe-rate-limit');
const { reserveRecipeDetail, detailBudgetRefs, DETAIL_POLICY } = require('./recipe-detail-budget');
const { suggestRecipes } = require('./recipes');
const { getRecipeDetails } = require('./recipe-details');
function fixture() {
  const rows = new Map();
  const collection = name => ({ doc: id => {
    const path = name + '/' + id;
    return {
      path,
      collection: child => collection(path + '/' + child),
      get: async () => ({
        exists: name === 'households' || rows.has(path),
        data: () => name === 'households' ? { memberIds: ['member'] } : rows.get(path),
      }),
    };
  } });
  return { rows,
    collection,
    runTransaction: async block => {
      const writes = [];
      const result = await block({ get: async ref => ({ exists: rows.has(ref.path), data: () => rows.get(ref.path) }),
        set: (ref, value) => writes.push([ref.path, value]) });
      writes.forEach(([key, value]) => rows.set(key, value));
      return result;
    } };
}
const current = Date.parse('2030-01-01T23:59:50Z');
const stored = (count, time = current) => ({ day: new Date(time).toISOString().slice(0,10), count: BigInt(count), lastAcceptedAt: BigInt(time) });
test('metadata is versioned, allowlisted and JSON safe without coercing unsafe values', () => {
  const error = recipeError('user_daily', { retryAfterMillis: 1000, resetAtEpochMillis: current, token: 'private', path: 'secret' });
  assert.deepEqual(JSON.parse(JSON.stringify(error.details)), { version: 1, reason: 'user_daily', retryAfterMillis: 1000, resetAtEpochMillis: current });
  for (const value of [1n, '1000', -1, NaN, Infinity, Number.MAX_SAFE_INTEGER + 1, 0.1]) {
    assert.deepEqual(recipeError('user_daily', { retryAfterMillis: value, resetAtEpochMillis: value }).details, { version: 1, reason: 'user_daily' });
  }
  for (const reason of ['unknown', '__proto__', 'toString']) assert.throws(() => recipeError(reason));
});
test('provider quota and authorization never invent recovery/reset timing', () => {
  for (const reason of ['provider_quota', 'access', 'authentication', 'configuration', 'not_found', 'invalid_request']) {
    assert.deepEqual(recipeError(reason, { retryAfterMillis: 1, resetAtEpochMillis: current }).details, { version: 1, reason });
  }
});
test('known suggestion daily reset preserves the cross-midnight cooldown', async () => {
  const db = fixture(); const ref = recipeBudgetDocument(db, 'member');
  db.rows.set(ref.path, stored(10));
  await assert.rejects(reserveRecipeRequest(db, 'member', () => current), e => {
    assert.equal(e.code, 'resource-exhausted');
    assert.deepEqual(e.details, { version: 1, reason: 'user_daily', retryAfterMillis: 30000, resetAtEpochMillis: nextUtcDay(current) });
    return true;
  });
  assert.equal(db.rows.get(ref.path).count, 10n);
  await assert.rejects(reserveRecipeRequest(db, 'member', () => current + 10000), e => e.details.reason === 'cooldown' && e.details.retryAfterMillis === 20000 && !('resetAtEpochMillis' in e.details));
  await reserveRecipeRequest(db, 'member', () => current + 30000);
  assert.equal(db.rows.get(ref.path).count, 1);
});
test('detail per-user and project daily reasons are based on actual atomic counters', async () => {
  assert.deepEqual(DETAIL_POLICY, { userDaily: 20, projectDaily: 60, cooldownMillis: 2000 });
  for (const [which, count, reason] of [[0, 20, 'user_daily'], [1, 60, 'project_daily']]) {
    const db = fixture(); const refs = detailBudgetRefs(db, 'member');
    db.rows.set(refs[which].path, stored(count, current - 5000));
    await assert.rejects(reserveRecipeDetail(db, 'member', () => current), e => {
      assert.equal(e.details.reason, reason); assert.equal(e.details.resetAtEpochMillis, nextUtcDay(current));
      assert.equal(e.details.retryAfterMillis, 10000); assert.doesNotThrow(() => JSON.stringify(e.details)); return true;
    });
    assert.equal(db.rows.size, 1);
  }
});
test('failed provider attempts expose only the known remaining application cooldown', () => {
  const error = recipeError('timeout');
  assert.deepEqual(withRecipeCooldown(error, current + 30000, () => current + 8000).details,
    { version: 1, reason: 'timeout', retryAfterMillis: 22000 });
  assert.equal(withRecipeCooldown(recipeError('provider_quota'), current + 30000).details.retryAfterMillis, undefined);
});
test('both services return safe structured provider errors, not response diagnostics', async () => {
  for (const detail of [false, true]) {
    for (const status of [402, 429, 500]) {
      const db = fixture(); let calls = 0;
      if (detail) db.rows.set('households/home/generatedRecipes/12', {
        title: 'Soup', ingredients: [{ name: 'Rice' }],
      });
      const transport = async () => { calls++; return { status, ok: false, text: async () => 'private key/token/body' }; };
      const result = detail ? getRecipeDetails(db, 'member', { householdId:'home', recipeId:'12' }, () => 'private-key', transport)
        : suggestRecipes(db, 'member', { householdId:'home', ingredients:['rice'] }, () => 'private-key', transport);
      await assert.rejects(result, error => {
        assert.equal(error.details.version, 1);
        assert.equal(error.details.reason, status === 500 ? 'service' : 'provider_quota');
        if (status !== 500) assert.equal(error.details.resetAtEpochMillis, undefined);
        assert.equal(JSON.stringify(error).includes('private'), false); return true;
      });
      assert.equal(calls, 1);
      const budget = detail ? detailBudgetRefs(db, 'member')[0] : recipeBudgetDocument(db, 'member');
      assert.equal(db.rows.get(budget.path).count, 1);
    }
  }
});


test('typed transport exceptions cannot relay arbitrary messages, identifiers or details', async () => {
  const { HttpsError } = require('firebase-functions/v2/https');
  const { safeRecipeError } = require('./recipe-errors');
  for (const input of [new HttpsError('internal', 'private credential', { token: 'private' }),
      new HttpsError('unavailable', 'private credential', { version:1, reason:'service', retryAfterMillis:1000, user:'private' })]) {
    const safe = safeRecipeError(input);
    assert.equal(JSON.stringify(safe).includes('private'), false);
    assert.equal(safe.details.reason, 'service');
  }
});
