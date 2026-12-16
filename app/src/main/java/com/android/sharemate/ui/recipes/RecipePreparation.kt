// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import com.android.sharemate.R
import com.android.sharemate.model.recipes.RecipeDetail
import com.android.sharemate.ui.theme.Dimens

/**
 * Local progress for this recipe's preparation only. No ingredient is consumed by checking a step.
 */
@Composable
internal fun PreparationSection(recipe: RecipeDetail) {
  Text(
      stringResource(R.string.recipe_detail_preparation),
      style = MaterialTheme.typography.titleLarge,
      modifier = Modifier.semantics { heading() })
  val total = recipe.sections.sumOf { it.steps.size }

  // Scope restoration to these instructions. Only the ticks go into saved state.
  key(recipe.id, recipe.sections) {
    var checked by rememberSaveable { mutableStateOf(BooleanArray(total)) }
    if (total > 0) {
      StepProgress(checked.count { it }, total) { checked = BooleanArray(total) }
    }
    // Display numbers can repeat or be missing, so use positions across all sections.
    var offset = 0
    recipe.sections.forEachIndexed { sectionIndex, section ->
      section.name?.let {
        Text(
            it,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() })
      }
      section.steps.forEachIndexed { stepIndex, step ->
        val index = offset + stepIndex
        StepRow(
            text =
                step.number?.let { stringResource(R.string.recipe_detail_step, it, step.text) }
                    ?: step.text,
            tag = RecipeDetailTags.step(sectionIndex, stepIndex),
            checked = checked[index],
            onChange = { value -> checked = checked.copyOf().apply { this[index] = value } })
      }
      offset += section.steps.size
    }
  }
  if (total == 0) {
    Text(
        recipe.instructionText ?: stringResource(R.string.recipe_detail_no_instructions),
        modifier = Modifier.testTag(RecipeDetailTags.INSTRUCTIONS_TEXT))
  }
}

@Composable
private fun StepProgress(done: Int, total: Int, onReset: () -> Unit) {
  Column {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text(
          pluralStringResource(R.plurals.recipe_detail_progress, total, done, total),
          style = MaterialTheme.typography.titleSmall,
          modifier = Modifier.weight(1f).testTag(RecipeDetailTags.PROGRESS))
      TextButton(
          onClick = onReset,
          enabled = done > 0,
          modifier = Modifier.testTag(RecipeDetailTags.RESET)) {
            Text(stringResource(R.string.recipe_detail_reset))
          }
    }
    LinearProgressIndicator(
        progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
  }
}

@Composable
private fun StepRow(text: String, tag: String, checked: Boolean, onChange: (Boolean) -> Unit) {
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .heightIn(min = Dimens.minTouchTarget)
              .testTag(tag)
              .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
      horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
      verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(
            text,
            color =
                if (checked) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.onSurface,
            textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None)
      }
}
