<div align="center">

# ⚔️ STS-SDK

**面向 AI 与强化学习的《杀戮尖塔》本地控制接口与实时决策看板** ✨

![Java 8](https://img.shields.io/badge/Java-8-orange?style=flat-square)
![ModTheSpire](https://img.shields.io/badge/ModTheSpire-3.x-red?style=flat-square)
![BaseMod](https://img.shields.io/badge/BaseMod-5.x-blue?style=flat-square)
![Python 3](https://img.shields.io/badge/Dashboard-Python%203-3776AB?style=flat-square)

</div>

---

## 🎯 这是什么

这是一个为《杀戮尖塔》打造的本地 HTTP 控制 Mod，搭配了一个轻量 Web 实时可视化看板。

如果你在 Python 里训练了自己的打牌 AI，可以用它直接接管真实游戏客户端，边跑实机、边在浏览器和游戏画面里同步观察模型的胜率判断与出牌思路。

### ✨ 主要能力

- 🎮 **全流程局内控制**：覆盖战斗出牌、药水、结束回合、选牌弹窗、奖励、大地图选路、事件、篝火、商店与自动开局。
- ⏱️ **同步步进交互**：动作发出去后会自动等游戏动画结算完成，直接返回下一个稳定局面，贴合强化学习环境的 `step` 节奏。
- 👁️ **完整局面观测**：实时导出玩家、手牌、各牌堆、敌方意图与状态、遗物、药水、大地图结构及当前界面可选项。
- 📊 **双层实时可视化**：浏览器看板负责展示胜率曲线、Top-K 动作概率与人工接管控制，游戏窗口左上角同步显示精简 HUD。

---

## 🧩 整体架构

```mermaid
flowchart LR
    A[🤖 Python AI] <--> B[📊 Web 决策看板<br/>:9192]
    A <--> C[🔌 STS-SDK Mod<br/>:9191]
    B <--> C
    C <--> D[⚔️ 杀戮尖塔]

    style A fill:#1e293b,stroke:#a78bfa,color:#f8fafc
    style B fill:#1e293b,stroke:#38bdf8,color:#f8fafc
    style C fill:#1e293b,stroke:#34d399,color:#f8fafc
    style D fill:#1e293b,stroke:#f59e0b,color:#f8fafc
```

---

## 🚀 快速开始

### 1️⃣ 编译并安装 Mod

需要 **JDK 1.8**、**Maven**，以及已安装 **ModTheSpire** 和 **BaseMod** 的游戏本体。

在 `pom.xml` 中将 `<sts.lib.dir>` 指向本机存放 `ModTheSpire.jar`、`BaseMod.jar`、`desktop-1.0.jar` 的目录，然后执行：

```bash
mvn clean package
```

将生成的 `target/stsmymod.jar` 放进 `SlayTheSpire/mods/` 目录。

### 2️⃣ 启动游戏

打开 ModTheSpire，勾选 **BaseMod** 与 **STS-SDK** 后点击 Play。游戏启动后会自动在本地 `9191` 端口开启服务。

### 3️⃣ 打开实时决策看板

看板基于 Python 3 标准库运行，无需安装额外依赖：

```bash
python dashboard/server.py
```

启动后在浏览器访问 `http://127.0.0.1:9192` 即可。顶部显示绿色在线状态后，可以直接在网页里操作游戏，或点击「✨ 模拟 AI 决策」预览胜率曲线与游戏内 HUD 联动。

---

## 📡 接口速览

### 🕹️ 游戏控制 — `http://127.0.0.1:9191`

- `GET /ping` — 检测连接状态
- `GET /api/state` — 获取当前完整局面与可执行命令
- `POST /api/step` — 执行动作并等待动画结束后返回下一状态
- `POST /api/overlay` — 更新游戏左上角悬浮提示

```bash
# 出牌示例
curl -X POST http://127.0.0.1:9191/api/step \
  -H "Content-Type: application/json" \
  -d '{"cmd": "play_card", "card_index": 0, "target_index": 0}'
```

常用命令：`play_card`、`use_potion`、`discard_potion`、`end_turn`、`choose_hand_cards`、`choose_grid_cards`、`claim_reward`、`choose_card_reward`、`skip_card_reward`、`choose_boss_relic`、`choose_map_node`、`choose_event`、`choose_campfire`、`open_shop`、`shop_buy`、`shop_purge`、`open_chest`、`proceed`、`cancel`、`start_run`、`return_to_menu`。

### 🧠 AI 看板推送 — `http://127.0.0.1:9192`

- `POST /api/ai_decision` — 推送胜率估计与 Top-K 动作分布，并自动同步游戏内 HUD
- `POST /api/control/consume_step` — 查询网页端的暂停、单步、人工接管与出牌延迟设置

```json
{
  "mode": "RL_AGENT",
  "win_prob": 0.684,
  "chosen_action": "Bash -> Cultist",
  "top_actions": [
    { "label": "Bash -> Cultist", "prob": 0.62, "q": 0.41 },
    { "label": "Strike -> Cultist", "prob": 0.28, "q": 0.18 },
    { "label": "End Turn", "prob": 0.10, "q": -0.35 }
  ]
}
```

---

## 📁 目录一览

```text
STS-SDK/
├── pom.xml              # Maven 构建配置
├── src/main/            # Mod 源码与元数据
└── dashboard/           # Web 实时决策可视化看板
```

---

## 💡 提示

- ☕ 编译时请务必使用 JDK 1.8，其他版本容易出现兼容性问题。
- 🔒 所有服务默认仅绑定 `127.0.0.1`，仅限本机访问。
- ⚡ 建议在游戏设置中开启快速模式，实机运行会更流畅。
