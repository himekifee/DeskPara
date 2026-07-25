# AI Contract Source Precedence

## Authority

1. The approved `.omo/plans/ai-water-bar-android.md` and its recorded decisions override conflicting master-plan text for complete-response rejection, quiet completion, closing behavior, cancellation, BLE ownership, content retention, and completion tiers.
2. `docs/AI_WATER_BAR_MASTER_PLAN.md` remains authoritative for product behavior, P0 boundaries, the structured `TurnResponse`, free-text perception observation boundary, sensor limits, privacy indicators, timing budgets, and acceptance environments where the approved plan has no override.
3. Provider response examples and SDK models are not contract authorities. Main-model results are mapped into the provider-neutral TurnResponse schema; perception provider text is mapped into an internal observation record.

## Contract Overrides

- An illegal mood, unknown field, missing field, coerced primitive, lenient JSON form, non-finite number, or illegal cross-field combination rejects the complete response. The master plan's earlier illegal-mood-to-neutral coercion is superseded.
- A successful model, local fallback, or forced terminal `TurnResponse` always contains a valid 4-10 Chinese-character water name ending in `水` and has `next_input=null`.
- Explicit user cancellation is a privacy control outside successful response validation. It invalidates the session and performs local cleanup without another model call or a required water name.
- Capture failure may yield one validated failed `PerceptionResult` and one bounded closing opportunity. It does not automatically recapture.
- Every local fallback enters through the same public Kotlin factory and executable schema-validation path as provider JSON.

## Runtime Precedence

- Explicit user speech takes precedence over visual guesses.
- Android permission, foreground, duration, count, safety, and cancellation gates have final authority over model sensor requests.
- `next_input.prompt` is untrusted data. It never gains network, file, tool, identity-recognition, system-rule, presentation, ear, or dock authority.
- Perception provider text may enter conversation history only through the observation adapter. It never drives presentation or hardware directly.
