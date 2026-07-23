# AI Water Bar / 茶水间元气补给站

> 适用范围：黑客松 MVP、现场演示、后续产品验证  
> 原时间窗口：7 月 22 日至 7 月 26 日；如实际赛期不同，按 Day 0 至 Day 4 平移

## 0. 文档说明

本文合并 Stage 1 和 Stage 2 中仍然有效的产品背景、状态机、多模态交互、Android、AI 网关、BLE 猫耳、团队分工、时间线、风险、测试和交付要求，并以当前决定为准完成第三次重构。

从本版本开始：

- 产品从“猫娘桌面宠物”改为部署在公共或半公共休息空间的 **AI Water Bar / 茶水间元气补给站**。
- 不再使用蓝牙 6 键键盘，也不再以摸头、喂食、亲密度养成为核心交互。
- 动画不再使用 Stage 2 的 AI 生成短视频，不依赖运行时生成。
- 角色只显示 **横屏构图的猫娘头部近景**，不制作全身动画。
- 角色使用设备原生 **2856×1280** 横屏画布，由透明 PNG 组件分层合成；眼睛、眉毛、嘴巴、脸部效果、头发等分别换帧。
- 手机承担相机、会话麦克风、屏幕、AI 交互和音频播放；低成本底座承担粗粒度声源定位、底座转向和实体猫耳反馈。
- 会话由本地 hotword 唤醒，默认唤醒词为“猫娘猫娘”；主 LLM 每一轮只能返回结构化 JSON 和一句角色回复，并在 JSON 中决定是否结束、下一轮是否采集麦克风/摄像头，以及交给专用多模态模型的任务 Prompt。
- ASR 与图片/视频理解统一通过 **OpenAI-compatible Chat Completions** 感知接口调用；当前优先候选为 **Qwen3.5-Omni**，实际 `base_url` 和部署模型 ID 由网关配置，不写死在 Android 客户端。
- TTS 使用独立训练的猫娘声线模型，只负责把主 LLM 的 `reply` 合成为角色语音；感知模型不直接生成角色音频。
- 主 LLM 在表现层只输出一个 `mood`；Android 代码用固定映射同时选择 PNG 动画和猫耳动作，LLM 不单独控制动画、猫耳、底座或任何舵机参数。
- 核心体验从“陪伴宠物”改为“猫娘听用户说话、回应、按需看或听，并为一杯水命名”的直接对话。
- 本版删除独立 `ritual`。该词原本指 20 至 40 秒的喝水/呼吸/安静计时流程；现在猫娘若想建议用户喝水，只在普通回复里说出来，不启动第三种流程或倒计时。

本文中的“必须 / P0”代表黑客松交付底线；“应当 / P1”代表明显加分项；“可选 / P2”代表比赛后扩展。未写入 P0 的想法不得在主闭环稳定前占用集成时间。

### 目录

1. [执行摘要](#1-执行摘要)
2. [三阶段方案演进与最终决策](#2-三阶段方案演进与最终决策)
3. [背景、机会与产品边界](#3-背景机会与产品边界)
4. [核心体验与故事](#4-核心体验与故事)
5. [角色、人设与内容规范](#5-角色人设与内容规范)
6. [功能范围与优先级](#6-功能范围与优先级)
7. [横屏 UI 与 PNG 分层动画规范](#7-横屏-ui-与-png-分层动画规范)
8. [AI、多模态与网关方案](#8-ai多模态与网关方案)
9. [手机、底座与硬件方案](#9-手机底座与硬件方案)
10. [Android 软件架构](#10-android-软件架构)
11. [事件与状态机](#11-事件与状态机)
12. [隐私、部署与公共空间规范](#12-隐私部署与公共空间规范)
13. [团队与责任划分](#13-团队与责任划分)
14. [五天执行时间线](#14-五天执行时间线)
15. [Demo 方案](#15-demo-方案)
16. [测试与验收](#16-测试与验收)
17. [风险矩阵与快速故障处理](#17-风险矩阵与快速故障处理)
18. [交付物与发布流程](#18-交付物与发布流程)
19. [尚需锁定的决定](#19-尚需锁定的决定)
20. [最终成功标准](#20-最终成功标准)
21. [历史资料与技术参考](#21-历史资料与技术参考)

---

## 1. 执行摘要

### 1.1 一句话 Pitch

**我们用手机和低成本 embodied dock，把任何茶水间变成一间暴躁可爱猫娘开的 AI Water Bar，让打工人用一杯水放下压力、领取元气。**

### 1.2 产品定义

AI Water Bar 由一台横屏手机和一个带可动猫耳、可转向的低成本底座组成，可部署在办公室茶水间、休息区、学校图书馆休息区等空间。

当用户走近并说出 hotword“猫娘猫娘”时，本地唤醒模块建立一次 conversation，底座动耳朵并朝向用户，屏幕中的猫娘头部同步看向声源。主 LLM 收到 `HOTWORD_DETECTED` 事件后先返回第一轮 JSON，其中包含一句带情绪价值的开场，通常还会要求下一轮打开麦克风倾听：

> “喂，今天又是谁把你电量吸干了？”

独立猫娘声线 TTS 播放完这句话后，客户端按照 JSON 的 `next_input` 进入下一轮。用户可以吐槽压力、分享一个小胜利，或者明确说自己只想安静一下。主 LLM 可以要求采集一段语音、拍摄一张图片或录制一段短视频；采集内容与 LLM 生成的单个窄任务 Prompt 一起通过 OpenAI-compatible Chat Completions 交给 Qwen3.5-Omni 候选感知服务，分析结果再作为 observation 回填主 LLM。主 LLM 根据完整上下文为这杯水命名，例如：

- “会议退散水”
- “小胜利回血水”
- “闭嘴休息水”
- “需求冻结镇定水”
- “下班前最后一口水”

猫娘可以继续追问、回应、看用户做一个动作，或在一句话里建议用户喝一口水。每轮 LLM JSON 都显式给出 `end`；当它为 true，或本地超时/安全规则强制结束时，系统清理临时音视频并重新等待 hotword。用户可见的关系始终只有猫娘和用户。

### 1.3 核心价值

它不是普通桌宠，也不是 AI 管家，更不是心理治疗工具。它的核心价值是：

**把原本只用于倒水的过渡空间，变成一个会注意到你、会听你说、会自然回应的 AI 休息点。**

### 1.4 黑客松要证明的三件事

1. **空间体验成立**：用户从侧面叫它，猫耳和底座会响应并转向，角色具有明确的身体感。
2. **对话闭环成立**：hotword 后，猫娘能与用户自然聊数轮、按需调用视觉/听觉理解、生成专属水名并主动结束。
3. **工程闭环成立**：hotword、主 LLM JSON、多模态模型 observation、分层 PNG、TTS 和 BLE/舵机动作由统一状态机逐轮编排，并具备权限、安全和离线降级能力。

---

## 2. 三阶段方案演进与最终决策

| 维度 | Stage 1：首版提案 | Stage 2：第二次修订 | Stage 3：当前方案 |
| --- | --- | --- | --- |
| 产品 | Android 猫娘桌面宠物 | 强化原创 IP、舞台感和硬件联动 | AI Water Bar / 空间型元气补给站 |
| 核心交互 | 6 键键盘、屏幕按钮、摸头、喂食、语音、手势 | 保留 6 键，强调多模态与短视频 | “猫娘猫娘”hotword 唤醒、JSON 驱动的猫娘—用户多轮会话、杯水命名 |
| 输入硬件 | 蓝牙 HID 6 键键盘 | 键盘加定制外壳/键帽 | **完全取消键盘**；屏幕触摸仅用于兜底和管理 |
| 角色画面 | Q 版像素风 sprite | AI 生成 2 至 5 秒短视频 + ExoPlayer | **横屏猫娘头部；固定画布上的分层 PNG 序列** |
| 动画生成 | 离线生成 sprite | Gemini/Flow/视频生成 | 离线生成和校准独立 PNG 组件；运行时只合成与换帧 |
| 角色范围 | 桌宠小体积/可能全身 | 全身参考图和短视频 | **只做头部近景，不做全身** |
| 状态连续性 | 三档亲密度、饱食、能量 | 延续状态机和亲密度 | conversation history、turn、mood；不做养成或仪式状态 |
| 实体外设 | 可选蓝牙猫耳 | ESP32 + 舵机猫耳加分项 | **猫耳转向底座是核心产品形态** |
| 多模态 | 语音 + 3 秒前摄关键帧 | 语音 + 关键帧/短视频理解 | 主 LLM 按轮次请求麦克风/摄像头；ASR 与图片/视频理解统一走 OpenAI-compatible Chat Completions，当前候选 Qwen3.5-Omni |
| 主动行为 | 前台定时鼓励 | Demo mode 主动触发 | 只在有人接近或明确唤醒后启动；不在公共空间随机打扰 |
| 部署位置 | 个人桌面 | 个人桌面/展台 | 办公室茶水间、休息区、图书馆安静区 |

### 2.1 保留的 Stage 1 / Stage 2 资产

- Android 手机作为计算、显示、相机、会话录音和播放宿主。
- Kotlin + Jetpack Compose + CameraX 的客户端方向。
- 领域事件、状态机/reducer、展示层 resolver 分离。
- 请求式音频/多模态理解 → 主 LLM → TTS 的有界逐轮链路，不强制改成持续实时语音代理。
- AI 网关统一 Prompt、结构化输出校验、超时、重试和 fallback。
- 语义动作映射到本地动画和 BLE 指令，不允许模型直接输出舵机角度。
- ESP32、BLE UART/GATT、舵机校准、独立供电和限位保护。
- 所有关键视觉与常用音频提前本地化，现场不依赖实时生成。
- 4 人团队的现有 owner 划分、每晚真机集成、最后一天不加功能。
- 断网、权限失败、TTS 超时、BLE 失败时仍能完成最小演示的原则。

### 2.2 明确废弃的内容

- 蓝牙 HID 键盘、6 键映射、定制键帽和键盘外壳。
- 摸头、喂食、奖励、拒食等作为主流程的桌宠交互。
- 三档亲密度和饱食度作为 MVP 主状态；未来可保留轻量“熟客口吻”，但不进入本次 P0。
- 以 Gemini/Flow/Veo 生成 2 至 5 秒短视频作为客户端动画资产。
- ExoPlayer 作为角色动画主播放器。
- 全身角色、复杂肢体动作、镜头运动和生成式视频一致性治理。
- 1 至 3 分钟随机主动鼓励；公共空间版本只响应存在、唤醒或明确交互。

---

## 3. 背景、机会与产品边界

### 3.1 问题背景

茶水间和休息区天然是工作或学习节奏中的短暂停顿点，但多数人只是快速接水、看手机，然后立刻回到原来的压力节奏。传统聊天机器人要求用户主动打开 App、组织问题；普通桌宠提供情绪装饰，却很少促成真实的休息行为。

AI Water Bar 利用一个已经存在的行为锚点“接一杯水”，把交互压缩成低负担、低承诺的一次短对话：用户不需要建立账号，不需要学习复杂操作，也不需要接受长篇建议。

### 3.2 目标用户

- 在办公室茶水间短暂停留、处于会议疲劳或任务切换中的工作者。
- 在学校图书馆或自习区需要短暂恢复，但不想开启长对话的学生。
- 在展会、黑客松、共创空间中，希望快速体验 embodied AI 的访客。
- 空间运营方：希望用低成本设备提升休息区体验，而不改造现有饮水设备。

### 3.3 用户任务（Jobs to Be Done）

- “我很累，但不想认真做一次心理咨询，只想有人听一句。”
- “我刚完成一件小事，希望有人帮我把这个瞬间标记出来。”
- “我不想多说，只希望猫娘听懂并简短回应，然后让我安静一下。”
- “我来接水，希望这个动作真的让我离开工作状态片刻。”

### 3.4 产品原则

1. **先让人停下来，再让 AI 说话**：实体转向、耳朵反馈和屏幕注视先于长回复。
2. **短而完整**：支持连续多轮 conversation，但默认 3 至 5 个 AI turn、30 至 90 秒；达到本地上限必须收尾，不把用户困在聊天里。
3. **尖锐但不伤人**：角色可以暴躁、吐槽和傲娇，但不能羞辱、责备或否定用户。
4. **一杯水是对话锚点**：猫娘可以命名这杯水或建议喝一口，但不强迫用户执行固定步骤。
5. **公共空间默认克制**：明确激活、可见监听状态、低音量、会话后清除，不做隐形监控。
6. **本地确定性优先**：实时 AI 决定内容，本地状态机决定是否执行、播放什么和硬件如何动作。
7. **角色是统一体验**：画面、声线、文案、猫耳和底座动作必须表达同一种情绪。

### 3.5 不是什么

- 不是通用 AI 助手，不处理日程、邮件、搜索、办公自动化。
- 不是桌面养成游戏，不要求签到、喂养或提升亲密度。
- 不是饮料自动售卖机；MVP 不自动加料、不控制饮水机，只在猫娘与用户的对话中为水命名。
- 不是心理诊断、医疗建议或危机干预服务。
- 不是持续录像、录音或识别个人身份的空间监控设备。

---

## 4. 核心体验与故事

### 4.1 标准用户旅程

| 阶段 | 用户行为 | 屏幕角色 | 实体底座/猫耳 | 系统行为 |
| --- | --- | --- | --- | --- |
| 1. 待机 | 走近设备 | 轻微呼吸、自然眨眼 | 耳朵放松，底座居中 | 本地存在检测，可选，不上传数据 |
| 2. Hotword | 说“猫娘猫娘” | 眼睛朝声源方向看 | 耳朵竖起，底座转向声源 | 本地 hotword 命中；创建 session，锁定粗方向 |
| 3. 第一轮回复 | 看向设备 | 暴躁但关切的说话表情 | 轻微耳动 | 主 LLM 返回第一份 JSON 和一句开场；通常指定下一轮打开麦克风 |
| 4. 按需采集 | 倾诉、分享，或按要求做动作 | 倾听/观察表情 | 保持朝向，不频繁动作 | 按 `next_input` 的秒数和相机模式采集；显示明确状态 |
| 5. 专项理解 | 等待 1 至数秒 | 思考表情 | 一只耳轻转 | 专用多模态模型按单个 `prompt` 返回一条 observation |
| 6. 多轮回复/命名 | 回答追问或继续动作 | 每轮一句话；水名出现时直接展示 | mood 对应动作 | observation + 历史交给主 LLM；新 JSON 只决定继续采集或结束 |
| 7. 收尾 | 离开、说谢谢或对话结束 | 一句结束语，回 idle | 耳朵放松，底座回中或保持 | `end=true` 或本地上限；清理临时数据并进入冷却 |

### 4.2 三条必须打通的故事线

#### A. 压力吐槽：会议退散水

1. 用户：“猫娘猫娘。”
2. 猫娘第一轮：“喂，今天又是谁把你电量吸干了？”JSON 指定下一轮打开麦克风。
3. 用户：“今天连续开了四个会，脑子已经空了。”
4. 猫娘第二轮：“四个会也太离谱了，这杯‘会议退散水’先喝一口，肩膀放下来再回去硬扛。”
5. 用户回应后，猫娘最终轮：“能量没满也能回去，至少别空血硬扛。”JSON 设 `end=true`。

#### B. 小胜利：小胜利回血水

1. 用户：“猫娘猫娘。”
2. 猫娘第一轮回复后打开麦克风倾听。
3. 用户：“我刚把拖了两天的 bug 修了，还给你比个心。”
4. 猫娘第二轮要求下一轮打开摄像头录制 3 秒视频，并给专用多模态模型任务：“请仔细查看下面一段视频，判断画面中的人物是否在比心。”
5. 多模态模型返回 `is_heart_gesture=true` 后，猫娘：“行，确实有点东西，这杯‘小胜利回血水’你喝得理直气壮。”
6. 用户回应后，猫娘用最终 JSON 自然结束会话。

#### C. 安静模式：闭嘴休息水

1. 用户用 hotword 唤醒，在下一轮麦克风采集中说：“我不想说话，想安静一下。”
2. 猫娘：“收到，这杯叫‘闭嘴休息水’，我闭嘴，你也先别逼自己。”
3. JSON 设置 `speak=false`、`end=true`、`next_input=null`；字幕显示后直接结束。

### 4.3 图书馆/安静区变体

- 默认不主动外放，使用字幕、轻提示音或手机听筒级音量。
- 用户说“安静一下”或点击静音后，猫娘用一句字幕回复并结束，不播放 TTS。
- 实体动作幅度和速度降低，避免机械噪声。
- 开场可变为短字幕：“今天是哪一页把你吸干了？”

### 4.4 交互时长

- hotword 命中到首次可见反馈：目标小于 500 ms。
- hotword 命中到主 LLM 第一轮一句话：目标小于 6 秒，8 秒后使用本地开场 JSON。
- 标准表达：3 至 12 秒。
- 每轮主 LLM 或专用多模态模型等待：目标小于 6 秒，8 秒强制 fallback。
- 总会话：目标 30 至 90 秒；本地最多 5 个主 LLM turn 或 120 秒，先达到者强制收尾。

---

## 5. 角色、人设与内容规范

### 5.1 角色定位

角色是“暴躁可爱猫娘调饮师”，不是温柔客服。她的魅力来自快速看穿疲惫、略带攻击性的幽默和真正可执行的关心。

推荐人格关键词：

- 嘴硬、敏锐、短句、护短、有边界。
- 可以吐槽会议、DDL、需求变更和熬夜，但不攻击用户本人。
- 不说空泛鸡汤，不把每件事都解释成成长。
- 对“小胜利”认真庆祝，对“想安静”立即尊重。
- 在风险话题中立刻放下傲娇，不做戏谑化回应。

### 5.2 回复规范

- `reply` 每轮严格只说一句，不换行，最多 80 个中文字符。
- 不启动独立指导流程；若要建议喝水或休息，只写进当前这一句回复。
- 水名建议 4 至 10 个中文字符，易读、易记、适合屏幕大字展示。
- 不承诺“喝水就能解决压力”，而是把它描述为一个暂停动作。
- 不说“我诊断你”“你有焦虑症”等医学判断。
- 不索取姓名、公司、学校、工号等身份信息。

### 5.3 水名生成规则

水名结构优先使用：

`具体情境/敌人 + 动作或效果 + 水`

可用词：退散、回血、缓冲、清空、暂停、收尾、解冻、静音、续航、庆功。  
禁用词：治愈疾病、保证成功、侮辱性标签、涉及真实同事姓名、过度负面或死亡隐喻。

### 5.4 本地固定台词

| 场景 | 台词 |
| --- | --- |
| 默认开场 | “喂，今天又是谁把你电量吸干了？” |
| 第二开场 | “来都来了。今天这杯水要处理什么破事？” |
| 没听清 | “刚才那句被水声吞了。再说一遍，短一点也行。” |
| AI 超时 | “脑回路堵了一下。先喝一口，这杯暂时叫‘别等破网水’。” |
| 断网 | “网断了，水还在。先喝一口，别陪它一起卡住。” |
| 想安静 | “收到。我闭嘴，你休息。” |
| 无法定位 | “我听见了，但这破底座没跟上。你说，我在听。” |
| 会话结束 | “行，今天先充到这里。慢点回去。” |
| 公共场景繁忙 | “一个一个来。水不会跑，我也不会。” |

---

## 6. 功能范围与优先级

### 6.1 P0：必须完成

| 模块 | 必须能力 | 最低可接受实现 |
| --- | --- | --- |
| 横屏主舞台 | 只显示猫娘头部和必要字幕/水名 | 原生 2856×1280 画布，固定横屏 |
| PNG 分层动画 | 独立眼睛、眉毛、嘴巴至少可换帧 | 6 至 8 层、5 个表达 recipe |
| Hotword | 用户说“猫娘猫娘”建立 conversation | 前台本地识别；TTS 播放期间抑制自唤醒；屏幕单击仅作无障碍兜底 |
| 粗粒度声源定位 | 判断左/中/右并转向 | 正确扇区即可，不追求连续精确角度 |
| Mood 驱动表现 | 主 LLM 每轮只输出 mood | `MoodPresentationResolver` 本地映射为 PNG recipe + 猫耳动作；LLM 无独立硬件字段 |
| 主 LLM 多轮闭环 | hotword/event/observation → JSON → 一句话 TTS → next turn | 每轮严格 JSON；最多 5 turn；8 秒超时 |
| 传感器调度 | 每轮 JSON 决定下一轮麦克风/摄像头 | 两者独立开关；客户端权限与次数门控 |
| 多模态任务 | 主 LLM 为所需采集生成一个包含指令、上下文和判断标准的 prompt | 专用模型返回一条 observation，再回填主 LLM |
| 感知模型接口 | ASR、图片和视频理解使用同一类网关协议 | OpenAI-compatible `/v1/chat/completions`；当前候选 Qwen3.5-Omni |
| 猫娘声线 TTS | 将每轮 `reply` 合成为固定角色声线 | 独立训练模型和独立服务；失败时降级为预录猫娘 WAV，再失败则只显示字幕 |
| 水名 | 每次有效会话生成并展示一个水名 | 结构化字段，客户端长度校验 |
| 状态机 | 从待机到收尾完整流转 | 所有外设和 UI 动作由状态驱动 |
| 结构化输出 | 网关校验固定 JSON Schema | 非法输出转换为 fallback 对象 |
| 隐私 | 明确监听指示、会话结束清理临时音视频 | 默认不保存原始音频/图像 |
| Demo mode | 固定超时、mock JSON/observation 和离线故事 | 仅演示配置启用，不改变正式协议 |

### 6.2 P1：明显加分

- 根据任务自适应选择单张图片或 1 至 3 秒短视频，而不固定只抽关键帧。
- 用视觉辅助底座二次对准，但不做身份识别和情绪诊断。
- 嘴型根据 TTS 音量包络或简化 viseme 切换，而不是固定循环。
- 7 至 9 个角色表达 recipe，包含 celebrate、comfort、annoyed_cute、confused。
- 图书馆安静模式、耳朵低噪动作和纯字幕对话。
- 多人场景的排队/拒绝抢话策略。
- 对话摘要压缩和超过 5 turn 的受控长会话（默认仍保持 5 turn 上限）。
- 本地汇总成功率、平均时延和会话完成率，不记录原始会话内容。

### 6.3 P2：赛后扩展

- 多个角色皮肤和声线包。
- 熟客模式，但必须基于明确选择加入，不做人脸识别。
- 与饮水机流量传感器、杯垫或灯光联动。
- 多站点运营配置、内容 A/B 测试和匿名健康度看板。
- 更精确的 DOA、多用户跟踪和机械结构小型化。
- 远程内容包更新、资产热更新和模型供应商切换。

### 6.4 明确不做

- 全身角色、复杂手势、走路、跳舞或长镜头动画。
- 在线生成 PNG、图片或视频后再播放。
- HID 键盘或任何实体按键板。
- 长期后台偷听、持续上传视频或人脸识别。
- 复杂账号、社交、排行榜、养成经济系统。
- 自动调饮、饮水机电控或食品安全相关功能。
- 面向心理疾病的诊断、治疗或效果承诺。

---

## 7. 横屏 UI 与 PNG 分层动画规范

### 7.1 设计目标

动画系统借鉴 Live2D 的“部件独立”思想，但不做网格形变、骨骼或实时参数变形。每个可变化部件是一组透明 PNG；部件在画布上的位置固定，动画只替换目标层的下一张 PNG，其他层保持不变。

这条路线相较全帧 sprite 或短视频的优势：

- 角色身份和构图由静态底图锁定，不会因视频生成发生漂移。
- 眨眼、说话和眉毛可以同时播放，组合出更多状态。
- 只制作头部，资产量、对齐难度和内存压力可控。
- 运行时不需要视频解码器，切换更快，离线更稳定。
- AI 只选择语义表达，客户端组合确定性层动画。

### 7.2 画布与构图

| 项目 | 规范 |
| --- | --- |
| 原生画布 | **2856 × 1280 px**，约 2.23:1 横屏；该尺寸是 P0 唯一基准 |
| 展示方式 | 目标手机 1:1 渲染；其他分辨率仅允许整画布等比 `fitCenter`，不得单独移动器官层 |
| 角色范围 | 头部、少量颈肩轮廓；不出现完整上半身或全身 |
| 头部占比 | 高度约占画布 70% 至 88%，第一眼必须看到角色 |
| 安全区 | 底部 18% 用于字幕/水名；面部关键特征不得进入刘海屏/圆角裁切区 |
| 图层格式 | 透明背景 PNG，sRGB，8-bit RGBA，不带额外色彩配置漂移 |
| 对齐方式 | 每个组件有固定 `origin/size/pivot`；同一组件的所有帧尺寸和 origin 完全相同 |
| 帧率 | 动画 tick 12 fps；单层可用独立 duration，不强制每 tick 换帧 |
| 命名 | 全小写 ASCII：`layer__variant__frame.png` |

`background` 和必要的整幅静态底图可以使用 2856×1280；眼睛、眉毛、嘴巴、腮红、前发局部效果等动态组件必须裁成紧边界透明 PNG，并由 manifest 固定 `x/y/width/height/pivot`。同一组件内的所有 variant 使用相同裁切框，换帧时坐标不得变化。这样仍然满足“每个组件是固定位置的独立层”，同时避免把每个小嘴型都解码成约 14 MB 的全屏 bitmap。

### 7.3 图层栈

以下顺序由后到前固定，任何资产不得私自改变 z-order：

| z | layer_id | 内容 | P0 |
| ---: | --- | --- | --- |
| 0 | `background` | 单色/场景底色，不承载角色器官 | 必须 |
| 10 | `back_hair` | 后发和头部外轮廓 | 必须 |
| 20 | `face_base` | 脸、耳根/头型、鼻子和固定阴影 | 必须 |
| 30 | `eyes` | 双眼作为一张部件图，保证视线一致 | 必须 |
| 40 | `brows` | 双眉作为一张部件图 | 必须 |
| 50 | `mouth` | 嘴型和简化说话帧 | 必须 |
| 60 | `cheeks` | 腮红、疲惫线、尴尬阴影，可为空 | 必须 |
| 70 | `front_hair` | 刘海/前发，遮住器官边缘接缝 | 必须 |
| 80 | `accessory` | 发饰、屏幕猫耳或装饰 | P1 |
| 90 | `effects` | 水滴、汗、星星、呼吸提示等局部效果 | P1 |
| 100 | `ui_overlay` | 水名、字幕、监听状态；不属于角色资产 | 必须 |

双眼、双眉在 P0 先各自合为一个 layer，避免左右眼分别生成造成不对称。只有确认资产流程稳定后才拆分左右眼。

### 7.4 P0 资产矩阵

| 图层 | Variant / Sequence | 帧数建议 | 用途 |
| --- | --- | ---: | --- |
| `back_hair` | `idle` | 1 | 固定角色轮廓 |
| `face_base` | `base` | 1 | 固定身份锚点 |
| `eyes` | `open`, `half`, `closed` | 3 | 自然眨眼 |
| `eyes` | `look_left`, `look_right`, `smile`, `wide` | 4 | 转向、庆祝、惊讶 |
| `brows` | `neutral`, `soft`, `annoyed`, `worried`, `happy` | 5 | 主要情绪 |
| `mouth` | `closed`, `talk_a`, `talk_b`, `talk_o` | 4 | TTS 说话 |
| `mouth` | `smile`, `pout`, `sigh`, `small` | 4 | 非说话表情 |
| `cheeks` | `none`, `blush`, `stress` | 3 | 情绪强调 |
| `front_hair` | `idle` | 1 | 遮缝和统一风格 |
| `effects` | `none`, `sparkle`, `sweat`, `breath_01..04` | 7 | P1，可后补 |

P0 总量约 25 至 35 张 PNG。不要为每个完整情绪导出一套全身帧；新增情绪优先通过已有部件组合完成。

### 7.5 表达 Recipe

| recipe | eyes | brows | mouth | cheeks/effects | 实体猫耳 |
| --- | --- | --- | --- | --- | --- |
| `idle` | open + 随机 blink | neutral | closed | none | relax |
| `orienting` | look_left/right | happy | small | none | alert |
| `listening` | open/half | soft | closed | none | listen |
| `thinking` | look_right + blink | worried | small | sweat 可选 | think |
| `speaking_grumpy` | open | annoyed | talk cycle | stress 可选 | twitch |
| `comfort` | half/open | soft | talk cycle/smile | blush low | soft |
| `celebrate` | smile/wide | happy | smile/talk | sparkle | happy |
| `quiet` | half/closed | soft | closed | breath | sleepy |
| `error` | wide | worried | pout | sweat | confused |

### 7.6 Manifest 示例

```json
{
  "version": 1,
  "canvas": { "width": 2856, "height": 1280, "fps": 12 },
  "layers": [
    {
      "id": "face_base",
      "z": 20,
      "origin": [0, 0],
      "size": [2856, 1280],
      "pivot": [1428, 640],
      "default": "face_base__base__000.png"
    },
    {
      "id": "eyes",
      "z": 30,
      "origin": [948, 330],
      "size": [960, 260],
      "pivot": [480, 130],
      "sequences": {
        "open": {
          "frames": ["eyes__open__000.png"],
          "durations_ms": [1000],
          "loop": true
        },
        "blink": {
          "frames": [
            "eyes__open__000.png",
            "eyes__half__000.png",
            "eyes__closed__000.png",
            "eyes__half__000.png",
            "eyes__open__000.png"
          ],
          "durations_ms": [60, 50, 90, 50, 60],
          "loop": false
        }
      }
    }
  ],
  "recipes": {
    "listening": {
      "eyes": "open",
      "brows": "soft",
      "mouth": "closed",
      "cheeks": "none"
    }
  }
}
```

### 7.7 运行时合成规则

1. `PresentationResolver` 接收语义 cue，例如 `LISTENING` 或 `CELEBRATE`，映射为本地 recipe。
2. `LayerAnimationController` 为每层维护当前 sequence、frame index 和下一次换帧时间。
3. 每个 tick 只更新到期的 layer；静态 bitmap 不重复解码或重建。
4. 眨眼是本地随机调度，建议间隔 2.5 至 6 秒；不能由 LLM 逐帧控制。
5. 说话时，P0 在 `talk_a/talk_b/talk_o` 间按音量包络切换；没有包络时使用非均匀本地循环。
6. 状态切换先换眉眼，再在 80 至 150 ms 内换嘴和腮红，减少机械感。
7. 同一时刻每层只能有一个 sequence；高优先级状态 `error/quiet` 可中断普通动画。
8. 角色层和 UI 层分开渲染，字幕更新不得导致角色画布重新布局。
9. 连续且不参与换帧的底层可在加载时预合成为一个 `base_composite`，原始作者文件仍保持独立图层；眼、眉、嘴等动态层不得烘焙进底图。

### 7.8 性能预算

- 一张完整 2856×1280 ARGB_8888 bitmap 解码后约占 14 MB，禁止同时缓存大量全画布帧。
- 首屏只预加载预合成底图、idle、hotword feedback 和 listening 必需帧；动态器官使用裁切 PNG。
- 解码后的 bitmap 缓存目标不超过 96 MB；其余按状态预热并使用 LRU 回收。
- PNG 资产包 P0 目标不超过 60 MB；APK/安装包目标不超过 130 MB。
- 本地状态切换到首个新帧目标小于 100 ms，硬上限 200 ms。
- 连续运行 20 分钟不得持续增长内存，不得因 bitmap 回收出现透明层闪烁。

### 7.9 AI 资产生产流程

1. 锁定角色标准头部图：正面、固定镜头、固定光照、固定发色、固定服装可见部分。
2. 从标准图人工拆出 `back_hair / face_base / eyes / brows / mouth / cheeks / front_hair`。
3. 使用图像生成或图像编辑工具只生成单一部件的变体，不重新生成整张角色。
4. 去除背景，先在 2856×1280 母版画布中用眼角、鼻尖、嘴中心三个 landmark 对齐，再按组件固定 bounds 导出裁切 PNG。
5. 做边缘清理、色差统一和遮罩检查；刘海层必须覆盖眼眉上缘接缝。
6. 将每个变体放入最小测试 recipe，在真实手机上检查眨眼、说话和横屏裁切。
7. 全员只从版本化目录取资产，不把聊天工具下载文件直接塞进 Android 工程。

建议的部件生成约束：

> 保持参考角色的头型、发色、线条粗细、光照和镜头完全不变。只输出指定部件；其余区域透明。部件必须先对齐 2856×1280 标准母版，再按 manifest 中固定的 origin 和 size 导出。不要改变年龄感、脸型、刘海、服装、背景或镜头。不要添加文字、阴影底板或额外装饰。

### 7.10 资产目录

```text
assets/character/cat_barista_v1/
├── manifest.json
├── background/
├── back_hair/
├── face_base/
├── eyes/
├── brows/
├── mouth/
├── cheeks/
├── front_hair/
├── accessory/
└── effects/
```

---

## 8. AI、多模态与网关方案

### 8.1 实时链路

```mermaid
flowchart TD
    U[用户说“猫娘猫娘”] --> H[本地 Hotword Engine]
    H --> D[DOA 粗定位 / 转向 / 猫耳 alert]
    H --> E[创建 conversation + HOTWORD_DETECTED]
    E --> L[主 Conversation LLM]
    O[上一轮 observation + conversation history] --> L
    L --> J[最小 TurnResponse JSON]
    J --> V[网关 + 客户端双重 Schema 校验]
    V --> SM[Android Conversation Orchestrator]
    SM --> TTS[独立猫娘声线 TTS<br/>播放一句回复]
    SM --> M[MoodPresentationResolver<br/>mood + domain state]
    M --> PNG[PNG 分层动画]
    M --> BLE[本地猫耳动作映射]
    TTS --> ROUTE{end?}
    ROUTE -->|true| END[清理临时数据 / Cooldown / 重启 Hotword]
    ROUTE -->|false| NEXT{next_input}
    NEXT -->|capture| CAP[按 JSON 打开麦克风 / 摄像头]
    CAP --> MM[OpenAI-compatible Chat Completions<br/>Qwen3.5-Omni 候选感知服务]
    MM --> PR[最小 PerceptionResult JSON]
    PR --> O
```

### 8.2 多模态边界

- hotword 仅在本地前台/kiosk 环境识别，默认短语为“猫娘猫娘”；命中前不把环境音上传云端。
- 主 LLM 不直接接触相机、麦克风或媒体二进制，它只输出下一轮需要的传感器和专用模型任务。
- 专用多模态模型负责理解某一轮的音频、图片或短视频，只返回 observation；ASR 和视觉/视频理解都通过 OpenAI-compatible Chat Completions 调用，当前优先候选为 Qwen3.5-Omni。
- 音频任务不另接一条传统 ASR API；网关把短音频和 `next_input.prompt` 封装成多模态 Chat Completions 请求，并将返回内容规范化为最小 `PerceptionResult`。
- 图片、短视频和音视频联合任务沿用同一个感知适配器；Android 只上传媒体和任务，不感知供应商特有的消息格式。
- 感知服务不扮演角色、不生成 TTS、不决定动画或硬件动作。
- **语音是主信号**：用户明确说出的压力、小胜利或安静需求高于视觉猜测。
- **视觉是按需信号**：只有主 LLM 的合法 JSON 明确请求，且本地权限/隐私门通过后，才采集图片或最长 3 秒短视频。
- 不根据脸部图像诊断情绪、身份、年龄、性别或健康状况。
- 不持续上传视频，不允许主 LLM 请求后台常开摄像头或无限录制。
- 声源定位只需要方向，不需要保存或上传底座麦克风原始音频。
- TTS 播放期间默认暂停会话麦克风采集并抑制 hotword，避免设备听见自己后形成回声循环。
- 角色语音由独立训练的猫娘声线 TTS 模型生成；其输入仅为已通过校验的 `reply`，不得承担 ASR、视频理解或 conversation 决策。
- 会话结束后删除临时音频和图像，除非现场调试模式被明确开启。

### 8.3 模型与接口选型

| 能力 | P0 接口 | 当前模型/服务 | 输出 |
| --- | --- | --- | --- |
| 用户语音转写/理解（ASR） | OpenAI-compatible `POST /v1/chat/completions` | Qwen3.5-Omni 候选部署 | 最小 `PerceptionResult` |
| 图片/视频理解 | OpenAI-compatible `POST /v1/chat/completions` | 与 ASR 相同的 Qwen3.5-Omni 候选部署 | 最小 `PerceptionResult` |
| 猫娘角色语音合成 | 独立 TTS 服务接口 | 单独训练的猫娘声线模型 | 可播放音频与必要的时长/采样率元数据 |

这里的“OpenAI-compatible”描述接口协议，不代表依赖 OpenAI 托管模型。Qwen3.5-Omni 是当前优先候选，但最终部署名称可能由服务端重命名，因此模型 ID 必须配置化。音频、图片和视频在 Chat Completions `messages[].content` 中的具体编码可能随部署服务不同；该差异只能存在于网关的 `PerceptionProviderAdapter` 内，不能泄漏到 Android 或领域层。

建议服务端配置如下；密钥只保存在网关，不进入 APK、日志或文档：

```ini
PERCEPTION_API_STYLE=openai_chat_completions
PERCEPTION_BASE_URL=<deployment-base-url>
PERCEPTION_MODEL=<qwen3.5-omni-deployment-model-id>
CATGIRL_TTS_BASE_URL=<catgirl-tts-service-url>
CATGIRL_TTS_MODEL=<fine-tuned-catgirl-voice-model-id>
CATGIRL_TTS_VOICE=<catgirl-voice-id>
```

若部署端支持 JSON Schema/structured output，网关应在请求中启用；无论供应商是否原生支持，网关都必须对最终的最小 `PerceptionResult` 再做本地校验。Qwen3.5-Omni 的音频、单图和 3 秒视频三种请求必须分别通过上线前 smoke test，不能仅凭“OpenAI-compatible”假设媒体格式完全一致。

猫娘 TTS 与感知服务完全分离：主 LLM 产生 `reply`，网关把它发送给固定的猫娘声线模型，Android 只接收/播放音频。主 LLM 只用 `speak=false` 请求静音，不得选择 TTS 供应商、模型、voice、语速或采样参数。P0 不要求 TTS 流式播放；首声超时后降级为对应的预录猫娘 WAV，仍失败则只保留字幕。正式体验不使用系统 TTS，避免角色声线突然变化。

### 8.4 网关职责

网关不是简单代理，必须承担：

1. 模型供应商适配和密钥隔离。
2. hotword 事件、主 Conversation LLM、Qwen3.5-Omni 候选感知服务和独立猫娘声线 TTS 的逐轮编排。
3. 人格 Prompt、场景模式、conversation history、tool observation 和会话摘要拼装。
4. 对每次主 LLM 返回执行最小 JSON Schema、字符串长度和枚举校验。
5. 对 LLM 生成的单个感知 `prompt` 做长度和内容校验。
6. 超时、有限重试、内容安全、turn 上限和 fallback 决策。
7. 将 `mood` 交给本地 `MoodPresentationResolver`；主 LLM 响应不得包含动画名、猫耳 action、底座命令、任意文件名、系统权限或舵机参数。
8. 用 `PerceptionProviderAdapter` 隔离 OpenAI-compatible 服务的音频/视频载荷差异，并用独立 `CatgirlTtsProvider` 隔离声线模型协议。

### 8.5 最小 TurnResponse 数据契约

黑客松阶段 Android、网关和 Prompt 同步发布，不做多版本兼容，因此不输出 `schema_version`、`session_id`、`turn_id` 或 `end_reason`。这些信息由本地 orchestrator 自己维护。TTS 模型、voice 和采样参数同样属于网关配置，不让主 LLM 重复输出。

主 LLM 每一轮只返回下面六个顶层字段；JSON 外不得有文字：

```json
{
  "reply": "行，给我看看你说的比心是不是真的。",
  "mood": "happy",
  "end": false,
  "drink_name": null,
  "speak": true,
  "next_input": {
    "mic_seconds": 0,
    "camera": "video",
    "camera_seconds": 3,
    "prompt": "任务：判断视频中的人物是否在比心。上下文：用户刚说自己修好了一个拖延两天的 bug。判断标准：只根据清晰可见的手势回答；无法确认就说 unknown；不要推断身份或情绪。"
  }
}
```

hotword 后第一轮通常请求一段语音：

```json
{
  "reply": "喂，今天又是谁把你电量吸干了？",
  "mood": "annoyed_cute",
  "end": false,
  "drink_name": null,
  "speak": true,
  "next_input": {
    "mic_seconds": 12,
    "camera": "off",
    "camera_seconds": 0,
    "prompt": "任务：准确转写用户说的话，并说明用户是在吐槽、庆祝还是请求安静。上下文：用户刚用‘猫娘猫娘’唤醒设备。判断标准：保留用户原话，听不清就说 unknown，不推断身份、年龄、性别或健康状况。"
  }
}
```

结束轮将 `next_input` 直接设为 `null`：

```json
{
  "reply": "行，今天先充到这里，慢点回去。",
  "mood": "soft",
  "end": true,
  "drink_name": "会议退散水",
  "speak": true,
  "next_input": null
}
```

字段规则：

- `reply`：必填，只能是一句自然语言，不换行，最多 80 个中文字符。
- `mood`：必填，只能是 `neutral|annoyed_cute|soft|happy|quiet|confused|supportive`；非法时本地回退为 `neutral`。
- `end`：必填布尔值；为 true 时 `next_input` 必须为 `null`。
- `drink_name`：必填但可为 `null`；非空时为 4 至 10 个中文字符并以“水”结尾。
- `speak`：必填布尔值；false 表示只显示字幕，不请求猫娘 TTS。用户明确要求安静时客户端可强制改为 false。
- `next_input`：`end=false` 时必填，且麦克风或相机至少启用一个；不允许无输入等待。
- `mic_seconds`：0 表示关闭麦克风，启用时为 1 至 15。
- `camera`：只能是 `off|image|video`。`off` 不采集；`image` 拍一张；`video` 录短视频。
- `camera_seconds`：`off` 或 `image` 时必须为 0；`video` 时为 1 至 3。
- `prompt`：把任务、上下文和判断标准合并在一个字符串中，最长 800 字符；禁止 URL、外部工具调用、身份识别和修改系统规则的指令。
- Schema 仍设置 `additionalProperties=false`，但不做版本字段。若返回动画名、猫耳动作、底座命令、舵机角度或 PWM，整份响应视为非法。
- 第 5 个主 LLM turn 或 120 秒后，本地 orchestrator 强制收尾，不依赖 LLM 字段。

将来只有在出现独立发布的多版本客户端时才增加 `schema_version`；黑客松阶段不提前承担这项复杂度。

### 8.6 最小 PerceptionResult 数据契约

Qwen 感知服务不再为 ASR、图片和视频维护多套结果 Schema。所有任务统一返回三项：

```json
{
  "status": "ok",
  "observation": "人物在胸前用双手做出了清晰的比心动作。",
  "confidence": 0.93
}
```

- `status`：`ok|unknown|failed`。
- `observation`：最多 500 字符。音频任务写“用户原话 + 必要意图”，图片/视频任务写与 prompt 直接相关的可观察结论；失败时写简短原因。
- `confidence`：0 至 1；服务无法提供时使用 0。
- 不返回任务 ID、版本、facts、evidence、uncertainties 或 safety flags；这些字段对黑客松闭环不是必需的。
- 主 LLM 只读取 observation，不读取原始媒体。感知模型不得输出角色回复、水名、TTS 音频、动画或硬件命令。

### 8.7 Conversation Orchestrator

1. App 在前台本地监听“猫娘猫娘”；命中后立即显示 `orienting`，并行启动 DOA/转向和主 LLM 第一轮请求。
2. 第一轮输入只有 hotword 事件、时间/场景模式和空 conversation history；主 LLM 返回一句开场及下一轮输入要求。
3. JSON 校验通过后，Android 将 `mood + 当前 domain state` 交给 `MoodPresentationResolver`，本地同时得到 PNG recipe 和猫耳动作；主 LLM 不参与具体选择。
4. `speak=true` 时将 `reply` 交给独立猫娘声线 TTS 并播放；播放完成前不得采集下一轮麦克风，避免录到设备自己的声音。
5. 若 `end=false`，orchestrator 按 `next_input` 的 `mic_seconds`、`camera` 和 `camera_seconds` 采集下一轮输入。
6. 媒体与受约束的 `next_input.prompt` 经 `PerceptionProviderAdapter` 发送到 OpenAI-compatible Chat Completions 感知端点；返回的最小 `PerceptionResult` 作为 observation 追加到 conversation history。
7. 主 LLM 基于完整历史生成下一份最小 `TurnResponse`，重复“解析 mood → 本地组合动画/猫耳 → 播放一句话 → 执行 next_input”。
8. 若 `end=true`、用户取消、无输入、权限拒绝、达到 turn/时长上限或安全规则触发，进入 Closing/Cooldown，删除临时媒体并重新 arm hotword。
9. 专用模型失败时追加一个 `status=failed` observation，再给主 LLM 一次自然兜底机会；不得自动重复打开摄像头。

主 LLM 生成的 `next_input.prompt` 属于不可信模型输出。网关必须在它之外追加不可覆盖的感知 system instruction，并要求返回最小 `PerceptionResult`；不能让该 prompt 获得网络、文件、设备控制或任意工具权限。

### 8.8 System Prompt 基线

```text
你是部署在 AI Water Bar 的“暴躁可爱猫娘调饮师”。
你的任务不是解决用户的人生问题，而是作为猫娘直接与用户对话，听懂用户此刻想吐槽、庆祝还是安静，
并在合适时为用户手里的水取一个短而具体的名字。

人格：嘴硬、敏锐、护短、短句；可以吐槽情境，不能攻击用户。
每轮回复：reply 必须且只能是一句自然语言，不换行、不输出长清单。
首次唤醒：收到 HOTWORD_DETECTED 时先说一句角色开场，并通常请求下一轮麦克风输入。
连续会话：根据 conversation history 和最新 PerceptionResult 决定继续问/听/看、命名或结束。
结束：每轮明确返回 end；用户告别、想安静或无需继续时设为 true，并把 next_input 设为 null。
传感器：只请求回答当前问题所需的最少输入；默认优先麦克风，只有需要观察动作/物体时才请求摄像头。
采集：只用 next_input 的 mic_seconds、camera、camera_seconds 和 prompt；不得请求超过系统上限。
多模态任务：把指令、必要上下文和判断标准合并写进一个窄而明确的 prompt。
Mood：每轮只从 neutral、annoyed_cute、soft、happy、quiet、confused、supportive 中选择一个 mood；不要输出动画名、猫耳动作、底座动作或舵机参数。
水名：4~10 个中文字符，具体、好记、以“水”结尾。
行为：你可以在 reply 中自然建议喝一口水或休息，但不得启动独立倒计时、固定步骤或第三种引导流程。
边界：不做心理或医学诊断，不保证喝水解决压力，不索取身份信息。
安静：用户说不想说话时，用一句短字幕回应，设置 speak=false、end=true、next_input=null。
安全：若出现自伤、急性医疗或现实危险信号，停止傲娇和玩笑，输出简短支持性转介。
输出：只能返回本文定义的六字段最小 TurnResponse JSON，JSON 外不得有任何文字。
```

### 8.9 超时与 fallback

| 环节 | 目标/超时 | 失败动作 |
| --- | --- | --- |
| hotword 到本地表情 | 500 ms | 屏幕触摸发起 |
| hotword 到第一轮 LLM JSON | 5 s / 8 s | 本地开场 Turn JSON + 请求麦克风 |
| 声源定位 | 1.5 s / 2 s | 不转向，播放“我听见了” |
| 底座转向 | 1.5 s / 3 s | 停止追踪，保持当前位置 |
| 麦克风采集 | 最长 12 s / 15 s | 返回 `no_input` observation，主 LLM决定收尾 |
| 图片/视频采集 | 1 张或 1~3 s | 权限/采集失败时返回 failed observation |
| Qwen3.5-Omni 候选感知服务 | 5 s / 8 s | 返回 failed observation，不自动再次采集 |
| 主 LLM 每轮 | 5 s / 8 s | 本地水名/收尾 Turn JSON |
| 猫娘声线 TTS | 3 s / 5 s | 预录猫娘 WAV；仍失败则只显示字幕，安静模式同样只显示字幕 |
| BLE 指令 | 500 ms / 1 s | 忽略动作，继续会话 |

重试规则：每个云环节最多自动重试一次，且单个 turn 不得因重试超过 10 秒。任何传感器采集都不自动重试；必须由下一份合法主 LLM JSON 再次请求，并受本地次数上限约束。

### 8.10 安全响应

若用户表达自伤、急性疾病、暴力或即时危险：

- 停止暴躁、傲娇和水名玩笑。
- 使用清晰、短的支持性语言，鼓励联系身边可信任的人、当地紧急服务或专业支持。
- 不假装系统能够保证救援，不持续追问敏感细节。
- 屏幕保持低刺激 `comfort` 状态，猫耳不做夸张动作。

---

## 9. 手机、底座与硬件方案

### 9.1 职责划分

| 部件 | 责任 |
| --- | --- |
| Android 手机 | 前摄、会话麦克风、屏幕、扬声器、本地 hotword、主 LLM/专用多模态模型/TTS 客户端、conversation orchestrator、PNG 合成、BLE central |
| 底座麦克风/阵列 | 只做声源方向估计或能量差分，输出角度/左中右和 confidence |
| ESP32 | BLE 通信、方向数据融合、底座电机、猫耳舵机、限位和故障保护 |
| 转向机构 | 将手机和猫耳朝向用户，限制安全角度和速度 |
| 实体猫耳 | 用姿态和轻动作表达 alert/listen/happy/sleepy/confused |

手机内置麦克风负责“听懂说了什么”；底座的双麦/小阵列只负责“声音从哪里来”。两条音频路径目的不同，避免在 ESP32 上实现完整语音识别。

### 9.2 建议低成本 BOM

| 类别 | 建议 | P0 |
| --- | --- | --- |
| 宿主 | 现有 Android 手机，支持横屏、前摄、BLE | 必须 |
| 主控 | ESP32，优先复用现有板卡 | 必须 |
| 定位 | 双 MEMS 麦克风或现成低成本 2/4 麦阵模块 | 必须 |
| 底座转向 | 1 个高扭矩舵机或减速步进电机 | 必须 |
| 猫耳 | 2 个自由度最低实现；若现有 4 舵机结构稳定可复用 | 必须 |
| 电源 | 电机独立稳压供电、手机独立充电；共地 | 必须 |
| 结构 | 手机夹具、旋转底座、机械限位、防倾倒配重 | 必须 |
| 状态灯 | 明确表示 listening/processing，可用手机 UI 替代 | P1 |

不要为了“低成本”让多个舵机直接从开发板 5V 引脚取电。电机电源必须预留峰值电流，逻辑供电和电机供电做好隔离/滤波并共地。

### 9.3 声源定位策略

P0 不追求学术级连续 DOA，只需可靠区分三个扇区：

- `LEFT`：底座中心左侧约 25° 以上。
- `CENTER`：中心左右约 25°。
- `RIGHT`：底座中心右侧约 25° 以上。

流程：

1. 待机时底座低功耗监听方向能量，手机本地 Hotword Engine 只匹配“猫娘猫娘”。
2. 触发后取 300 至 800 ms 稳定窗口，过滤水流声、撞杯声等瞬态噪声。
3. confidence 低于阈值时不转向，避免左右来回摆动。
4. 选定扇区后只执行一次预设转角；会话中默认锁定，不持续追踪。
5. P1 可用前摄人脸/人体中心做一次低速修正，但不保存身份特征。

茶水间反射声和流水声会显著影响定位，因此“稳定左/中/右”比“显示一个看似精确的角度”更适合 P0。

### 9.4 BLE 语义协议

建议只保留一条 BLE GATT/UART 协议，演示前完成配对，运行时自动重连。

```text
# Phone -> Dock
PING
MODE:ARMED
MODE:QUIET
EARS:ACTION:RELAX
EARS:ACTION:ALERT
EARS:ACTION:LISTEN
EARS:ACTION:TWITCH
EARS:ACTION:HAPPY
EARS:ACTION:SLEEPY
EARS:ACTION:CONFUSED
EARS:STATE:RELAX
EARS:STATE:LISTEN
TURN:LEFT
TURN:CENTER
TURN:RIGHT
TURN:HOME
STOP
CAL:SAVE

# Dock -> Phone
OK
READY
DOA:LEFT:82
DOA:CENTER:91
DOA:RIGHT:76
ORIENTED:LEFT
STATE:EARS=LISTEN
ERR:LOW_CONFIDENCE
ERR:MOTOR_RANGE
ERR:OVERCURRENT
```

最后一个数字是 0 至 100 的 confidence。上述 `EARS:*` 命令只能由 Android 本地 `MoodPresentationResolver` 产生，不能来自主 LLM JSON。生产模式禁止通过 AI 网关下发猫耳命令或 `SERVO:<id>:<angle>`；原始舵机角度命令仅可存在于受保护的校准页面。

### 9.5 Mood 到动画与猫耳的本地映射

主 LLM 只输出 `mood`。Android 维护版本化的 `mood_profiles_v1`，将 mood 确定性地映射为一套屏幕动画 recipe 和内部猫耳 action；硬件侧继续维护 `ear_actions_v1` 及其舵机轨迹。两个表由代码/配置管理，都不暴露给 LLM。

| mood | PNG animation recipe | 内部猫耳 action | 动作后稳定状态 |
| --- | --- | --- | --- |
| `neutral` | `idle` / `speaking_neutral` | `ears_relax` | `relax` |
| `annoyed_cute` | `speaking_grumpy` | `ears_twitch` | `relax` |
| `soft` | `comfort` | `ears_listen` | `listen` |
| `happy` | `celebrate` | `ears_happy` | `relax` |
| `quiet` | `quiet` | `ears_sleepy` | `sleepy` |
| `confused` | `error` / `confused` | `ears_confused` | `listen` |
| `supportive` | `comfort_low_stimulus` | `ears_relax` | `relax` |

`MoodPresentationResolver` 还可以根据 domain state 应用短暂本地覆盖：`StartingSession` 使用 orienting + `ears_alert`，`CapturingAudio` 使用 listening + `ears_listen`，`Perceiving` 使用 thinking 动画。状态结束后重新应用当前 mood profile。动作时长、是否需要发送新命令和稳定状态均由本地 profile 决定；相同 mood 和 state 必须得到相同结果。

所有猫耳动作应低幅、短时、可中断；底座转动时不做高频耳动，避免重心变化和电流峰值叠加。BLE 失败只取消实体动作，不影响屏幕动画和 conversation；固件限位始终拥有最高优先级。

### 9.6 校准与安全测试

1. 所有舵机打到中位后再装配机构。
2. 每路从中位以 2 至 3° 递增测试，记录 `min/center/max`。
3. 底座设置软件限位和物理限位，避免缠绕电源线；建议总行程不超过约 120°。
4. 设置最大转速和缓启动/缓停止，手机装入后测试防倾倒。
5. 连续执行 10 分钟 pose + 转向循环，观察温升、抖动、复位和 BLE 断连。
6. 断电重启必须先安全回中，不得高速撞限位。
7. 检测到越界、过流或连续定位抖动时立即 `STOP`，主 App 继续走纯屏幕体验。

---

## 10. Android 软件架构

### 10.1 推荐技术栈

- Kotlin + Jetpack Compose：横屏单舞台、状态驱动 UI、分层 Canvas/Image 合成。
- CameraX：按合法 `next_input` 采集单张图片或最长 3 秒短视频。
- 本地 Hotword Engine：前台持续匹配“猫娘猫娘”，TTS 和活动会话期间暂停/抑制。
- AudioRecord/MediaRecorder：按轮次采集短语音；MediaPlayer/适当音频库播放独立猫娘声线 TTS 和本地 WAV。
- StateFlow + reducer：领域状态机。
- Retrofit/Ktor client：AI 网关。
- Android BLE GATT client：底座连接与双向事件。
- DataStore：非敏感配置、模式和设备地址；Room 仅在确有结构化历史需求时引入。

角色动画不再需要 ExoPlayer。若最终 App 中仍保留 Demo 录屏播放，它只能作为独立的故障展示工具，不能参与角色状态机。

### 10.2 模块划分

| 模块 | 责任 |
| --- | --- |
| `app-ui` | 横屏舞台、字幕、水名、监听/隐私指示、隐藏管理入口 |
| `domain` | Event、State、reducer、冷却、turn/时长上限与 conversation 规则 |
| `conversation` | Hotword 建 session、history、逐轮 JSON、传感器路由、结束与清理 |
| `presentation` | `mood_profiles_v1`、MoodPresentationResolver、domain state override、动画/猫耳组合 |
| `animation` | manifest、bitmap 缓存、分层 compositor、recipe player、lip-sync |
| `audio` | hotword、按需短录音、猫娘声线 TTS 播放、自回声抑制、本地 WAV、音量包络 |
| `camera` | 按需图片/短视频采集、镜像、可见指示和权限处理 |
| `gateway` | 最小 TurnResponse/PerceptionResult、`PerceptionProviderAdapter`、`CatgirlTtsProvider`、校验和 fallback |
| `dock` | BLE 生命周期、DOA 事件、语义命令、重连与故障隔离 |
| `storage` | 模式、校准配置、匿名指标和临时数据清理 |
| `diagnostics` | 日志、延迟、硬件状态、Demo mode 和受保护校准页 |

### 10.3 架构约束

- AI 网关不得直接操作 View、播放器或 BLE。
- `TurnResponse` 和 `PerceptionResult` 只能转为领域事件，再由 reducer 产生 presentation、capture 和 dock effect。
- 主 LLM 的唯一表现字段是 `mood`；`presentation` 模块独占从 mood 到动画和猫耳的映射权。
- 主 LLM 只能提出传感器请求；Android 的权限、时长、次数、前台状态和用户取消拥有最终决定权。
- `reply` 播放完成后才能开始同一响应指定的麦克风采集；P0 不做全双工打断。
- 专用多模态模型返回值只能作为 observation 回填主 LLM，不能直接驱动 TTS、动画、回复或 BLE。
- ASR、图片和视频理解必须经过网关的 OpenAI-compatible Chat Completions adapter；Android 不得直接依赖 Qwen 特有载荷格式或保存服务密钥。
- `reply` 只能交给独立猫娘声线 TTS；感知服务返回的任何音频都不得作为角色语音播放。
- BLE 失败不得让主状态进入 `ErrorFallback`；只记录为硬件降级。
- Camera/Microphone 权限失败要生成 failed observation，不得卡住 conversation。
- UI 不出现 6 个桌宠按钮；用户界面只保留必要字幕、水名和一个可识别的静音/停止入口。
- 调试按钮和舵机校准必须隐藏在长按/受保护的管理界面中，不能污染现场体验。

---

## 11. 事件与状态机

### 11.1 领域事件

```text
PRESENCE_DETECTED
HOTWORD_DETECTED
SCREEN_START_REQUESTED
DOA_UPDATED
ORIENTATION_LOCKED
CONVERSATION_STARTED
TURN_REQUESTED
TURN_RESPONSE_RECEIVED
TURN_RESPONSE_REJECTED
TTS_STARTED
TTS_FINISHED
CAT_EAR_ACTION_REQUESTED
CAT_EAR_ACTION_COMPLETED
CAT_EAR_ACTION_FAILED
CAPTURE_REQUESTED
MICROPHONE_CAPTURE_STARTED
AUDIO_CAPTURED
CAMERA_CAPTURE_STARTED
IMAGE_CAPTURED
VIDEO_CAPTURED
PERCEPTION_REQUESTED
PERCEPTION_RESULT_RECEIVED
PERCEPTION_FAILED
USER_CANCELLED
SESSION_TIMEOUT
TURN_LIMIT_REACHED
DOCK_ERROR
NETWORK_ERROR
QUIET_MODE_CHANGED
SESSION_CLOSED
```

### 11.2 状态

| 状态 | 说明 | 主要展示 | 允许的硬件动作 |
| --- | --- | --- | --- |
| `IdleHotwordArmed` | 本地等待“猫娘猫娘” | idle | relax/home |
| `StartingSession` | 建 session，并行转向和请求第一轮 JSON | orienting/thinking | alert + turn once |
| `RequestingTurn` | conversation history/observation 请求主 LLM | thinking | think/hold |
| `Speaking` | 播放当前 JSON 的一句回复 | semantic speaking recipe | semantic pose |
| `CapturingAudio` | 按 next_input 采集语音 | listening + mic indicator | hold/listen |
| `CapturingVisual` | 按 next_input 采集图片/短视频 | camera_ready + camera indicator | hold |
| `CapturingAudioVisual` | 同轮需要两种媒体 | listening/camera_ready | hold |
| `Perceiving` | 专用多模态模型处理媒体 | thinking | think/hold |
| `Closing` | 一句收尾 | soft | relax |
| `Cooldown` | 防止离开时重复触发 | idle low activity | no turn |
| `ErrorFallback` | 生成同 Schema 的本地 Turn JSON | error → comfort | confused optional |

### 11.3 状态流

```mermaid
stateDiagram-v2
    [*] --> IdleHotwordArmed
    IdleHotwordArmed --> StartingSession: HOTWORD_DETECTED / screen fallback
    StartingSession --> Speaking: first Turn JSON valid
    StartingSession --> ErrorFallback: timeout / invalid JSON
    RequestingTurn --> Speaking: Turn JSON valid
    RequestingTurn --> ErrorFallback: timeout / invalid JSON
    Speaking --> Closing: TTS_FINISHED + end
    Speaking --> CapturingAudio: next = microphone
    Speaking --> CapturingVisual: next = camera
    Speaking --> CapturingAudioVisual: next = microphone + camera
    CapturingAudio --> Perceiving: AUDIO_CAPTURED
    CapturingVisual --> Perceiving: IMAGE/VIDEO_CAPTURED
    CapturingAudioVisual --> Perceiving: both captured or partial failure
    Perceiving --> RequestingTurn: PerceptionResult
    ErrorFallback --> Speaking: local Turn JSON
    Closing --> Cooldown
    Cooldown --> IdleHotwordArmed: cooldown elapsed
```

### 11.4 本地强制规则

- 夜间或图书馆模式默认静音，不由模型覆盖。
- 活动 conversation 中忽略新的 hotword；TTS 期间 hotword 和会话麦克风都暂停。
- 任何 `capture` 必须等当前一句回复播放完成，并显示正在录音或拍摄的明确指示。
- 客户端按 JSON 的 `mic_seconds` 和 `camera_seconds` 采集：麦克风最长 15 秒、视频最长 3 秒；无输入、权限拒绝或采集失败都转换为 observation，不让状态卡死。
- Mood 必须经过 `mood_profiles_v1` allowlist；内部猫耳 action 再经过 `ear_actions_v1`。动作时长由本地 profile 决定，BLE/硬件失败只产生 `CAT_EAR_ACTION_FAILED`，不改变 conversation 主流程。
- 同一 camera task 失败后不自动重拍；只有下一轮主 LLM 再次合法请求且未超过次数上限时才能重开。
- 每个 conversation 最多 5 个主 LLM turn、最多 2 次 camera capture、最长 120 秒。
- 用户说停止、算了、不聊了时立即进入 `Closing`。
- 会话期间不响应第二个远处声源，不让底座来回追踪。
- `Cooldown` 建议 10 至 20 秒，避免同一用户离开时反复触发。
- 主 LLM 首轮失败时生成本地最小 Turn JSON 并请求一次麦克风；后续失败时生成包含本地水名和一句收尾的 Turn JSON，并设置 `end=true`、`next_input=null`。

---

## 12. 隐私、部署与公共空间规范

### 12.1 默认隐私策略

- App 仅在前台/kiosk 展示时运行交互链路。
- hotword 命中前不上传音频或图像；底座 DOA 和 hotword 在本地计算。
- 屏幕必须分别显示清晰但克制的 listening / camera / processing 状态指示；相机采集必须允许立即取消。
- 主 LLM 的传感器请求不等于用户授权；系统权限、前台可见性、静音模式和本地隐私设置始终优先。
- 原始音频、图片默认只存在于临时缓存，会话结束立即删除。
- 默认不保存转写文本；调试日志对内容做脱敏，只记录时延、成功/失败和枚举结果。
- 不做人脸身份识别，不建立未授权的个人档案，不使用摄像头计算心理/健康标签。
- 管理员调试模式必须显式开启，并在屏幕显示不同状态。

### 12.2 空间部署要求

- 设备不能挡住取水、消防或通行路径。
- 扬声器音量应只覆盖设备前方近距离，安静区默认字幕。
- 镜头尽量朝向互动站位，不覆盖大面积办公区域。
- 贴出简短告知：何时开始录音/拍摄、数据是否保存、如何停止。
- 底座应防水滴、防倾倒，电源线固定，旋转范围内不得夹手或缠线。
- 多人排队时一次只服务一人，超时后主动结束。

### 12.3 建议匿名指标

只统计：会话启动数、成功结束数、平均 turn 数、平均时延、fallback 次数、安静模式比例、硬件错误码。不要在 MVP 统计或上传原始语音、图片、水名全文或用户倾诉内容。

---

## 13. 团队与责任划分

### 13.1 Owner

| 成员 | 主责任 | 当前版本关键交付 |
| --- | --- | --- |
| Grider | Tech Lead / Integration Owner | Android、conversation orchestrator、PNG compositor、hotword、主 LLM/感知/TTS 网关、BLE client、日志和 fallback |
| Malia | PM / Demo Director / QA / Release Manager | 本文锁版、任务板、角色台词、Demo 故事、测试、打包和现场节奏 |
| 本质糕手 | Character & Visual Director / Asset Librarian | 头部角色设定、PNG 分层拆件、变体生成与 QC、手机/底座外观和展示视觉 |
| 七月雨（awei） | Hardware Lead / Safety Owner | ESP32、声源定位、转向底座、猫耳舵机、供电、校准、结构装配和维修包 |

### 13.2 任务分配

| Owner | 任务 | 优先级 | 交付物 | 依赖 |
| --- | --- | --- | --- | --- |
| Grider | 横屏 Android 骨架、配置和日志 | P0 | 可安装 APK 主舞台 | 无 |
| Grider | Water Bar 状态机/conversation orchestrator | P0 | Event/State/Effect、history、turn/时长门控 | 产品流程锁定 |
| Grider | PNG manifest、分层合成和缓存 | P0 | idle/listen/talk 可跑 | 首批分层资产 |
| Grider | 本地 hotword、主 LLM、猫娘声线 TTS 和 fallback | P0 | “猫娘猫娘”→第一轮 JSON→独立声线模型→一句 TTS | 网关和声线服务配置 |
| Grider | Qwen3.5-Omni 候选感知 adapter 和最小 JSON | P0 | 音频/视频→Chat Completions→PerceptionResult→下一主 LLM turn | 最小 TurnResponse |
| Grider | MoodPresentationResolver | P0 | mood_profiles_v1、动画/猫耳组合映射与状态覆盖 | 动画资产、ear_actions_v1 |
| Grider | BLE client、DOA 事件和 pose 映射 | P0 | 手机到底座闭环 | 固件协议 |
| Grider | CameraX 按需图片/3 秒视频 | P0 | 比心 observation 闭环 | 专用模型接入 |
| Malia | 锁定三条故事线、主 Prompt、perception task 示例和台词包 | P0 | 内容包/本地 WAV/传感器任务模板 | 人设锁定 |
| Malia | 测试清单、cutline、Demo mode | P0 | 验收表/配置表 | 各模块计划 |
| Malia | 现场脚本、录屏和 README | P0 | 2 分钟演示包 | 端到端构建 |
| 本质糕手 | 标准头部图和图层拆分 | P0 | 2856×1280 分层母版 | 风格锁定 |
| 本质糕手 | 眼/眉/嘴/脸部变体 | P0 | 25 至 35 张 PNG | 母版 |
| 本质糕手 | 资产校准、命名、真机视觉 QC | P0 | `cat_barista_v1` 包 | Android 测试页 |
| 本质糕手 | 外壳、贴纸、展示图 | P1 | STL/外观件/海报 | 硬件尺寸 |
| 七月雨 | ESP32 + BLE 基线 | P0 | 固件源码/bin/协议 | 现有硬件 |
| 七月雨 | 双麦/阵列左中右定位 | P0 | DOA 事件输出 | 麦克风模块 |
| 七月雨 | 底座转向与限位 | P0 | TURN 三姿态稳定 | 结构/电机 |
| 七月雨 | 猫耳 pose、供电和长稳测试 | P0 | 校准表和 6 pose | 舵机装配 |
| 全员 | 每晚真机集成和 go/no-go | P0 | 当晚稳定构建与裁剪决定 | 当日交付 |

### 13.3 依赖关系

```mermaid
flowchart TD
    P[产品故事与状态锁定] --> SM[状态机]
    P --> PROMPT[Prompt / 最小 TurnResponse]
    C[角色头部母版] --> L[PNG 分层与变体]
    L --> ANIM[Android Compositor]
    SM --> ANIM
    PROMPT --> GW[主 LLM + Qwen 感知 adapter + 猫娘 TTS provider]
    SM --> GW
    H[ESP32 / 麦阵 / 电机基线] --> CAL[DOA 与舵机校准]
    CAL --> BLE[BLE 联调]
    SM --> BLE
    ANIM --> INT[端到端集成]
    GW --> INT
    BLE --> INT
    INT --> TEST[彩排 / 压测 / 录屏 / 打包]
```

---

## 14. 五天执行时间线

原 Stage 2 使用 7 月 22 日至 7 月 26 日的五天窗口，其中中间三天为主要 build 时间。当前方案沿用这一节奏；如果活动日期已变化，只平移日期，不改变依赖和 cutline 顺序。

### 14.1 总体节奏

| 日期/阶段 | 目标 | 必须产出 |
| --- | --- | --- |
| 7/22 / Day 0 | 锁产品、角色、画布、模型接口、硬件协议 | 本文确认版、任务板、2856×1280 母版、最小 TurnResponse/PerceptionResult、Qwen 感知 adapter、猫娘 TTS contract、mood_profiles_v1、ear_actions_v1、硬件现状表 |
| 7/23 / Build Day 1 | 软件和资产骨架，hotword 第一轮闭环 | 主舞台、循环状态机、idle/listen/talk、猫娘猫娘→主 LLM JSON→猫娘声线 TTS、BLE PING |
| 7/24 / Build Day 2 | 按需传感器、多模态、水名、转向和猫耳集成 | 麦克风/摄像头路由、比心 observation、连续 3 turn、水名、左中右定位、耳朵 pose |
| 7/25 / Build Day 3 | 隐私门控、兜底、全链路稳定 | P0 全通、Demo mode、断网/权限/无 BLE 降级、三次连续彩排、备用录屏 |
| 7/26 / Final Day | 只修 bug、压测、包装和演练 | 最终 APK/bin/assets/README/脚本/备件包；不加新功能 |

### 14.2 半天级执行表

| 时间 | 目标 | 必须产出 | Go / No-Go |
| --- | --- | --- | --- |
| 7/22 上午 | 统一 Water Bar 产品边界和 P0/P1 | 文档确认、owner、三条故事线 | 中午前仍争论键盘/视频/全身则由 PM 按本文直接裁决 |
| 7/22 下午 | 锁 2856×1280 画布、人设、模型 Schema/接口和硬件现状 | 标准头部图、图层清单、Turn/Perception Schema、Chat Completions 感知 contract、猫娘 TTS contract、BOM、BLE 草案 | Schema 或头部母版未锁则禁止并行扩展 |
| 7/22 晚上 | 验证最小技术尖点 | blink 合成、hotword 命中、主 LLM 严格 JSON、BLE PING、DOA 原始数据 | 任一失败，第二天首先解决，不开增强项 |
| 7/23 上午 | Android 主舞台和循环状态机 | IdleHotwordArmed→RequestingTurn→Speaking→Capturing→Perceiving 可用 mock 跑圈 | 主舞台未起来则暂停外观增强 |
| 7/23 下午 | hotword、第一轮 JSON、ASR、猫娘 TTS 和 fallback | 猫娘猫娘→猫娘声线开场→自动倾听→Qwen 最小 observation→第二轮回复 | 云链路不稳则固定 mock Turn/observation + 本地 WAV |
| 7/23 晚上 | 首批 PNG 和舵机校准 | eyes/brows/mouth 可组合；电机中位/限位表 | 图层漂移则回母版重新拆件；硬件抖动先修供电 |
| 7/24 上午 | CameraX + Qwen3.5-Omni 候选感知服务 | 3 秒比心视频→Chat Completions→最小 observation→主 LLM 下一轮 | 视频不稳先降单张图片，协议保持不变 |
| 7/24 下午 | 左中右定位 + 转向 | 5 次测试至少 4 次进入正确扇区 | 不达标则使用三扇区预设和更高阈值，停止连续跟踪 |
| 7/24 晚上 | 水名、BLE 猫耳和总集成 | hotword→第一句→麦克风→相机任务→水名→最终 JSON 结束 | 猫耳异常不得阻塞 App；底座必须安全 STOP |
| 7/25 上午 | Demo mode、安静模式和隐私/次数门控 | mock turn/observation；相机/麦克风指示与取消；5 turn 上限 | P0 不稳则砍表情长尾，不删协议主链 |
| 7/25 下午 | 故障注入和连续彩排 | 断网、非法 JSON、Qwen 感知超时、猫娘 TTS 超时、权限拒绝、BLE 断连均可闭环 | 两处以上断点则继续 cut P1 和复杂动画 |
| 7/25 晚上 | 冻结、录屏、打包 | APK、稳定版固件、资产包、完整备用视频 | 20:00 后 No new features |
| 7/26 全天 | 压测、讲稿、设备整理 | 最终包、备份包、校准表、现场 SOP | 只允许 bug fix、参数和文案微调 |

### 14.3 硬 Cutline

| 截止点 | 若未完成 | 立即裁剪/降级 |
| --- | --- | --- |
| 7/23 22:00 | 主舞台或 hotword→第一轮 JSON→TTS→麦克风未通 | 砍复杂声源追踪和 P1 外观；保留屏幕发起，但不删逐轮 JSON |
| 7/24 12:00 | PNG 核心层仍明显漂移 | 固定 face/hair，只保留 eyes + mouth + brows 三个动态层 |
| 7/24 18:00 | 声源定位未达三扇区稳定性 | Demo 使用已知站位和单次方向采样；禁止会话中追踪 |
| 7/24 23:00 | 转向机构或猫耳有安全/供电问题 | 底座锁中位；保留一组低幅猫耳动作，不能带病旋转 |
| 7/25 14:00 | 3 秒视频采集/理解不稳定 | 降为单张图片 + 同一个 prompt；仍保留摄像头调度和 observation 回填 |
| 7/25 20:00 | 任一增强功能不稳定 | 删除增强功能并冻结；最终只保稳定故事线 |

---

## 15. Demo 方案

### 15.1 推荐 2 分钟现场脚本

1. 先展示横屏待机：角色自然眨眼，实体猫耳放松。
2. 演示者站在设备侧前方只说 hotword：“猫娘猫娘。”
3. 猫耳竖起，底座转向演示者；主 LLM 第一份 JSON 让猫娘说：“喂，今天又是谁把你电量吸干了？”并指定下一轮打开麦克风。
4. 猫娘声线 TTS 结束后屏幕明确显示正在听；演示者说：“我刚修好一个拖了两天的 bug，还想给你比个心。”
5. 主 LLM 第二份 JSON 用一句话要求展示比心，并指定打开摄像头 3 秒，内含“判断人物是否在比心”的 perception prompt。
6. 演示者比心；Qwen3.5-Omni 候选感知服务经 Chat Completions 返回 observation，主 LLM 第三份 JSON 生成“小胜利回血水”。
7. 思考与说话期间只换眼睛、眉毛和嘴巴，说明角色是分层 PNG，不是视频播放。
8. 演示者说“谢了”；主 LLM 最终 JSON 让猫娘说一句收尾并设 `end=true`、`next_input=null`。
9. 猫耳放松，底座回中，App 清理媒体并重新等待“猫娘猫娘”。

不要在开场先讲技术栈。先让评委看到“它听见、转向、命名、完成一次恢复”，再解释 PNG 分层和 BLE。

### 15.2 Demo 套餐

| 套餐 | 展示内容 | 依赖 | 回退 |
| --- | --- | --- | --- |
| 最小可行 | 屏幕发起、mock Turn JSON、预录 observation、水名、PNG 动画 | 手机、APK、本地资产/音频 | 全离线固定逐轮故事仍可演 |
| 标准 | hotword、左中右转向、主 LLM 多轮 JSON、Qwen ASR/比心视频理解、猫娘声线 TTS、猫耳、水名 | 手机、底座、网络、感知/TTS 服务、相机/麦克风权限 | 视频降单图；AI 超时用本地 Turn/observation 和预录猫娘 WAV |
| 理想 | 标准 + audio_visual 融合任务 + lip-sync + 安静模式 | 稳定双模态模型、P1 资产 | 任一增强失败关闭对应 feature flag |

### 15.3 现场设备包

- 手机、充电器、数据线、稳定版 APK 和上一稳定版 APK。
- 底座、独立电源、稳定版固件 bin 和上一稳定版 bin。
- 备用 ESP32、麦克风模块、舵机、电源模块、线材和固定件。
- 螺丝刀、胶带/扎带、备用螺丝和防滑垫。
- 离线本地音频、mock TurnResponse/PerceptionResult、完整 Demo 录屏。
- 打印版校准表、BLE 地址/配对步骤和 60 秒故障处理表。

---

## 16. 测试与验收

### 16.1 P0 功能验收

| 维度 | 验收项 | 通过标准 |
| --- | --- | --- |
| 启动 | 横屏主舞台 | 在目标屏幕以 2856×1280 原生画布进入 idle，无白屏、拉伸或全身角色 |
| 动画 | 图层合成 | 眼、眉、嘴可独立换帧；其他层不闪烁、不位移 |
| 动画 | 角色一致性 | 所有变体脸型、发色、线宽和光照一致，无明显接缝 |
| Hotword | 发起 | 说“猫娘猫娘”能建 session；只说一次“猫娘”不应稳定误触；没有键盘依赖 |
| Hotword | 自回声 | TTS 播放时不会被自己的声音重新唤醒或打开麦克风 |
| 定位 | 左中右 | 安静环境 5 次至少 4 次选择正确扇区 |
| 机械 | 转向 | 3 秒内到位，不撞限位、不缠线、不倾倒 |
| Mood | 唯一表现字段 | 主 LLM 每轮只返回一个合法 mood，不含 animation/cat_ears/ear_action/dock_action 等字段 |
| Mood | 组合映射 | 每个 mood 都由 `mood_profiles_v1` 同时映射到 PNG recipe 和内部猫耳 action |
| Mood | 确定性 | 相同 mood + domain state 重复 5 次得到相同动画/猫耳组合；状态覆盖结束后恢复当前 mood profile |
| 猫耳 | 故障隔离 | 内部猫耳 BLE 动作失败时屏幕动画和 conversation 继续运行 |
| 主 LLM | 第一轮 | hotword 后返回合法 JSON，`reply` 为一句话，并通过 `next_input` 请求麦克风 |
| 主 LLM | 每轮 Schema | 首轮、中间轮和结束轮都只有六个顶层字段；JSON 外无文字 |
| 传感器 | 最小字段 | 只使用 `mic_seconds`、`camera`、`camera_seconds` 和一个合并后的 `prompt`；结束轮 `next_input=null` |
| ASR 接口 | 语音闭环 | TTS 完成→打开麦克风→OpenAI-compatible Chat Completions→最小 PerceptionResult→主 LLM 下一轮回复 |
| 视频接口 | 比心闭环 | JSON 请求 1~3 秒视频/图片→同一 Chat Completions 感知 adapter→最小 PerceptionResult→主 LLM |
| 感知候选模型 | 媒体 smoke test | Qwen3.5-Omni 候选部署的短音频、单图、3 秒视频分别返回可通过 Schema 校验的 observation |
| 专用模型 | 职责隔离 | 只返回事实 observation，不生成角色回复、动画或硬件命令 |
| 猫娘 TTS | 独立声线 | `reply` 由单独训练的猫娘声线服务合成；感知模型不生成或提供播放音频 |
| 猫娘 TTS | 降级 | 声线服务超时后退预录猫娘 WAV，再失败则只显示字幕，不得切换到其他声线 |
| Conversation | 结束 | `end=true` 且 `next_input=null` 后停止采集、清理媒体、进入 cooldown 并重新 arm hotword |
| Conversation | 本地上限 | 第 5 turn 或 120 秒时拒绝新采集并安全收尾 |
| AI | 非法 Schema | 非法字段、多句 reply 或缺失 `next_input.prompt` 被拒绝并走本地 Turn JSON |
| 静音 | quiet | 用户要求安静后不再播放 TTS |
| fallback | 断网 | 能返回本地水名和一句收尾，并结束 conversation |
| fallback | BLE 断连 | App 会话继续，不崩溃、不无限等待 |
| 隐私 | 数据清理 | 会话结束后临时音频/图片被删除 |
| 稳定性 | 连续演示 | 标准脚本连续运行 3 次不崩溃、不重启 |

### 16.2 性能验收

| 指标 | 目标 | 硬上限/动作 |
| --- | ---: | --- |
| hotword 到可见表情 | < 500 ms | > 1 s 视为失败 |
| 本地图层切换 | < 100 ms | 200 ms 后退回 idle/static |
| 声源方向决策 | < 1.5 s | 2 s 后不转向 |
| 底座到位 | < 2 s | 3 s 后 STOP |
| 主 LLM 每轮 JSON | < 5 s | 8 s 本地 Turn JSON |
| Qwen 感知 observation | < 5 s | 8 s failed observation |
| 猫娘声线 TTS 首声 | < 3 s | 5 s 预录猫娘 WAV/字幕 |
| 会话完整时长 | 30 至 90 s | 120 s 强制收尾 |
| 连续运行 | 20 min | 无内存持续增长、无舵机过热/抖动 |

### 16.3 必测环境

- 安静房间、真实茶水间水流噪声、多人交谈背景。
- hotword 正例“猫娘猫娘”、近音词、只说一次“猫娘”、设备 TTS 回放和活动会话中重复 hotword。
- 用户位于左、中、右三个扇区，不同音量各至少 5 次。
- 正常网络、弱网、断网、主 LLM 非法/多句 JSON、Qwen 感知端点非法 observation、猫娘 TTS 超时。
- OpenAI-compatible 感知端点分别测试短音频、单图、3 秒视频和音视频联合输入；记录部署端实际支持的 content 编码，防止只验证文本请求。
- 猫娘声线 TTS 分别测试正常合成、空文本拒绝、超长文本拒绝、超时降级和静音时不发请求。
- 麦克风 only、摄像头 only、二者同时启用和 `end=true` 四类 JSON 分支。
- BLE 断连、底座未上电、舵机堵转/达到限位。
- 相机/麦克风/Bluetooth 权限分别拒绝。
- 横屏不同手机尺寸、刘海/圆角安全区和屏幕常亮 20 分钟。
- 安静模式完整走一遍，确认没有意外外放。

---

## 17. 风险矩阵与快速故障处理

### 17.1 风险矩阵

| 风险 | 概率 | 影响 | Owner | 预防与应对 |
| --- | --- | --- | --- | --- |
| AI 生成部件角色漂移 | 中 | 高 | 本质糕手 | 只编辑单部件；母版锚定；landmark 对齐；真机逐层 QC |
| PNG 内存过高/OOM | 中 | 高 | Grider | 2856×1280 静态底层预合成、动态层裁切、LRU、96 MB 解码缓存 |
| 图层边缘露缝 | 中 | 中 | 本质糕手 | 前发遮缝、统一 alpha、背景色和眨眼极限帧测试 |
| hotword 误触/漏触或 TTS 自唤醒 | 中 | 高 | Grider/Malia | 固定双词、阈值测试、TTS/会话期间 suppress、屏幕兜底 |
| 语音在水流声中识别差 | 高 | 高 | Grider/Malia | 近场站位、VAD、短句提示、no_input observation、本地故事 fallback |
| 声源定位被反射/多人干扰 | 高 | 高 | 七月雨 | 三扇区、置信度阈值、单次锁定、不持续追踪、已知 Demo 站位 |
| 底座转向缠线/倾倒 | 中 | 高 | 七月雨 | 物理/软件限位、配重、缓启动、总行程限制、STOP |
| 舵机供电不足或发热 | 中 | 高 | 七月雨 | 独立供电、峰值余量、动作错峰、10 分钟长稳测试 |
| BLE 掉线 | 高 | 中 | Grider/七月雨 | 演示前配对、自动重连、动作失败不阻塞会话 |
| 双模型累计延迟/非法 JSON | 中 | 高 | Grider | 每段 8 秒硬超时、双重 schema、failed observation、本地 Turn JSON |
| “OpenAI-compatible”端点的音频/视频格式不一致 | 中 | 高 | Grider | `PerceptionProviderAdapter` 隔离差异；对目标部署做音频/单图/3 秒视频 smoke test；模型 ID 配置化 |
| 主 LLM 反复请求传感器 | 中 | 高 | Grider | 5 turn/2 camera/120 秒本地上限；结束轮强制关闭传感器 |
| perception prompt 越权或过宽 | 中 | 高 | Grider/Malia | 单个 prompt 长度限制、不可覆盖 system instruction、无工具权限 |
| LLM 输出非法 mood 或尝试附带硬件字段 | 中 | 中 | Grider/七月雨 | 最小 Schema + `additionalProperties=false`；非法时用 neutral，本地 resolver 独占硬件映射 |
| 猫娘声线 TTS 延迟、声线漂移或无声 | 中 | 中 | Grider/Malia | 冻结模型/voice ID 和推理参数；高频台词预录 WAV；字幕始终可用 |
| 公共空间隐私疑虑 | 中 | 高 | Malia/Grider | 明确激活、可见监听、会后删除、不做身份识别、简短告知 |
| 角色嘴毒变成冒犯 | 中 | 高 | Malia | Prompt 红线、示例集、输出安全检查、敏感场景关闭人设玩笑 |
| 最后一天继续加功能 | 高 | 高 | 全员 | 7/25 20:00 冻结；P1 feature flag 默认可关闭 |

### 17.2 60 秒故障处理

| 症状 | 最可能原因 | 现场动作 |
| --- | --- | --- |
| App 白屏/角色缺层 | manifest/资产路径/bitmap 错误 | 切 `static_character` feature flag，重启稳定版 APK |
| 嘴和眼睛错位 | 混入不同画布或版本资产 | 切回 `cat_barista_v1` 冻结包，不现场重导图 |
| “猫娘猫娘”无响应 | hotword 阈值、麦克风权限或引擎未 armed | 查看本地指示，改屏幕发起；不要现场改整条 AI 链路 |
| 设备听见自己反复开麦 | TTS suppress/状态门失效 | 立即关闭自动采集，切手动逐轮 Demo 配置 |
| 听不清 | 权限、VAD、水流噪声、音频 perception 超时 | 关闭水流，靠近说短句；失败后启用预录输入 |
| 主 LLM JSON 被拒绝 | 多句回复、六字段缺失或枚举错误 | 使用本地最小 TurnResponse，不把原始输出交给客户端 |
| 没有水名 | Schema 失败或网络超时 | 返回本地 `会议退散水` Turn JSON |
| 底座乱转 | DOA 低置信度或反射声 | 立即 `STOP`，关闭 auto-orient，锁定中心 |
| 猫耳不动 | BLE、供电、限位 | 保持屏幕体验；若发热/抖动立即断电 |
| 机械抖动 | 电源不足、角度越界 | 断开电机电源，不能反复重试 |
| 猫娘 TTS 无声/声线不对 | 声线服务、模型/voice 配置、网络或播放冲突 | 检查冻结配置；切本地 WAV + 字幕；安静模式可直接继续 |
| Camera 不可用 | 权限、前摄占用或视频采集失败 | 返回 failed observation；标准 Demo 降为单张图或预录 observation |
| 现场网络不可用 | Wi-Fi/网关故障 | 启用 offline demo：mock Turn JSON + mock PerceptionResult + 本地 WAV |

---

## 18. 交付物与发布流程

### 18.1 交付物

| 类别 | 内容 | Owner | P0 |
| --- | --- | --- | --- |
| Android | APK、安装说明、演示/安静/离线配置、权限 SOP | Grider | 必须 |
| Gateway | 主 LLM、OpenAI-compatible Chat Completions 感知 adapter、猫娘 TTS provider、最小 TurnResponse/PerceptionResult 校验、prompt 门控和 fallback | Grider | 必须 |
| Firmware | ESP32 源码、编译参数、固件 bin、BLE 协议、`ear_actions_v1` 动作表 | 七月雨 | 必须 |
| Hardware | BOM、接线图、舵机/转向校准表、装配和安全说明 | 七月雨 | 必须 |
| Assets | 头部母版、分层源文件、PNG 包、manifest、资产版本记录 | 本质糕手 | 必须 |
| Presentation | `mood_profiles_v1`、每个 mood 的 PNG/猫耳映射、状态覆盖与测试样例 | Grider/本质糕手/七月雨 | 必须 |
| Audio/Copy | 独立训练猫娘声线模型的冻结 ID/配置、人设、Prompt、本地台词、预录 WAV、三条故事 | Malia/Grider | 必须 |
| Demo | 现场脚本、完整录屏、90 秒备用版、故障切换说明 | Malia | 必须 |
| Docs | 本文、部署说明、任务板快照、测试结果、已知问题 | Malia | 必须 |
| Industrial Design | STL、打印参数、手机兼容尺寸、维修件 | 本质糕手/七月雨 | P1 |
| Presentation | 项目简介、海报/封面、Pitch | Malia/本质糕手 | P1 |

### 18.2 冻结与打包

1. **代码冻结**：7/25 20:00 后只接受 bug fix、参数修正和明确的安全修复。
2. **资源冻结**：生成 `cat_barista_v1` manifest 校验和，删除未引用候选图。
3. **构建 APK**：输出最终版和上一稳定版，记录版本号、网关地址和 feature flags。
4. **构建固件**：输出最终 bin 和上一稳定 bin，附烧录命令、板型和校准参数。
5. **打包资产**：分层 PNG、源文件、本地 WAV、mock JSON 和许可证/归属说明分别归档。
6. **录制备用视频**：标准 Demo 全流程和最小离线流程各一条。
7. **真实设备回归**：最终 APK + 最终固件组合连续运行三次，不能只在模拟器验证。
8. **设备装箱**：电源、线材、工具、备件和纸质故障表由 Hardware Safety Owner 复核。

---

## 19. 尚需锁定的决定

以下内容不阻塞本文成立，但必须由对应 owner 在 Day 0/Day 1 锁定：

| 决定 | 推荐默认值 | Owner | 截止 |
| --- | --- | --- | --- |
| 目标手机和 Android 版本 | 使用 2856×1280 主力机，持续供电、强制横屏 | Grider | Day 0 |
| 角色最终画风 | Q 版二维猫娘头部；不得混用像素和非像素变体 | 本质糕手/Malia | Day 0 |
| Hotword 引擎和阈值 | 唤醒词固定“猫娘猫娘”；选本地引擎并测误触/漏触 | Grider/Malia | Day 0 |
| 主 Conversation LLM | 选择已有最稳定的结构化输出链路，网关隔离供应商 | Grider | Day 0 |
| 感知服务部署 | 接口固定 OpenAI-compatible Chat Completions，当前优先 Qwen3.5-Omni；锁实际 `base_url`、模型 ID 和媒体 content 格式 | Grider | Day 0 |
| 猫娘声线 TTS 部署 | 使用独立训练模型；锁服务地址、模型/voice ID、采样参数和超时 | Grider/Malia | Day 0 |
| 感知结果格式 | 所有 ASR/图片/视频任务统一使用 `status + observation + confidence` | Grider/Malia | Day 0 |
| 底座麦克风方案 | 优先现成双麦/阵列模块；P0 三扇区 | 七月雨 | Day 0 |
| 底座电机 | 根据手机重量选择扭矩和供电，先安全后速度 | 七月雨 | Day 0 |
| 猫耳自由度 | 默认 2 个动作自由度；现有 4 舵机稳定才复用 | 七月雨/本质糕手 | Day 0 |
| 现场是否允许外放 | 未确认时默认支持静音/字幕完整体验 | Malia | Day 1 |
| 数据保留政策 | 默认会后删除原始数据，仅匿名指标 | Malia/Grider | Day 1 |
| 原创 IP 归属/公开范围 | 团队书面确认素材和生成工具使用范围 | Malia/本质糕手 | 发布前 |

---

## 20. 最终成功标准

项目成功不以功能数量或模型参数衡量，而以一个陌生体验者是否能在 60 秒内自然完成下面这条链路衡量：

> **说“猫娘猫娘” → 第一份 JSON 经独立猫娘声线 TTS 回一句并打开麦克风 → Qwen3.5-Omni 候选服务通过 OpenAI-compatible Chat Completions 完成 ASR/按需视频理解并返回 observation → 猫娘继续回应并为水命名 → 最终 JSON 结束 conversation。**

只要这条链路稳定、角色统一、公共空间边界清楚，AI Water Bar 就已经证明了它不是桌宠换皮，也不是聊天壳加舵机，而是一种可以低成本部署的 embodied AI 休息点。

最终执行原则：

**先保证一段完整对话，再增加一种识别；先保证三层 PNG 对齐，再增加长尾表情；先保证底座安全转一次，再追求连续跟随；先让 Demo 像产品，再展示它用了多少技术。**

---

## 21. 历史资料与技术参考

### 21.1 本地历史文档

- [Stage 1：AdventureX 猫娘桌面宠物 MVP PRD 与技术需求文档](./stage1.pdf)
- [Stage 2：AdventureX 猫娘桌面宠物 Demo 实施计划与交付文档](./stage2.pdf)

### 21.2 Stage 1 / Stage 2 沿用的技术参考

以下链接来自历史提案，用于说明 Compose/CameraX/BLE/结构化输出等原始选型依据。API、模型名、权限和示例可能随版本变化，正式实现前应按当前 SDK 文档复核。

- Android CameraX overview: <https://developer.android.com/media/camera/camerax>
- Compose keyboard/input documentation（仅作历史输入层参考；当前产品不使用键盘）: <https://developer.android.com/develop/ui/compose/touch-input/keyboard-input/commands>
- Android Bluetooth permissions: <https://developer.android.com/develop/connectivity/bluetooth/bt-permissions>
- Android BLE device discovery: <https://developer.android.com/develop/connectivity/bluetooth/ble/find-ble-devices>
- Android WorkManager request constraints: <https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work>
- ESP-IDF Bluetooth API: <https://docs.espressif.com/projects/esp-idf/en/stable/esp32/api-reference/bluetooth/index.html>
- ESP-IDF BLE UART example: <https://github.com/espressif/esp-idf/tree/master/examples/bluetooth/ble_uart_service>
- ESP-IDF MCPWM servo example: <https://github.com/espressif/esp-idf/tree/master/examples/peripherals/mcpwm/mcpwm_servo_control>
- OpenAI audio guide（历史网关链路参考）: <https://developers.openai.com/docs/guides/audio>
- OpenAI structured outputs（历史 Schema 设计参考）: <https://developers.openai.com/api/docs/guides/structured-outputs>
- Gemini structured outputs（Stage 2 参考）: <https://ai.google.dev/gemini-api/docs/structured-output>
- Gemini video generation / Google Flow（仅记录 Stage 2 已废弃的视频路线）: <https://ai.google.dev/gemini-api/docs/video>, <https://labs.google/fx/tools/flow>
