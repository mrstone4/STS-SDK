#!/usr/bin/env python3
"""
STS-SDK Real-Time Decision Visualization Dashboard Server (Zero external dependencies).

Features:
  - Serves the Web dashboard UI on http://127.0.0.1:9192
  - Proxies /sdk/* -> STS-SDK (default http://127.0.0.1:9191)
  - Accepts AI decision telemetry via POST /api/ai_decision and automatically syncs
    the in-game HUD overlay (POST /api/overlay) when sync_overlay is enabled.
  - Exposes GET/POST /api/control so a Python RL agent can obey Pause, Single-Step,
    Action Delay (speed_ms), and Manual Takeover toggles directly from the browser.
"""

import argparse
import json
import os
import threading
import time
import urllib.error
import urllib.request
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Dict, List

DASHBOARD_DIR = Path(__file__).resolve().parent
# 绕过 Windows 系统代理（如 Clash/v2ray），确保 127.0.0.1 本地直连不被劫持
NO_PROXY_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


class TelemetryStore:
    def __init__(self, sdk_url: str):
        self.sdk_url = sdk_url.rstrip("/")
        self.lock = threading.Lock()
        self.control: Dict[str, Any] = {
            "paused": False,
            "manual_takeover": False,
            "speed_ms": 350,
            "sync_overlay": True,
            "step_budget": 0,
        }
        self.latest_decision: Dict[str, Any] = {
            "mode": "STANDBY",
            "win_prob": None,
            "value": None,
            "chosen_action": None,
            "top_actions": [],
            "s2r_warnings": [],
            "floor": None,
            "turn": None,
            "timestamp": None,
        }
        self.value_history: List[Dict[str, Any]] = []
        self.timeline: List[Dict[str, Any]] = []
        self.s2r_warnings: List[Dict[str, Any]] = []
        self.step_counter = 0

    def update_control(self, patch: Dict[str, Any]) -> Dict[str, Any]:
        with self.lock:
            for key in ("paused", "manual_takeover", "sync_overlay"):
                if key in patch:
                    self.control[key] = bool(patch[key])
            if "speed_ms" in patch:
                self.control["speed_ms"] = max(0, min(5000, int(patch["speed_ms"])))
            if patch.get("trigger_step"):
                self.control["paused"] = True
                self.control["step_budget"] = int(self.control.get("step_budget", 0)) + 1
            if "step_budget" in patch:
                self.control["step_budget"] = max(0, int(patch["step_budget"]))
            snapshot = dict(self.control)
        if not snapshot["sync_overlay"]:
            self._push_overlay_safe({"clear": True})
        return snapshot

    def consume_step(self) -> Dict[str, Any]:
        with self.lock:
            if self.control["manual_takeover"]:
                return {"allowed": False, "reason": "manual_takeover", "control": dict(self.control)}
            if not self.control["paused"]:
                return {"allowed": True, "reason": "running", "control": dict(self.control)}
            if self.control["step_budget"] > 0:
                self.control["step_budget"] -= 1
                return {"allowed": True, "reason": "single_step", "control": dict(self.control)}
            return {"allowed": False, "reason": "paused", "control": dict(self.control)}

    def record_decision(self, payload: Dict[str, Any]) -> Dict[str, Any]:
        now = time.time()
        with self.lock:
            self.step_counter += 1
            step_id = self.step_counter

            win_prob = payload.get("win_prob")
            value = payload.get("value")
            if win_prob is None and value is not None:
                # Map [-1, 1] value to [0, 1] win probability as fallback
                win_prob = max(0.0, min(1.0, (float(value) + 1.0) * 0.5))
            if value is None and win_prob is not None:
                value = float(win_prob) * 2.0 - 1.0

            top_actions = payload.get("top_actions") or []
            chosen_action = payload.get("chosen_action")
            if not chosen_action and top_actions:
                chosen_action = top_actions[0].get("label", "Unknown")

            warnings = payload.get("s2r_warnings") or []
            floor = payload.get("floor")
            turn = payload.get("turn")
            screen = payload.get("screen_type", "")
            mode = payload.get("mode", "RL_AGENT")

            self.latest_decision = {
                "step_id": step_id,
                "mode": mode,
                "win_prob": win_prob,
                "value": value,
                "chosen_action": chosen_action,
                "top_actions": top_actions[:8],
                "s2r_warnings": warnings,
                "floor": floor,
                "turn": turn,
                "screen_type": screen,
                "latency_ms": payload.get("latency_ms"),
                "timestamp": now,
            }

            if win_prob is not None:
                self.value_history.append({
                    "step": step_id,
                    "win_prob": round(float(win_prob), 4),
                    "value": round(float(value), 4) if value is not None else 0.0,
                    "floor": floor,
                    "turn": turn,
                    "label": chosen_action or "",
                    "ts": now,
                })
                if len(self.value_history) > 300:
                    self.value_history = self.value_history[-300:]

            top_prob = None
            if top_actions and isinstance(top_actions[0], dict):
                top_prob = top_actions[0].get("prob")

            self.timeline.append({
                "step": step_id,
                "ts": now,
                "mode": mode,
                "floor": floor,
                "turn": turn,
                "screen": screen,
                "action": chosen_action or "-",
                "prob": top_prob,
                "win_prob": win_prob,
                "ok": payload.get("ok", True),
                "error": payload.get("error"),
            })
            if len(self.timeline) > 200:
                self.timeline = self.timeline[-200:]

            for w in warnings:
                self.s2r_warnings.append({
                    "step": step_id,
                    "ts": now,
                    "message": str(w),
                })
            if len(self.s2r_warnings) > 100:
                self.s2r_warnings = self.s2r_warnings[-100:]

            should_sync = payload.get("sync_overlay", self.control["sync_overlay"])
            decision_copy = dict(self.latest_decision)

        if should_sync:
            lines = [f"STS AI [{decision_copy['mode']}]"]
            meta_parts = []
            if decision_copy.get("win_prob") is not None:
                meta_parts.append(f"WinProb: {decision_copy['win_prob'] * 100:.1f}%")
            if decision_copy.get("floor") is not None:
                meta_parts.append(f"F{decision_copy['floor']}")
            if decision_copy.get("turn"):
                meta_parts.append(f"T{decision_copy['turn']}")
            if meta_parts:
                lines.append(" | ".join(meta_parts))
            if decision_copy.get("chosen_action"):
                prob_str = ""
                if decision_copy["top_actions"] and decision_copy["top_actions"][0].get("prob") is not None:
                    prob_str = f" ({decision_copy['top_actions'][0]['prob'] * 100:.0f}%)"
                lines.append(f"Next: {decision_copy['chosen_action']}{prob_str}")
            if decision_copy["s2r_warnings"]:
                lines.append(f"WARN: {decision_copy['s2r_warnings'][0]}")
            self._push_overlay_safe({"lines": lines})

        return decision_copy

    def record_manual_action(self, cmd: str, ok: bool, detail: str, floor=None, turn=None, screen=""):
        now = time.time()
        with self.lock:
            self.step_counter += 1
            self.timeline.append({
                "step": self.step_counter,
                "ts": now,
                "mode": "MANUAL",
                "floor": floor,
                "turn": turn,
                "screen": screen,
                "action": detail or cmd,
                "prob": None,
                "win_prob": self.latest_decision.get("win_prob"),
                "ok": ok,
                "error": None if ok else detail,
            })
            if len(self.timeline) > 200:
                self.timeline = self.timeline[-200:]
            if not ok:
                self.s2r_warnings.append({
                    "step": self.step_counter,
                    "ts": now,
                    "message": f"[{cmd}] {detail}",
                })

    def reset(self):
        with self.lock:
            self.value_history.clear()
            self.timeline.clear()
            self.s2r_warnings.clear()
            self.step_counter = 0
            self.latest_decision = {
                "mode": "STANDBY",
                "win_prob": None,
                "value": None,
                "chosen_action": None,
                "top_actions": [],
                "s2r_warnings": [],
                "floor": None,
                "turn": None,
                "timestamp": None,
            }

    def snapshot(self) -> Dict[str, Any]:
        with self.lock:
            return {
                "control": dict(self.control),
                "latest_decision": dict(self.latest_decision),
                "value_history": list(self.value_history),
                "timeline": list(reversed(self.timeline[-80:])),
                "s2r_warnings": list(reversed(self.s2r_warnings[-30:])),
                "sdk_url": self.sdk_url,
            }

    def _push_overlay_safe(self, body: Dict[str, Any]):
        try:
            data = json.dumps(body).encode("utf-8")
            req = urllib.request.Request(
                f"{self.sdk_url}/api/overlay",
                data=data,
                headers={"Content-Type": "application/json; charset=utf-8"},
                method="POST",
            )
            with NO_PROXY_OPENER.open(req, timeout=1.5):
                pass
        except Exception:
            pass


def make_handler(store: TelemetryStore):
    class DashboardHandler(SimpleHTTPRequestHandler):
        def __init__(self, *args, **kwargs):
            super().__init__(*args, directory=str(DASHBOARD_DIR), **kwargs)

        def log_message(self, format, *args):
            # Quiet routine polling logs
            pass

        def _send_json(self, code: int, obj: Any):
            raw = json.dumps(obj, ensure_ascii=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.send_header("Access-Control-Allow-Headers", "Content-Type")
            self.end_headers()
            self.wfile.write(raw)

        def _read_json(self) -> Dict[str, Any]:
            length = int(self.headers.get("Content-Length", "0"))
            if length <= 0:
                return {}
            raw = self.rfile.read(length)
            return json.loads(raw.decode("utf-8"))

        def _proxy_to_sdk(self, method: str, sdk_path: str):
            target = f"{store.sdk_url}{sdk_path}"
            body = None
            headers = {}
            if method == "POST":
                length = int(self.headers.get("Content-Length", "0"))
                body = self.rfile.read(length) if length > 0 else b"{}"
                headers["Content-Type"] = "application/json; charset=utf-8"

            req = urllib.request.Request(target, data=body, headers=headers, method=method)
            try:
                with NO_PROXY_OPENER.open(req, timeout=20) as resp:
                    resp_bytes = resp.read()
                    status = resp.status
                # Log manual actions executed from dashboard
                if method == "POST" and sdk_path in ("/", "/api/step", "/api/command", "/api/action"):
                    try:
                        req_json = json.loads(body.decode("utf-8")) if body else {}
                        resp_json = json.loads(resp_bytes.decode("utf-8"))
                        cmd = req_json.get("cmd", "command")
                        if cmd not in ("get_state", "get_monsters"):
                            st = resp_json.get("state") or {}
                            ok = bool(resp_json.get("ok", "error" not in resp_json))
                            detail = resp_json.get("message") if ok else (resp_json.get("error") or resp_json.get("error_code") or "error")
                            store.record_manual_action(cmd, ok, detail, st.get("floor"), st.get("turn"), st.get("screen_type", ""))
                    except Exception:
                        pass
                self.send_response(status)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(resp_bytes)))
                self.send_header("Access-Control-Allow-Origin", "*")
                self.end_headers()
                self.wfile.write(resp_bytes)
            except urllib.error.HTTPError as he:
                err_bytes = he.read()
                self.send_response(he.code)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(err_bytes)))
                self.send_header("Access-Control-Allow-Origin", "*")
                self.end_headers()
                self.wfile.write(err_bytes)
            except Exception as e:
                self._send_json(503, {"ok": False, "error_code": "SDK_UNREACHABLE", "error": repr(e)})

        def do_OPTIONS(self):
            self._send_json(200, {"ok": True})

        def do_GET(self):
            if self.path.startswith("/sdk/"):
                self._proxy_to_sdk("GET", self.path[4:])
                return
            if self.path == "/api/ai_state":
                self._send_json(200, store.snapshot())
                return
            if self.path == "/api/control":
                self._send_json(200, store.snapshot()["control"])
                return
            if self.path == "/api/health":
                self._send_json(200, {"status": "ok", "sdk_url": store.sdk_url})
                return
            super().do_GET()

        def do_POST(self):
            if self.path.startswith("/sdk/"):
                self._proxy_to_sdk("POST", self.path[4:])
                return
            try:
                payload = self._read_json()
            except Exception as e:
                self._send_json(400, {"ok": False, "error": f"Invalid JSON: {e}"})
                return

            if self.path == "/api/ai_decision":
                decision = store.record_decision(payload)
                self._send_json(200, {"ok": True, "decision": decision})
                return
            if self.path == "/api/control":
                ctrl = store.update_control(payload)
                self._send_json(200, {"ok": True, "control": ctrl})
                return
            if self.path == "/api/control/consume_step":
                res = store.consume_step()
                self._send_json(200, res)
                return
            if self.path == "/api/ai_reset":
                store.reset()
                self._send_json(200, {"ok": True})
                return
            self._send_json(404, {"ok": False, "error": f"Unknown endpoint: {self.path}"})

    return DashboardHandler


def main():
    parser = argparse.ArgumentParser(description="STS-SDK Real-Time Decision Visualization Dashboard")
    parser.add_argument("--host", default="127.0.0.1", help="Listen host (default: 127.0.0.1)")
    parser.add_argument("--port", type=int, default=9192, help="Dashboard HTTP port (default: 9192)")
    parser.add_argument("--sdk-url", default="http://127.0.0.1:9191", help="STS-SDK base URL (default: http://127.0.0.1:9191)")
    args = parser.parse_args()

    store = TelemetryStore(args.sdk_url)
    server = ThreadingHTTPServer((args.host, args.port), make_handler(store))
    print(f"[STS-Dashboard] Running at http://{args.host}:{args.port}  (proxying SDK: {args.sdk_url})", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n[STS-Dashboard] Stopped.")
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
