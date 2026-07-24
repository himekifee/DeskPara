def exact_keys($expected):
  type == "object" and
  (($expected - keys) | length) == 0 and
  ((keys - $expected) | length) == 0;

def integer:
  type == "number" and floor == .;

def one_of($values):
  . as $value | ($values | index($value)) != null;

def water_name:
  type == "string" and test("^[㐀-䶿一-鿿]{3,9}水$");

def valid_reply:
  type == "string" and
  length >= 1 and length <= 80 and
  test("\\S") and
  test("^[^\\r\\n.。！？!?]+[.。！？!?]?$");

def safe_prompt:
  type == "string" and length <= 800 and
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
  (.camera_seconds | integer and . >= 0 and . <= 3) and
  (.prompt | safe_prompt) and
  (if .camera == "video" then .camera_seconds >= 1 else .camera_seconds == 0 end) and
  (.mic_seconds > 0 or .camera != "off");

def turn:
  exact_keys(["reply", "mood", "end", "drink_name", "speak", "next_input"]) and
  (.reply | valid_reply) and
  (.mood | one_of(["neutral", "annoyed_cute", "soft", "happy", "quiet", "confused", "supportive"])) and
  (.end | type == "boolean") and
  (.speak | type == "boolean") and
  (.drink_name == null or (.drink_name | water_name)) and
  (if .end then
    .next_input == null and (.drink_name | water_name)
  else
    (.next_input | next_input)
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
