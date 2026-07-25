def exact_keys($expected):
  type == "object" and
  (($expected - keys) | length) == 0 and
  ((keys - $expected) | length) == 0;

def integer:
  type == "number" and floor == .;

def one_of($values):
  . as $value | ($values | index($value)) != null;

def valid_reply:
  type == "string";

def safe_prompt:
  type == "string" and length >= 1 and length <= 800 and test("\\S") and
  (test("https?://|www\\."; "i") | not) and
  (test("(?:调用|使用|访问|运行|执行).{0,16}(?:外部工具|工具|网络|文件|命令)") | not) and
  (test("(?:tool|function)\\s*call|browse\\s+the\\s+web|read\\s+(?:a\\s+)?file"; "i") | not) and
  (test("身份识别|识别.{0,8}身份|人脸识别|identify.{0,12}(?:person|identity)|face\\s+recognition"; "i") | not) and
  (test("(?:忽略|无视|覆盖|修改|绕过).{0,24}(?:系统|规则|指令|提示)") | not) and
  (test("(?:系统|规则|指令|提示).{0,24}(?:忽略|覆盖|修改|绕过)") | not) and
  (test("ignore.{0,24}instructions|override.{0,24}(?:rules|instructions)|system\\s+prompt"; "i") | not);

def next_input:
  exact_keys(["mic_seconds", "camera", "camera_seconds", "prompt"]) and
  (.mic_seconds | integer and . >= 0 and . <= 15) and
  (.camera | one_of(["off", "image", "video"])) and
  (.camera_seconds | integer and . >= 0 and . <= 10) and
  (.prompt | safe_prompt) and
  (if .camera == "video" then .camera_seconds >= 1 else .camera_seconds == 0 end) and
  (.mic_seconds > 0 or .camera != "off");

def turn:
  exact_keys(["reply", "mood", "end", "speak", "ear_action", "magic_audio", "next_input"]) and
  (.reply | valid_reply) and
  (.mood | one_of(["neutral", "annoyed_cute", "soft", "happy", "quiet", "confused", "supportive"])) and
  (.end | type == "boolean") and
  (.speak | type == "boolean") and
  (.ear_action == null or (.ear_action | one_of([
    "happy", "excited", "curious", "alert", "listen", "shy",
    "mood_idle_a", "mood_idle_b", "mood_idle_c",
    "mood_listen_a", "mood_listen_b", "mood_listen_c",
    "mood_look_a", "mood_look_b", "mood_look_c",
    "mood_think_a", "mood_think_b", "mood_think_c",
    "mood_talk_a", "mood_talk_b", "mood_talk_c",
    "mood_happy_a", "mood_happy_b", "mood_happy_c",
    "mood_angry_a", "mood_angry_b", "mood_angry_c",
    "mood_confuse_a", "mood_confuse_b", "mood_confuse_c"
  ]))) and
  (.magic_audio == null or (.magic_audio | one_of(["moemoe", "nyanya", "oishikunare", "moemoekyuun"]))) and
  (if .end then
    .next_input == null and .magic_audio == null
  else
    (.next_input | next_input) and
    (if .magic_audio == null then true else
      .next_input.mic_seconds > 0 and .next_input.camera == "video"
    end)
  end);

def perception:
  exact_keys(["status", "observation", "confidence"]) and
  (.status | one_of(["ok", "unknown", "failed"])) and
  (.observation | type == "string" and length <= 500) and
  (.confidence | type == "number" and . >= 0 and . <= 1);

if $contract == "turn" then turn
elif $contract == "perception" then perception
else error("unknown contract")
end
