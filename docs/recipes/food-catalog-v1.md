<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Food catalog storage durations

The optional `shelfLifeDays` field in `foods-v1.json` is a positive JSON integer
within the signed 32-bit range. It gives the number of calendar days to add to
the purchase day. Android uses the day the item is added when the purchase day
is unknown or in the future. A calculated expiry on or before the add day is
left blank. Omit the field when the entry has no supported default. Android
ignores null and invalid values. The resulting day must fit the app's four-digit date
range. Cloud Functions continues to use the recipe fields for normalization.

A submitted date from the user or the scanner takes priority over the default.
When Android computes a date, it stores that day as midnight UTC in the item's
regular expiry field.

| Catalog entries | Days | Storage assumption and source |
| --- | ---: | --- |
| `egg` | 14 | Raw shell eggs at or below 4 °C. Below the low end of the three-to-five-week range in the [FoodSafety.gov chart][cold]. |
| `butter`, `salted-butter`, `unsalted-butter` | 21 | Wrapped and refrigerated at or below 4 °C. Below the low end of the one-to-two-month range in the [NDSU storage guide][ndsu]. |
| `chicken-breast`, `ground-beef`, `salmon` | 1 | Fresh and raw at or below 4 °C. Low end of the relevant [FoodSafety.gov ranges][cold]. |

The meat and fish defaults assume fresh, raw, refrigerated products. Use the
printed use-by date when the packaging provides one. Potato chips have no
default because the catalog cannot distinguish opened and unopened bags.
See [FoodKeeper] for storage guidance.

For new entries, choose the low end of a published storage range for the form
covered by the aliases. Document the form, storage conditions, and source in
this table. Omit the field if the aliases cover incompatible forms or the
source only recommends following the package date.

## Grocery expansion (#662)

The food keys listed below identify 1,000 fridge-only entries. The conditions
apply from the purchase date. Read the package date and any storage directions
before using a default. The app lets the user enter a shorter package date and
the normal date field continues to take priority. Opened, thawed, prepared or
repacked food may have a shorter life than the sealed form listed below.

A week is seven days. For ranges expressed in months we use 30 days per month,
with 360 days for one year. For Migros's published delivery minimum we count
the purchase day as day one, as the retailer does, and subtract one before
putting it in the offset field. These are conservative defaults for the
applicable food forms. Freezer figures and most pantry figures concern
quality under the specified conditions.

Nine distinct food labels from the
[Migros receipt fixture](../../app/src/androidTest/assets/receipts/inge-migros-receipt.jpg)
are represented. Eight have new entries. `Knoblauch` already resolves to
`garlic`, which also gains household spellings. The parser fixture label
`Lait 2 litres` resolves to the existing `milk` entry.

### Soft, fresh and semisoft cheese

**7 calendar days.** Store covered at or below 4 °C. Uses the low end of the [soft cheese
guidance][vce] and [opened cottage cheese or ricotta guidance][unl]. The lower cheese
default also covers the unqualified Asiago and Appenzeller receipt labels.

`appenzeller-cheese`, `asiago-cheese`, `bel-paese-cheese`, `brie-de-meaux`,
`brie-de-melun`, `camembert-de-normandie`, `chaource-cheese`, `cottage-cheese`,
`coulommiers-cheese`, `epoisses-cheese`, `feta-in-brine`, `fresh-brocciu`,
`fresh-brousse-cheese`, `fresh-goat-cheese`, `fresh-mascarpone`, `fresh-paneer`,
`fresh-quark`, `fresh-queso-fresco`, `fresh-ricotta`, `gorgonzola-dolce-cheese`,
`halloumi-in-brine`, `morbier-cheese`, `munster-cheese`, `neufchatel-cheese`,
`plain-faisselle`, `plain-fromage-blanc`, `pont-leveque-cheese`, `reblochon-cheese`,
`robiola-cheese`, `roquefort-cheese`, `saint-felicien-cheese`, `saint-marcellin-cheese`,
`taleggio-cheese`.

### Burrata and stracciatella

**1 calendar day.** Fresh cheese kept at or below 4 °C. Uses the 24-hour opened limit on
the [burrata][burrata] and [stracciatella][stracciatella] product instructions.

`fresh-burrata`, `fresh-stracciatella-cheese`.

### Firm and hard aged cheese

**21 calendar days.** Store wrapped at or below 4 °C. Low end of the 3–4 weeks for opened
hard natural cheese in the [Nebraska guide][unl].

`abondance-cheese`, `aged-cantal-cheese`, `aged-cheddar-cheese`, `aged-comte-cheese`,
`aged-edam-cheese`, `aged-gouda-cheese`, `aged-manchego-cheese`, `aged-mimolette-cheese`,
`aged-salers-cheese`, `aged-swiss-raclette-cheese`, `aged-vacherin-fribourgeois-cheese`,
`beaufort-cheese`, `emmental-cheese`, `etivaz-cheese`, `grana-padano-cheese`,
`gruyere-cheese`, `pecorino-romano-cheese`, `sbrinz-cheese`, `tete-de-moine-cheese`.

### Cultured dairy

**5 calendar days.** Store retail yogurts, skyr and milk kefir covered at or below 4 °C.
Uses the lower end of the [NDSU yogurt range][ndsu] for yogurt and the [Migros retail
dairy minimum][migros-storage] as the more conservative family reference.

`apricot-yogurt`, `blueberry-yogurt`, `cherry-yogurt`, `chocolate-yogurt`,
`coconut-yogurt-with-dairy-milk`, `coffee-yogurt`, `hazelnut-yogurt`, `lemon-yogurt`,
`peach-yogurt`, `plain-greek-yogurt`, `plain-milk-kefir`, `plain-sheep-milk-yogurt`,
`plain-skyr`, `raspberry-yogurt`, `strawberry-yogurt`, `vanilla-yogurt`.

### Plant drinks in cartons

**7 calendar days.** Store covered at or below 4 °C after opening. Low end of the 7–10
days for opened nondairy milks in the [Nebraska guide][unl].

`almond-milk-carton`, `cashew-milk-carton`, `cocoa-oat-milk-carton`,
`coconut-milk-drink-carton`, `hazelnut-milk-carton`, `oat-milk-carton`, `pea-milk-carton`,
`rice-milk-carton`, `soy-milk-carton`, `unsweetened-almond-milk-carton`,
`vanilla-soy-milk-carton`.

### UHT milk

**5 calendar days.** Shelf-stable cartons, refrigerated at or below 4 °C after opening.
Uses the low end of 5–7 days after opening in the [Virginia Tech guide][vce].

`uht-chocolate-milk`, `uht-goat-milk`, `uht-lactose-free-milk`, `uht-semi-skimmed-milk`,
`uht-skim-milk`, `uht-whole-milk`.

### Dry cured sausage

**21 calendar days.** Dry cured or dry smoked sausage, covered at or below 4 °C after
opening. The [USDA dry sausage chart][dry-sausage-source] gives 3 weeks after opening.
[Migros identifies the ticket Landjäger as smoked][landjaeger].

`dry-fennel-finocchiona`, `dry-fuet-sausage`, `dry-genoa-salami`, `dry-hungarian-salami`,
`dry-milano-salami`, `dry-pepperoni`, `dry-salsiccia-sarda`, `dry-saucisse-de-lacaune`,
`dry-saucisson-sec`, `dry-soppressata-salami`, `dry-spanish-chorizo`, `smoked-landjaeger`.

### Raw poultry, ground meats and fresh sausages

**1 calendar day.** Keep raw, wrapped and separate from other food at or below 4 °C. Uses
the low end of 1–2 days from the [federal cold storage chart][cold].

`raw-chicken-drumsticks`, `raw-chicken-gizzards`, `raw-chicken-hearts`,
`raw-chicken-liver`, `raw-chicken-sausage`, `raw-chicken-thighs`, `raw-chicken-wings`,
`raw-chipolatas`, `raw-fennel-pork-sausage`, `raw-ground-chicken`, `raw-ground-lamb`,
`raw-ground-pork`, `raw-ground-turkey`, `raw-ground-veal`, `raw-merguez`,
`raw-toulouse-sausage`, `raw-turkey-breast`, `raw-turkey-sausage`, `raw-turkey-thigh`,
`raw-whole-chicken`.

### Raw steaks, chops and roasts

**3 calendar days.** Keep raw, wrapped and separate at or below 4 °C. Uses the low end of
3–5 days for intact cuts in the [federal cold storage chart][cold].

`raw-beef-brisket-roast`, `raw-beef-chuck-roast`, `raw-beef-flank-steak`,
`raw-beef-hanger-steak`, `raw-beef-ribeye-steak`, `raw-beef-rump-steak`,
`raw-beef-skirt-steak`, `raw-beef-striploin-steak`, `raw-beef-tenderloin-steak`,
`raw-beef-top-round-roast`, `raw-pork-loin-chop`, `raw-pork-loin-roast`,
`raw-pork-shoulder-roast`, `raw-pork-tenderloin`, `raw-veal-cutlet`, `raw-veal-loin-chop`,
`raw-veal-rump-roast`, `raw-veal-shoulder-roast`.

### Fresh raw seafood

**1 calendar day.** Fresh raw fish and seafood, promptly refrigerated at or below 4 °C.
Uses the low end of 1–2 days in the [USDA seafood guide][seafood].

`fresh-raw-anchovies`, `fresh-raw-arctic-char`, `fresh-raw-cod`, `fresh-raw-dover-sole`,
`fresh-raw-haddock`, `fresh-raw-hake`, `fresh-raw-halibut`, `fresh-raw-mackerel`,
`fresh-raw-mahi-mahi`, `fresh-raw-monkfish`, `fresh-raw-perch`, `fresh-raw-pike`,
`fresh-raw-plaice`, `fresh-raw-pollock`, `fresh-raw-rainbow-trout`,
`fresh-raw-red-mullet`, `fresh-raw-sardines`, `fresh-raw-sea-bass`, `fresh-raw-sea-bream`,
`fresh-raw-swordfish`, `fresh-raw-tuna-steak`, `fresh-raw-turbot`, `fresh-raw-zander`.

### Fresh mushrooms

**2 calendar days.** Refrigerate unwashed in breathable packaging at or below 4 °C. The
[Virginia Tech fresh produce table][produce] gives 2 days for mushrooms.

`brown-button-mushrooms`, `fresh-chanterelle-mushrooms`, `fresh-enoki-mushrooms`,
`fresh-king-oyster-mushrooms`, `fresh-oyster-mushrooms`, `fresh-porcini-mushrooms`,
`fresh-portobello-mushrooms`, `fresh-shiitake-mushrooms`, `white-button-mushrooms`.

### Fresh corn on the cob

**1 calendar day.** Store whole ears in the husk at or below 4 °C. Low end of 1–2 days in
the [NDSU guide][ndsu].

`fresh-corn-on-the-cob`.

### Asparagus, cauliflower, broccoli and peas

**3 calendar days.** Store raw whole produce (peas in pods) at or below 4 °C. Low end of
the relevant 3–4 or 3–5 day ranges in the [Virginia Tech produce table][produce].

`fresh-broccolini`, `fresh-green-asparagus`, `fresh-green-peas-in-pods`,
`fresh-purple-asparagus`, `fresh-purple-cauliflower`, `fresh-romanesco-cauliflower`,
`fresh-white-asparagus`, `fresh-white-cauliflower`.

### Fresh eggplant

**2 calendar days.** Refrigerate whole and uncut at or below 4 °C. Low end of 2–3 days in
the [Texas A&M home storage guide][texas].

`fresh-purple-eggplant`.

### Fresh okra

**2 calendar days.** Refrigerate whole pods at or below 4 °C. Low end of 2–3 days in the
[NDSU guide][ndsu].

`fresh-green-okra`.

### Bell peppers and summer squash

**4 calendar days.** Whole and uncut at or below 4 °C. Low end of 4–5 days in the
[Virginia Tech produce table][produce].

`fresh-green-bell-pepper`, `fresh-orange-bell-pepper`, `fresh-pattypan-squash`,
`fresh-red-bell-pepper`, `fresh-yellow-bell-pepper`, `fresh-yellow-summer-squash`.

### Other fresh vegetables and herbs

**7 calendar days.** Refrigerate whole vegetables and fresh herbs at or below 4 °C in the
crisper or a suitable produce bag. Uses the shortest applicable range or a lower shared
default across the [Virginia Tech][produce], [NDSU][ndsu], [Pacific Northwest][pnw-
produce] and [Texas A&M][texas] produce charts.

`fresh-belgian-endive`, `fresh-black-radish`, `fresh-butterhead-lettuce`,
`fresh-celery-stalks`, `fresh-chioggia-beets`, `fresh-chives`, `fresh-cilantro-leaves`,
`fresh-curly-parsley`, `fresh-daikon-radish`, `fresh-dill`, `fresh-flat-leaf-parsley`,
`fresh-ginger-root`, `fresh-golden-beets`, `fresh-green-artichokes`, `fresh-green-beans`,
`fresh-green-cabbage`, `fresh-iceberg-lettuce`, `fresh-kohlrabi`, `fresh-leeks`,
`fresh-mint-leaves`, `fresh-oregano`, `fresh-purple-artichokes`, `fresh-red-beets`,
`fresh-red-cabbage`, `fresh-romaine-lettuce`, `fresh-rosemary`, `fresh-sage-leaves`,
`fresh-savoy-cabbage`, `fresh-tarragon`, `fresh-thyme`, `fresh-yellow-wax-beans`,
`red-radish`.

### Fresh soft berries and cherries

**1 calendar day.** Refrigerate whole and dry at or below 4 °C. Low end of the 1–2 day
ranges in the [Virginia Tech produce table][produce].

`fresh-blackberries`, `fresh-blueberries`, `fresh-raspberries`, `fresh-sour-cherries`,
`fresh-sweet-cherries`.

### Fresh apricots

**2 calendar days.** Refrigerate whole at or below 4 °C. Low end of 2–3 days in the
[Virginia Tech table][produce].

`fresh-apricots`.

### Ripe avocados, kiwis and stone fruit

**3 calendar days.** Ripen whole fruit first, then refrigerate at or below 4 °C. Low end
of the applicable ranges in the [Virginia Tech produce table][produce].

`ripe-avocado`, `ripe-comice-pears`, `ripe-conference-pears`, `ripe-damson-plums`,
`ripe-flat-peaches`, `ripe-gold-kiwi`, `ripe-green-kiwi`, `ripe-greengage-plums`,
`ripe-mirabelle-plums`, `ripe-red-plums`, `ripe-white-nectarines`, `ripe-white-peaches`,
`ripe-williams-pears`, `ripe-yellow-nectarines`, `ripe-yellow-peaches`.

### Whole citrus

**7 calendar days.** Refrigerate whole and uncut. Low end of 1–2 weeks for refrigerated
citrus in the [Virginia Tech produce table][produce].

`whole-bergamot-fruit`, `whole-clementines`, `whole-grapefruit`, `whole-kumquats`,
`whole-limes`, `whole-pink-grapefruit`, `whole-satsuma-mandarins`, `whole-tangerines`,
`whole-yuzu`.

### Fresh table grapes

**3 calendar days.** Refrigerate intact bunches unwashed. Low end of 3–4 days in the
[Virginia Tech table][produce].

`fresh-black-grapes`, `fresh-green-grapes`, `fresh-muscat-grapes`, `fresh-red-grapes`.

### Whole ripe tropical fruits and melons

**1 calendar day.** Whole ripe fruit kept out of direct sunlight at room temperature. Uses
the shortest applicable low end (1 day for melons) in the [Virginia Tech produce
table][produce].

`fresh-whole-ripe-cantaloupe`, `fresh-whole-ripe-mango`, `fresh-whole-ripe-pineapple`,
`fresh-whole-ripe-watermelon`.

### Commercially baked bread and rolls

**2 calendar days.** Unfilled bread or rolls kept covered at room temperature. Low end of
2–4 days in the [USDA bread guide][bread-source].

`commercial-baguette`, `commercial-brioche-loaf`, `commercial-ciabatta`,
`commercial-hot-dog-buns`, `commercial-kaiser-rolls`, `commercial-milk-rolls`,
`commercial-multigrain-bread`, `commercial-olive-fougasse`, `commercial-pita-bread`,
`commercial-plain-burger-buns`, `commercial-plain-english-muffins`,
`commercial-plain-flatbread`, `commercial-plain-focaccia`, `commercial-plain-naan`,
`commercial-pretzel-rolls`, `commercial-rye-bread`, `commercial-sandwich-bread`,
`commercial-sesame-burger-buns`, `commercial-sourdough-bread`, `commercial-walnut-bread`,
`commercial-whole-wheat-pita`, `commercial-wholemeal-sandwich-bread`,
`commercial-zopf-bread`, `whole-wheat-bread`.

### Croissants and baked brioche

**2 calendar days.** Ready-to-eat butter croissants, chocolate croissants and brioche
without fresh cream, kept covered and dry at room temperature. Uses the 2-day low end for
baked breads and rolls in the [USDA guide][bread-source], below Migros’s [4-day minimum
for packaged bread and brioche][migros-storage].

`butter-croissant`, `packaged-chocolate-chip-brioche`, `packaged-chocolate-croissant`.

### Packaged dry biscuits and wafers

**60 calendar days.** Commercial dry biscuits without fresh fillings, kept cool and dry in
their package or resealed. Low end of 2–6 months for packaged cookies in the [Virginia
Tech guide][vce]. [Migusto identifies the Anisstängel form][anise].

`packaged-almond-cantuccini`, `packaged-amaretti-crisp`, `packaged-breton-galettes`,
`packaged-breton-palets`, `packaged-butter-shortbread`, `packaged-chocolate-chip-cookies`,
`packaged-chocolate-coated-petit-beurre-biscuits`,
`packaged-chocolate-digestive-biscuits`, `packaged-chocolate-sandwich-biscuits`,
`packaged-cinnamon-biscuits`, `packaged-cocoa-cream-filled-biscuits`,
`packaged-cocoa-wafer-biscuits`, `packaged-digestive-biscuits`,
`packaged-double-chocolate-cookies`, `packaged-gingernut-biscuits`,
`packaged-graham-crackers`, `packaged-hazelnut-wafer-biscuits`, `packaged-ladyfingers`,
`packaged-lemon-shortbread`, `packaged-oat-biscuits`, `packaged-oat-raisin-cookies`,
`packaged-speculoos`, `packaged-tea-biscuits`, `packaged-vanilla-sandwich-biscuits`,
`packaged-vanilla-wafer-biscuits`, `swiss-anise-biscuits`.

### Packaged crackers and crispbread

**30 calendar days.** Keep dry and tightly resealed after opening. Uses the one-month
opened cracker value in the [Virginia Tech guide][vce].

`packaged-breadsticks`, `packaged-buckwheat-crispbread`, `packaged-cheese-crackers`,
`packaged-multiseed-crackers`, `packaged-nori-rice-crackers`, `packaged-oat-crackers`,
`packaged-olive-crackers`, `packaged-plain-crackers`, `packaged-rice-crackers`,
`packaged-rosemary-crackers`, `packaged-rye-crispbread`, `packaged-salted-crackers`,
`packaged-sesame-breadsticks`, `packaged-sesame-crackers`, `packaged-shrimp-crackers`,
`packaged-spelt-crackers`, `packaged-tamari-rice-crackers`, `packaged-tomato-crackers`,
`packaged-wholegrain-crispbread`, `packaged-wholemeal-crackers`.

### Dry breakfast cereals and flakes

**60 calendar days.** Store covered in a cool, dry pantry. Low end of 2–3 months for
opened ready-to-eat cereal in the [NDSU guide][ndsu], below the range for dry porridge
cereals.

`almond-granola`, `bran-flakes-cereal`, `chocolate-cereal-balls`,
`chocolate-cereal-pillows`, `chocolate-granola`, `chocolate-puffed-rice-cereal`,
`cinnamon-square-cereal`, `coconut-granola`, `frosted-corn-flakes`,
`hazelnut-cereal-pillows`, `hazelnut-granola`, `honey-corn-flakes`,
`honey-oat-rings-cereal`, `honey-puffed-wheat-cereal`, `instant-plain-oats`,
`maple-pecan-granola`, `plain-corn-flakes`, `plain-oat-rings-cereal`,
`plain-puffed-amaranth-cereal`, `plain-puffed-millet-cereal`,
`plain-puffed-quinoa-cereal`, `plain-puffed-rice-cereal`, `plain-puffed-spelt-cereal`,
`plain-puffed-wheat-cereal`, `plain-wheat-biscuit-cereal`, `raisin-bran-cereal`,
`red-berry-granola`, `rolled-oats`, `shredded-wheat-cereal`, `spelt-flakes`,
`steel-cut-oats`.

### Dried and freeze-dried fruit

**29 calendar days.** Commercial dry fruit in intact moisture-proof retail packaging in a
cool, dry pantry. Uses the [Migros dry grocery minimum][migros-storage] (day of receipt
included), below the lower dried-fruit figures in the [Clemson pantry guide][clemson].
Follow the package storage instructions after opening.

`dried-apples`, `dried-apricots`, `dried-banana-chips`, `dried-barberries`,
`dried-blueberries`, `dried-coconut-flakes`, `dried-cranberries`, `dried-currants`,
`dried-deglet-nour-dates`, `dried-goji-berries`, `dried-goldenberries`,
`dried-mango-slices`, `dried-mulberries`, `dried-nectarines`, `dried-papaya-slices`,
`dried-peaches`, `dried-pear-slices`, `dried-pineapple-rings`, `dried-prunes`,
`dried-sour-cherries`, `dried-sultanas`, `dried-thompson-raisins`,
`dried-watermelon-strips`, `freeze-dried-blueberries`, `freeze-dried-raspberries`,
`freeze-dried-strawberries`.

### Dry tea

**180 calendar days.** Keep dry tea leaves or tea bags airtight and dry. Low end of 6–12
months after opening in the [NDSU guide][ndsu].

`dry-assam-black-tea`, `dry-bancha-tea`, `dry-ceylon-black-tea`,
`dry-darjeeling-black-tea`, `dry-decaffeinated-black-tea`, `dry-earl-grey-tea`,
`dry-english-afternoon-tea`, `dry-english-breakfast-tea`, `dry-genmaicha-tea`,
`dry-gyokuro-tea`, `dry-hojicha-tea`, `dry-irish-breakfast-tea`, `dry-jasmine-green-tea`,
`dry-keemun-black-tea`, `dry-lapsang-souchong-tea`, `dry-lemon-black-tea`,
`dry-masala-chai-tea`, `dry-ripe-pu-erh-tea`, `dry-sencha-tea`.

### Dry herbal infusions

**180 calendar days.** Commercial dried leaves, flowers, grains or fruit blends, airtight
in the pantry. Uses the [Alabama Extension six-month guidance][alabama] for dry herbs, and
the low end of opened dry tea in the [NDSU guide][ndsu].

`dry-chamomile-tea`, `dry-elderflower-tea`, `dry-fennel-tea`, `dry-ginger-tea`,
`dry-hibiscus-tea`, `dry-lemon-balm-tea`, `dry-lemongrass-tea`, `dry-linden-tea`,
`dry-nettle-tea`, `dry-peppermint-tea`, `dry-red-rooibos-tea`, `dry-rose-hip-tea`,
`dry-rose-petal-tea`, `dry-sage-tea`, `dry-thyme-tea`.

### Sealed shelf-stable beverages

**90 calendar days.** Shelf-stable commercial sealed bottles, cans or cartons, kept in a
cool, dry pantry. Uses the shortest reference (3 months for soft drinks in the [Alabama
chart][alabama]), below the [Clemson ranges][clemson] for unopened water and shelf-stable
juice.

`sealed-bitter-lemon-soda`, `sealed-blood-orange-soda`, `sealed-cola`,
`sealed-cream-soda`, `sealed-elderflower-lemonade`, `sealed-ginger-ale`,
`sealed-ginger-beer-soft-drink`, `sealed-grapefruit-soda`, `sealed-lemon-soda`,
`sealed-lime-soda`, `sealed-orange-soda`, `sealed-root-beer`,
`sealed-shelf-stable-apple-juice`, `sealed-shelf-stable-apricot-nectar`,
`sealed-shelf-stable-cranberry-juice`, `sealed-shelf-stable-grape-juice`,
`sealed-shelf-stable-iced-black-tea`, `sealed-shelf-stable-lemon-iced-tea`,
`sealed-shelf-stable-orange-juice`, `sealed-shelf-stable-peach-iced-tea`,
`sealed-shelf-stable-peach-nectar`, `sealed-shelf-stable-pear-nectar`,
`sealed-shelf-stable-pineapple-juice`, `sealed-shelf-stable-tomato-juice`,
`sealed-sparkling-water`, `sealed-still-mineral-water`, `sealed-sugar-free-cola`,
`sealed-tonic-water`.

### Dry pasta and plain dried noodles

**360 calendar days.** Uncooked, shelf-stable dried pasta and plain dried noodles kept
airtight in a cool, dry pantry. Uses the low end of 1–2 years in the [Nebraska
guide][unl]. The aliases specify dry forms to distinguish chilled pasta and noodles.

`dried-egg-noodles`, `dry-angel-hair-pasta`, `dry-bucatini`, `dry-cavatappi`,
`dry-chickpea-penne`, `dry-corn-spaghetti`, `dry-elbow-macaroni`, `dry-farfalle`,
`dry-fettuccine`, `dry-flat-rice-noodles`, `dry-fusilli`, `dry-gemelli`, `dry-linguine`,
`dry-mafaldine`, `dry-mezzi-rigatoni`, `dry-mung-bean-vermicelli`, `dry-paccheri`,
`dry-pappardelle`, `dry-penne-lisce`, `dry-penne-rigate`, `dry-pizzoccheri`,
`dry-ramen-noodles`, `dry-red-lentil-fusilli`, `dry-rice-vermicelli`, `dry-rigatoni`,
`dry-soba-noodles`, `dry-somen-noodles`, `dry-spaghetti`, `dry-spaghettini`,
`dry-strozzapreti`, `dry-sweet-potato-glass-noodles`, `dry-tagliatelle`,
`dry-tortiglioni`, `dry-trenette`, `dry-tripoline`, `dry-udon-noodles`,
`dry-whole-wheat-penne`, `dry-whole-wheat-spaghetti`, `dry-ziti`.

### Dry white and parboiled rice

**360 calendar days.** Uncooked white or parboiled rice in a sealed container in a cool,
dry pantry. Uses the one-year reference in the [Clemson guide][clemson].

`dry-arborio-rice`, `dry-basmati-rice`, `dry-bomba-rice`, `dry-broken-rice`,
`dry-calasparra-rice`, `dry-camargue-white-rice`, `dry-carnaroli-rice`,
`dry-jasmine-rice`, `dry-parboiled-rice`, `dry-sona-masoori-rice`, `dry-sushi-rice`,
`dry-vialone-nano-rice`, `dry-white-glutinous-rice`, `dry-white-long-grain-rice`.

### Dry whole-grain and wild rice

**180 calendar days.** Uncooked brown, pigmented whole-grain or wild rice in a sealed
container in a cool, dry pantry. Uses the six-month estimate for brown and wild rice in
the [Clemson guide][clemson].

`dry-black-forbidden-rice`, `dry-black-glutinous-rice`, `dry-black-venere-rice`,
`dry-brown-basmati-rice`, `dry-brown-jasmine-rice`, `dry-brown-rice`,
`dry-brown-short-grain-rice`, `dry-red-camargue-rice`, `dry-wild-rice`.

### Dry pulses

**360 calendar days.** Uncooked dried peas, lentils and beans, airtight in a cool, dry
pantry. Low end of 1–2 years in the [Nebraska guide][unl].

`dry-adzuki-beans`, `dry-black-beans`, `dry-black-chickpeas`, `dry-black-eyed-peas`,
`dry-borlotti-beans`, `dry-butter-beans`, `dry-cannellini-beans`, `dry-chickpeas`,
`dry-fava-beans`, `dry-flageolet-beans`, `dry-great-northern-beans`, `dry-green-lentils`,
`dry-green-split-peas`, `dry-le-puy-lentils`, `dry-mung-beans`, `dry-navy-beans`,
`dry-pinto-beans`, `dry-red-kidney-beans`, `dry-split-chickpeas`, `dry-split-fava-beans`,
`dry-split-mung-beans`, `dry-split-urad-beans`, `dry-tarbais-beans`, `dry-urad-beans`,
`dry-yellow-split-peas`.

### Other dry grocery products

**29 calendar days.** Dry shelf-stable flours, grains, noodles with seasoning, seeds,
powders and other retail pantry goods in intact packaging. Keep cool and dry. Uses the
[Migros dry grocery minimum][migros-storage] with the purchase day counted as day one.
[Migros lists the ticket yakisoba as a dry product][yakisoba].

`classic-instant-yakisoba`, `dried-dulse`, `dried-hijiki`, `dried-kombu`,
`dried-sea-lettuce`, `dried-wakame`, `dry-active-yeast`, `dry-agar-agar-powder`,
`dry-alkalized-cocoa`, `dry-amaranth-grain`, `dry-baking-cocoa`, `dry-black-boba-pearls`,
`dry-black-quinoa`, `dry-black-sesame-seeds`, `dry-brown-flaxseed`, `dry-buckwheat-flour`,
`dry-bulgur`, `dry-carob-powder`, `dry-chestnut-flour`, `dry-chia-seeds`,
`dry-chickpea-flour`, `dry-coarse-sea-salt`, `dry-coconut-cream-powder`,
`dry-coconut-sugar`, `dry-corn-flour`, `dry-corn-starch`, `dry-durum-wheat-semolina`,
`dry-einkorn-berries`, `dry-fine-iodized-salt`, `dry-fleur-de-sel`, `dry-freekeh`,
`dry-gelatin-sheets`, `dry-glutinous-rice-flour`, `dry-golden-flaxseed`,
`dry-hulled-barley`, `dry-hulled-buckwheat`, `dry-instant-yeast`, `dry-light-brown-sugar`,
`dry-masa-harina`, `dry-millet-grain`, `dry-nutritional-yeast-flakes`, `dry-pancake-mix`,
`dry-panko-breadcrumbs`, `dry-pearl-barley`, `dry-pearl-couscous`, `dry-pearl-sugar`,
`dry-pectin-powder`, `dry-pine-nuts`, `dry-pizza-dough-mix`, `dry-plain-breadcrumbs`,
`dry-poppy-seeds`, `dry-potato-starch`, `dry-powdered-sugar`, `dry-pumpkin-seeds`,
`dry-red-quinoa`, `dry-rice-paper-wrappers`, `dry-roasted-buckwheat`, `dry-sago-pearls`,
`dry-sesame-seeds`, `dry-shelled-hemp-seeds`, `dry-skim-milk-powder`, `dry-sorghum-grain`,
`dry-soy-chunks`, `dry-soy-mince`, `dry-spelt-berries`, `dry-sunflower-kernels`,
`dry-sushi-nori`, `dry-tapioca-pearls`, `dry-tapioca-starch`, `dry-teff-grain`,
`dry-tricolor-quinoa`, `dry-wheat-berries`, `dry-wheat-couscous`, `dry-white-quinoa`,
`dry-white-rice-flour`, `dry-whole-milk-powder`, `dry-whole-rye-flour`,
`dry-whole-wheat-couscous`, `dry-whole-wheat-flour`, `food-grade-baking-soda`,
`instant-black-bean-noodles`, `instant-chicken-noodles`, `instant-curry-noodles`,
`instant-kimchi-noodles`, `instant-miso-ramen`, `instant-shoyu-ramen`,
`instant-tom-yum-noodles`, `instant-tonkotsu-ramen`, `powdered-baking-powder`.

### Ground spices, dried culinary herbs and dry blends

**180 calendar days.** Store dry and tightly closed away from light and heat. Uses the
six-month reference for ground spices and herbs in the [Alabama Extension chart][alabama].

`dried-bay-leaves`, `dried-dill-weed`, `dried-fines-herbes`, `dried-herbs-de-provence`,
`dried-marjoram`, `dried-oregano`, `dried-rosemary`, `dried-sage`, `dried-tarragon`,
`dried-thyme`, `dry-cajun-seasoning`, `dry-curry-powder`, `dry-five-spice-powder`,
`dry-garam-masala`, `dry-ras-el-hanout`, `dry-zaatar-seasoning`, `ground-allspice`,
`ground-cardamom`, `ground-cassia-cinnamon`, `ground-ceylon-cinnamon`, `ground-cloves`,
`ground-coriander-seed`, `ground-cumin`, `ground-dried-anise-seed`,
`ground-dried-caraway`, `ground-dried-celery-seed`, `ground-dried-galangal`,
`ground-dried-garlic`, `ground-dried-horseradish`, `ground-dried-juniper`,
`ground-dried-lemongrass`, `ground-dried-onion`, `ground-fennel-seed`, `ground-fenugreek`,
`ground-ginger`, `ground-mace`, `ground-mustard`, `ground-nutmeg`,
`ground-pink-peppercorns`, `ground-star-anise`, `ground-sumac`, `ground-turmeric`,
`ground-white-pepper`.

### Dried red peppers and paprika

**180 calendar days.** Keep dry and airtight in the refrigerator, as the [Alabama
Extension chart][alabama] specifies for ground red spices. This uses its six-month
reference for ground spices.

`dried-aleppo-pepper-flakes`, `ground-ancho-chile`, `ground-cayenne`,
`ground-chipotle-pepper`, `ground-espelette-pepper`, `ground-hot-paprika`,
`ground-mild-paprika`, `ground-smoked-paprika`.

### Whole dried spices

**360 calendar days.** Store whole dried seeds, pods, bark or threads tightly closed in a
cool, dark pantry. Uses the one-year value in the [Alabama Extension chart][alabama].

`whole-allspice-berries`, `whole-black-cardamom-pods`, `whole-black-mustard-seeds`,
`whole-brown-mustard-seeds`, `whole-caraway-seeds`, `whole-cassia-cinnamon-sticks`,
`whole-celery-seeds`, `whole-ceylon-cinnamon-sticks`, `whole-cloves`,
`whole-coriander-seeds`, `whole-cumin-seeds`, `whole-dill-seeds`, `whole-fennel-seeds`,
`whole-fenugreek-seeds`, `whole-green-anise-seeds`, `whole-green-cardamom-pods`,
`whole-green-peppercorns`, `whole-nigella-seeds`, `whole-nutmeg`, `whole-star-anise`,
`whole-white-peppercorns`, `whole-yellow-mustard-seeds`.

### Packaged whole and chopped nuts

**29 calendar days.** Commercial dried or roasted nut kernels in intact original
packaging, kept cool and dry. Applies the [Migros dry grocery minimum][migros-storage]
with the purchase day counted.

`packaged-brazil-nuts`, `packaged-cashews`, `packaged-ground-almonds`,
`packaged-ground-hazelnuts`, `packaged-roasted-salted-cashews`,
`packaged-roasted-salted-peanuts`, `packaged-roasted-salted-pistachios`,
`packaged-shelled-almonds`, `packaged-shelled-hazelnuts`,
`packaged-shelled-macadamia-nuts`, `packaged-shelled-peanuts`, `packaged-shelled-pecans`,
`packaged-shelled-pistachios`, `packaged-sliced-almonds`, `packaged-walnut-kernels`.

### Sealed chocolate bars

**360 calendar days.** Commercial solid chocolate in an intact wrapper, kept cool and dry.
Uses the one-year reference for unopened chocolate bars in the [Georgia Extension
guide][uga].

`sealed-chocolate-baking-bar`, `sealed-dark-chocolate-almond-bar`,
`sealed-dark-chocolate-bar`, `sealed-dark-chocolate-orange-bar`,
`sealed-milk-chocolate-bar`, `sealed-milk-chocolate-crispy-rice-bar`,
`sealed-milk-chocolate-hazelnut-bar`, `sealed-white-chocolate-bar`.

### Dry packaged coffee

**14 calendar days.** Keep dry ground or instant coffee tightly covered in a cool pantry.
Uses the two-week opened ground coffee reference in the [NDSU guide][ndsu], below the
instant range.

`instant-coffee-granules`, `instant-decaf-coffee-granules`, `packaged-ground-coffee`,
`packaged-ground-decaf-coffee`.

### Popcorn, nut and seed spreads, honey and syrup

**29 calendar days.** Shelf-stable dry kernels and moisture-proof packets or sealed
commercially packed spreads, honey and syrups in a cool, dry pantry. Uses the [Migros dry
grocery minimum][migros-storage] with the purchase day counted, below the applicable
[Nebraska][unl] and [Clemson][clemson] pantry ranges.

`commercial-crunchy-peanut-butter`, `commercial-smooth-peanut-butter`,
`dry-butter-microwave-popcorn`, `dry-popcorn-kernels`, `dry-salted-microwave-popcorn`,
`retail-light-tahini`, `retail-whole-sesame-tahini`, `sealed-liquid-acacia-honey`,
`sealed-liquid-agave-syrup`, `sealed-liquid-chestnut-honey`,
`sealed-liquid-elderflower-syrup`, `sealed-liquid-flower-honey`,
`sealed-liquid-grenadine-syrup`, `sealed-liquid-lavender-honey`,
`sealed-liquid-linden-honey`, `sealed-liquid-maple-syrup`, `sealed-liquid-mint-syrup`,
`sealed-liquid-raspberry-syrup`.

### Frozen meat and chicken nuggets

**30 calendar days.** Keep frozen at or below −18 °C in intact packaging. Uses the lowest
applicable low end (1 month for nuggets) in the [federal cold storage chart][cold].

`frozen-chicken-nuggets`, `frozen-raw-beef-steaks`, `frozen-raw-chicken-breast`,
`frozen-raw-chicken-drumsticks`, `frozen-raw-chicken-thighs`, `frozen-raw-chicken-wings`,
`frozen-raw-ground-beef`, `frozen-raw-ground-turkey`, `frozen-raw-lamb-chops`,
`frozen-raw-pork-chops`, `frozen-raw-turkey-cutlets`.

### Frozen raw fish and seafood

**60 calendar days.** Keep frozen at or below −18 °C in the original packaging. Uses the
shortest published lower bound (2 months for fatty fish) from the [Purdue freezer
chart][purdue].

`frozen-raw-calamari-rings`, `frozen-raw-cod-fillets`, `frozen-raw-hake-fillets`,
`frozen-raw-mackerel-fillets`, `frozen-raw-octopus`, `frozen-raw-pollock-fillets`,
`frozen-raw-salmon-fillets`, `frozen-raw-scallops`, `frozen-raw-shrimp`,
`frozen-raw-trout-fillets`, `frozen-raw-tuna-steaks`.

### Dried mushrooms

**29 calendar days.** Commercial dehydrated mushroom pieces, sealed in a cool, dry pantry.
Uses the [Migros dry grocery minimum][migros-storage] with the purchase day counted, below
the [Virginia Tech dried vegetables guidance][vce].

`dried-black-trumpet-mushrooms`, `dried-chanterelles`, `dried-maitake`,
`dried-mixed-wild-mushrooms`, `dried-morels`, `dried-oyster-mushrooms`, `dried-porcini`,
`dried-shiitakes`, `dried-wood-ear-mushrooms`.

### Cooked sliced deli meats

**3 calendar days.** Keep wrapped at or below 4 °C. Low end of 3–5 days for opened or
deli-sliced meat in the [federal cold storage chart][cold].

`sliced-chicken-breast-deli-meat`, `sliced-cooked-bologna`, `sliced-cooked-ham`,
`sliced-deli-roast-beef`, `sliced-mortadella`, `sliced-smoked-cooked-ham`,
`sliced-turkey-breast-deli-meat`.

### Bacon and bacon lardons

**7 calendar days.** Raw cured pork bacon or lardons at or below 4 °C. Uses one week in
the [federal cold storage chart][cold].

`refrigerated-bacon-slices`, `refrigerated-plain-bacon-lardons`,
`refrigerated-smoked-bacon-lardons`.

### Unbaked frozen dough and pastry

**29 calendar days.** Commercial uncooked pastry or dough kept frozen at or below −18 °C
in intact packaging. Uses the [Migros frozen grocery minimum][migros-storage] with the
purchase day counted, below the month for frozen unbaked bread in the [Purdue
guide][purdue].

`frozen-filo-pastry`, `frozen-plain-croissant-dough`, `frozen-plain-pizza-dough`,
`frozen-puff-pastry-sheets`, `frozen-shortcrust-pastry-sheets`.

### Sealed reduced-sugar apricot spread

**29 calendar days.** Shelf-stable commercial apricot spread in its original sealed jar,
in a cool, dark pantry. Uses the [Migros dry grocery minimum][migros-storage] with the
purchase day counted. Refrigerate after opening and use the package instructions.

`sealed-reduced-sugar-apricot-jam`.

### Sealed commercial jam, jelly and marmalade

**180 calendar days.** Keep in original sealed jar in a cool, dry pantry. Low end of 6–18
months in the [Nebraska guide][unl] for unopened commercial preserves.

`sealed-bitter-orange-marmalade`, `sealed-blackberry-jam`, `sealed-blueberry-jam`,
`sealed-cherry-jam`, `sealed-fig-jam`, `sealed-lemon-marmalade`, `sealed-peach-jam`,
`sealed-plum-jam`, `sealed-quince-jelly`, `sealed-raspberry-jam`,
`sealed-redcurrant-jelly`, `sealed-rhubarb-jam`, `sealed-strawberry-jam`.

### Commercially canned fruit and tomato products

**360 calendar days.** Intact, commercially shelf-stable cans or jars only. Keep sealed in
a cool, dry pantry. Uses the conservative annual value in the [Alabama Extension
chart][alabama] and the low end of the [USDA shelf-stable chart][shelf-stable].

`canned-apricots-in-syrup`, `canned-chopped-tomatoes`, `canned-fruit-cocktail-in-syrup`,
`canned-longan-in-syrup`, `canned-lychees-in-syrup`, `canned-mandarins-in-syrup`,
`canned-mango-pulp`, `canned-peaches-in-syrup`, `canned-pears-in-syrup`,
`canned-peeled-tomatoes`, `canned-pineapple-in-juice`, `canned-pineapple-in-syrup`,
`canned-plums-in-syrup`, `canned-prunes-in-juice`, `canned-sour-cherries-in-syrup`,
`canned-tomato-passata`, `canned-tomato-paste`, `canned-tomato-pizza-sauce`,
`canned-tomato-soup`.

### Commercially canned vegetables, pulses, meals, seafood and milk

**360 calendar days.** Intact, commercially shelf-stable cans only, stored unopened in a
cool, dry pantry. Uses the [Alabama Extension][alabama] annual canned-goods value and the
[Virginia Tech canned-milk guidance][vce], within the [USDA guidelines][cans].

`canned-artichoke-hearts`, `canned-asparagus-tips`, `canned-baby-corn`,
`canned-baked-beans-in-tomato-sauce`, `canned-bamboo-shoots`, `canned-beef-chili`,
`canned-beef-ravioli`, `canned-black-beans`, `canned-black-eyed-peas`,
`canned-borlotti-beans`, `canned-brown-lentils`, `canned-butter-beans`,
`canned-cannellini-beans`, `canned-cassoulet`, `canned-chicken-breast`,
`canned-chickpeas`, `canned-chopped-spinach`, `canned-clams`, `canned-coconut-cream`,
`canned-coconut-milk`, `canned-cod-liver`, `canned-corned-beef`, `canned-crab-meat`,
`canned-duck-confit`, `canned-evaporated-milk`, `canned-fava-beans`,
`canned-flageolet-beans`, `canned-green-beans`, `canned-green-lentils`,
`canned-green-peas`, `canned-hearts-of-palm`, `canned-lentil-soup`, `canned-lobster-meat`,
`canned-lupini-beans`, `canned-mackerel-in-mustard-sauce`, `canned-mackerel-in-water`,
`canned-mackerel-in-white-wine-sauce`, `canned-minestrone-soup`,
`canned-mixed-vegetables`, `canned-peas-and-carrots`, `canned-pinto-beans`,
`canned-pork-luncheon-meat`, `canned-pumpkin-puree`, `canned-ratatouille`,
`canned-red-kidney-beans`, `canned-salmon-in-water`, `canned-sardines-in-olive-oil`,
`canned-sardines-in-tomato-sauce`, `canned-sardines-in-water`, `canned-sliced-beets`,
`canned-sliced-button-mushrooms`, `canned-sliced-carrots`, `canned-smoked-sprats`,
`canned-squid-in-ink`, `canned-straw-mushrooms`, `canned-sweet-corn-kernels`,
`canned-sweetened-condensed-milk`, `canned-tuna-in-olive-oil`,
`canned-tuna-in-sunflower-oil`, `canned-tuna-in-water`, `canned-vegetable-soup`,
`canned-vegetarian-chili`, `canned-water-chestnuts`, `canned-white-beans`,
`shelf-stable-canned-mussels`.

### Sealed commercial sauces and dressings

**90 calendar days.** Keep unopened shelf-stable commercial bottles and jars cool and dry.
Uses the shortest relevant low end (3 months for commercial mayonnaise) in the [Nebraska
condiments chart][unl]. Refrigerate after opening when directed.

`sealed-bottled-caesar-dressing`, `sealed-bottled-vinaigrette`,
`sealed-commercial-barbecue-sauce`, `sealed-commercial-curry-ketchup`,
`sealed-commercial-light-mayonnaise`, `sealed-commercial-mayonnaise`,
`sealed-commercial-salsa-verde`, `sealed-commercial-taco-sauce`,
`sealed-commercial-tomato-ketchup`, `sealed-commercial-tomato-salsa`,
`sealed-dijon-mustard`, `sealed-english-mustard`, `sealed-honey-mustard`,
`sealed-mild-yellow-mustard`, `sealed-sweet-bavarian-mustard`,
`sealed-wholegrain-mustard`.

### Refined vegetable oils

**90 calendar days.** Store tightly closed in a cool, dark pantry. Low end of the opened
pantry range (3–5 months) in the [NDSU guide][ndsu].

`refined-canola-oil`, `refined-corn-oil`, `refined-grapeseed-oil`, `refined-peanut-oil`,
`refined-rice-bran-oil`, `refined-safflower-oil`, `refined-soybean-oil`,
`refined-sunflower-oil`.

### Bottled food vinegars

**360 calendar days.** Commercial vinegar stored tightly covered in a cool, dry pantry.
Uses the opened one-year reference from the [NDSU guide][ndsu].

`apple-cider-vinegar`, `balsamic-vinegar-of-modena`, `black-rice-vinegar`, `cane-vinegar`,
`coconut-vinegar`, `distilled-white-food-vinegar`, `malt-vinegar`, `red-wine-vinegar`,
`sherry-vinegar`, `unseasoned-rice-vinegar`, `white-balsamic-condiment`,
`white-wine-vinegar`.

### Commercial frozen vegetables

**240 calendar days.** Keep frozen in moisture-proof wrapping at or below −18 °C. Uses the
eight-month purchased-frozen vegetable value in the [Purdue guide][purdue].

`frozen-artichoke-hearts`, `frozen-broccoli-florets`, `frozen-brussels-sprouts`,
`frozen-cauliflower-florets`, `frozen-cauliflower-rice`, `frozen-chopped-kale`,
`frozen-chopped-spinach`, `frozen-diced-butternut-squash`, `frozen-diced-onions`,
`frozen-diced-pumpkin`, `frozen-edamame-beans`, `frozen-edamame-pods`,
`frozen-fava-beans`, `frozen-green-asparagus`, `frozen-green-beans`, `frozen-green-peas`,
`frozen-julienne-vegetables`, `frozen-lima-beans`, `frozen-mixed-forest-mushrooms`,
`frozen-mixed-peppers`, `frozen-mixed-vegetables`, `frozen-pearl-onions`,
`frozen-romanesco-florets`, `frozen-sliced-button-mushrooms`, `frozen-sliced-carrots`,
`frozen-sliced-leeks`, `frozen-sliced-okra`, `frozen-spinach-leaves`,
`frozen-sweet-corn-kernels`, `frozen-white-asparagus`.

### Commercial frozen fruit and berries

**240 calendar days.** Keep frozen in moisture-proof wrapping at or below −18 °C. Uses the
low end of the [NDSU berry range][ndsu], below the [Purdue commercial frozen fruit
guidance][purdue].

`frozen-apricot-halves`, `frozen-banana-slices`, `frozen-blackberries`,
`frozen-blackcurrants`, `frozen-blueberries`, `frozen-cranberries`, `frozen-diced-mango`,
`frozen-diced-papaya`, `frozen-diced-pineapple`, `frozen-mixed-berries`,
`frozen-passion-fruit-pulp`, `frozen-peach-slices`, `frozen-plum-halves`,
`frozen-raspberries`, `frozen-redcurrants`, `frozen-sour-cherries`, `frozen-strawberries`,
`frozen-sweet-cherries`.

### Commercial frozen pizza

**29 calendar days.** Keep frozen in unopened original packaging at or below −18 °C. Uses
the [Migros frozen grocery minimum][migros-storage] with the purchase day counted, below
the [Virginia Tech commercial frozen pizza reference][vce].

`frozen-goat-cheese-pizza`, `frozen-ham-mushroom-pizza`, `frozen-hawaiian-pizza`,
`frozen-margherita-pizza`, `frozen-mini-margherita-pizzas`, `frozen-pepperoni-pizza`,
`frozen-quattro-formaggi-pizza`, `frozen-salami-pizza`, `frozen-spinach-ricotta-pizza`,
`frozen-tuna-onion-pizza`, `frozen-vegetable-pizza`.

### Ice cream and sorbet

**60 calendar days.** Purchased frozen, kept covered at a stable −18 °C or below. Uses the
two-month low end in the [Nebraska guide][unl] and the two-month ice cream and sherbet
estimate in the [Purdue guide][purdue].

`blackcurrant-sorbet`, `chocolate-ice-cream`, `coconut-ice-cream`, `coffee-ice-cream`,
`cookie-dough-ice-cream`, `cookies-and-cream-ice-cream`, `hazelnut-ice-cream`,
`lemon-sorbet`, `mango-sorbet`, `mint-chocolate-chip-ice-cream`, `passion-fruit-sorbet`,
`pistachio-ice-cream`, `raspberry-sorbet`, `rum-raisin-ice-cream`,
`salted-caramel-ice-cream`, `stracciatella-ice-cream`, `strawberry-ice-cream`,
`strawberry-sorbet`, `vanilla-ice-cream`.

## Defaults for the existing recipe entries

All 44 recipe entries now carry an image term and a fridge category. Their
recipe keys, provider search terms and recipe aliases stay the same.
The extra labels in the fridge index also let a bare `RASPBERRY` or
`BLUEBERRY` resolve to an existing fresh-food entry.

| Products with new default durations | Days | Storage form and source |
| --- | ---: | --- |
| Apples, ripe bananas, citrus and strawberries | 1–21 | Whole fruit stored as directed in the [NDSU guide][ndsu] and [Virginia Tech produce table][produce]. The one-day strawberry default uses the low end of the 1–2 day refrigerated strawberry row in Table 1. |
| Vegetables | 2–7 | Whole fresh produce, stored as directed in the [NDSU][ndsu], [Virginia Tech][produce] and [Texas A&M][texas] tables. Keep whole potatoes, sweet potatoes, garlic and onions cool, dry and ventilated. |
| Milk, cream, plain yogurt, mozzarella, Parmesan and cream cheese | 5–21 | Store covered at or below 4 °C according to [FoodKeeper], the [Nebraska guide][unl] and the dairy rows above. |
| Bread, flour, black pepper, salt, sugar and olive oil | 2–360 | Sealed or covered pantry staples. See the [USDA bread guide][bread-source], [Migros dry grocery minimum][migros-storage], [Texas A&M chart][texas] and [Penn State pantry guide][penn-state-pantry]. |

Generic `RICE` and `PASTA` labels still match for images and categories.
The default date is blank because the label can mean either a dry or cooked
product. Other existing dates stay as recorded above.

## Everyday groceries

### Fresh groceries and dairy

A general label can have a category and image term while leaving expiry
to the package or the user. This applies to `FISH` / `POISSON`, `TUNA` /
`THON`, `SARDINES` and `SAUCISSES`. The same rule applies to other labels
that leave fresh, frozen, canned, raw or cooked forms ambiguous. The explicit
fresh tuna and sardine aliases keep the documented one-day refrigerated raw
default. See the [USDA seafood guide][seafood] and [federal cold storage chart][cold].

| Products with default durations | Days | Storage form and source |
| --- | ---: | --- |
| Cherries | 1 | Whole fresh cherries kept refrigerated. The `Cherries` row in the refrigerator section of [Virginia Tech Table 1][produce] gives 1–2 days. |
| Pears, kiwis, stone fruit, table grapes and mandarins | 3–7 | Whole produce, refrigerated after ripening where applicable. See the [Virginia Tech produce table][produce] and [NDSU guide][ndsu]. |
| Fresh vegetables and herbs | 2–7 | Store as directed by the [Virginia Tech][produce], [NDSU][ndsu] and [Texas A&M][texas] tables. |
| Cooked chicken, steaks, chops and bacon | 3 | Refrigerated at or below 4 °C. See the corresponding leftover, whole-cut and bacon rows in the [federal cold storage chart][cold]. |
| Smoked salmon | 2 | Refrigerated retail product. Follow any shorter use-by or after-opening instruction. See [FoodKeeper]. |
| Dairy and eggs | 2–60 | Keep covered at or below 4 °C. See the egg, milk, cheese and margarine rows in the [NDSU guide][ndsu] and [Nebraska guide][unl]. |
| Vinegar, honey, peanut butter and dry grains | 29–360 | Keep closed in a cool, dry pantry. See the [Clemson guide][clemson], [Texas A&M chart][texas] and [Migros grocery minimum][migros-storage]. |

`MELON` is a general label and has no default. The 1–2 day melons row
in [Virginia Tech Table 1][produce] applies to room-temperature storage.
The existing entry for a whole ripe cantaloupe keeps that documented
one-day offset. General `FIG` also has no default.

### Pantry, drinks and frozen groceries

Dry and canned labels distinguish storage forms. `PÂTES SÈCHES` keeps a
pantry offset. `THON EN CONSERVE` and `SARDINES EN BOÎTE` use the sealed
can offset. General blackcurrant and redcurrant labels leave the date blank.

| Products with default durations | Days | Storage form and source |
| --- | ---: | --- |
| Fresh unfilled bread and brioche | 2 | Covered at room temperature. See the [USDA bread guidance][bread-source]. |
| Dry grains, pasta, seeds, nuts, dried fruit and baking ingredients | 29–360 | Closed containers in a cool, dry pantry. The shorter offsets follow the [Migros grocery minimum][migros-storage]. Dry rice uses 180 days to cover brown rice. See the [Clemson guide][clemson]. |
| Chocolate, honey, vinegar, oil and dry spices | 30–360 | Closed dry containers, with oil kept cool and dark. See [Clemson][clemson], [Penn State][penn-state-pantry] and [Texas A&M][texas]. |
| Commercial canned groceries | 360 | Intact unopened cans in a cool, dry pantry. See the [USDA canned goods guidance][cans]. |
| Frozen groceries | 29–240 | Quality offsets at or below −18 °C. See the [NDSU guide][ndsu], [Nebraska guide][unl] and [FoodKeeper]. |
| Plant drinks and chocolate milk | 5 | Keep covered at or below 4 °C after opening. See the milk and nondairy milk rows in the [Nebraska guide][unl] and the UHT guidance above. |

[cold]: https://www.foodsafety.gov/food-safety-charts/cold-food-storage-charts
[ndsu]: https://www.ndsu.edu/agriculture/extension/publications/food-storage-guide-answers-question
[FoodKeeper]: https://www.foodsafety.gov/keep-food-safe/foodkeeper-app
[migros-storage]: https://support.migros.ch/hc/en-us/articles/360014401959-How-long-can-I-store-delivered-products
[landjaeger]: https://www.migros.ch/de/product/mo/223331
[yakisoba]: https://www.migros.ch/fr/product/158504600000
[anise]: https://migusto.migros.ch/de/rezepte/anisstaengeli
[clemson]: https://hgic.clemson.edu/factsheet/food-storage-pantry/
[alabama]: https://www.aces.edu/blog/topics/disaster-home-family/food-storage-charts/
[unl]: https://food.unl.edu/free-resource/food-storage/
[vce]: https://www.pubs.ext.vt.edu/content/pubs_ext_vt_edu/en/348/348-960/348-960.html
[produce]: https://www.pubs.ext.vt.edu/content/dam/pubs_ext_vt_edu/FST/FST-234/FST-234-PDF.pdf#page=3
[texas]: https://agrilifeextension.tamu.edu/wp-content/uploads/2025/04/EB-5031-safe-home-food-storage.pdf#page=11
[pnw-produce]: https://www.uidaho.edu/-/media/uidaho-responsive/files/extension/publications/pnw/pnw612.pdf?la=en&rev=b6895f75580c47878c259cf5b41d2327#page=18
[uga]: https://vita.uga.edu/extension/preparing-an-emergency-food-supply-long-term-food-storage
[purdue]: https://www.extension.purdue.edu/extmedia/cfs/cfs-422-w.pdf#page=5
[dry-sausage-source]: https://ucanr.edu/sites/camasterfoodpreservers/files/341153.pdf#page=3
[seafood]: https://ask.fsis.usda.gov/article/How-can-I-prepare-seafood
[bread-source]: https://ask.fsis.usda.gov/article/How-long-can-I-store-bread
[shelf-stable]: https://www.fsis.usda.gov/food-safety/safe-food-handling-and-preparation/food-safety-basics/shelf-stable-food
[cans]: https://ask.fsis.usda.gov/article/How-long-can-you-keep-canned-goods
[burrata]: https://cdn.api.groupe-pomona.fr/public/products/0196598/branch/pf/medias/burrata-17-mg-120-g_0196598_pf_technical.pdf#page=2
[stracciatella]: https://www.hanos.be/fr/product/von-burrata-stracciatella-40708320
[penn-state-pantry]: https://extension.psu.edu/storing-staple-ingredients-in-the-kitchen
