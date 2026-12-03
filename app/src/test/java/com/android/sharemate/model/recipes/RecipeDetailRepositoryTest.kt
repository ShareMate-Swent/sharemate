// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import com.google.android.gms.tasks.Tasks
import com.google.firebase.functions.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

internal fun detailWire(): Map<String, Any?> =
    mapOf(
        "id" to "12",
        "title" to "Soup",
        "ingredients" to
            listOf(
                mapOf(
                    "name" to "Rice",
                    "amount" to 2.0,
                    "unit" to "cups",
                    "original" to "2 cups rice")),
        "sections" to
            listOf(
                mapOf(
                    "name" to "Sauce",
                    "steps" to
                        listOf(
                            mapOf("number" to 2, "text" to "Mix"),
                            mapOf("number" to 1, "text" to "Rest")))),
        "sourceUrl" to "https://example.org/recipe",
        "partial" to false)

internal fun detailFixture(id: String = "12") =
    RecipeDetail(
        id,
        "Soup",
        null,
        listOf(RecipeDetailIngredient("Rice", 2.0, "cups", "2 cups rice")),
        listOf(
            RecipeDetailSection(
                "Sauce", listOf(RecipeDetailStep(2, "Mix"), RecipeDetailStep(1, "Rest")))),
        null,
        "https://example.org/recipe",
        false)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@OptIn(ExperimentalCoroutinesApi::class)
class RecipeDetailRepositoryTest {
  @Test
  fun completeAndOptionalFieldsKeepOrderWithoutInventingData() = runTest {
    val data = decodeRecipeDetail(detailWire(), "12")
    assertEquals(listOf("Mix", "Rest"), data.sections.single().steps.map { it.text })
    assertEquals(listOf(2, 1), data.sections.single().steps.map { it.number })
    assertEquals(2.0, data.ingredients.single().amount)
    val missing = decodeRecipeDetail(mapOf("id" to "12", "title" to "Soup"), "12")
    assertTrue(missing.ingredients.isEmpty())
    assertTrue(missing.sections.isEmpty())
    assertNull(missing.instructionText)
    for (url in
        listOf(
            null,
            "javascript:alert(1)",
            "file:///a",
            "content://a",
            "intent://a",
            "http://example.org",
            "https://",
            "https://user:pass@example.org")) {
      val partial =
          decodeRecipeDetail(
              detailWire() +
                  mapOf(
                      "imageUrl" to url,
                      "sourceUrl" to url,
                      "ingredients" to listOf(mapOf("name" to "Rice")),
                      "sections" to emptyList<Any>(),
                      "instructionText" to "<ol><li>Mix &amp; rest</li></ol>"),
              "12")
      assertNull(partial.sourceUrl)
      assertNull(partial.imageUrl)
      assertNull(partial.ingredients.single().amount)
      assertNull(partial.ingredients.single().unit)
      assertTrue(partial.instructionText!!.contains("Mix & rest"))
      assertFalse(partial.instructionText!!.contains("<li>"))
    }
  }

  @Test
  fun invalidIdsAndRequiredFieldsReturnTypedFailuresBeforeOrAfterRequest() = runTest {
    val repo = FirebaseRecipeDetailRepository { error("No request for invalid id") }
    for (id in listOf("0", "01", "-1", "12.0", "../12", "a", "9007199254740992")) assertEquals(
        RecipeDetailResult.Failure(RecipeDetailFailure.INVALID_ID), repo.getDetails(id))
    for (wire in
        listOf(
            null,
            emptyMap<String, Any>(),
            detailWire() + mapOf("id" to "13"),
            detailWire() + mapOf("title" to " "),
            detailWire() + mapOf("sections" to "invalid"))) assertEquals(
        RecipeDetailResult.Failure(RecipeDetailFailure.MALFORMED),
        FirebaseRecipeDetailRepository { wire }.getDetails("12"))
  }

  @Test
  fun totalStepBoundRejectsOversizedCallableDataWithoutPublishingIt() = runTest {
    val step = mapOf("number" to 1, "text" to "Mix")
    val wire =
        detailWire() +
            mapOf(
                "sections" to
                    listOf(
                        mapOf("steps" to List(200) { step }), mapOf("steps" to List(51) { step })))
    assertEquals(
        RecipeDetailResult.Failure(RecipeDetailFailure.MALFORMED),
        FirebaseRecipeDetailRepository { wire }.getDetails("12"))
  }

  @Test
  fun typedFirebaseAndNetworkFailuresNeverExposeExceptionText() = runTest {
    val mappings =
        mapOf(
            FirebaseFunctionsException.Code.UNAUTHENTICATED to RecipeDetailFailure.AUTHENTICATION,
            FirebaseFunctionsException.Code.PERMISSION_DENIED to RecipeDetailFailure.ACCESS,
            FirebaseFunctionsException.Code.INVALID_ARGUMENT to RecipeDetailFailure.INVALID_REQUEST,
            FirebaseFunctionsException.Code.NOT_FOUND to RecipeDetailFailure.NOT_FOUND,
            FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED to RecipeDetailFailure.QUOTA,
            FirebaseFunctionsException.Code.DATA_LOSS to RecipeDetailFailure.MALFORMED,
            FirebaseFunctionsException.Code.FAILED_PRECONDITION to
                RecipeDetailFailure.CONFIGURATION,
            FirebaseFunctionsException.Code.DEADLINE_EXCEEDED to RecipeDetailFailure.TIMEOUT,
            FirebaseFunctionsException.Code.INTERNAL to RecipeDetailFailure.SERVICE)
    for ((code, expected) in mappings) {
      val failure = mock(FirebaseFunctionsException::class.java)
      `when`(failure.code).thenReturn(code)
      assertEquals(
          RecipeDetailResult.Failure(expected),
          FirebaseRecipeDetailRepository { throw failure }.getDetails("12"))
    }
    assertEquals(
        RecipeDetailResult.Failure(RecipeDetailFailure.NETWORK),
        FirebaseRecipeDetailRepository { throw IOException("secret") }.getDetails("12"))
    assertEquals(
        RecipeDetailResult.Failure(RecipeDetailFailure.UNKNOWN),
        FirebaseRecipeDetailRepository { error("Unexpected failure") }.getDetails("12"))
  }

  @Test
  fun adapterUsesExactHouseholdIdAndCallableAndRejectsLateCancelledResponse() = runTest {
    val functions = mock(FirebaseFunctions::class.java)
    val callable = mock(HttpsCallableReference::class.java)
    `when`(functions.getHttpsCallable("getRecipeDetails")).thenReturn(callable)
    val payload =
        HttpsCallableResult::class.java.getConstructor(Any::class.java).newInstance(detailWire())
    `when`(callable.call(any())).thenReturn(Tasks.forResult(payload))
    assertTrue(
        FirebaseRecipeDetailRepository({ functions }, "home").getDetails("12")
            is RecipeDetailResult.Success)
    verify(callable).call(mapOf("householdId" to "home", "recipeId" to "12"))
    val pending = CompletableDeferred<Any?>()
    var published = false
    val job = launch {
      FirebaseRecipeDetailRepository { withContext(NonCancellable) { pending.await() } }
          .getDetails("12")
      published = true
    }
    runCurrent()
    job.cancel()
    pending.complete(detailWire())
    job.join()
    assertFalse(published)
  }
}
