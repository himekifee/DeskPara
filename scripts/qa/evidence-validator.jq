def exact_keys($required; $optional):
  type == "object" and
  (($required - keys) | length) == 0 and
  ((keys - ($required + $optional)) | length) == 0;

def integer:
  type == "number" and floor == .;

def nonempty_string:
  type == "string" and length >= 1;

def sha40:
  type == "string" and test("^[0-9a-f]{40}$");

def sha256:
  type == "string" and test("^[0-9a-f]{64}$");

def one_of($values):
  . as $value | ($values | index($value)) != null;

def command:
  exact_keys(["command", "exitCode", "timeoutSeconds", "outputSha256"]; []) and
  (.command | nonempty_string) and
  (.exitCode | integer) and
  (.timeoutSeconds | integer and . >= 1) and
  (.outputSha256 | sha256);

def artifact:
  exact_keys(["path", "sha256"]; []) and
  (.path | nonempty_string) and
  (.sha256 | sha256);

def disposition:
  exact_keys(["status", "details"]; []) and
  (.status | one_of(["pass", "blocked_external", "not_applicable"])) and
  (.details | nonempty_string);

def assertion:
  exact_keys(["name", "status", "details"]; []) and
  (.name | nonempty_string) and
  (.status | one_of(["pass", "blocked_external", "not_applicable"])) and
  (.details | nonempty_string);

def cleanup:
  exact_keys(["resource", "status"]; []) and
  (.resource | nonempty_string) and
  (.status | one_of(["removed", "stopped", "preserved_protected_input"]));

def signature:
  exact_keys(["canonicalPath", "signaturePath", "publicKeySha256", "verified"]; []) and
  (.canonicalPath | type == "string") and
  (.signaturePath | type == "string") and
  (.publicKeySha256 | sha256) and
  .verified == true;

exact_keys([
  "schemaVersion", "task", "plan", "session", "sourceRevision", "testedTree",
  "evidenceClass", "runtimeMode", "assetTier", "endpointOrigin", "deviceFingerprint",
  "commands", "artifacts", "assertions", "adversarial", "cleanup"
]; ["signature"]) and
.schemaVersion == 1 and
(.task | integer and . >= 1) and
.plan == "ai-water-bar-android" and
(.session | nonempty_string) and
(.sourceRevision | sha40) and
(.testedTree | sha40) and
(.evidenceClass | one_of(["unit", "fake", "emulator", "pixel", "live-service", "legacy-ear-hil", "direction-hil"])) and
(.runtimeMode | one_of(["foundation", "offline", "demo", "live"])) and
(.assetTier | one_of(["none", "placeholder", "production"])) and
(.endpointOrigin | type == "string" or . == null) and
(.deviceFingerprint | type == "string" or . == null) and
(.commands | type == "array" and length >= 1 and all(.[]; command)) and
(.artifacts | type == "array" and all(.[]; artifact)) and
(.assertions | type == "array" and length >= 1 and all(.[]; assertion)) and
(.adversarial | type == "object" and length >= 9 and all(.[]; disposition)) and
(.cleanup | type == "array" and length >= 1 and all(.[]; cleanup)) and
((has("signature") | not) or (.signature | signature))
