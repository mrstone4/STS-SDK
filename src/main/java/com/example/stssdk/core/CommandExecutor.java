package com.example.stssdk.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;

/**
 * 统一命令执行器：
 * 所有命令自动投递到游戏主线程（MainThreadDispatcher）同步执行，
 * 并支持 wait_ready=true 参数以模拟强化学习环境 step(action) -> next_state 的阻塞步进语义。
 */
public class CommandExecutor {
    private static final Logger logger = LogManager.getLogger(CommandExecutor.class);
    private static final long DEFAULT_MAIN_THREAD_TIMEOUT_MS = 5000L;
    private static final long DEFAULT_WAIT_READY_TIMEOUT_MS = 10000L;

    private final Bridge bridge = new Bridge();

    public JsonObject execute(JsonObject req) {
        if (req == null) {
            return error("INVALID_REQUEST", "Request JSON is null");
        }
        try {
            // 兼容旧版 execute_action 包装：自动展平到统一命令分发
            String cmd;
            if (req.has("cmd") && !req.get("cmd").isJsonNull()) {
                cmd = req.get("cmd").getAsString().trim();
            } else {
                return error("MISSING_CMD", "Missing 'cmd' field");
            }
            if ("execute_action".equals(cmd)) {
                if (!req.has("action_type") || req.get("action_type").isJsonNull()) {
                    return error("MISSING_ACTION_TYPE", "Missing 'action_type' for execute_action");
                }
                cmd = req.get("action_type").getAsString().trim();
            }

            // Overlay 命令无需进入游戏主线程阻塞等待
            if ("set_overlay".equals(cmd)) {
                return handleOverlay(req);
            }
            if ("clear_overlay".equals(cmd)) {
                OverlayRenderer.clear();
                JsonObject res = new JsonObject();
                res.addProperty("ok", true);
                res.addProperty("status", "ok");
                res.addProperty("message", "Overlay cleared");
                return res;
            }

            final String resolvedCmd = cmd;
            JsonObject res = MainThreadDispatcher.callSync(() -> dispatchOnMainThread(resolvedCmd, req), DEFAULT_MAIN_THREAD_TIMEOUT_MS);

            boolean waitReady = getBool(req, "wait_ready", false);
            if (waitReady && isSuccess(res) && !"get_state".equals(resolvedCmd) && !"get_monsters".equals(resolvedCmd)) {
                long timeoutMs = getLong(req, "timeout_ms", DEFAULT_WAIT_READY_TIMEOUT_MS);
                long settleMs = getLong(req, "settle_ms", 120L);
                boolean becameReady = waitUntilReady(settleMs, timeoutMs);
                JsonObject nextState = MainThreadDispatcher.callSync(bridge::getGameState, DEFAULT_MAIN_THREAD_TIMEOUT_MS);
                res.addProperty("waited_ready", becameReady);
                res.add("state", nextState);
            }
            return res;
        } catch (Exception e) {
            logger.error("[STSSDK] Error executing command", e);
            return error("EXECUTION_ERROR", e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
    }

    private JsonObject dispatchOnMainThread(String cmd, JsonObject req) {
        switch (cmd) {
            case "get_state":
                return bridge.getGameState();

            case "get_monsters": {
                JsonObject res = new JsonObject();
                res.addProperty("ok", true);
                res.add("monsters", bridge.getMonstersInfo());
                return res;
            }

            case "play_card": {
                Integer cardIndex = getOptionalInt(req, "card_index", "cardIndex");
                String uuid = getOptionalString(req, "uuid");
                Integer targetIndex = getOptionalInt(req, "target_index", "targetIndex");
                String targetId = getOptionalString(req, "target_id", "targetId");
                return bridge.playCard(cardIndex, uuid, targetIndex, targetId);
            }

            case "use_potion": {
                String potionId = getOptionalString(req, "potion_id", "potionId");
                Integer slotIndex = getOptionalInt(req, "slot_index", "slotIndex");
                Integer targetIndex = getOptionalInt(req, "target_index", "targetIndex");
                String targetId = getOptionalString(req, "target_id", "targetId");
                return bridge.usePotion(potionId, slotIndex, targetIndex, targetId, false);
            }

            case "discard_potion": {
                String potionId = getOptionalString(req, "potion_id", "potionId");
                Integer slotIndex = getOptionalInt(req, "slot_index", "slotIndex");
                return bridge.usePotion(potionId, slotIndex, null, null, true);
            }

            case "end_turn":
                return bridge.endTurn();

            case "choose_hand_cards":
                return bridge.chooseHandCards(getIntList(req, "indices", "card_indices"));

            case "choose_grid_cards":
                return bridge.chooseGridCards(getIntList(req, "indices", "card_indices"));

            case "claim_reward": {
                Integer index = getOptionalInt(req, "index", "reward_index");
                if (index == null) {
                    return error("MISSING_INDEX", "Missing 'index' for claim_reward");
                }
                return bridge.claimReward(index);
            }

            case "choose_card_reward": {
                Integer index = getOptionalInt(req, "index", "card_index");
                if (index == null) {
                    return error("MISSING_INDEX", "Missing 'index' for choose_card_reward");
                }
                return bridge.chooseCardReward(index);
            }

            case "skip_card_reward":
                return bridge.skipCardReward(getBool(req, "bowl", false));

            case "choose_boss_relic": {
                Integer index = getOptionalInt(req, "index", "relic_index");
                if (index == null) {
                    return error("MISSING_INDEX", "Missing 'index' for choose_boss_relic");
                }
                return bridge.chooseBossRelic(index);
            }

            case "skip_boss_relic":
                return bridge.skipBossRelic();

            case "choose_map_node": {
                Integer index = getOptionalInt(req, "index", "node_index");
                Integer x = getOptionalInt(req, "x");
                Integer y = getOptionalInt(req, "y");
                boolean boss = getBool(req, "boss", false);
                return bridge.chooseMapNode(index, x, y, boss);
            }

            case "choose_event": {
                Integer index = getOptionalInt(req, "index", "option_index");
                if (index == null) {
                    return error("MISSING_INDEX", "Missing 'index' for choose_event");
                }
                return bridge.chooseEvent(index);
            }

            case "choose_campfire": {
                Integer index = getOptionalInt(req, "index", "option_index");
                if (index == null) {
                    return error("MISSING_INDEX", "Missing 'index' for choose_campfire");
                }
                return bridge.chooseCampfire(index);
            }

            case "open_shop":
                return bridge.openShop();

            case "shop_buy": {
                String category = getOptionalString(req, "category", "item_type");
                Integer index = getOptionalInt(req, "index", "item_index");
                if (category == null || index == null) {
                    return error("MISSING_PARAMS", "shop_buy requires 'category' and 'index'");
                }
                return bridge.shopBuy(category, index);
            }

            case "shop_purge":
                return bridge.shopPurge();

            case "open_chest":
                return bridge.openChest();

            case "proceed":
                return bridge.proceed();

            case "cancel":
                return bridge.cancel();

            case "start_run": {
                String character = getOptionalString(req, "character", "player_class");
                Integer asc = getOptionalInt(req, "ascension", "ascension_level");
                String seed = getOptionalString(req, "seed");
                return bridge.startRun(character, asc != null ? asc : 0, seed);
            }

            case "return_to_menu":
                return bridge.returnToMenu();

            default:
                logger.warn("[STSSDK] Unknown command: {}", cmd);
                return error("UNKNOWN_CMD", "Unknown cmd: " + cmd);
        }
    }

    public JsonObject handleOverlay(JsonObject req) {
        if (getBool(req, "clear", false)) {
            OverlayRenderer.clear();
            JsonObject res = new JsonObject();
            res.addProperty("ok", true);
            res.addProperty("visible", false);
            return res;
        }
        List<String> lines = new ArrayList<>();
        if (req.has("lines") && req.get("lines").isJsonArray()) {
            for (JsonElement el : req.getAsJsonArray("lines")) {
                if (!el.isJsonNull()) {
                    lines.add(el.getAsString());
                }
            }
        } else if (req.has("text") && !req.get("text").isJsonNull()) {
            String[] split = req.get("text").getAsString().split("\\r?\\n");
            for (String s : split) {
                lines.add(s);
            }
        }
        OverlayRenderer.setLines(lines);
        JsonObject res = new JsonObject();
        res.addProperty("ok", true);
        res.addProperty("visible", OverlayRenderer.isVisible());
        res.addProperty("line_count", lines.size());
        return res;
    }

    private boolean waitUntilReady(long settleMs, long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(200L, timeoutMs);
        try {
            if (settleMs > 0) {
                Thread.sleep(Math.min(settleMs, 1000L));
            }
            while (System.currentTimeMillis() < deadline) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    break;
                }
                try {
                    Boolean ready = MainThreadDispatcher.callSync(
                            StateReader::isReadyForCommand,
                            Math.min(2000L, remaining)
                    );
                    if (Boolean.TRUE.equals(ready)) {
                        return true;
                    }
                } catch (java.util.concurrent.TimeoutException te) {
                    // 开局加载地牢等重场景主线程可能短暂卡顿 2-3 秒，继续等待直到总超时
                    logger.debug("[STSSDK] Main thread busy while waiting for ready, retrying...");
                }
                Thread.sleep(40L);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            logger.warn("[STSSDK] waitUntilReady interrupted/failed: {}", e.getMessage());
        }
        return false;
    }

    private static boolean isSuccess(JsonObject res) {
        if (res == null) {
            return false;
        }
        if (res.has("ok") && !res.get("ok").isJsonNull()) {
            return res.get("ok").getAsBoolean();
        }
        return !res.has("error");
    }

    private static JsonObject error(String code, String message) {
        JsonObject obj = new JsonObject();
        obj.addProperty("ok", false);
        obj.addProperty("status", "error");
        obj.addProperty("error_code", code);
        obj.addProperty("error", message);
        return obj;
    }

    private static String getOptionalString(JsonObject obj, String... keys) {
        for (String key : keys) {
            if (obj.has(key) && !obj.get(key).isJsonNull()) {
                return obj.get(key).getAsString();
            }
        }
        return null;
    }

    private static Integer getOptionalInt(JsonObject obj, String... keys) {
        for (String key : keys) {
            if (obj.has(key) && !obj.get(key).isJsonNull()) {
                return obj.get(key).getAsInt();
            }
        }
        return null;
    }

    private static long getLong(JsonObject obj, String key, long defaultVal) {
        if (obj.has(key) && !obj.get(key).isJsonNull()) {
            return obj.get(key).getAsLong();
        }
        return defaultVal;
    }

    private static boolean getBool(JsonObject obj, String key, boolean defaultVal) {
        if (obj.has(key) && !obj.get(key).isJsonNull()) {
            return obj.get(key).getAsBoolean();
        }
        return defaultVal;
    }

    private static List<Integer> getIntList(JsonObject obj, String... keys) {
        List<Integer> list = new ArrayList<>();
        for (String key : keys) {
            if (obj.has(key) && obj.get(key).isJsonArray()) {
                JsonArray arr = obj.getAsJsonArray(key);
                for (JsonElement el : arr) {
                    if (!el.isJsonNull()) {
                        list.add(el.getAsInt());
                    }
                }
                return list;
            }
        }
        return list;
    }
}
