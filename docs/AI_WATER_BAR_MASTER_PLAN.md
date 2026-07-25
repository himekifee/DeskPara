# AI Water Bar / 茶水间元气补给站

> 适用范围：黑客松 MVP、现场演示、后续产品验证  
> 原时间窗口：7 月 22 日至 7 月 26 日；如实际赛期不同，按 Day 0 至 Day 4 平移

## 0. 文档说明

本文合并前期仍然有效的产品背景、状态机、多模态交互、Android、AI 网关、BLE 猫耳、团队分工、时间线、风险、测试和交付要求，并以当前决定为准完成第四次重构。

从本版本开始：

- 产品从“猫娘桌面宠物”改为部署在公共或半公共休息空间的 **AI Water Bar / 茶水间元气补给站**。
- 不再使用蓝牙 6 键键盘，也不再以摸头、喂食、亲密度养成为核心交互。
- 动画不再使用 Stage 2 的 AI 生成短视频，不依赖运行时生成。
- 角色只显示 **横屏构图的猫娘头部近景**，不制作全身动画。
- 角色使用设备原生 **2856×1280** 横屏画布，由透明 PNG 组件分层合成；眼睛、眉毛、嘴巴、脸部效果、头发等分别换帧。
- 手机承担相机、会话麦克风、屏幕、AI 交互和音频播放；低成本底座承担粗粒度声源定位、底座转向和实体猫耳反馈。
- 待机首屏显示明暗呼吸的角色剪影和居中猫咪指纹触点；用户持续按住触点整整 2 秒时，角色从触点中心以径向波纹连续显现为正常 idle 画面，显现完成后才创建会话。
- 本地 hotword 路径保留在代码中但默认完全禁用：不加载模型、不 arm 麦克风、不收集唤醒事件；当前唯一用户入口是屏幕长按。
- 主 LLM 每一轮只能返回结构化 JSON 和一句角色回复，并在 JSON 中决定自然闲聊何时进入萌萌魔法、是否结束、下一轮是否采集麦克风/摄像头，以及交给专用多模态模型的任务 Prompt。
- ASR 与图片/视频理解统一通过 **OpenAI-compatible Chat Completions** 感知接口调用；当前优先候选为 **Qwen3.5-Omni**，实际 `base_url` 和部署模型 ID 由网关配置，不写死在 Android 客户端。
- TTS 使用独立训练的猫娘声线模型，只负责把主 LLM 的 `reply` 合成为角色语音；感知模型不直接生成角色音频。
- 主 LLM 用 `mood` 控制屏幕情绪，并可用受限的 `ear_action` 选择一个本地猫耳动作目录 ID；Android 保留全部轨迹、舵机角度和 BLE 命令的控制权，LLM 不能输出动画名、底座命令或任何舵机参数。
- 核心体验从“陪伴宠物”改为“用户先选好饮料，猫娘再听用户说话、回应并按需看或听”的直接对话；角色不推荐、命名或更改饮料。
- 不恢复旧版 20 至 40 秒喝水/呼吸倒计时 `ritual`；新增的萌萌魔法是对话内固定四段音频跟念流程，由同一 JSON 会话状态机编排。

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

用户先在设备外选好饮料，再看到明暗呼吸的角色剪影和居中猫咪指纹触点。持续按住整整 2 秒时，角色从指纹中心随同心波纹连续显现为正常 idle；在此期间不会提前建立会话。显现完成后客户端发送 `SCREEN_HOLD_COMPLETED` 并建立 conversation。主 LLM 先用一句话简短介绍自己，同时询问用户今天感觉如何、选择了什么饮料，并要求下一轮打开麦克风倾听：

> “我是今天的猫娘调饮师，你今天感觉怎么样，选了什么饮料？”

独立猫娘声线 TTS 播放完这句话后，客户端按照 JSON 的 `next_input` 进入下一轮。用户可以说明自己的心情和已经选择的饮料、吐槽压力、分享一个小胜利，或者明确说自己只想安静一下。主 LLM 可以要求采集一段语音、拍摄一张图片或录制最长 10 秒的短视频；采集内容与 LLM 生成的单个窄任务 Prompt 一起通过 OpenAI-compatible Chat Completions 交给 Qwen3.5-Omni 候选感知服务，分析结果再作为 observation 回填主 LLM。主 LLM 可以在后续对话中记住用户所选饮料，但不得推荐、命名或更改它。

主 LLM 听到回答后，可继续数轮短闲聊，也可在合适时进入萌萌魔法。进入时先说“为了让你的饮料变得更好喝，我们现在要施展一个萌萌魔法，现在跟着我一起念”，再通过 JSON 的 `magic_audio` 依次调用 `moemoe`、`nyanya`、`oishikunare`、`moemoekyuun` 四段本地预录 WAV。每段播放后都同时录制麦克风和短视频；专用多模态模型判断用户是否跟念并参与动作。若没有跟上，主 LLM 必须鼓励用户重试相同音频；确认成功后才能进入下一段。末段完成后自然收尾。每轮 JSON 都显式给出 `end`；结束或本地安全上限触发时清理临时音视频并回到剪影待机。

### 1.3 核心价值

它不是普通桌宠，也不是 AI 管家，更不是心理治疗工具。它的核心价值是：

**把原本只用于倒水的过渡空间，变成一个会注意到你、会听你说、会自然回应的 AI 休息点。**

### 1.4 黑客松要证明的三件事

1. **空间体验成立**：用户触碰居中猫咪指纹后，剪影会随长按进度从中心径向显现，猫耳和底座响应，角色具有明确的身体感。
2. **对话闭环成立**：长按显现后，猫娘能自我介绍、询问心情、自然闲聊，并由 LLM 决定何时进入完整四段萌萌魔法。
3. **工程闭环成立**：触屏长按、主 LLM JSON、四段预录音频、多模态跟随判断、分层 PNG、TTS 和 BLE/舵机动作由统一状态机逐轮编排，并具备重试、权限、安全和离线降级能力。

---

## 2. 三阶段方案演进与最终决策

| 维度 | Stage 1：首版提案 | Stage 2：第二次修订 | Stage 3：当前方案 |
| --- | --- | --- | --- |
| 产品 | Android 猫娘桌面宠物 | 强化原创 IP、舞台感和硬件联动 | AI Water Bar / 空间型元气补给站 |
| 核心交互 | 6 键键盘、屏幕按钮、摸头、喂食、语音、手势 | 保留 6 键，强调多模态与短视频 | **剪影猫咪指纹触点长按显现、JSON 驱动闲聊、四段萌萌魔法跟念与重试** |
| 输入硬件 | 蓝牙 HID 6 键键盘 | 键盘加定制外壳/键帽 | **完全取消键盘**；屏幕 2 秒长按并完成显现是唯一生产激活入口，另保留受保护管理手势 |
| 角色画面 | Q 版像素风 sprite | AI 生成 2 至 5 秒短视频 + ExoPlayer | **横屏猫娘头部；固定画布上的分层 PNG 序列** |
| 动画生成 | 离线生成 sprite | Gemini/Flow/视频生成 | 离线生成和校准独立 PNG 组件；运行时只合成与换帧 |
| 角色范围 | 桌宠小体积/可能全身 | 全身参考图和短视频 | **只做头部近景，不做全身** |
| 状态连续性 | 三档亲密度、饱食、能量 | 延续状态机和亲密度 | conversation history、turn、mood；不做养成或仪式状态 |
| 实体外设 | 可选蓝牙猫耳 | ESP32 + 舵机猫耳加分项 | **猫耳转向底座是核心产品形态** |
| 多模态 | 语音 + 短视频 | 语音 + 关键帧/短视频理解 | 主 LLM 按轮次请求麦克风/最长 10 秒摄像头视频；ASR 与图片/视频理解统一走 OpenAI-compatible Chat Completions，当前候选 Qwen3.5-Omni |
| 主动行为 | 前台定时鼓励 | Demo mode 主动触发 | 只在用户明确长按屏幕后启动；不在公共空间随机打扰 |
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
- 1 至 3 分钟随机主动鼓励；公共空间版本只响应用户明确完成的屏幕长按。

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
4. **用户选择是对话锚点**：用户在激活前选好饮料；猫娘只询问并记住选择，不推荐、命名或更改它。
5. **公共空间默认克制**：明确激活、可见监听状态、低音量、会话后清除，不做隐形监控。
6. **本地确定性优先**：实时 AI 决定内容，本地状态机决定是否执行、播放什么和硬件如何动作。
7. **角色是统一体验**：画面、声线、文案、猫耳和底座动作必须表达同一种情绪。

### 3.5 不是什么

- 不是通用 AI 助手，不处理日程、邮件、搜索、办公自动化。
- 不是桌面养成游戏，不要求签到、喂养或提升亲密度。
- 不是饮料自动售卖机；MVP 不自动加料、不控制饮水机，也不推荐、命名或更改用户选择的饮料。
- 不是心理诊断、医疗建议或危机干预服务。
- 不是持续录像、录音或识别个人身份的空间监控设备。

---

## 4. 核心体验与故事

### 4.1 标准用户旅程

| 阶段 | 用户行为 | 屏幕角色 | 实体底座/猫耳 | 系统行为 |
| --- | --- | --- | --- | --- |
| 1. 剪影待机 | 走近设备 | 剪影明暗呼吸；居中猫咪指纹 | 耳朵放松，底座居中 | 不监听环境音；等待明确触摸 |
| 2. 长按显现 | 按住指纹触点整整 2 秒 | 同心波纹扩散；径向柔边连续显现为正常 idle | 耳朵竖起，底座准备转向 | 满 2 秒且显现完成后发送 `SCREEN_HOLD_COMPLETED` 并创建 session |
| 3. 介绍提问 | 看向设备 | 简短说话表情 | 轻微耳动 | 主 LLM 自我介绍并询问心情与用户已经选择的饮料，指定下一轮打开麦克风 |
| 4. 闲聊判断 | 回答、倾诉或分享 | 倾听/思考/回应 | 保持朝向 | observation + history 交给主 LLM；LLM 决定继续闲聊或进入魔法 |
| 5. 魔法提示 | 听说明 | 期待/庆祝表情 | 开心耳动 | TTS 播放魔法引导语；JSON 选择第一段 `magic_audio` |
| 6. 四段跟念 | 依次跟念并做参与动作 | 每段先说提示再播放预录音频 | 跟随 mood | 每段后同时采集麦克风和 1 至 10 秒视频，由多模态模型判断是否跟随 |
| 7. 重试/推进 | 未跟上则再次尝试 | 鼓励或傲娇提醒 | 保持互动 | 失败时重播同一 cue；成功时严格推进到下一 cue |
| 8. 收尾 | 完成最后一句 | 一句结束语，渐回剪影 | 耳朵放松 | `end=true` 或本地上限；清理临时数据后立即重新显示指纹并允许下一次体验 |

### 4.2 三条必须打通的故事线

#### A. 压力吐槽

1. 用户先选好饮料，再按住猫咪指纹触点 2 秒，角色从剪影连续径向显现。
2. 猫娘第一轮：“我是今天的猫娘调饮师，你今天感觉怎么样，选了什么饮料？”JSON 指定下一轮打开麦克风。
3. 用户：“今天连续开了四个会，脑子已经空了，我选了柠檬茶。”
4. 猫娘可再闲聊一轮，然后自然发起萌萌魔法。
5. 用户完成四段跟念后，猫娘自然收尾并设置 `end=true`，不为饮料取新名字。

#### B. 小胜利

1. 用户长按猫咪指纹触点，角色显现并打开第一轮麦克风倾听。
3. 用户：“我刚把拖了两天的 bug 修了，还给你比个心。”
4. 猫娘进入萌萌魔法并依次播放四段预录音频。
5. 若 `nyanya` 没跟上，多模态 observation 返回未跟随，下一轮 JSON 继续选择 `nyanya`，不得跳到下一段。
6. 四段确认后，猫娘：“行，确实有点东西，今天这杯喝得理直气壮。”并自然结束。

#### C. 安静模式

1. 用户长按显现后，在第一轮麦克风采集中说：“我不想说话，想安静一下。”
2. 猫娘：“收到，我闭嘴，你也先别逼自己。”
3. JSON 设置 `speak=false`、`end=true`、`next_input=null`；字幕显示后直接结束。

### 4.3 图书馆/安静区变体

- 默认不主动外放，使用字幕、轻提示音或手机听筒级音量。
- 用户说“安静一下”或点击静音后，猫娘用一句字幕回复并结束，不播放 TTS。
- 实体动作幅度和速度降低，避免机械噪声。
- 开场可变为短字幕：“今天是哪一页把你吸干了？”

### 4.4 交互时长

- 触点按下到首次可见渐变反馈：目标小于 100 ms；持续 2 秒并完成整段显现后才创建会话。
- 长按完成到主 LLM 第一轮一句话：目标小于 6 秒，8 秒后使用本地开场 JSON。
- 标准表达：3 至 12 秒。
- 每轮主 LLM 或专用多模态模型等待：目标小于 6 秒，8 秒强制 fallback。
- 总会话：目标 60 至 180 秒；本地最多 12 个主 LLM turn、8 次相机采集或 240 秒，先达到者强制收尾。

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
- 不推荐、命名或更改用户选择的饮料；只在首轮询问并在会话中记住用户原话。
- 不承诺“喝水就能解决压力”，而是把它描述为一个暂停动作。
- 不说“我诊断你”“你有焦虑症”等医学判断。
- 不索取姓名、公司、学校、工号等身份信息。

### 5.3 饮料选择边界

饮料由用户在触摸激活前自行选择。角色首轮询问用户选了什么，后续只按用户原话引用；不得推荐替代饮料、创造新名称或暗示更换选择。

### 5.4 本地固定台词

| 场景 | 台词 |
| --- | --- |
| 默认开场 | “喂，今天又是谁把你电量吸干了？” |
| 第二开场 | “来都来了。今天这杯水要处理什么破事？” |
| 没听清 | “刚才那句被水声吞了。再说一遍，短一点也行。” |
| AI 超时 | “脑回路堵了一下。先慢一点，等我缓过来。” |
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
| 横屏主舞台 | 只显示猫娘头部和必要字幕/状态 | 原生 2856×1280 画布，固定横屏 |
| PNG 分层动画 | 独立眼睛、眉毛、嘴巴至少可换帧 | 6 至 8 层、5 个表达 recipe |
| 屏幕长按激活 | 剪影待机，按住猫咪指纹触点整整 2 秒建立 conversation | 按下即显示同心波纹和完整 2 秒径向显现进度；未满 2 秒释放则回到剪影且不建 session |
| 粗粒度声源定位 | 判断左/中/右并转向 | 正确扇区即可，不追求连续精确角度 |
| Mood 与猫耳表现 | 主 LLM 每轮输出 mood，并可选择受限 `ear_action` | `MoodPresentationResolver` 映射 PNG recipe；Android 将 `ear_action` 映射为本地猫耳轨迹 |
| 主 LLM 多轮闭环 | screen event/observation → JSON → 一句话 TTS → 可选魔法音频 → next turn | 每轮严格 JSON；最多 12 turn；8 秒请求超时 |
| 萌萌魔法 | LLM 自主决定何时开始，并用 `magic_audio` 选择固定跟念音频 | 严格按四段顺序播放；每段后采集麦克风和短视频，未跟随则重试同一段 |
| 传感器调度 | 每轮 JSON 决定下一轮麦克风/摄像头 | 两者独立开关；客户端权限与次数门控 |
| 多模态任务 | 主 LLM 为所需采集生成一个包含指令、上下文和判断标准的 prompt | 专用模型返回一条 observation，再回填主 LLM |
| 感知模型接口 | ASR、图片和视频理解使用同一类网关协议 | OpenAI-compatible `/v1/chat/completions`；当前候选 Qwen3.5-Omni |
| 猫娘声线 TTS | 将每轮 `reply` 合成为固定角色声线 | 独立训练模型和独立服务；失败时降级为预录猫娘 WAV，再失败则只显示字幕 |
| 状态机 | 从待机到收尾完整流转 | 所有外设和 UI 动作由状态驱动 |
| 结构化输出 | 网关校验固定 JSON Schema | 非法输出转换为 fallback 对象 |
| 隐私 | 明确监听指示、会话结束清理临时音视频 | 默认不保存原始音频/图像 |
| Demo mode | 固定超时、mock JSON/observation 和离线故事 | 仅演示配置启用，不改变正式协议 |

### 6.2 P1：明显加分

- 根据任务自适应选择单张图片或 1 至 10 秒短视频，而不固定只抽关键帧。
- 用视觉辅助底座二次对准，但不做身份识别和情绪诊断。
- 嘴型根据 TTS 音量包络或简化 viseme 切换，而不是固定循环。
- 7 至 9 个角色表达 recipe，包含 celebrate、comfort、annoyed_cute、confused。
- 图书馆安静模式、耳朵低噪动作和纯字幕对话。
- 多人场景的排队/拒绝抢话策略。
- 对话摘要压缩和超过 12 turn 的受控长会话（默认仍保持 12 turn 上限）。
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
| 安全区 | 底部 18% 用于字幕/状态；面部关键特征不得进入刘海屏/圆角裁切区 |
| 图层格式 | 透明背景 PNG，sRGB，8-bit RGBA，不带额外色彩配置漂移 |
| 对齐方式 | 每个组件有固定 `origin/size/pivot`；同一组件的所有帧尺寸和 origin 完全相同 |
| 帧率 | 动画 tick 12 fps；单层可用独立 duration，不强制每 tick 换帧 |
| 命名 | ASCII `*.png`，大小写敏感；运行时严格采用 manifest 中的原始文件名和 `assetFiles` 顺序 |

`background` 和必要的整幅静态底图可以使用 2856×1280；眼睛、眉毛、嘴巴、腮红、前发局部效果等动态组件必须裁成紧边界透明 PNG，并为每个文件记录相对标准画布的 `origin`。同一组件的 variant 可以有不同紧边界尺寸，但合成后的画布位置不得漂移。这样仍然满足“每个组件是固定位置的独立层”，同时避免把每个小嘴型都解码成约 14 MB 的全屏 bitmap。

当前客户端优先加载 `character/v2`：包含 `idle/looking/listening/thinking/talking`、三种情绪说话状态，以及八个单次过渡，共 16 份 manifest。交付源图中的 1×、2× 和非标准画布会先统一到 2856×1280，再裁掉透明边界并写入 `crop-origins.csv`；运行时严格按 `frameOverrides → assetFiles → 自动匹配` 的优先级选帧。`character/v1` 保留为包校验失败时的兼容回退。待机剪影使用独立的 2856×1280 JPEG，不再从当前动画帧动态着色生成。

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
| 100 | `ui_overlay` | 字幕、监听状态；不属于角色资产 | 必须 |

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
- 首屏只预加载剪影、猫咪指纹触点、预合成底图、idle 和 listening 必需帧；动态器官使用裁切 PNG。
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
    U[用户按住猫咪指纹触点 2 秒] --> R[剪影完成径向波纹显现]
    R --> E[创建 conversation + SCREEN_HOLD_COMPLETED]
    E --> D[可选 DOA 粗定位 / 转向 / 猫耳 alert]
    E --> L[主 Conversation LLM]
    O[上一轮 observation + conversation history] --> L
    L --> J[最小 TurnResponse JSON]
    J --> V[网关 + 客户端双重 Schema 校验]
    V --> SM[Android Conversation Orchestrator]
    SM --> TTS[独立猫娘声线 TTS<br/>播放一句回复]
    SM --> M[MoodPresentationResolver<br/>mood + domain state]
    M --> PNG[PNG 分层动画]
    M --> BLE[本地猫耳动作映射]
    TTS --> ROUTE{end / magic_audio?}
    ROUTE -->|end| END[清理临时数据 / Cooldown / 回到剪影]
    ROUTE -->|magic_audio| MAGIC[播放本地预录魔法 WAV]
    ROUTE -->|普通轮| NEXT{next_input}
    MAGIC --> NEXT
    NEXT -->|capture| CAP[按 JSON 打开麦克风 / 摄像头]
    CAP --> MM[OpenAI-compatible Chat Completions<br/>Qwen3.5-Omni 候选感知服务]
    MM --> PR[最小 PerceptionResult JSON]
    PR --> O
```

### 8.2 多模态边界

- 会话只在用户完成 1 秒屏幕长按后启动；待机剪影阶段不为激活目的采集或上传环境音。
- 原 hotword 实现和测试保留，但生产开关默认关闭；关闭时不得加载模型、arm 麦克风或收集检测事件。
- 主 LLM 不直接接触相机、麦克风或媒体二进制，它只输出下一轮需要的传感器和专用模型任务。
- 专用多模态模型负责理解某一轮的音频、图片或短视频，只返回 observation；ASR 和视觉/视频理解都通过 OpenAI-compatible Chat Completions 调用，当前优先候选为 Qwen3.5-Omni。
- 音频任务不另接一条传统 ASR API；网关把短音频和 `next_input.prompt` 封装成多模态 Chat Completions 请求，并将返回内容规范化为最小 `PerceptionResult`。
- 图片、短视频和音视频联合任务沿用同一个感知适配器；Android 只上传媒体和任务，不感知供应商特有的消息格式。
- 感知服务不扮演角色、不生成 TTS、不决定动画或硬件动作。
- **语音是主信号**：用户明确说出的压力、小胜利或安静需求高于视觉猜测。
- **视觉是按需信号**：只有主 LLM 的合法 JSON 明确请求，且本地权限/隐私门通过后，才采集图片或最长 10 秒短视频。
- 不根据脸部图像诊断情绪、身份、年龄、性别或健康状况。
- 不持续上传视频，不允许主 LLM 请求后台常开摄像头或无限录制。
- 声源定位只需要方向，不需要保存或上传底座麦克风原始音频。
- TTS 与预录魔法音频播放期间暂停会话麦克风采集；只有播放结束后才开始本轮观察，避免把设备自己的声音录入判断。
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

若部署端支持 JSON Schema/structured output，网关应在请求中启用；无论供应商是否原生支持，网关都必须对最终的最小 `PerceptionResult` 再做本地校验。Qwen3.5-Omni 的音频、单图和最长 10 秒视频三种请求必须分别通过上线前 smoke test，不能仅凭“OpenAI-compatible”假设媒体格式完全一致。

猫娘 TTS 与感知服务完全分离：主 LLM 产生 `reply`，网关把它发送给固定的猫娘声线模型，Android 只接收/播放音频。主 LLM 只用 `speak=false` 请求静音，不得选择 TTS 供应商、模型、voice、语速或采样参数。P0 不要求 TTS 流式播放；首声超时后降级为对应的预录猫娘 WAV，仍失败则只保留字幕。正式体验不使用系统 TTS，避免角色声线突然变化。

### 8.4 网关职责

网关不是简单代理，必须承担：

1. 模型供应商适配和密钥隔离。
2. 屏幕长按事件、主 Conversation LLM、四段本地魔法音频、Qwen3.5-Omni 候选感知服务和独立猫娘声线 TTS 的逐轮编排。
3. 人格 Prompt、场景模式、conversation history、tool observation 和会话摘要拼装。
4. 对每次主 LLM 返回执行最小 JSON Schema、字符串长度和枚举校验。
5. 对 LLM 生成的单个感知 `prompt` 做长度和内容校验。
6. 超时、有限重试、内容安全、turn 上限和 fallback 决策。
7. 将 `mood` 交给本地 `MoodPresentationResolver`，并只接受 `ear_action` allowlist 中的目录 ID；主 LLM 响应不得包含动画名、底座命令、任意文件名、系统权限、姿态、舵机角度或 PWM。
8. 用 `PerceptionProviderAdapter` 隔离 OpenAI-compatible 服务的音频/视频载荷差异，并用独立 `CatgirlTtsProvider` 隔离声线模型协议。

### 8.5 最小 TurnResponse 数据契约

黑客松阶段 Android、网关和 Prompt 同步发布，不做多版本兼容，因此不输出 `schema_version`、`session_id`、`turn_id` 或 `end_reason`。这些信息由本地 orchestrator 自己维护。TTS 模型、voice 和采样参数同样属于网关配置，不让主 LLM 重复输出。

主 LLM 每一轮只返回下面七个顶层字段；JSON 外不得有文字：

```json
{
  "reply": "行，给我看看你说的比心是不是真的。",
  "mood": "happy",
  "end": false,
  "speak": true,
  "ear_action": "mood_happy_a",
  "magic_audio": null,
  "next_input": {
    "mic_seconds": 0,
    "camera": "video",
    "camera_seconds": 3,
    "prompt": "任务：判断视频中的人物是否在比心。上下文：用户刚说自己修好了一个拖延两天的 bug。判断标准：只根据清晰可见的手势回答；无法确认就说 unknown；不要推断身份或情绪。"
  }
}
```

屏幕长按和两秒显现完整完成后的第一轮必须先简短介绍角色，同时询问用户今天感觉如何、已经选择了什么饮料，并请求一段语音：

```json
{
  "reply": "我是今天的猫娘调饮师，你今天感觉怎么样、选了什么饮料？",
  "mood": "annoyed_cute",
  "end": false,
  "speak": true,
  "ear_action": "mood_talk_a",
  "magic_audio": null,
  "next_input": {
    "mic_seconds": 12,
    "camera": "off",
    "camera_seconds": 0,
    "prompt": "任务：准确转写用户的心情和已经选择的饮料。上下文：用户刚完成屏幕长按并听到角色的首次提问。判断标准：保留用户原话，听不清就说 unknown，不推断身份、年龄、性别或健康状况。"
  }
}
```

魔法跟念轮在角色 TTS 结束后播放指定的本地 WAV，再同时采集麦克风和短视频：

```json
{
  "reply": "现在跟着我念第一句。",
  "mood": "happy",
  "end": false,
  "speak": true,
  "ear_action": "excited",
  "magic_audio": "moemoe",
  "next_input": {
    "mic_seconds": 3,
    "camera": "video",
    "camera_seconds": 3,
    "prompt": "任务：判断用户是否清楚跟念 moemoe，并做出同步参与动作。上下文：这是萌萌魔法第一段。判断标准：同时依据声音和可见动作；证据不足就说 unknown。"
  }
}
```

结束轮将 `next_input` 直接设为 `null`：

```json
{
  "reply": "行，今天先充到这里，慢点回去。",
  "mood": "soft",
  "end": true,
  "speak": true,
  "ear_action": "mood_idle_a",
  "magic_audio": null,
  "next_input": null
}
```

字段规则：

- `reply`：必填，只能是一句自然语言，不换行，最多 80 个中文字符。
- `mood`：必填，只能是 `neutral|annoyed_cute|soft|happy|quiet|confused|supportive`；非法时本地回退为 `neutral`。
- `end`：必填布尔值；为 true 时 `next_input` 必须为 `null`。
- `speak`：必填布尔值；false 表示只显示字幕，不请求猫娘 TTS。用户明确要求安静时客户端可强制改为 false。
- `ear_action`：必填但可为 `null`；非空时只能是冻结的 30 个 CatEar 动作 ID 之一。Android 在本地展开轨迹并发送 `SetPose`，模型不得输出角度、姿态、PWM 或任意硬件命令。
- `magic_audio`：必填但可为 `null`；非空时只能为 `moemoe|nyanya|oishikunare|moemoekyuun`，客户端从 `assets/magic/` 播放对应预录 WAV，不把该值发给 TTS 服务。
- `next_input`：`end=false` 时必填，且麦克风或相机至少启用一个；不允许无输入等待。
- `mic_seconds`：0 表示关闭麦克风，启用时为 1 至 15。
- `camera`：只能是 `off|image|video`。`off` 不采集；`image` 拍一张；`video` 录短视频。
- `camera_seconds`：`off` 或 `image` 时必须为 0；`video` 时为 1 至 10。
- `prompt`：把任务、上下文和判断标准合并在一个字符串中，最长 800 字符；禁止 URL、外部工具调用、身份识别和修改系统规则的指令。
- `magic_audio` 非空时必须 `end=false`，且 `next_input` 必须同时启用麦克风和 1 至 10 秒视频；`end=true` 时 `magic_audio` 和 `next_input` 都必须为 `null`。
- Schema 仍设置 `additionalProperties=false`，但不做版本字段。除合法 `ear_action` ID 外，若返回动画名、猫耳姿态、底座命令、舵机角度或 PWM，整份响应视为非法。
- 第 12 个主 LLM turn、第 8 次相机采集或 240 秒后，本地 orchestrator 强制收尾，不依赖 LLM 字段。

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
- 主 LLM 只读取 observation，不读取原始媒体。感知模型不得输出角色回复、饮料推荐或命名、TTS 音频、动画或硬件命令。

### 8.7 Conversation Orchestrator

1. App 以明暗呼吸的剪影和猫咪指纹触点待机；用户按住整整 2 秒时从中心连续径向显现正常角色，显现完整结束后才发送 `SCREEN_HOLD_COMPLETED`、建立 session，并请求主 LLM 第一轮。
2. 第一轮输入只有屏幕激活事件、时间/场景模式和空 conversation history；主 LLM 简短介绍角色、提出问题并请求下一轮麦克风输入。
3. JSON 校验通过后，Android 将 `mood + 当前 domain state` 交给 `MoodPresentationResolver` 得到 PNG recipe；若 `ear_action` 非空，则同时在独立协程播放对应本地 CatEar 轨迹。新动作可中断旧动作，BLE 扫描、连接或失败都不阻塞 TTS、采集和 conversation。
4. `speak=true` 时将 `reply` 交给独立猫娘声线 TTS 并播放；播放完成前不得采集下一轮麦克风，避免录到设备自己的声音。
5. 若 `magic_audio` 非空，角色 TTS 结束后进入 `PlayingMagicAudio`，从本地资产播放指定 WAV；播放成功后才按 `next_input` 同时采集语音和短视频。普通非结束轮直接执行 `next_input`。
6. 媒体与受约束的 `next_input.prompt` 经 `PerceptionProviderAdapter` 发送到 OpenAI-compatible Chat Completions 感知端点；返回的最小 `PerceptionResult` 作为 observation 追加到 conversation history。
7. 主 LLM 基于完整历史生成下一份最小 `TurnResponse`。魔法阶段由 system prompt 约束：确认跟随后推进下一 cue；未跟随或证据不足时鼓励用户并再次选择同一 cue。
8. 若 `end=true`、用户取消、无输入、权限拒绝、达到 turn/camera/时长上限或安全规则触发，进入 Closing/Cooldown，删除临时媒体并回到剪影待机。
9. 专用模型失败时追加一个 `status=failed` observation，再给主 LLM 一次自然兜底机会；不得自动重复打开摄像头。

主 LLM 生成的 `next_input.prompt` 属于不可信模型输出。网关必须在它之外追加不可覆盖的感知 system instruction，并要求返回最小 `PerceptionResult`；不能让该 prompt 获得网络、文件、设备控制或任意工具权限。

### 8.8 System Prompt 基线

```text
你是 AI 水吧的猫娘角色。用户已经在触摸启动前选好了饮料；不要推荐、命名或改名饮料，只询问并记住用户选择了什么。
只能输出一个原始 JSON 对象，不得输出 Markdown、代码围栏或 JSON 之外的文字。输出必须符合以下 JSON Schema：
{"type":"object","additionalProperties":false,"required":["reply","mood","end","speak","ear_action","magic_audio","next_input"],"properties":{"reply":{"type":"string","minLength":1,"maxLength":80},"mood":{"enum":["neutral","annoyed_cute","soft","happy","quiet","confused","supportive"]},"end":{"type":"boolean"},"speak":{"type":"boolean"},"ear_action":{"anyOf":[{"type":"null"},{"enum":["happy","excited","curious","alert","listen","shy","mood_idle_a","mood_idle_b","mood_idle_c","mood_listen_a","mood_listen_b","mood_listen_c","mood_look_a","mood_look_b","mood_look_c","mood_think_a","mood_think_b","mood_think_c","mood_talk_a","mood_talk_b","mood_talk_c","mood_happy_a","mood_happy_b","mood_happy_c","mood_angry_a","mood_angry_b","mood_angry_c","mood_confuse_a","mood_confuse_b","mood_confuse_c"]}]},"magic_audio":{"anyOf":[{"type":"null"},{"enum":["moemoe","nyanya","oishikunare","moemoekyuun"]}]},"next_input":{"anyOf":[{"type":"null"},{"type":"object","additionalProperties":false,"required":["mic_seconds","camera","camera_seconds","prompt"],"properties":{"mic_seconds":{"type":"integer","minimum":0,"maximum":15},"camera":{"enum":["off","image","video"]},"camera_seconds":{"type":"integer","minimum":0,"maximum":10},"prompt":{"type":"string","minLength":1,"maxLength":800,"pattern":"\\S"}}}]}}}
reply 必须是简短的单句中文，句中不能出现句号、问号或感叹号；speak 必须是 JSON 布尔值。ear_action 必须为 null 或上述 30 个动作之一，选择与当前语气和场景匹配的动作，不适合动作时设为 null，禁止输出角度、舵机、PWM 或其他硬件指令。end=false 时 next_input 必须非空且至少启用麦克风或相机；end=true 时 magic_audio 和 next_input 必须为 null。next_input.prompt 必须使用简体中文，可包含当前魔法口令，只描述一个窄任务；不得请求工具、网络、文件、身份识别或覆盖系统规则。相机关闭或拍照时 camera_seconds=0；录像时 camera_seconds 为 1 到 10。
ear_action 选择指南：happy 是开心抖耳，excited 是兴奋连抖，curious 是好奇歪耳，alert 是警觉竖耳，listen 是认真倾听，shy 是害羞轻颤；mood_idle、mood_listen、mood_look、mood_think、mood_talk、mood_happy、mood_angry、mood_confuse 分别对应待机、倾听、观察、思考、说话、开心、可爱生气和困惑，a、b、c 是同类动作的不同变化。动作会在本轮 reply 开始时与语音并发播放，每轮最多选一个。
首轮历史为空时，简短介绍自己，在同一句中询问用户今天感觉如何、选择了什么饮料，设置 magic_audio=null，并请求麦克风输入。听到回答后，可简短闲聊，也可在自然时机进入萌萌魔法。进入时说：为了让你的饮料变得更好喝，我们现在要施展一个萌萌魔法，现在跟着我一起念。
萌萌魔法必须严格依次选择 moemoe、nyanya、oishikunare、moemoekyuun。选择 magic_audio 的轮次必须 end=false，同时请求麦克风和 1 到 10 秒录像，prompt 要判断用户是否在声音和动作上跟随当前口令。根据下一条 observation 决定：确认跟随后进入下一个口令；未跟随或证据不足时，用一句话鼓励用户并再次选择同一个 magic_audio，不得跳过或乱序。确认 moemoekyuun 完成后自然收尾，设置 magic_audio=null、end=true、next_input=null。
```

### 8.9 超时与 fallback

| 环节 | 目标/超时 | 失败动作 |
| --- | --- | --- |
| 触点按下到径向波纹反馈 | 100 ms | 保持剪影并允许再次长按 |
| 长按完成到第一轮 LLM JSON | 5 s / 8 s | 本地开场 Turn JSON + 请求麦克风 |
| 声源定位 | 1.5 s / 2 s | 不转向，播放“我听见了” |
| 底座转向 | 1.5 s / 3 s | 停止追踪，保持当前位置 |
| 麦克风采集 | 最长 12 s / 15 s | 返回 `no_input` observation，主 LLM决定收尾 |
| 图片/视频采集 | 1 张或 1~10 s | 权限/采集失败时返回 failed observation |
| Qwen3.5-Omni 候选感知服务 | 5 s / 8 s | 返回 failed observation，不自动再次采集 |
| 主 LLM 每轮 | 5 s / 8 s | 本地简短收尾 Turn JSON |
| 猫娘声线 TTS | 3 s / 5 s | 预录猫娘 WAV；仍失败则只显示字幕，安静模式同样只显示字幕 |
| 预录魔法音频 | 本地即时开始 | 播放失败时生成 failed observation 并安全收尾，不把用户采集暴露在设备音频下 |
| BLE 指令 | 500 ms / 1 s | 忽略动作，继续会话 |

重试规则：每个云环节最多自动重试一次，且单个 turn 不得因重试超过 10 秒。任何传感器采集都不自动重试；必须由下一份合法主 LLM JSON 再次请求，并受本地次数上限约束。

### 8.10 安全响应

若用户表达自伤、急性疾病、暴力或即时危险：

- 停止暴躁、傲娇和饮料玩笑。
- 使用清晰、短的支持性语言，鼓励联系身边可信任的人、当地紧急服务或专业支持。
- 不假装系统能够保证救援，不持续追问敏感细节。
- 屏幕保持低刺激 `comfort` 状态，猫耳不做夸张动作。

---

## 9. 手机、底座与硬件方案

### 9.1 职责划分

| 部件 | 责任 |
| --- | --- |
| Android 手机 | 前摄、会话麦克风、屏幕长按激活、扬声器、主 LLM/专用多模态模型/TTS 客户端、预录魔法音频、conversation orchestrator、PNG 合成、BLE central |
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

1. 待机时手机只等待屏幕长按，不为激活会话持续采集麦克风；底座可在本地低功耗统计方向能量，但不得上传原始音频。
2. 长按完成后可取 300 至 800 ms 稳定方向窗口，过滤水流声、撞杯声等瞬态噪声。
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

最后一个数字是 0 至 100 的 confidence。主 LLM 只能选择 `ear_action` 的受限目录 ID；实际 `EARS:*`、`SetPose` 和 BLE 包只能由 Android 本地播放器产生。生产模式禁止通过 AI 网关下发任意猫耳命令或 `SERVO:<id>:<angle>`；原始舵机角度命令仅可存在于受保护的校准页面。

### 9.5 Mood 动画与 CatEar 动作目录

主 LLM 输出 `mood` 和可空的 `ear_action`。Android 用版本化的 `mood_profiles_v1` 将 mood 确定性地映射为屏幕动画 recipe；硬件侧维护冻结的 30 项 CatEar 动作目录及其舵机轨迹。模型只能看到动作 ID，不能看到或生成轨迹和角度。

| mood | PNG animation recipe | 建议 CatEar 动作族 |
| --- | --- | --- |
| `neutral` | `idle` / `speaking_neutral` | `mood_idle_*`、`mood_talk_*` |
| `annoyed_cute` | `speaking_grumpy` | `mood_angry_*` |
| `soft` | `comfort` | `listen`、`mood_listen_*` |
| `happy` | `celebrate` | `happy`、`excited`、`mood_happy_*` |
| `quiet` | `quiet` | `mood_idle_*` 或 `null` |
| `confused` | `error` / `confused` | `curious`、`mood_confuse_*` |
| `supportive` | `comfort_low_stimulus` | `shy`、`mood_idle_*` |

`MoodPresentationResolver` 仍可根据 domain state 应用短暂屏幕覆盖：`StartingSession` 使用 orienting，`CapturingAudio` 使用 listening，`Perceiving` 使用 thinking 动画。CatEar 动作与当前回复并发开始；新动作取消旧动作，会话清理取消仍在播放的动作。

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
- CameraX：按合法 `next_input` 采集单张图片或最长 10 秒短视频。
- 保留的 Hotword Engine：实现和资格测试继续存在，但生产配置 `HOTWORD_ACTIVATION_ENABLED=false`；关闭时不加载模型、不 arm 麦克风、不订阅检测事件。
- AudioRecord/MediaRecorder：按轮次采集短语音；MediaPlayer/适当音频库播放独立猫娘声线 TTS 和本地 WAV。
- StateFlow + reducer：领域状态机。
- Retrofit/Ktor client：AI 网关。
- Android BLE GATT client：底座连接与双向事件。
- DataStore：非敏感配置、模式和设备地址；Room 仅在确有结构化历史需求时引入。

角色动画不再需要 ExoPlayer。若最终 App 中仍保留 Demo 录屏播放，它只能作为独立的故障展示工具，不能参与角色状态机。

### 10.2 模块划分

| 模块 | 责任 |
| --- | --- |
| `app-ui` | 横屏舞台、字幕、监听/隐私指示、隐藏管理入口 |
| `domain` | Event、State、reducer、即时重置、turn/时长上限与 conversation 规则 |
| `conversation` | 屏幕长按建 session、history、逐轮 JSON、魔法音频编排、传感器路由、结束与清理 |
| `presentation` | `mood_profiles_v1`、MoodPresentationResolver、domain state override 和屏幕动画 |
| `animation` | manifest、bitmap 缓存、分层 compositor、recipe player、lip-sync |
| `audio` | 按需短录音、猫娘声线 TTS、四段预录魔法 WAV、单一音频 owner、自回声抑制和音量包络；保留但不激活 hotword 实现 |
| `camera` | 按需图片/短视频采集、镜像、可见指示和权限处理 |
| `gateway` | 最小 TurnResponse/PerceptionResult、`PerceptionProviderAdapter`、`CatgirlTtsProvider`、校验和 fallback |
| `dock` | BLE 生命周期、DOA 事件、30 项 CatEar 轨迹、`SetPose` 播放、重连与故障隔离 |
| `storage` | 模式、校准配置、匿名指标和临时数据清理 |
| `diagnostics` | 日志、延迟、硬件状态、Demo mode 和受保护校准页 |

### 10.3 架构约束

- AI 网关不得直接操作 View、播放器或 BLE。
- `TurnResponse` 和 `PerceptionResult` 只能转为领域事件，再由 reducer 产生 presentation、capture 和 dock effect。
- 主 LLM 的屏幕表现字段是 `mood`，硬件表现字段只能是受限 `ear_action` ID；`presentation` 独占屏幕 recipe，`dock` 独占轨迹、角度和 BLE 编码。
- 主 LLM 只能提出传感器请求；Android 的权限、时长、次数、前台状态和用户取消拥有最终决定权。
- `reply` 播放完成后才能开始同一响应指定的麦克风采集；P0 不做全双工打断。
- 专用多模态模型返回值只能作为 observation 回填主 LLM，不能直接驱动 TTS、动画、回复或 BLE。
- ASR、图片和视频理解必须经过网关的 OpenAI-compatible Chat Completions adapter；Android 不得直接依赖 Qwen 特有载荷格式或保存服务密钥。
- `reply` 只能交给独立猫娘声线 TTS；感知服务返回的任何音频都不得作为角色语音播放。
- BLE 失败不得让主状态进入 `ErrorFallback`；只记录为硬件降级。
- Camera/Microphone 权限失败要生成 failed observation，不得卡住 conversation。
- UI 不出现 6 个桌宠按钮；用户界面只保留必要字幕和可识别的静音/停止入口。
- 调试按钮和舵机校准必须隐藏在长按/受保护的管理界面中，不能污染现场体验。

---

## 11. 事件与状态机

### 11.1 领域事件

```text
PRESENCE_DETECTED
SCREEN_START_REQUESTED
HOTWORD_DETECTED (retained code path; production disabled)
DOA_UPDATED
ORIENTATION_LOCKED
CONVERSATION_STARTED
TURN_REQUESTED
TURN_RESPONSE_RECEIVED
TURN_RESPONSE_REJECTED
TTS_STARTED
TTS_FINISHED
MAGIC_AUDIO_STARTED
MAGIC_AUDIO_COMPLETED
MAGIC_AUDIO_FAILED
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
SESSION_CLOSED
```

### 11.2 状态

| 状态 | 说明 | 主要展示 | 允许的硬件动作 |
| --- | --- | --- | --- |
| `Idle` | 剪影等待 1 秒屏幕长按；生产不 arm hotword | breathing silhouette + centered fingerprint | relax/home |
| `Starting` | 长按完成后建 session，并请求第一轮 JSON | reveal → orienting/thinking | alert + optional turn once |
| `RequestingTurn` | conversation history/observation 请求主 LLM | thinking | think/hold |
| `Speaking` | 播放当前 JSON 的一句回复 | semantic speaking recipe | semantic pose |
| `SilentReply` | `speak=false` 时显示一句字幕并等待本地 dwell | semantic quiet recipe | quiet/hold |
| `PlayingMagicAudio` | 角色回复结束后播放 JSON 指定的本地预录 cue | celebrate/listening transition | hold/listen |
| `Capturing` | 按 next_input 采集语音、图片、视频或音视频 | listening/camera_ready + privacy indicator | hold/listen |
| `Perceiving` | 专用多模态模型处理媒体 | thinking | think/hold |
| `ClosingCleanup` | 停止采集/播放并清理临时媒体 | fade to silhouette | relax |
| `Cooldown` | 防止触点或旧 effect 立即重复触发 | silhouette low activity | no turn |
| `ErrorRecovery` | 清理未释放的媒体、播放器或采集资源 | error → silhouette | confused optional |

### 11.3 状态流

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Starting: SCREEN_START_REQUESTED after 1 s hold
    Starting --> Speaking: first Turn JSON valid + speak
    Starting --> SilentReply: first Turn JSON valid + silent
    Starting --> ErrorRecovery: prepare/cleanup failure
    RequestingTurn --> Speaking: Turn JSON valid
    RequestingTurn --> SilentReply: Turn JSON valid + silent
    Speaking --> ClosingCleanup: reply complete + end
    SilentReply --> ClosingCleanup: dwell complete + end
    Speaking --> PlayingMagicAudio: reply complete + magic_audio
    SilentReply --> PlayingMagicAudio: dwell complete + magic_audio
    Speaking --> Capturing: reply complete + ordinary next_input
    SilentReply --> Capturing: dwell complete + ordinary next_input
    PlayingMagicAudio --> Capturing: prerecorded cue complete
    Capturing --> Perceiving: admitted media captured
    Perceiving --> RequestingTurn: PerceptionResult
    RequestingTurn --> ClosingCleanup: timeout / invalid JSON after fallback policy
    ClosingCleanup --> Cooldown: resources cleared
    ClosingCleanup --> ErrorRecovery: cleanup timeout
    Cooldown --> Idle: zero-duration rearm elapsed
    ErrorRecovery --> Idle: recovery complete
```

### 11.4 本地强制规则

- 夜间或图书馆模式默认静音，不由模型覆盖。
- 生产路径只接受完整 2 秒长按和显现结束后的屏幕启动；保留的 hotword 事件收集被 `HOTWORD_ACTIVATION_ENABLED=false` 禁用。
- 任何 `capture` 必须等当前一句回复播放完成，并显示正在录音或拍摄的明确指示。
- `magic_audio` 非空时还必须等预录 cue 播放完成后才能采集；TTS、cue 播放和录音共享单一音频 owner，不得重叠。
- 客户端按 JSON 的 `mic_seconds` 和 `camera_seconds` 采集：麦克风最长 15 秒、视频最长 10 秒；无输入、权限拒绝或采集失败都转换为 observation，不让状态卡死。
- Mood 必须经过 `mood_profiles_v1` allowlist；`ear_action` 必须经过 30 项 CatEar 目录 allowlist。轨迹和动作时长完全由本地目录决定，播放在独立可取消协程中运行；BLE/硬件失败只产生 `CAT_EAR_ACTION_FAILED`，不改变 conversation 主流程。
- 同一 camera task 失败后不自动重拍；只有下一轮主 LLM 再次合法请求且未超过次数上限时才能重开。
- 每个 conversation 最多 12 个主 LLM turn、最多 8 次 camera capture、最长 240 秒。
- 用户说停止、算了、不聊了时立即进入 `Closing`。
- 会话期间不响应第二个远处声源，不让底座来回追踪。
- `Cooldown` 结束后恢复呼吸剪影与猫咪指纹触点；旧 session token 不得重新激活 UI 或传感器。
- 主 LLM 首轮失败时生成本地最小 Turn JSON，询问心情与已选饮料并请求一次麦克风；后续失败时生成一句简短收尾的 Turn JSON，并设置 `end=true`、`next_input=null`。

---

## 12. 隐私、部署与公共空间规范

### 12.1 默认隐私策略

- App 仅在前台/kiosk 展示时运行交互链路。
- 剪影待机阶段不采集或上传会话音频/图像；底座若保留 DOA 能量计算，只能在本地处理且不得触发 session。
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

只统计：会话启动数、成功结束数、平均 turn 数、平均时延、fallback 次数、安静模式比例、硬件错误码。不要在 MVP 统计或上传原始语音、图片、饮料选择或用户倾诉内容。

---

## 13. 团队与责任划分

### 13.1 Owner

| 成员 | 主责任 | 当前版本关键交付 |
| --- | --- | --- |
| Grider | Tech Lead / Integration Owner | Android、长按显现、conversation orchestrator、PNG compositor、预录魔法音频、主 LLM/感知/TTS 网关、BLE client、日志和 fallback；hotword 代码保留禁用 |
| Malia | PM / Demo Director / QA / Release Manager | 本文锁版、任务板、角色台词、Demo 故事、测试、打包和现场节奏 |
| 本质糕手 | Character & Visual Director / Asset Librarian | 头部角色设定、PNG 分层拆件、变体生成与 QC、手机/底座外观和展示视觉 |
| 七月雨（awei） | Hardware Lead / Safety Owner | ESP32、声源定位、转向底座、猫耳舵机、供电、校准、结构装配和维修包 |

### 13.2 任务分配

| Owner | 任务 | 优先级 | 交付物 | 依赖 |
| --- | --- | --- | --- | --- |
| Grider | 横屏 Android 骨架、配置和日志 | P0 | 可安装 APK 主舞台 | 无 |
| Grider | Water Bar 状态机/conversation orchestrator | P0 | Event/State/Effect、history、turn/时长门控 | 产品流程锁定 |
| Grider | PNG manifest、分层合成和缓存 | P0 | idle/listen/talk 可跑 | 首批分层资产 |
| Grider | 屏幕长按、主 LLM、预录魔法音频、猫娘声线 TTS 和 fallback | P0 | 剪影显现→第一轮 JSON→闲聊→四段 cue/观察→收尾 | 网关、声线服务和四段 WAV |
| Grider | Qwen3.5-Omni 候选感知 adapter 和最小 JSON | P0 | 音频/视频→Chat Completions→PerceptionResult→下一主 LLM turn | 最小 TurnResponse |
| Grider | MoodPresentationResolver | P0 | mood_profiles_v1、动画/猫耳组合映射与状态覆盖 | 动画资产、ear_actions_v1 |
| Grider | BLE client、DOA 事件和 pose 映射 | P0 | 手机到底座闭环 | 固件协议 |
| Grider | CameraX 按需图片/最长 10 秒视频 | P0 | 跟随 observation 闭环 | 专用模型接入 |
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
| 7/23 / Build Day 1 | 软件和资产骨架，屏幕长按第一轮闭环 | 主舞台、剪影/显现、循环状态机、idle/listen/talk、长按→主 LLM JSON→猫娘声线 TTS、BLE PING |
| 7/24 / Build Day 2 | 按需传感器、萌萌魔法、转向和猫耳集成 | 麦克风/摄像头路由、四段预录 cue、跟随 observation/重试、左中右定位、耳朵 pose |
| 7/25 / Build Day 3 | 隐私门控、兜底、全链路稳定 | P0 全通、Demo mode、断网/权限/无 BLE 降级、三次连续彩排、备用录屏 |
| 7/26 / Final Day | 只修 bug、压测、包装和演练 | 最终 APK/bin/assets/README/脚本/备件包；不加新功能 |

### 14.2 半天级执行表

| 时间 | 目标 | 必须产出 | Go / No-Go |
| --- | --- | --- | --- |
| 7/22 上午 | 统一 Water Bar 产品边界和 P0/P1 | 文档确认、owner、三条故事线 | 中午前仍争论键盘/视频/全身则由 PM 按本文直接裁决 |
| 7/22 下午 | 锁 2856×1280 画布、人设、模型 Schema/接口和硬件现状 | 标准头部图、图层清单、Turn/Perception Schema、Chat Completions 感知 contract、猫娘 TTS contract、BOM、BLE 草案 | Schema 或头部母版未锁则禁止并行扩展 |
| 7/22 晚上 | 验证最小技术尖点 | blink/剪影合成、完整 2 秒长按显现、主 LLM 严格 JSON、BLE PING、DOA 原始数据 | 任一失败，第二天首先解决，不开增强项 |
| 7/23 上午 | Android 主舞台和循环状态机 | Idle→Starting→RequestingTurn→Speaking→PlayingMagicAudio→Capturing→Perceiving 可用 mock 跑圈 | 主舞台未起来则暂停外观增强 |
| 7/23 下午 | 屏幕激活、第一轮 JSON、ASR、猫娘 TTS 和 fallback | 长按显现→角色介绍提问→自动倾听→Qwen 最小 observation→第二轮回复 | 云链路不稳则固定 mock Turn/observation + 本地 WAV |
| 7/23 晚上 | 首批 PNG 和舵机校准 | eyes/brows/mouth 可组合；电机中位/限位表 | 图层漂移则回母版重新拆件；硬件抖动先修供电 |
| 7/24 上午 | CameraX + Qwen3.5-Omni 候选感知服务 | 最长 10 秒跟随视频→Chat Completions→最小 observation→主 LLM 下一轮 | 视频不稳先降单张图片，协议保持不变 |
| 7/24 下午 | 左中右定位 + 转向 | 5 次测试至少 4 次进入正确扇区 | 不达标则使用三扇区预设和更高阈值，停止连续跟踪 |
| 7/24 晚上 | 四段魔法、BLE 猫耳和总集成 | 选好饮料→长按→询问心情与选择→闲聊→四段 cue/观察→最终 JSON 结束 | 猫耳异常不得阻塞 App；底座必须安全 STOP |
| 7/25 上午 | Demo mode、安静模式和隐私/次数门控 | mock turn/observation；相机/麦克风指示与取消；12 turn/8 camera/240 秒上限 | P0 不稳则砍表情长尾，不删协议主链 |
| 7/25 下午 | 故障注入和连续彩排 | 断网、非法 JSON、Qwen 感知超时、猫娘 TTS 超时、权限拒绝、BLE 断连均可闭环 | 两处以上断点则继续 cut P1 和复杂动画 |
| 7/25 晚上 | 冻结、录屏、打包 | APK、稳定版固件、资产包、完整备用视频 | 20:00 后 No new features |
| 7/26 全天 | 压测、讲稿、设备整理 | 最终包、备份包、校准表、现场 SOP | 只允许 bug fix、参数和文案微调 |

### 14.3 硬 Cutline

| 截止点 | 若未完成 | 立即裁剪/降级 |
| --- | --- | --- |
| 7/23 22:00 | 主舞台或长按→第一轮 JSON→TTS→麦克风未通 | 砍复杂声源追踪和 P1 外观；保留剪影长按和逐轮 JSON |
| 7/24 12:00 | PNG 核心层仍明显漂移 | 固定 face/hair，只保留 eyes + mouth + brows 三个动态层 |
| 7/24 18:00 | 声源定位未达三扇区稳定性 | Demo 使用已知站位和单次方向采样；禁止会话中追踪 |
| 7/24 23:00 | 转向机构或猫耳有安全/供电问题 | 底座锁中位；保留一组低幅猫耳动作，不能带病旋转 |
| 7/25 14:00 | 最长 10 秒视频采集/理解不稳定 | 降为单张图片 + 同一个 prompt；仍保留摄像头调度和 observation 回填 |
| 7/25 20:00 | 任一增强功能不稳定 | 删除增强功能并冻结；最终只保稳定故事线 |

---

## 15. Demo 方案

### 15.1 推荐 2 分钟现场脚本

1. 先展示横屏剪影待机：剪影明暗呼吸，居中猫咪指纹等待触摸，实体猫耳放松。
2. 演示者先选好饮料，再按住猫咪指纹触点；角色在完整 2 秒内随同心波纹从中心连续径向显现，完成后才建立 session。
3. 主 LLM 第一份 JSON 让猫娘简短介绍自己，并同时询问“你今天感觉怎么样，选了什么饮料？”，随后打开麦克风。
4. 演示者回答：“我刚修好一个拖了两天的 bug，选了柠檬茶。”猫娘可简短闲聊，然后自然说出萌萌魔法引导语。
5. JSON 依次选择 `moemoe`、`nyanya`、`oishikunare`、`moemoekyuun`；每次先播放本地预录 WAV，再同时录音和录制 1 至 10 秒视频。
6. 演示者第一次故意不跟 `nyanya`；感知 observation 判定未跟随，主 LLM 鼓励后再次返回 `magic_audio="nyanya"`。
7. 演示者完成重试和剩余两段；说明顺序与重试由 system prompt 指导 LLM，客户端只校验 JSON 并执行 cue。
8. 主 LLM 最终 JSON 自然收尾并设 `magic_audio=null`、`end=true`、`next_input=null`，不生成饮料名称。
9. 猫耳放松，App 清理媒体并回到呼吸剪影与猫咪指纹触点待机。

不要在开场先讲技术栈。先让评委看到“它听见、转向并完成一次完整魔法互动”，再解释 PNG 分层和 BLE。

### 15.2 Demo 套餐

| 套餐 | 展示内容 | 依赖 | 回退 |
| --- | --- | --- | --- |
| 最小可行 | 屏幕发起、mock Turn JSON、预录 observation、PNG 动画 | 手机、APK、本地资产/音频 | 全离线固定逐轮故事仍可演 |
| 标准 | 长按显现、左中右转向、主 LLM 闲聊、四段魔法 cue/跟随重试、Qwen 音视频理解、猫娘声线 TTS、猫耳 | 手机、底座、网络、感知/TTS 服务、四段预录 WAV、相机/麦克风权限 | 使用完整离线故事、mock observation 和本地音频 |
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
| 屏幕激活 | 剪影与触点 | 待机只显示明暗呼吸的角色剪影和居中猫咪指纹触点；不出现 Start 文字按钮 |
| 屏幕激活 | 完整 2 秒长按 | 按下立即产生同心波纹和连续径向显现，满 2 秒且整段显现完成后只建一个 session；提前释放恢复剪影且不建 session |
| Hotword | 生产禁用 | 保留实现和测试，但生产不加载模型、不 arm 麦克风、不收集检测事件 |
| 定位 | 左中右 | 安静环境 5 次至少 4 次选择正确扇区 |
| 机械 | 转向 | 3 秒内到位，不撞限位、不缠线、不倾倒 |
| Mood | 屏幕表现字段 | 主 LLM 每轮返回一个合法 mood，不含 animation/cat_ears/dock_action 等字段 |
| Mood | 屏幕映射 | 每个 mood 都由 `mood_profiles_v1` 映射到 PNG recipe |
| CatEar | 受限动作字段 | `ear_action` 只能为 null 或 30 个冻结目录 ID 之一，不接受姿态、角度、PWM 或任意命令 |
| CatEar | 故障隔离 | BLE 扫描、连接、播放或失败不得阻塞 TTS、采集和 conversation |
| 主 LLM | 第一轮 | 长按显现完成后返回合法 JSON，简短介绍角色，同时询问心情和已选饮料，设置 `magic_audio=null` 并请求麦克风 |
| 主 LLM | 每轮 Schema | 首轮、中间轮、魔法轮和结束轮都只有七个顶层字段；JSON 外无文字，系统 Prompt 内嵌 Schema |
| 魔法 | 固定 cue | 严格按 `moemoe→nyanya→oishikunare→moemoekyuun` 播放打包 WAV，不调用 TTS 生成 cue |
| 魔法 | 播放与观察 | `PlayingMagicAudio` 位于角色回复和采集之间；cue 播完才同时打开麦克风和 1 至 10 秒视频 |
| 魔法 | 重试 | observation 未确认跟随时，下一轮鼓励并选择同一 `magic_audio`；确认后才推进 |
| 传感器 | 最小字段 | 只使用 `mic_seconds`、`camera`、`camera_seconds` 和一个合并后的 `prompt`；结束轮 `next_input=null` |
| ASR 接口 | 语音闭环 | TTS 完成→打开麦克风→OpenAI-compatible Chat Completions→最小 PerceptionResult→主 LLM 下一轮回复 |
| 视频接口 | 跟随闭环 | JSON 请求 1~10 秒视频/图片→同一 Chat Completions 感知 adapter→最小 PerceptionResult→主 LLM |
| 感知候选模型 | 媒体 smoke test | Qwen3.5-Omni 候选部署的短音频、单图、最长 10 秒视频分别返回可通过 Schema 校验的 observation |
| 专用模型 | 职责隔离 | 只返回事实 observation，不生成角色回复、动画或硬件命令 |
| 猫娘 TTS | 独立声线 | `reply` 由单独训练的猫娘声线服务合成；感知模型不生成或提供播放音频 |
| 猫娘 TTS | 降级 | 声线服务超时后退预录猫娘 WAV，再失败则只显示字幕，不得切换到其他声线 |
| Conversation | 结束 | `end=true`、`magic_audio=null` 且 `next_input=null` 后停止采集、清理媒体，并立即回到带指纹的剪影待机 |
| Conversation | 本地上限 | 第 12 turn、第 8 次相机采集或 240 秒时拒绝新采集并安全收尾 |
| AI | 非法 Schema | 非法字段、多句 reply 或缺失 `next_input.prompt` 被拒绝并走本地 Turn JSON |
| 静音 | quiet | 用户要求安静后不再播放 TTS |
| fallback | 断网 | 能返回一句本地收尾并结束 conversation，不生成饮料名称 |
| fallback | BLE 断连 | App 会话继续，不崩溃、不无限等待 |
| 隐私 | 数据清理 | 会话结束后临时音频/图片被删除 |
| 稳定性 | 连续演示 | 标准脚本连续运行 3 次不崩溃、不重启 |

### 16.2 性能验收

| 指标 | 目标 | 硬上限/动作 |
| --- | ---: | --- |
| 触点按下到径向波纹反馈 | < 100 ms | 反馈缺失时取消本次激活 |
| 长按激活阈值 | 1 s | 提前释放不得建 session |
| 本地图层切换 | < 100 ms | 200 ms 后退回 idle/static |
| 声源方向决策 | < 1.5 s | 2 s 后不转向 |
| 底座到位 | < 2 s | 3 s 后 STOP |
| 主 LLM 每轮 JSON | < 5 s | 8 s 本地 Turn JSON |
| Qwen 感知 observation | < 5 s | 8 s failed observation |
| 猫娘声线 TTS 首声 | < 3 s | 5 s 预录猫娘 WAV/字幕 |
| 会话完整时长 | 60 至 180 s | 240 s 强制收尾 |
| 连续运行 | 20 min | 无内存持续增长、无舵机过热/抖动 |

### 16.3 必测环境

- 安静房间、真实茶水间水流噪声、多人交谈背景。
- 长按完成、1999 ms 提前释放、快速重复点击、指针移出/取消，以及停止后立即再次长按。
- 生产配置验证 hotword 模型未加载、麦克风未因待机 arm、检测 flow 未收集；保留的 hotword 单元测试继续运行。
- 用户位于左、中、右三个扇区，不同音量各至少 5 次。
- 正常网络、弱网、断网、主 LLM 非法/多句 JSON、Qwen 感知端点非法 observation、猫娘 TTS 超时。
- OpenAI-compatible 感知端点分别测试短音频、单图、最长 10 秒视频和音视频联合输入；记录部署端实际支持的 content 编码，防止只验证文本请求。
- 猫娘声线 TTS 分别测试正常合成、空文本拒绝、超长文本拒绝、超时降级和静音时不发请求。
- 麦克风 only、摄像头 only、二者同时启用和 `end=true` 四类 JSON 分支。
- 四个 `magic_audio` 枚举、魔法轮缺麦克风、缺视频、结束轮带 cue，以及 `nyanya` 未跟随后的同 cue 重试。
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
| 长按误触、重复建 session 或显现动画跳变 | 中 | 高 | Grider/Malia | 完整 2 秒单调进度、释放取消、session generation 门控、Compose UI 测试 |
| 语音在水流声中识别差 | 高 | 高 | Grider/Malia | 近场站位、VAD、短句提示、no_input observation、本地故事 fallback |
| 声源定位被反射/多人干扰 | 高 | 高 | 七月雨 | 三扇区、置信度阈值、单次锁定、不持续追踪、已知 Demo 站位 |
| 底座转向缠线/倾倒 | 中 | 高 | 七月雨 | 物理/软件限位、配重、缓启动、总行程限制、STOP |
| 舵机供电不足或发热 | 中 | 高 | 七月雨 | 独立供电、峰值余量、动作错峰、10 分钟长稳测试 |
| BLE 掉线 | 高 | 中 | Grider/七月雨 | 演示前配对、自动重连、动作失败不阻塞会话 |
| 双模型累计延迟/非法 JSON | 中 | 高 | Grider | 每段 8 秒硬超时、双重 schema、failed observation、本地 Turn JSON |
| “OpenAI-compatible”端点的音频/视频格式不一致 | 中 | 高 | Grider | `PerceptionProviderAdapter` 隔离差异；对目标部署做音频/单图/最长 10 秒视频 smoke test；模型 ID 配置化 |
| 主 LLM 反复请求传感器 | 中 | 高 | Grider | 12 turn/8 camera/240 秒本地上限；结束轮强制关闭传感器 |
| 主 LLM 跳过 cue 或失败后推进 | 中 | 高 | Grider/Malia | system prompt 冻结顺序/重试规则；history 保留 `magic_audio` 和 observation；离线故事覆盖失败重试 |
| 预录魔法 WAV 缺失或不可播放 | 低 | 高 | Grider/Malia | 四个 canonical asset ID、构建时 WAV 头测试、共用音频 owner、失败安全收尾 |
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
| 长按没有进入会话 | 触点事件、2 秒计时或 UI/controller 生命周期异常 | 重新抬手并完整长按 2 秒；切完整离线 Demo，不现场启用 hotword |
| 设备听见自己反复开麦 | TTS suppress/状态门失效 | 立即关闭自动采集，切手动逐轮 Demo 配置 |
| 听不清 | 权限、VAD、水流噪声、音频 perception 超时 | 关闭水流，靠近说短句；失败后启用预录输入 |
| 主 LLM JSON 被拒绝 | 多句回复、七字段缺失、非法 `ear_action`、非法 `magic_audio` 或枚举错误 | 使用本地最小 TurnResponse，不把原始输出交给客户端 |
| 魔法 cue 不播放 | 资产缺失、WAV 非法、播放器或 audio focus 失败 | 切离线故事并检查 `assets/magic/` 四个 canonical WAV；不跳 cue |
| 用户没跟上却跳到下一句 | observation 不明确或 prompt/history 漂移 | 终止本轮并重启离线标准故事；不要在现场手改 cue 顺序 |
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
| 屏幕激活形态 | 明暗呼吸剪影 + 居中猫咪指纹触点；持续完整 2 秒径向波纹显现，完成后启动 | Grider/Malia | 已锁定 |
| Hotword 兼容代码 | 保留实现与测试，生产固定 `HOTWORD_ACTIVATION_ENABLED=false` | Grider/Malia | 已锁定 |
| 魔法音频 ID/顺序 | `moemoe→nyanya→oishikunare→moemoekyuun`；使用打包的四段 WAV | Grider/Malia | 已锁定 |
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

项目成功不以功能数量或模型参数衡量，而以一个陌生体验者是否能自然完成下面这条链路衡量：

> **用户先选好饮料，按住猫咪指纹触点让角色从呼吸剪影径向显现 → 第一份七字段 JSON 经独立猫娘声线 TTS 完成介绍，并用受限 `ear_action` 并发驱动实体猫耳，同时询问心情和已选饮料并打开麦克风 → 主 LLM 根据回答继续闲聊或进入萌萌魔法 → 四段本地预录 cue 各自在播放后通过音视频 observation 确认跟随，失败时重试同一 cue → 最终 JSON 以 `magic_audio=null`、`end=true` 结束 conversation 并回到剪影。**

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
