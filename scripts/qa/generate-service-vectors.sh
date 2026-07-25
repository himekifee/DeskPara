#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly SOURCE_ROOT="$ROOT_DIR/docs/protocols/service-v1"
readonly OUTPUT_ROOT="${1:-$SOURCE_ROOT}"
readonly SCHEMA_ROOT="$SOURCE_ROOT/provisional-schema-snapshot"
readonly MEDIA_ROOT="$SOURCE_ROOT/fixtures/media"
readonly REQUEST_ROOT="$OUTPUT_ROOT/fixtures/requests"
readonly MODEL="qwen3.5-omni-flash"

mkdir -p "$REQUEST_ROOT"

audio_data="$(base64 -w0 "$MEDIA_ROOT/synthetic-silence.wav")"
image_data="$(base64 -w0 "$MEDIA_ROOT/synthetic-image.jpg")"
video_data="$(base64 -w0 "$MEDIA_ROOT/synthetic-video.mp4")"
readonly audio_data image_data video_data

jq -jcn \
    --arg model "$MODEL" \
    --arg system_prompt "SYNTHETIC_SYSTEM_PROMPT_NON_USER_V1" \
    --arg history '{"classification":"synthetic_non_user","events":[{"type":"SCREEN_HOLD_COMPLETED"}]}' \
    --slurpfile schema "$SCHEMA_ROOT/turn-response-v1.schema.json" \
    'def project_schema:
       with_entries(
         select(.key as $key | ["type","properties","required","additionalProperties","enum","anyOf","$ref","$defs","items","prefixItems","minimum","maximum","exclusiveMinimum","exclusiveMaximum","multipleOf"] | index($key))
         | if .key == "properties" or .key == "$defs" then
             .value |= with_entries(.value |= project_schema)
           elif .key == "anyOf" or .key == "prefixItems" then
             .value |= map(if type == "object" then project_schema else . end)
           elif (.key == "items" or .key == "additionalProperties") and (.value | type) == "object" then
             .value |= project_schema
           else . end
       );
     {model:$model,messages:[{role:"system",content:$system_prompt},{role:"user",content:$history}],response_format:{type:"json_schema",json_schema:{name:"turn_response",strict:true,schema:($schema[0] | project_schema)}},stream:false}' \
    >"$REQUEST_ROOT/main-request.json"

write_perception() {
    local vector_name="$1"
    local media_parts="$2"
    jq -jcn \
        --arg model "$MODEL" \
        --arg system_prompt "SYNTHETIC_PERCEPTION_SYSTEM_INSTRUCTION_NON_USER_V1" \
        --arg task_prompt "SYNTHETIC_PERCEPTION_TASK_NON_USER_V1" \
        --arg audio_data "$audio_data" \
        --arg image_data "$image_data" \
        --arg video_data "$video_data" \
        --argjson media_parts "$media_parts" \
        '($media_parts | map(
          if . == "audio" then
            {type:"input_audio",input_audio:{data:("data:audio/wav;base64," + $audio_data),format:"wav"}}
          elif . == "image" then
            {type:"image_url",image_url:{url:("data:image/jpeg;base64," + $image_data),detail:"low"}}
          else
            {type:"video_url",video_url:{url:("data:video/mp4;base64," + $video_data)}}
          end
        )) as $parts |
        {
          model:$model,
          messages:[
            {role:"system",content:$system_prompt},
            {role:"user",content:([{type:"text",text:$task_prompt}] + $parts)}
          ],
          stream:false
        }' \
        >"$REQUEST_ROOT/$vector_name-request.json"
}

write_perception "perception-audio" '["audio"]'
write_perception "perception-image" '["image"]'
write_perception "perception-video" '["video"]'
write_perception "perception-audio-video" '["audio","video"]'

jq -jcn --arg reply "SYNTHETIC_REPLY_NON_USER_V1" '{input:$reply}' \
    >"$REQUEST_ROOT/tts-request.json"

vector_json='[]'
for vector in \
    'main:main-request.json' \
    'perception_audio:perception-audio-request.json' \
    'perception_image:perception-image-request.json' \
    'perception_video:perception-video-request.json' \
    'perception_audio_video:perception-audio-video-request.json' \
    'tts:tts-request.json'; do
    kind="${vector%%:*}"
    filename="${vector#*:}"
    path="fixtures/requests/$filename"
    file="$OUTPUT_ROOT/$path"
    vector_json="$(jq -cn \
        --argjson vectors "$vector_json" \
        --arg kind "$kind" \
        --arg path "$path" \
        --arg sha256 "$(sha256sum "$file" | cut -d' ' -f1)" \
        --argjson bytes "$(wc -c <"$file")" \
        '$vectors + [{kind:$kind,path:$path,sha256:$sha256,bytes:$bytes}]')"
done

turn_schema_sha="$(sha256sum "$SCHEMA_ROOT/turn-response-v1.schema.json" | cut -d' ' -f1)"
perception_schema_sha="$(sha256sum "$SCHEMA_ROOT/perception-result-v1.schema.json" | cut -d' ' -f1)"
readonly vector_json turn_schema_sha perception_schema_sha

jq -n \
    --arg canonical_base "https://llm.whitemirrors.ai/v1" \
    --arg model_url "https://llm.whitemirrors.ai/v1/chat/completions" \
    --arg tts_url "https://deskpara.whitemirrors.ai/api/v1/tts" \
    --arg turn_schema_sha "$turn_schema_sha" \
    --arg perception_schema_sha "$perception_schema_sha" \
    --argjson vectors "$vector_json" \
    '{
      schemaVersion: 1,
      canonicalModelBase: $canonical_base,
      derivedModelUrl: $model_url,
      configuredDefaultTtsUrl: $tts_url,
      serialization: "UTF-8 compact JSON with declaration order; no BOM or trailing newline",
      provisionalSchemaSnapshot: {
        turnResponsePath: "provisional-schema-snapshot/turn-response-v1.schema.json",
        turnResponseSha256: $turn_schema_sha,
        perceptionResultPath: "provisional-schema-snapshot/perception-result-v1.schema.json",
        perceptionResultSha256: $perception_schema_sha,
        turnResponseCanonicalPath: "turn-response-v1.schema.json",
        perceptionResultCanonicalPath: "perception-result-v1.schema.json",
        semanticHashAlgorithm: "SHA-256 over compact sorted JSON after removing annotation-only $id, title, description, $comment, examples, and default fields",
        mismatchPolicy: "block; reconcile snapshots, regenerate vectors, rerun QA, and reseal evidence"
      },
      vectors: $vectors
    }' >"$OUTPUT_ROOT/service-vectors-v1.json"

printf 'SERVICE_VECTORS=GENERATED vectors=6\n'
