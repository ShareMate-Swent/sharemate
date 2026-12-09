<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Food catalog storage durations

The optional `shelfLifeDays` field in `foods-v1.json` is a positive JSON integer
within the signed 32-bit range. It gives the number of calendar days to add to
the purchase day, or to the day the item is added when its purchase day is
unknown. Omit the field when the entry has no supported default. Android ignores
null and invalid values. The resulting day must fit the app's four-digit date
range. Cloud Functions continues to use the recipe fields for normalization.

A submitted date from the user or the scanner takes priority over the default.
When Android computes a date, it stores that day as midnight UTC in the item's
regular expiry field.

| Catalog entries | Days | Storage assumption and source |
| --- | ---: | --- |
| `egg` | 14 | Raw shell eggs at or below 4 °C. Below the low end of the three-to-five-week range in the [FoodSafety.gov chart][cold]. |
| `butter`, `salted-butter`, `unsalted-butter` | 21 | Wrapped and refrigerated at or below 4 °C. Below the low end of the one-to-two-month range in the [NDSU storage guide][ndsu]. |
| `chicken-breast`, `ground-beef`, `salmon` | 1 | Fresh and raw at or below 4 °C. Low end of the relevant [FoodSafety.gov ranges][cold]. |
| `potato-chips` | 7 | Opened bag kept in a cool, dry pantry. Low end of the [FoodKeeper range][foodkeeper] after opening. |

For new entries, choose the low end of a published storage range for the form
covered by the aliases. Document the form, storage conditions, and source in
this table. Omit the field if the aliases cover incompatible forms or the
source only recommends following the package date.

[cold]: https://www.foodsafety.gov/food-safety-charts/cold-food-storage-charts
[ndsu]: https://www.ndsu.edu/agriculture/extension/publications/food-storage-guide-answers-question
[foodkeeper]: https://mauifoodbank.org/wp-content/uploads/2024/11/TheFoodKeeper.pdf#page=7
