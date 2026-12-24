<div align="center">

# ⚔️ STS-SDK (Sim-to-Real Bridge & AI Cockpit)

**面向强化学习 / AI Agent 的《杀戮尖塔》本地 HTTP 控制 Mod 与双层实时决策可视化看板**

![Java](https://img.shields.io/badge/Java-8-orange?logo=openjdk&logoColor=white)
![ModTheSpire](https://img.shields.io/badge/ModTheSpire-3.x-red)
![BaseMod](https://img.shields.io/badge/BaseMod-5.x-blue)
![Python](https://img.shields.io/badge/Dashboard-Python%203%20StdLib-3776AB?logo=python&logoColor=white)
![Protocol](https://img.shields.io/badge/API-HTTP%20%2F%20JSON-34d399)

*将异步动画驱动的真实《杀戮尖塔》封装为线程安全、同步步进（`step -> next_state`）的 Sim-to-Real 实机环境，并内置零依赖 Web 决策驾驶舱与游戏内悬浮 HUD。*

</div>

---

## ✨ 核心特性

- **🔒 主线程同步安全**：通过 BaseMod `PostUpdateSubscriber` 与 `MainThreadDispatcher`，将所有 HTTP 读写请求安全调度至 LibGDX 游戏主线程执行，彻底避免跨线程读写导致的 `ConcurrentModificationException` 与脏状态。
- **🎮 100% 游戏原生管线**：
  - 出牌严格经过 `canUse(p, target)` 校验并通过原生 `CardQueueItem` 入队（完整保留升级、消耗、能力、X 费卡、遗物/能力/怪物计数监听）；
  - 药水支持指定敌方投掷目标，通过 `topPanel.destroyPotion()` 保持定长药水槽位并触发遗物钩子；
  - 结束回合调用原生 `endTurnButton.disable(true)`。
- **⏱️ 同步步进接口（`POST /api/step`）**：内置 `ready_for_command` 精确就绪判定（检测动作队列、出牌队列、敌方首回合意图初始化、过场淡入淡出），支持阻塞等待动画结算完成后直接返回下一稳定状态快照。
- **🗺️ 全流程状态机覆盖**：不仅支持战斗主界面，还完整覆盖手牌选牌（`HAND_SELECT`）、网格选牌（`GRID`）、战后奖励、3 选 1 选卡（含唱歌碗/跳过）、Boss 遗物、大地图拓扑选路、事件（含涅奥开局祝福）、篝火、商店购买/删牌、宝箱，以及自动开局（支持指定角色、进阶、固定 Seed）。
- **📊 双层实时决策可视化**：
  - **第一层（游戏内 HUD）**：通过 BaseMod `RenderSubscriber` 在游戏窗口左上角渲染 AI 胜率与当前决策；
  - **第二层（Web 实时决策驾驶舱）**：零第三方依赖的 Python 本地服务（`dashboard/`），提供实时战斗/大地图交互舞台、WinProb/Value 曲线、Top-K 动作概率条、Sim-to-Real 对齐监控，以及 **暂停 / 单步 / 人工接管 / 出牌延迟滑块** 控制。
- **📦 零依赖冲突打包**：通过 `maven-shade-plugin` 将 NanoHTTPD 与 Gson 完整重定位至 `com.example.stssdk.shaded.*`，彻底避免与游戏本体 `desktop-1.0.jar` 或其他 Mod 的版本冲突。

---

## 🏗️ 系统架构

```mermaid
flowchart LR
    subgraph Agent["Python RL / AI Agent"]
        M["策略/价值网络\n(Adapter + Action Mask)"]
    end

    subgraph Dashboard["Web 实时决策看板 (127.0.0.1:9192)"]
        S["dashboard/server.py\n(代理 + 决策遥测 + 控制开关)"]
        UI["浏览器驾驶舱 UI\n(曲线 / Top-K / 地图 / 操控)"]
        S <--> UI
    end

    subgraph Game["真实《杀戮尖塔》客户端 + STS-SDK Mod (127.0.0.1:9191)"]
        HTTP["SDKServer (NanoHTTPD)"]
        DISP["MainThreadDispatcher\n(PostUpdateSubscriber)"]
        CORE["StateReader & Bridge\n(原生管线 / 全界面状态机)"]
        HUD["OverlayRenderer\n(游戏内左上角 AI HUD)"]
        HTTP --> DISP --> CORE
        HTTP --> HUD
    end

    M -- "POST /api/ai_decision\nPOST /api/control/consume_step" --> S
    S -- "自动同步 HUD\n/sdk/* 代理" --> HTTP
    M -- "GET /api/state\nPOST /api/step" --> HTTP
```

---

## 🚀 快速开始

### 1. 环境准备
- **Java**：JDK **1.8**（ModTheSpire 仅支持 Java 8）
- **构建工具**：Maven 3.x
- **游戏前置**：《杀戮尖塔》已安装 **ModTheSpire** 与 **BaseMod**
- **Web 看板**：Python 3.8+（仅使用标准库，无需 `pip install`）

### 2. 编译与部署 Mod
1. 将游戏依赖 `ModTheSpire.jar`、`BaseMod.jar`、`desktop-1.0.jar` 放到同一目录，并在 `pom.xml` 中修改 `<sts.lib.dir>` 为你的实际路径：
   ```xml
   <sts.lib.dir>C:/Users/你的用户名/.m2/repository/com/evacipated/cardcrawl</sts.lib.dir>
   ```
2. 使用 JDK 1.8 编译打包：
   ```bash
   mvn clean package
   ```
3. 将生成的 `target/stsmymod.jar` 复制到游戏目录的 `SlayTheSpire/mods/` 文件夹中。

### 3. 启动服务端与前端可视化看板
1. **启动游戏服务端（端口 `9191`）**：打开 **ModTheSpire**，勾选 `BaseMod` 与 `STS-SDK (S2R)`，点击 **Play** 启动游戏（建议在游戏设置中开启「快速模式」）。
2. **启动 Web 看板服务端（端口 `9192`）**：
   ```bash
   python dashboard/server.py --port 9192 --sdk-url http://127.0.0.1:9191
   ```
3. **打开前端页面**：在浏览器中访问 **`http://127.0.0.1:9192`**。
   > 左上角显示绿色 **`LIVE · 9191`** 即表示已连通真实游戏。在接入你的 RL 模型前，可以点击右上角 **「✨ 模拟 AI 决策」** 按钮体验双层可视化与游戏内 HUD 同步效果。

---

## 📡 API 参考文档

STS-SDK 默认绑定 **`http://127.0.0.1:9191`**（可通过 `-Dstssdk.port=` 或环境变量 `STSSDK_PORT` 修改）。所有响应均为 UTF-8 JSON，且已启用本地 CORS 头。

### 1. 查询接口（GET）

| 路径 | 说明 | 主菜单可用 |
| :--- | :--- | :---: |
| `GET /ping` | 健康检查，返回 `in_game` / `ready_for_command` / `screen_type` | ✅ |
| `GET /api/ready` | 轻量轮询当前是否处于可接收命令的稳定状态 | ✅ |
| `GET /api/state` | **完整 S2R 状态快照**（玩家、牌堆、怪物意图与 Buff、遗物、药水、地图、当前弹窗可选项） | ✅ |
| `GET /api/player` | 玩家 HP、格挡、当前剩余能量、上限能量、金币、Powers | 局内 |
| `GET /api/hand` | 手牌列表（含 `cost_for_turn`、动态 `damage`/`block`、`is_playable`、`requires_target`） | 局内 |
| `GET /api/drawpile` / `/api/discardpile` / `/api/exhaustpile` | 抽牌堆 / 弃牌堆 / 消耗堆完整卡牌列表 | 局内 |
| `GET /api/deck` | 主牌组 `masterDeck` 及局内各牌堆汇总 | 局内 |
| `GET /api/monsters` | 怪物列表（含 `index`、修正后 `intent_dmg`、`intent_hits`、`half_dead`、`powers`） | 局内 |
| `GET /api/relics` / `/api/potions` / `/api/map` | 遗物（含 `counter`）/ 药水（含槽位与可用性）/ 完整大地图拓扑 | 局内 |

### 2. 控制接口（POST）

推荐使用 **`POST /api/step`**（默认 `wait_ready: true`），执行动作后自动等待动画结算并返回下一稳定状态 `state`；如需非阻塞执行，可传 `"wait_ready": false` 或请求 `POST /api/command`。

| 分类 | `cmd` | 核心参数示例 | 说明 |
| :--- | :--- | :--- | :--- |
| **战斗** | `play_card` | `{"cmd":"play_card","card_index":0,"target_index":0}` | 原生管线出牌（也兼容 `uuid`/`targetId`） |
| | `use_potion` | `{"cmd":"use_potion","slot_index":0,"target_index":0}` | 使用药水（投掷类传 `target_index`） |
| | `discard_potion` | `{"cmd":"discard_potion","slot_index":0}` | 丢弃指定槽位药水 |
| | `end_turn` | `{"cmd":"end_turn"}` | 结束当前玩家回合 |
| **战斗弹窗** | `choose_hand_cards` | `{"cmd":"choose_hand_cards","indices":[0]}` | 手牌选择弹窗（弃牌/消耗/武装升级等） |
| | `choose_grid_cards` | `{"cmd":"choose_grid_cards","indices":[0]}` | 网格选牌弹窗（全息影像/头槌/篝火升级/商店删牌） |
| **战后奖励** | `claim_reward` | `{"cmd":"claim_reward","index":0}` | 领取金币/遗物/药水或打开选卡奖励 |
| | `choose_card_reward` | `{"cmd":"choose_card_reward","index":0}` | 选择第 `index` 张奖励卡 |
| | `skip_card_reward` | `{"cmd":"skip_card_reward","bowl":false}` | 跳过选卡（`bowl: true` 使用唱歌碗） |
| | `choose_boss_relic` / `skip_boss_relic` | `{"cmd":"choose_boss_relic","index":0}` | 选择或跳过 Boss 遗物 |
| **局外探索** | `choose_map_node` | `{"cmd":"choose_map_node","index":0}` | 走大地图节点（也支持 `x`/`y` 或 `"boss":true`） |
| | `choose_event` | `{"cmd":"choose_event","index":0}` | 选择事件/涅奥对话按钮 |
| | `choose_campfire` | `{"cmd":"choose_campfire","index":0}` | 篝火回血/锻造升级等 |
| | `open_shop` / `shop_buy` / `shop_purge` | `{"cmd":"shop_buy","category":"colored_card","index":0}` | 商店买卡/遗物/药水/删牌（`colored_card`/`colorless_card`/`relic`/`potion`） |
| | `open_chest` / `proceed` / `cancel` | `{"cmd":"proceed"}` | 开宝箱 / 点击前进 / 关闭返回 |
| **自动化** | `start_run` | `{"cmd":"start_run","character":"IRONCLAD","ascension":0,"seed":"ABC123"}` | 从主菜单一键开局（支持固定种子与仿真器对拍） |
| | `return_to_menu` | `{"cmd":"return_to_menu"}` | 结算或中途返回主菜单 |
| **游戏内 HUD** | `POST /api/overlay` | `{"lines":["STS AI [ACTIVE]","WinProb: 68.4%"]}` | 渲染/清空（`{"clear":true}`）游戏左上角悬浮提示 |

---

## 🤖 Python RL Agent 对接看板示例

将训练好的 Python 模型接入实机控制与双层可视化，只需在推理循环中调用以下三个接口：

```python
import time
import urllib.request
import json

SDK = "http://127.0.0.1:9191"
DASH = "http://127.0.0.1:9192"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))  # 绕过系统代理

def post_json(url, data):
    req = urllib.request.Request(
        url,
        data=json.dumps(data).encode("utf-8"),
        headers={"Content-Type": "application/json; charset=utf-8"},
        method="POST",
    )
    with OPENER.open(req, timeout=15) as resp:
        return json.loads(resp.read().decode("utf-8"))

# 1. 检查看板控制开关（暂停 / 单步 / 人工接管 / 延迟）
ctrl = post_json(f"{DASH}/api/control/consume_step", {})
if not ctrl["allowed"]:
    time.sleep(0.1)
else:
    # 2. 推送模型预测结果到 Web 看板（自动同步游戏内左上角 HUD）
    post_json(f"{DASH}/api/ai_decision", {
        "mode": "RL_AGENT",
        "win_prob": 0.684,
        "value": 0.368,
        "chosen_action": "play_card(Bash -> Cultist)",
        "floor": 14,
        "turn": 2,
        "screen_type": "COMBAT",
        "latency_ms": 9,
        "top_actions": [
            {"label": "Bash -> Cultist", "prob": 0.62, "q": 0.41},
            {"label": "Strike -> Cultist", "prob": 0.28, "q": 0.18},
            {"label": "End Turn", "prob": 0.10, "q": -0.35},
        ],
        "s2r_warnings": []
    })

    # 3. 向真实游戏下发动作并阻塞等待下一稳定状态
    res = post_json(f"{SDK}/api/step", {
        "cmd": "play_card",
        "card_index": 1,
        "target_index": 0,
        "wait_ready": True,
    })
    next_state = res["state"]
    time.sleep(ctrl["control"]["speed_ms"] / 1000.0)
```

---

## 📁 项目结构

```text
STS-SDK/
├── pom.xml                                        # Maven 配置（JDK 8 + NanoHTTPD/Gson Shade 重定位）
├── src/main/
│   ├── resources/ModTheSpire.json                 # Mod 元数据配置
│   └── java/com/example/stssdk/
│       ├── SDKEntry.java                          # Mod 入口（PostInitialize / PostUpdate / Render）
│       ├── server/SDKServer.java                  # NanoHTTPD 本地 HTTP 服务（UTF-8 + CORS）
│       ├── core/
│       │   ├── MainThreadDispatcher.java          # 游戏主线程同步调度队列
│       │   ├── StateReader.java                   # 全状态机识别与 ready_for_command 判定
│       │   ├── Serializer.java                    # S2R 完整游戏对象 JSON 序列化
│       │   ├── Bridge.java                        # 战斗/弹窗/奖励/地图/商店/开局统一执行桥接
│       │   ├── CommandExecutor.java               # 命令分发与 wait_ready 同步步进
│       │   ├── OverlayRenderer.java               # 游戏内左上角 AI HUD 渲染器
│       │   └── ReflectionUtil.java                # 带缓存的 STS 私有字段/方法反射工具
│       └── action/
│           ├── PlayCardByUuidAction.java          # 原生 CardQueueItem 出牌校验与入队
│           ├── UsePotionAction.java               # 原生药水使用/投掷/丢弃
│           └── EndTurnAction.java                 # 原生结束回合触发
└── dashboard/                                     # 零依赖 Web 实时决策可视化看板
    ├── server.py                                  # Python 标准库后端（SDK 代理 + 遥测 + 控制开关）
    ├── index.html                                 # 双栏驾驶舱页面结构
    ├── styles.css                                 # 暗黑主题样式
    └── app.js                                     # 实时交互舞台 / SVG 地图 / 胜率曲线 / Top-K 策略图
```

---

## ⚠️ 注意事项 & 常见问题

- **必须使用 JDK 8 编译**：如本机默认 `JAVA_HOME` 指向 JRE 或高版本 JDK，请在编译前将 `JAVA_HOME` 临时切换为 JDK 1.8。
- **仅限本地访问**：SDK 与看板均默认仅监听 `127.0.0.1`，不对外网暴露。
- **Windows 系统代理提醒**：如果本机开启了全局/系统代理，Python 客户端请使用 `urllib.request.ProxyHandler({})` 或 `requests` 禁用代理直连 `127.0.0.1`（`dashboard/server.py` 已内置此处理）。
- **切勿直接双击打开 `dashboard/index.html`**：请通过 `python dashboard/server.py` 启动后在浏览器访问 `http://127.0.0.1:9192`。
