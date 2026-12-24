(() => {
  const $ = (id) => document.getElementById(id);

  const state = {
    game: null,
    ai: null,
    selectedMonsterIdx: null,
    selectedMultiCards: new Set(),
    activeTab: "map",
    pollTimer: null,
    pollMs: 500,
    busy: false,
  };

  function showToast(msg, isError = false) {
    const el = $("toast");
    el.textContent = msg;
    el.className = "toast show" + (isError ? " error" : "");
    clearTimeout(showToast._t);
    showToast._t = setTimeout(() => el.classList.remove("show"), 2600);
  }

  function esc(str) {
    return String(str ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

  async function apiGet(url) {
    const resp = await fetch(url);
    return resp.json();
  }

  async function apiPost(url, body) {
    const resp = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": "application/json; charset=utf-8" },
      body: JSON.stringify(body),
    });
    return resp.json();
  }

  async function sendSdkStep(cmdPayload) {
    if (state.busy) return;
    state.busy = true;
    try {
      const res = await apiPost("/sdk/api/step", cmdPayload);
      if (res.ok === false || res.error) {
        showToast(`[${res.error_code || "ERR"}] ${res.error || "操作失败"}`, true);
      } else {
        showToast(res.message || "操作成功");
      }
      if (res.state) {
        state.game = res.state;
        renderAll();
      } else {
        await refreshOnce();
      }
    } catch (e) {
      showToast("请求 STS-SDK 失败: " + e.message, true);
    } finally {
      state.busy = false;
    }
  }

  // ===================== 数据轮询 =====================
  async function refreshOnce() {
    try {
      const [gameRes, aiRes] = await Promise.all([
        apiGet("/sdk/api/state"),
        apiGet("/api/ai_state"),
      ]);
      if (gameRes && gameRes.error_code === "SDK_UNREACHABLE") {
        renderOffline(gameRes.error);
      } else {
        state.game = gameRes;
        state.ai = aiRes;
        renderAll();
      }
    } catch (e) {
      renderOffline(e.message);
    }
  }

  function renderOffline(reason) {
    const pill = $("conn-pill");
    pill.className = "pill pill-offline";
    $("conn-text").textContent = "未连接 SDK";
    $("stage-subtitle").textContent = "无法访问 127.0.0.1:9191 (" + (reason || "游戏未启动") + ")";
  }

  function startPolling() {
    clearInterval(state.pollTimer);
    if (state.pollMs > 0) {
      state.pollTimer = setInterval(refreshOnce, state.pollMs);
    }
  }

  // ===================== 渲染总入口 =====================
  function renderAll() {
    renderTopbar();
    renderVitals();
    renderStage();
    renderTabContent();
    renderAIBrain();
    renderS2RMonitor();
    renderTimeline();
  }

  function renderTopbar() {
    const g = state.game;
    const ctrl = state.ai?.control || {};
    $("conn-pill").className = "pill pill-online";
    $("conn-text").textContent = "LIVE · 9191";
    $("screen-pill").textContent = `SCREEN: ${g.screen_type || "-"}`;

    const readyPill = $("ready-pill");
    readyPill.textContent = g.ready_for_command ? "READY: YES" : "READY: BUSY";
    readyPill.className = "pill " + (g.ready_for_command ? "pill-ready-yes" : "pill-ready-no");

    if (g.in_game) {
      $("run-meta-pill").textContent = `Act ${g.act} · F${g.floor}${g.in_combat ? " · T" + g.turn : ""}`;
      $("seed-pill").textContent = `SEED: ${g.seed || "-"}`;
    } else {
      $("run-meta-pill").textContent = "主菜单待命";
      $("seed-pill").textContent = "SEED: -";
    }

    const btnPause = $("btn-pause");
    btnPause.textContent = ctrl.paused ? "▶ 恢复 AI" : "⏸ 暂停 AI";
    btnPause.classList.toggle("active", !!ctrl.paused);

    const btnTakeover = $("btn-takeover");
    btnTakeover.textContent = ctrl.manual_takeover ? "✋ 人工接管中" : "✋ 人工接管";
    btnTakeover.classList.toggle("active", !!ctrl.manual_takeover);

    $("chk-overlay").checked = ctrl.sync_overlay !== false;
    if (ctrl.speed_ms != null) {
      $("rng-speed").value = ctrl.speed_ms;
      $("lbl-speed").textContent = `${ctrl.speed_ms} ms`;
      $("kpi-speed").textContent = `${ctrl.speed_ms}ms`;
    }
  }

  function renderVitals() {
    const g = state.game;
    if (!g || !g.in_game || !g.player) {
      $("char-name").textContent = "未开局";
      $("asc-badge").textContent = "A0";
      $("hp-bar-fill").style.width = "0%";
      $("hp-text").textContent = "-- / --";
      $("stat-energy").textContent = "- / -";
      $("stat-block").textContent = "0";
      $("stat-gold").textContent = "0";
      $("stat-piles").textContent = "0 / 0 / 0";
      $("player-powers").innerHTML = '<span class="muted">无</span>';
      $("potions-strip").innerHTML = '<span class="muted">无</span>';
      $("relics-strip").innerHTML = '<span class="muted">无</span>';
      return;
    }

    const p = g.player;
    $("char-name").textContent = p.character || g.character || "-";
    $("asc-badge").textContent = `A${g.ascension || 0}`;
    const pct = p.max_hp > 0 ? Math.max(0, Math.min(100, (p.hp / p.max_hp) * 100)) : 0;
    $("hp-bar-fill").style.width = pct.toFixed(1) + "%";
    $("hp-text").textContent = `${p.hp} / ${p.max_hp}`;
    $("stat-energy").textContent = `${p.energy} / ${p.max_energy}`;
    $("stat-block").textContent = p.block ?? 0;
    $("stat-gold").textContent = p.gold ?? 0;
    $("stat-piles").textContent = `${g.drawPileCount || 0} / ${g.discardPileCount || 0} / ${g.exhaustPileCount || 0}`;

    // Powers
    const powers = p.powers || [];
    $("player-powers").innerHTML = powers.length
      ? powers
          .map(
            (pw) =>
              `<span class="chip ${pw.type === "DEBUFF" ? "chip-debuff" : "chip-buff"}" title="${esc(pw.id)}">${esc(pw.name)} <span class="chip-badge">${pw.amount}</span></span>`
          )
          .join("")
      : '<span class="muted">无</span>';

    // Potions
    const potions = g.potions || [];
    $("potions-strip").innerHTML = potions.length
      ? potions
          .map((pt) => {
            if (pt.is_empty) {
              return `<span class="chip chip-empty">槽${pt.slot}: 空</span>`;
            }
            return `<span class="chip chip-potion" data-potion-slot="${pt.slot}" data-potion-target="${pt.target_required ? 1 : 0}" title="${esc(pt.description)}">🧪 ${esc(pt.name)}</span>`;
          })
          .join("")
      : '<span class="muted">无</span>';

    $("potions-strip").querySelectorAll("[data-potion-slot]").forEach((el) => {
      el.onclick = () => {
        const slot = Number(el.dataset.potionSlot);
        const needTarget = el.dataset.potionTarget === "1";
        const payload = { cmd: "use_potion", slot_index: slot };
        if (needTarget) {
          const t = ensureSelectedMonster();
          if (t == null) {
            showToast("请先点击选择一个存活怪物目标", true);
            return;
          }
          payload.target_index = t;
        }
        sendSdkStep(payload);
      };
    });

    // Relics
    const relics = g.relics || [];
    $("relics-strip").innerHTML = relics.length
      ? relics
          .map(
            (r) =>
              `<span class="chip chip-relic" title="${esc(r.id + ": " + r.description)}">${esc(r.name)}${r.counter >= 0 ? ` <span class="chip-badge">${r.counter}</span>` : ""}</span>`
          )
          .join("")
      : '<span class="muted">无</span>';

    // Counts for tabs
    $("cnt-master").textContent = (g.master_deck || []).length;
    $("cnt-draw").textContent = g.drawPileCount || 0;
    $("cnt-discard").textContent = g.discardPileCount || 0;
    $("cnt-exhaust").textContent = g.exhaustPileCount || 0;
  }

  function ensureSelectedMonster() {
    const monsters = state.game?.combat?.monsters || [];
    if (
      state.selectedMonsterIdx != null &&
      monsters[state.selectedMonsterIdx] &&
      monsters[state.selectedMonsterIdx].is_targetable
    ) {
      return state.selectedMonsterIdx;
    }
    const firstAlive = monsters.find((m) => m.is_targetable);
    state.selectedMonsterIdx = firstAlive ? firstAlive.index : null;
    return state.selectedMonsterIdx;
  }

  // ===================== 动态主舞台 =====================
  function renderStage() {
    const g = state.game;
    const screen = g.screen_type || "UNKNOWN";
    const titleEl = $("stage-title");
    const subEl = $("stage-subtitle");
    const actionsEl = $("stage-actions");
    const bodyEl = $("stage-body");
    actionsEl.innerHTML = "";

    // 通用顶部快捷按钮
    if (g.proceed_available) {
      actionsEl.innerHTML += `<button class="btn btn-emerald btn-xs" id="act-proceed">前进 (Proceed) →</button>`;
    }
    if (g.cancel_available) {
      actionsEl.innerHTML += `<button class="btn btn-ghost btn-xs" id="act-cancel">返回 / 关闭</button>`;
    }
    if (screen === "COMBAT") {
      actionsEl.innerHTML += `<button class="btn btn-crimson btn-xs" id="act-endturn">结束回合 (End Turn)</button>`;
    }

    if ($("act-proceed")) $("act-proceed").onclick = () => sendSdkStep({ cmd: "proceed" });
    if ($("act-cancel")) $("act-cancel").onclick = () => sendSdkStep({ cmd: "cancel" });
    if ($("act-endturn")) $("act-endturn").onclick = () => sendSdkStep({ cmd: "end_turn" });

    if (screen === "MAIN_MENU") {
      titleEl.textContent = "🏠 主菜单 · 自动化开局控制台";
      subEl.textContent = "可直接一键开启指定角色、进阶与固定种子的实机测试局";
      bodyEl.innerHTML = `
        <div class="options-list">
          <div class="option-row" style="cursor:default">
            <div>
              <strong>快速开局 (start_run)</strong>
              <div class="muted">可填固定 Seed 与 Python 仿真环境进行逐回合对拍验证</div>
            </div>
            <div style="display:flex;gap:6px;flex-wrap:wrap;align-items:center">
              <select id="start-char" class="select-sm">
                <option value="IRONCLAD">铁甲战士 (IRONCLAD)</option>
                <option value="THE_SILENT">静默猎手 (THE_SILENT)</option>
                <option value="DEFECT">故障机器人 (DEFECT)</option>
                <option value="WATCHER">观者 (WATCHER)</option>
              </select>
              <input id="start-asc" type="number" min="0" max="20" value="0" class="select-sm" style="width:62px" title="进阶等级" />
              <input id="start-seed" type="text" placeholder="随机种子 (可选)" class="select-sm mono" style="width:130px" />
              <button id="btn-start-run" class="btn btn-emerald">▶ 开启新局</button>
            </div>
          </div>
        </div>`;
      $("btn-start-run").onclick = () =>
        sendSdkStep({
          cmd: "start_run",
          character: $("start-char").value,
          ascension: Number($("start-asc").value || 0),
          seed: $("start-seed").value.trim(),
          timeout_ms: 15000,
          settle_ms: 500,
        });
      return;
    }

    if (screen === "COMBAT") {
      const targetIdx = ensureSelectedMonster();
      const monsters = g.combat?.monsters || [];
      const hand = g.combat?.hand || [];
      titleEl.textContent = `⚔ 战斗舞台 · 第 ${g.floor} 层 · 第 ${g.turn} 回合`;
      subEl.textContent = "点击怪物切换目标，点击可打出卡牌可直接实机出牌";

      const monstersHtml = monsters
        .map((m) => {
          const hpPct = m.max_hp > 0 ? Math.max(0, Math.min(100, (m.hp / m.max_hp) * 100)) : 0;
          const intentStr = formatIntent(m);
          const intentCls = m.intent?.startsWith("ATTACK")
            ? "intent-attack"
            : m.intent?.includes("DEFEND")
            ? "intent-defend"
            : m.intent?.includes("DEBUFF")
            ? "intent-debuff"
            : "intent-buff";
          const pwHtml = (m.powers || [])
            .map(
              (pw) =>
                `<span class="chip ${pw.type === "DEBUFF" ? "chip-debuff" : "chip-buff"}">${esc(pw.name)} <span class="chip-badge">${pw.amount}</span></span>`
            )
            .join("");
          return `
            <div class="monster-card ${m.is_targetable ? "" : "dead"} ${m.index === targetIdx ? "selected" : ""}" data-monster-idx="${m.index}">
              <div class="monster-top">
                <span class="monster-name">[${m.index}] ${esc(m.name)}</span>
                <span class="intent-badge ${intentCls}">${esc(intentStr)}</span>
              </div>
              <div class="monster-hp-bar">
                <div class="monster-hp-fill" style="width:${hpPct.toFixed(1)}%"></div>
                <span class="monster-hp-text">${m.hp} / ${m.max_hp}${m.block > 0 ? `  🛡${m.block}` : ""}${m.half_dead ? " (假死)" : ""}</span>
              </div>
              <div class="chip-list">${pwHtml || '<span class="muted" style="font-size:10px">无状态</span>'}</div>
            </div>`;
        })
        .join("");

      const handHtml = hand.map((c) => renderCardHtml(c, true)).join("");

      bodyEl.innerHTML = `
        <div class="section-label"><span>敌方单位（点击选中攻击目标）</span><span class="mono">当前目标索引: ${targetIdx ?? "-"}</span></div>
        <div class="monsters-grid">${monstersHtml}</div>
        <div class="section-label"><span>手牌 (${hand.length})</span><span>已打出本回合: ${g.player?.cards_played_this_turn || 0}</span></div>
        <div class="hand-grid">${handHtml || '<div class="muted">当前无手牌</div>'}</div>
      `;

      bodyEl.querySelectorAll("[data-monster-idx]").forEach((el) => {
        el.onclick = () => {
          const idx = Number(el.dataset.monsterIdx);
          if (monsters[idx]?.is_targetable) {
            state.selectedMonsterIdx = idx;
            renderStage();
          }
        };
      });

      bodyEl.querySelectorAll("[data-hand-idx]").forEach((el) => {
        el.onclick = () => {
          const idx = Number(el.dataset.handIdx);
          const card = hand[idx];
          if (!card || !card.is_playable) return;
          const payload = { cmd: "play_card", card_index: idx };
          if (card.requires_target) {
            const t = ensureSelectedMonster();
            if (t == null) {
              showToast("没有存活目标", true);
              return;
            }
            payload.target_index = t;
          }
          sendSdkStep(payload);
        };
      });
      return;
    }

    if (screen === "EVENT") {
      const ss = g.screen_state || {};
      const opts = ss.options || [];
      titleEl.textContent = `❓ 事件界面 · ${ss.event_class || "Event"}`;
      subEl.textContent = "点击任意可用选项直接推进事件";
      bodyEl.innerHTML = `<div class="options-list">${
        opts.length
          ? opts
              .map(
                (o) => `
              <div class="option-row ${o.disabled ? "disabled" : ""}" data-event-idx="${o.index}">
                <span><strong class="mono">[${o.index}]</strong> ${esc(stripColorCodes(o.label))}</span>
                <span class="tag">${o.disabled ? "不可用" : "选择"}</span>
              </div>`
              )
              .join("")
          : '<div class="empty-state compact">当前无事件按钮，可点击右上角前进</div>'
      }</div>`;
      bodyEl.querySelectorAll("[data-event-idx]").forEach((el) => {
        el.onclick = () => {
          const idx = Number(el.dataset.eventIdx);
          if (!opts[idx]?.disabled) sendSdkStep({ cmd: "choose_event", index: idx });
        };
      });
      return;
    }

    if (screen === "COMBAT_REWARD") {
      const rewards = g.screen_state?.rewards || [];
      titleEl.textContent = "🎁 战后奖励界面";
      subEl.textContent = "点击单项领取奖励，或点击右上角 Proceed 离开";
      bodyEl.innerHTML = `<div class="options-list">${
        rewards.length
          ? rewards
              .map(
                (r) => `
              <div class="option-row" data-reward-idx="${r.index}">
                <span><strong class="mono">[${r.index}]</strong> <span class="tag tag-violet">${esc(r.type)}</span> ${esc(r.text || r.relic_name || r.potion_name || "")}</span>
                <span class="btn btn-xs btn-cyan">领取</span>
              </div>`
              )
              .join("")
          : '<div class="empty-state compact">奖励已全部领取，点击右上角「前进 (Proceed)」返回大地图</div>'
      }</div>`;
      bodyEl.querySelectorAll("[data-reward-idx]").forEach((el) => {
        el.onclick = () => sendSdkStep({ cmd: "claim_reward", index: Number(el.dataset.rewardIdx) });
      });
      return;
    }

    if (screen === "CARD_REWARD") {
      const ss = g.screen_state || {};
      const cards = ss.cards || [];
      titleEl.textContent = "🃏 选卡界面 (CARD_REWARD)";
      subEl.textContent = "点击一张卡牌加入牌组，或选择跳过";
      if (ss.skip_available) {
        actionsEl.innerHTML += `<button class="btn btn-ghost btn-xs" id="act-skip-card">跳过选卡</button>`;
        $("act-skip-card").onclick = () => sendSdkStep({ cmd: "skip_card_reward", bowl: false });
      }
      if (ss.bowl_available) {
        actionsEl.innerHTML += `<button class="btn btn-amber btn-xs" id="act-bowl">唱歌碗 (+2HP)</button>`;
        $("act-bowl").onclick = () => sendSdkStep({ cmd: "skip_card_reward", bowl: true });
      }
      bodyEl.innerHTML = `<div class="hand-grid">${cards.map((c) => renderCardHtml(c, false, "reward")).join("")}</div>`;
      bodyEl.querySelectorAll("[data-reward-card-idx]").forEach((el) => {
        el.onclick = () => sendSdkStep({ cmd: "choose_card_reward", index: Number(el.dataset.rewardCardIdx) });
      });
      return;
    }

    if (screen === "HAND_SELECT" || screen === "GRID") {
      const ss = g.screen_state || {};
      const isHand = screen === "HAND_SELECT";
      const cards = isHand ? ss.hand_cards || [] : ss.cards || [];
      const need = ss.num_cards ?? 1;
      titleEl.textContent = isHand ? `✋ 手牌选择弹窗 (${ss.reason || "HAND_SELECT"})` : "🗂 网格选牌弹窗 (GRID)";
      subEl.textContent = `需要选择 ${need} 张牌（点击选中后按确认）`;
      actionsEl.innerHTML += `<button class="btn btn-emerald btn-xs" id="act-confirm-select">确认提交 (${state.selectedMultiCards.size})</button>`;
      $("act-confirm-select").onclick = () => {
        const indices = Array.from(state.selectedMultiCards);
        state.selectedMultiCards.clear();
        sendSdkStep({ cmd: isHand ? "choose_hand_cards" : "choose_grid_cards", indices });
      };
      bodyEl.innerHTML = `<div class="hand-grid">${cards
        .map((c) => renderCardHtml(c, false, "select", state.selectedMultiCards.has(c.index)))
        .join("")}</div>`;
      bodyEl.querySelectorAll("[data-select-card-idx]").forEach((el) => {
        el.onclick = () => {
          const idx = Number(el.dataset.selectCardIdx);
          if (state.selectedMultiCards.has(idx)) {
            state.selectedMultiCards.delete(idx);
          } else {
            if (need === 1 && !ss.any_number) state.selectedMultiCards.clear();
            state.selectedMultiCards.add(idx);
          }
          renderStage();
        };
      });
      return;
    }

    if (screen === "MAP") {
      const nextNodes = g.map?.next_nodes || [];
      const bossAvail = g.map?.boss_available;
      titleEl.textContent = "🗺 大地图选路";
      subEl.textContent = "点击下方可达节点（或直接点击底部大地图拓扑图中的发光节点）";
      let html = '<div class="options-list">';
      nextNodes.forEach((n) => {
        html += `<div class="option-row" data-map-idx="${n.index}">
          <span><strong class="mono">[${n.index}]</strong> 节点 (${n.x}, ${n.y}) · 类型 <span class="tag tag-violet">${esc(n.symbol)}</span></span>
          <span class="btn btn-xs btn-cyan">前往</span>
        </div>`;
      });
      if (bossAvail) {
        html += `<div class="option-row" id="act-enter-boss">
          <span><strong>👑 挑战本幕 Boss (${esc(g.map?.boss || "BOSS")})</strong></span>
          <span class="btn btn-xs btn-crimson">进入 Boss 战</span>
        </div>`;
      }
      html += "</div>";
      bodyEl.innerHTML = html;
      bodyEl.querySelectorAll("[data-map-idx]").forEach((el) => {
        el.onclick = () => sendSdkStep({ cmd: "choose_map_node", index: Number(el.dataset.mapIdx), timeout_ms: 8000 });
      });
      if ($("act-enter-boss")) {
        $("act-enter-boss").onclick = () => sendSdkStep({ cmd: "choose_map_node", boss: true, timeout_ms: 8000 });
      }
      return;
    }

    if (screen === "REST") {
      const opts = g.screen_state?.options || [];
      titleEl.textContent = "🔥 篝火休息处";
      subEl.textContent = "选择回血、锻造升级或其它遗物选项";
      bodyEl.innerHTML = `<div class="options-list">${opts
        .map(
          (o) => `<div class="option-row ${o.usable ? "" : "disabled"}" data-rest-idx="${o.index}">
            <span><strong class="mono">[${o.index}]</strong> ${esc(o.key)}</span>
            <span class="tag">${o.usable ? "可执行" : "不可用"}</span>
          </div>`
        )
        .join("")}</div>`;
      bodyEl.querySelectorAll("[data-rest-idx]").forEach((el) => {
        el.onclick = () => {
          const idx = Number(el.dataset.restIdx);
          if (opts[idx]?.usable) sendSdkStep({ cmd: "choose_campfire", index: idx });
        };
      });
      return;
    }

    if (screen === "SHOP_ROOM") {
      titleEl.textContent = "🛒 商店房间";
      subEl.textContent = "点击打开商人地毯查看商品，或直接右上角前进";
      bodyEl.innerHTML = `<div class="options-list"><div class="option-row" id="act-open-shop"><span><strong>🛍 打开商店 (open_shop)</strong></span><span class="btn btn-xs btn-amber">进入商店</span></div></div>`;
      $("act-open-shop").onclick = () => sendSdkStep({ cmd: "open_shop" });
      return;
    }

    if (screen === "SHOP") {
      const ss = g.screen_state || {};
      titleEl.textContent = `🛍 商店货架 · 金币 ${g.gold}`;
      subEl.textContent = "点击卡牌、遗物、药水购买，或使用删牌服务";
      if (ss.purge_available) {
        actionsEl.innerHTML += `<button class="btn btn-crimson btn-xs" id="act-purge">🔥 删牌 (${ss.purge_cost}G)</button>`;
        $("act-purge").onclick = () => sendSdkStep({ cmd: "shop_purge" });
      }
      const makeShopRows = (arr, cat, labelFn) =>
        (arr || [])
          .filter((x) => !x.purchased)
          .map(
            (x) => `<div class="option-row" data-shop-cat="${cat}" data-shop-idx="${x.index}">
              <span>${labelFn(x)}</span>
              <span class="tag" style="color:var(--gold)">${x.price} G</span>
            </div>`
          )
          .join("");

      bodyEl.innerHTML = `
        <div class="options-list">
          ${makeShopRows(ss.colored_cards, "colored_card", (c) => `🃏 ${esc(c.name)} <span class="muted mono">${esc(c.id)}</span>`)}
          ${makeShopRows(ss.colorless_cards, "colorless_card", (c) => `⬜ ${esc(c.name)} <span class="muted mono">${esc(c.id)}</span>`)}
          ${makeShopRows(ss.relics, "relic", (r) => `🏺 ${esc(r.name)} <span class="muted mono">${esc(r.id)}</span>`)}
          ${makeShopRows(ss.potions, "potion", (p) => `🧪 ${esc(p.name)} <span class="muted mono">${esc(p.id)}</span>`)}
        </div>`;
      bodyEl.querySelectorAll("[data-shop-cat]").forEach((el) => {
        el.onclick = () =>
          sendSdkStep({ cmd: "shop_buy", category: el.dataset.shopCat, index: Number(el.dataset.shopIdx) });
      });
      return;
    }

    if (screen === "TREASURE") {
      const open = g.screen_state?.chest_open;
      titleEl.textContent = "📦 宝箱房间";
      subEl.textContent = open ? "宝箱已打开" : "点击打开宝箱";
      bodyEl.innerHTML = open
        ? '<div class="empty-state compact">宝箱已开启，请领取奖励或点击右上角前进</div>'
        : `<div class="options-list"><div class="option-row" id="act-open-chest"><span><strong>📦 打开宝箱 (open_chest)</strong></span><span class="btn btn-xs btn-amber">打开</span></div></div>`;
      if ($("act-open-chest")) $("act-open-chest").onclick = () => sendSdkStep({ cmd: "open_chest" });
      return;
    }

    if (screen === "BOSS_REWARD") {
      const relics = g.screen_state?.relics || [];
      titleEl.textContent = "👑 Boss 遗物三选一";
      subEl.textContent = "选择一件 Boss 遗物或跳过";
      actionsEl.innerHTML += `<button class="btn btn-ghost btn-xs" id="act-skip-boss-relic">跳过遗物</button>`;
      $("act-skip-boss-relic").onclick = () => sendSdkStep({ cmd: "skip_boss_relic" });
      bodyEl.innerHTML = `<div class="options-list">${relics
        .map(
          (r) => `<div class="option-row" data-boss-relic="${r.index}">
            <div><strong>${esc(r.name)}</strong> <span class="muted mono">${esc(r.id)}</span><div class="muted" style="font-size:11px">${esc(stripColorCodes(r.description))}</div></div>
            <span class="btn btn-xs btn-amber">拿取</span>
          </div>`
        )
        .join("")}</div>`;
      bodyEl.querySelectorAll("[data-boss-relic]").forEach((el) => {
        el.onclick = () => sendSdkStep({ cmd: "choose_boss_relic", index: Number(el.dataset.bossRelic) });
      });
      return;
    }

    if (screen === "DEATH" || screen === "VICTORY") {
      titleEl.textContent = screen === "VICTORY" ? "🏆 攀塔胜利！" : "💀 本局阵亡";
      subEl.textContent = `最终抵达第 ${g.floor} 层`;
      bodyEl.innerHTML = `<div class="options-list"><div class="option-row" id="act-menu"><span><strong>返回主菜单 (return_to_menu)</strong></span><span class="btn btn-xs btn-cyan">返回主菜单</span></div></div>`;
      $("act-menu").onclick = () => sendSdkStep({ cmd: "return_to_menu" });
      return;
    }

    titleEl.textContent = `当前界面: ${screen}`;
    subEl.textContent = g.room_type || "";
    bodyEl.innerHTML = `<div class="empty-state compact">当前处于 <code>${esc(screen)}</code> 状态。</div>`;
  }

  function renderCardHtml(c, isHand, mode = "hand", selected = false) {
    const playableCls = isHand ? (c.is_playable ? "playable" : "unplayable") : "playable";
    const dataAttr =
      mode === "hand"
        ? `data-hand-idx="${c.index}"`
        : mode === "reward"
        ? `data-reward-card-idx="${c.index}"`
        : mode === "select"
        ? `data-select-card-idx="${c.index}"`
        : "";
    const costDisplay = c.free_to_play_once ? "0*" : c.cost_for_turn === -1 ? "X" : c.cost_for_turn === -2 ? "-" : c.cost_for_turn;
    const flags = [];
    if (c.exhaust) flags.push("消耗");
    if (c.ethereal) flags.push("虚无");
    if (c.retain) flags.push("保留");
    return `
      <div class="sts-card type-${esc(c.type)} ${playableCls} ${selected ? "selected-card" : ""}" ${dataAttr}>
        <div class="card-top">
          <span class="card-cost">${esc(costDisplay)}</span>
          <span class="card-title" title="${esc(c.name)}">${esc(c.name)}</span>
        </div>
        <div class="card-id">[${c.index}] ${esc(c.id)}${c.upgraded ? "+" : ""}</div>
        <div class="card-stats">
          ${c.damage > 0 ? `<span class="card-stat-dmg">⚔ ${c.damage}</span>` : ""}
          ${c.block > 0 ? `<span class="card-stat-blk">🛡 ${c.block}</span>` : ""}
          ${flags.length ? `<span class="card-stat-flag">${flags.join("·")}</span>` : ""}
        </div>
      </div>`;
  }

  function formatIntent(m) {
    if (!m || m.is_dead) return "已击杀";
    const intent = m.intent || "UNKNOWN";
    if (intent.startsWith("ATTACK")) {
      const hits = m.intent_hits > 1 ? `×${m.intent_hits}` : "";
      return `⚔ ${m.intent_dmg}${hits} (${intent.replace("ATTACK_", "+")})`;
    }
    return intent;
  }

  function stripColorCodes(s) {
    return String(s || "").replace(/#[a-z]/gi, "");
  }

  // ===================== 底部 Tabs（地图拓扑 / 牌堆 / Raw JSON） =====================
  function renderTabContent() {
    const g = state.game;
    const container = $("tab-content");
    if (!g) return;

    if (state.activeTab === "raw") {
      container.innerHTML = `<pre class="json-pre">${esc(JSON.stringify(g, null, 2))}</pre>`;
      return;
    }

    if (state.activeTab === "map") {
      renderMapSvg(container, g.map);
      return;
    }

    const pileMap = {
      deck: g.master_deck || [],
      draw: g.combat?.draw_pile || [],
      discard: g.combat?.discard_pile || [],
      exhaust: g.combat?.exhaust_pile || [],
    };
    const cards = pileMap[state.activeTab] || [];
    container.innerHTML = cards.length
      ? `<div class="hand-grid">${cards.map((c) => renderCardHtml(c, false, "view")).join("")}</div>`
      : '<div class="empty-state compact">当前牌堆为空</div>';
  }

  function renderMapSvg(container, map) {
    if (!map || !map.nodes || !map.nodes.length) {
      container.innerHTML = '<div class="empty-state compact">暂无大地图数据（进入局内后自动显示）</div>';
      return;
    }
    const maxY = Math.max(...map.nodes.map((n) => n.y), 14);
    const width = 560;
    const height = Math.max(260, (maxY + 2) * 28);
    const xPos = (x) => 45 + x * ((width - 90) / 6);
    const yPos = (y) => height - 24 - y * ((height - 48) / Math.max(1, maxY));

    const reachableSet = new Map();
    (map.next_nodes || []).forEach((n) => reachableSet.set(`${n.x},${n.y}`, n.index));
    const currKey = map.current_node ? `${map.current_node.x},${map.current_node.y}` : "";

    let edgesSvg = "";
    map.nodes.forEach((n) => {
      (n.children || []).forEach((ch) => {
        edgesSvg += `<line x1="${xPos(n.x)}" y1="${yPos(n.y)}" x2="${xPos(ch.x)}" y2="${yPos(ch.y)}" stroke="rgba(148,163,184,0.22)" stroke-width="1.5" />`;
      });
    });

    const symbolColors = {
      M: "#94a3b8",
      E: "#f87171",
      R: "#34d399",
      $: "#fbbf24",
      "?": "#a78bfa",
      T: "#38bdf8",
    };

    let nodesSvg = "";
    map.nodes.forEach((n) => {
      const key = `${n.x},${n.y}`;
      const isCurr = key === currKey;
      const reachIdx = reachableSet.has(key) ? reachableSet.get(key) : null;
      const col = symbolColors[n.symbol] || "#cbd5e1";
      const r = isCurr ? 11 : reachIdx != null ? 10 : 8;
      const stroke = isCurr ? "#34d399" : reachIdx != null ? "#38bdf8" : n.taken ? "#fbbf24" : "rgba(255,255,255,0.2)";
      const fill = isCurr ? "rgba(52,211,153,0.28)" : reachIdx != null ? "rgba(56,189,248,0.25)" : "#151d2e";
      nodesSvg += `
        <g class="${reachIdx != null && state.game?.screen_type === "MAP" ? "map-node-reachable" : ""}" ${reachIdx != null ? `data-svg-map-idx="${reachIdx}"` : ""}>
          <circle cx="${xPos(n.x)}" cy="${yPos(n.y)}" r="${r}" fill="${fill}" stroke="${stroke}" stroke-width="${isCurr || reachIdx != null ? 2.5 : 1.2}" />
          <text x="${xPos(n.x)}" y="${yPos(n.y) + 3.5}" text-anchor="middle" font-size="9" font-weight="700" fill="${col}">${esc(n.symbol || "·")}</text>
        </g>`;
    });

    container.innerHTML = `<div class="map-wrap"><svg class="map-svg" viewBox="0 0 ${width} ${height}">${edgesSvg}${nodesSvg}</svg></div>`;
    container.querySelectorAll("[data-svg-map-idx]").forEach((el) => {
      el.onclick = () => {
        if (state.game?.screen_type === "MAP") {
          sendSdkStep({ cmd: "choose_map_node", index: Number(el.dataset.svgMapIdx), timeout_ms: 8000 });
        }
      };
    });
  }

  // ===================== 右栏：AI 决策大脑 =====================
  function renderAIBrain() {
    const ai = state.ai;
    if (!ai) return;
    const dec = ai.latest_decision || {};
    const hist = ai.value_history || [];

    $("ai-mode-sub").textContent = `模式：${dec.mode || "STANDBY"}${dec.latency_ms != null ? ` · 推理耗时 ${dec.latency_ms}ms` : ""}`;
    $("kpi-steps").textContent = hist.length;

    if (dec.win_prob != null) {
      $("kpi-winprob").textContent = (dec.win_prob * 100).toFixed(1) + "%";
      $("kpi-value").textContent = dec.value != null ? (dec.value >= 0 ? "+" : "") + dec.value.toFixed(3) : "--";
      if (hist.length >= 2) {
        const diff = (hist[hist.length - 1].win_prob - hist[hist.length - 2].win_prob) * 100;
        const dEl = $("kpi-delta");
        dEl.textContent = (diff >= 0 ? "▲ +" : "▼ ") + diff.toFixed(1) + "%";
        dEl.className = "kpi-delta " + (diff >= 0 ? "up" : "down");
      } else {
        $("kpi-delta").textContent = "";
      }
    } else {
      $("kpi-winprob").textContent = "--.-%";
      $("kpi-value").textContent = "--";
      $("kpi-delta").textContent = "";
    }

    renderValueChart(hist);

    // Top-K Policy Bars
    $("chosen-action-sub").textContent = `当前决策：${dec.chosen_action || "-"}`;
    const topActions = dec.top_actions || [];
    if (!topActions.length) {
      $("policy-bars").innerHTML =
        '<div class="empty-state compact">暂无策略分布数据。点击顶部「✨ 模拟 AI 决策」可立即体验，或由 Python 模型通过 <code>POST /api/ai_decision</code> 推送。</div>';
    } else {
      $("policy-bars").innerHTML = topActions
        .map((a, idx) => {
          const probPct = Math.max(0, Math.min(100, (a.prob || 0) * 100));
          const qStr = a.q != null ? `Q=${a.q >= 0 ? "+" : ""}${Number(a.q).toFixed(2)}` : "";
          return `
            <div class="policy-row ${idx === 0 ? "top1" : ""}">
              <div class="policy-meta">
                <span class="policy-label">${idx === 0 ? "★ " : ""}${esc(a.label || "-")}</span>
                <span class="policy-nums">${qStr ? `<span>${qStr}</span>` : ""}<strong>${probPct.toFixed(1)}%</strong></span>
              </div>
              <div class="policy-track"><div class="policy-fill" style="width:${probPct.toFixed(1)}%"></div></div>
            </div>`;
        })
        .join("");
    }
  }

  function renderValueChart(hist) {
    const svg = $("value-chart");
    const W = 460, H = 135, padL = 32, padR = 10, padT = 12, padB = 18;
    const plotW = W - padL - padR;
    const plotH = H - padT - padB;

    let grid = "";
    [0, 0.5, 1.0].forEach((v) => {
      const y = padT + (1 - v) * plotH;
      grid += `<line x1="${padL}" y1="${y}" x2="${W - padR}" y2="${y}" stroke="rgba(148,163,184,0.16)" stroke-dasharray="${v === 0.5 ? "4 3" : ""}" />`;
      grid += `<text x="${padL - 5}" y="${y + 3}" text-anchor="end" font-size="9" fill="#64748b">${Math.round(v * 100)}%</text>`;
    });

    if (!hist.length) {
      svg.innerHTML = `${grid}<text x="${W / 2}" y="${H / 2 + 4}" text-anchor="middle" font-size="11" fill="#64748b">等待 AI 局面评估数据点...</text>`;
      return;
    }

    const pts = hist.map((pt, i) => {
      const x = hist.length === 1 ? padL + plotW / 2 : padL + (i / (hist.length - 1)) * plotW;
      const y = padT + (1 - Math.max(0, Math.min(1, pt.win_prob))) * plotH;
      return { x, y, pt };
    });

    const linePath = pts.map((p, i) => `${i === 0 ? "M" : "L"}${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(" ");
    const areaPath = `${linePath} L${pts[pts.length - 1].x.toFixed(1)},${(padT + plotH).toFixed(1)} L${pts[0].x.toFixed(1)},${(padT + plotH).toFixed(1)} Z`;
    const last = pts[pts.length - 1];

    svg.innerHTML = `
      <defs>
        <linearGradient id="valGrad" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="#38bdf8" stop-opacity="0.35" />
          <stop offset="100%" stop-color="#38bdf8" stop-opacity="0.02" />
        </linearGradient>
      </defs>
      ${grid}
      <path d="${areaPath}" fill="url(#valGrad)" />
      <path d="${linePath}" fill="none" stroke="#38bdf8" stroke-width="2.2" />
      <circle cx="${last.x.toFixed(1)}" cy="${last.y.toFixed(1)}" r="4" fill="#34d399" stroke="#0b0f17" stroke-width="1.5" />
    `;
  }

  function renderS2RMonitor() {
    const g = state.game || {};
    const warnings = state.ai?.s2r_warnings || [];
    $("s2r-seq").textContent = g.state_seq ?? "-";
    $("s2r-frame").textContent = g.frame ?? "-";

    const hand = g.combat?.hand || [];
    const playableCount = hand.filter((c) => c.is_playable).length;
    const aliveMonsters = (g.combat?.monsters || []).filter((m) => m.is_targetable).length;
    $("s2r-playable").textContent = g.in_combat ? `${playableCount}/${hand.length}` : "-";
    $("s2r-targets").textContent = g.in_combat ? `${aliveMonsters}` : "-";

    const cmds = g.available_commands || [];
    $("s2r-cmds").innerHTML = cmds.map((c) => `<span class="chip mono">${esc(c)}</span>`).join("");

    const badge = $("s2r-badge");
    if (warnings.length > 0) {
      badge.textContent = `${warnings.length} WARN`;
      badge.className = "tag tag-warn";
    } else {
      badge.textContent = "HEALTHY";
      badge.className = "tag tag-ok";
    }

    $("s2r-warnings").innerHTML = warnings.length
      ? warnings.slice(0, 6).map((w) => `<div class="warn-item">[#${w.step}] ${esc(w.message)}</div>`).join("")
      : '<div class="muted" style="font-size:11px">无 S2R 异常或非法动作告警</div>';
  }

  function renderTimeline() {
    const list = state.ai?.timeline || [];
    $("timeline-count").textContent = `${list.length} 条`;
    if (!list.length) {
      $("timeline-list").innerHTML = '<div class="empty-state compact">尚无操作记录</div>';
      return;
    }
    $("timeline-list").innerHTML = list
      .slice(0, 40)
      .map((it) => {
        const meta = `${it.floor != null ? "F" + it.floor : ""}${it.turn ? " T" + it.turn : ""}`.trim() || it.screen || "-";
        const probStr = it.prob != null ? `p=${(it.prob * 100).toFixed(0)}%` : "";
        return `
          <div class="tl-item mode-${esc(it.mode)} ${it.ok ? "" : "err"}">
            <div class="tl-left">
              <span class="tag">${esc(it.mode)}</span>
              <span class="muted mono">${esc(meta)}</span>
              <span class="tl-action" title="${esc(it.action)}">${esc(it.action)}</span>
            </div>
            <div class="tl-right">${probStr} ${it.ok ? "✓" : "✗"}</div>
          </div>`;
      })
      .join("");
  }

  // ===================== 模拟 AI 决策（预演双层可视化） =====================
  async function simulateAIDecision() {
    const g = state.game;
    if (!g) {
      showToast("请先连接游戏", true);
      return;
    }
    const candidates = [];
    if (g.screen_type === "COMBAT") {
      const hand = (g.combat?.hand || []).filter((c) => c.is_playable);
      const target = (g.combat?.monsters || []).find((m) => m.is_targetable);
      hand.forEach((c) => {
        const tgt = c.requires_target && target ? ` -> ${target.name}` : "";
        candidates.push({ label: `play_card(${c.name}${tgt})`, score: c.type === "ATTACK" ? 1.8 : 1.3 });
      });
      candidates.push({ label: "end_turn()", score: 0.4 });
    } else if (g.screen_type === "MAP") {
      (g.map?.next_nodes || []).forEach((n) =>
        candidates.push({ label: `choose_map_node((${n.x},${n.y}) ${n.symbol})`, score: 1.0 + Math.random() })
      );
    } else if (g.screen_type === "SHOP") {
      candidates.push({ label: "shop_purge()", score: 1.7 }, { label: "cancel() [离开商店]", score: 1.1 });
    } else {
      (g.available_commands || ["proceed"]).forEach((c) => candidates.push({ label: `${c}()`, score: 0.8 + Math.random() }));
    }

    // Softmax weights
    const exps = candidates.map((c) => Math.exp(c.score + (Math.random() - 0.5) * 0.4));
    const sum = exps.reduce((a, b) => a + b, 0) || 1;
    const topActions = candidates
      .map((c, i) => ({
        label: c.label,
        prob: Number((exps[i] / sum).toFixed(4)),
        q: Number(((exps[i] / sum) * 1.4 - 0.4).toFixed(3)),
      }))
      .sort((a, b) => b.prob - a.prob)
      .slice(0, 5);

    const hpRatio = g.player?.max_hp ? g.player.hp / g.player.max_hp : 0.6;
    const prevWp = state.ai?.latest_decision?.win_prob;
    const baseWp = prevWp != null ? prevWp + (Math.random() - 0.48) * 0.08 : 0.35 + hpRatio * 0.4;
    const winProb = Math.max(0.05, Math.min(0.97, baseWp));

    await apiPost("/api/ai_decision", {
      mode: "DEMO_SIM",
      win_prob: Number(winProb.toFixed(4)),
      chosen_action: topActions[0]?.label || "noop",
      top_actions: topActions,
      floor: g.floor,
      turn: g.turn,
      screen_type: g.screen_type,
      latency_ms: Math.floor(8 + Math.random() * 14),
    });
    await refreshOnce();
    showToast("已推送模拟 AI 决策并同步游戏内 HUD");
  }

  // ===================== 事件绑定 =====================
  function bindEvents() {
    $("btn-pause").onclick = async () => {
      const paused = !state.ai?.control?.paused;
      await apiPost("/api/control", { paused });
      await refreshOnce();
    };
    $("btn-step").onclick = async () => {
      await apiPost("/api/control", { trigger_step: true });
      await refreshOnce();
      showToast("已放行 1 步 AI 单步执行");
    };
    $("btn-takeover").onclick = async () => {
      const manual_takeover = !state.ai?.control?.manual_takeover;
      await apiPost("/api/control", { manual_takeover });
      await refreshOnce();
      showToast(manual_takeover ? "已切回人工接管模式" : "已恢复 AI 控制权");
    };
    $("chk-overlay").onchange = async (e) => {
      await apiPost("/api/control", { sync_overlay: e.target.checked });
      await refreshOnce();
    };
    $("sel-poll").onchange = (e) => {
      state.pollMs = Number(e.target.value);
      startPolling();
    };
    $("rng-speed").oninput = (e) => {
      $("lbl-speed").textContent = `${e.target.value} ms`;
    };
    $("rng-speed").onchange = async (e) => {
      await apiPost("/api/control", { speed_ms: Number(e.target.value) });
      await refreshOnce();
    };
    $("btn-sim-ai").onclick = simulateAIDecision;
    $("btn-reset-ai").onclick = async () => {
      await apiPost("/api/ai_reset", {});
      await refreshOnce();
      showToast("已清空曲线与决策记录");
    };

    document.querySelectorAll(".tab-btn").forEach((btn) => {
      btn.onclick = () => {
        document.querySelectorAll(".tab-btn").forEach((b) => b.classList.remove("active"));
        btn.classList.add("active");
        state.activeTab = btn.dataset.tab;
        renderTabContent();
      };
    });
  }

  bindEvents();
  refreshOnce();
  startPolling();
})();
