#!/data/data/com.termux/files/usr/bin/python
"""书桌蓝牙 LED 灯带双模驱动（宝莲灯 Pro / ELK-BLEDOM 协议）
轨道 1：通过 OPPO 本地伴侣服务 (:5248) 直发 BLE GATT 字节包（0.2 秒免亮屏）
轨道 2：兜底拉起宝莲灯 Pro (com.szelk.ledlamppro) 由 Root GUI 引擎完成点击控制
"""
import json
import re
import subprocess
import time
import urllib.error
import urllib.request
from typing import Any, Dict, Optional, Tuple

from .smarthome_base import SmartDeviceDriver

LED_APP_PACKAGE = "com.szelk.ledlamppro"
LOCAL_BLE_BRIDGE = "http://127.0.0.1:5248/ble/led"

# 常用中文颜色名到 RGB 映射
COLOR_MAP: Dict[str, Tuple[int, int, int]] = {
    "流萤绿": (45, 232, 184),
    "青色": (0, 229, 255),
    "青绿": (38, 224, 178),
    "冰蓝": (80, 200, 255),
    "冰蓝色": (80, 200, 255),
    "蓝色": (30, 120, 255),
    "深蓝": (18, 48, 220),
    "天蓝": (90, 190, 255),
    "红色": (255, 36, 36),
    "绯红": (255, 24, 72),
    "绿色": (32, 235, 96),
    "黄色": (255, 215, 32),
    "金色": (255, 196, 48),
    "橙色": (255, 110, 20),
    "紫色": (168, 56, 255),
    "紫罗兰": (148, 72, 255),
    "粉色": (255, 105, 180),
    "樱花粉": (255, 150, 195),
    "白色": (255, 255, 255),
    "冷白": (225, 242, 255),
    "暖白": (255, 214, 148),
    "暖光": (255, 196, 112),
    "暖黄": (255, 184, 88),
    "护眼": (255, 222, 168),
}

# ELK-BLEDOM 内置动态模式编号映射
MODE_MAP: Dict[str, int] = {
    "呼吸": 0x8B,
    "七彩渐变": 0x87,
    "渐变": 0x87,
    "跳变": 0x88,
    "爆闪": 0x95,
    "彩虹": 0x87,
    "流萤": 0x8B,
}


def parse_color_rgb(color_text: Optional[str]) -> Optional[Tuple[int, int, int]]:
    if not color_text:
        return None
    s = str(color_text).strip().lower()
    for name, rgb in COLOR_MAP.items():
        if name in s:
            return rgb
    m_hex = re.search(r"#?([0-9a-f]{6})\b", s)
    if m_hex:
        h = m_hex.group(1)
        return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))
    m_rgb = re.search(r"(\d{1,3})\s*[,，\s]\s*(\d{1,3})\s*[,，\s]\s*(\d{1,3})", s)
    if m_rgb:
        return tuple(max(0, min(255, int(m_rgb.group(i)))) for i in (1, 2, 3))
    return None


def build_elk_bledom_packets(
    power: Optional[str] = None,
    rgb: Optional[Tuple[int, int, int]] = None,
    brightness: Optional[int] = None,
    mode: Optional[str] = None,
) -> list[str]:
    """生成 ELK-BLEDDM / ELK-BLEDOM 双兼容 9 字节十六进制控制帧列表"""
    packets: list[bytes] = []
    if power in ("off", "false", "0", "关"):
        packets.append(bytes([0x7E, 0x04, 0x04, 0x00, 0x00, 0x00, 0xFF, 0x00, 0xEF]))
        packets.append(bytes([0x7E, 0x00, 0x04, 0x00, 0x00, 0x00, 0xFF, 0x00, 0xEF]))
        return [p.hex() for p in packets]

    if power in ("on", "true", "1", "开") and rgb is None and brightness is None and not mode:
        packets.append(bytes([0x7E, 0x04, 0x04, 0xF0, 0x00, 0x01, 0xFF, 0x00, 0xEF]))
        packets.append(bytes([0x7E, 0x00, 0x04, 0xF0, 0x00, 0x01, 0xFF, 0x00, 0xEF]))

    if brightness is not None:
        b = max(1, min(100, int(brightness)))
        packets.append(bytes([0x7E, 0x04, 0x01, b, 0xFF, 0xFF, 0xFF, 0x00, 0xEF]))
        packets.append(bytes([0x7E, 0x00, 0x01, b, 0x00, 0x00, 0x00, 0x00, 0xEF]))

    if rgb is not None:
        r, g, b = rgb
        packets.append(bytes([0x7E, 0x07, 0x05, 0x03, r, g, b, 0x10, 0xEF]))
        packets.append(bytes([0x7E, 0x00, 0x05, 0x03, r, g, b, 0x00, 0xEF]))

    if mode:
        for k, code in MODE_MAP.items():
            if k in mode:
                packets.append(bytes([0x7E, 0x05, 0x03, code, 0x03, 0xFF, 0xFF, 0x00, 0xEF]))
                packets.append(bytes([0x7E, 0x00, 0x03, code, 0x03, 0x00, 0x00, 0x00, 0xEF]))
                break

    return [p.hex() for p in packets]


class BleLedStripDriver(SmartDeviceDriver):
    driver_id = "desk_led"
    display_name = "书桌蓝牙 LED 灯带 (宝莲灯 Pro)"

    def __init__(self, gui_runner=None) -> None:
        self._gui_runner = gui_runner
        self._last_state: Dict[str, Any] = {
            "power": "unknown",
            "color": "",
            "brightness": 100,
            "mode": "",
        }

    def status(self) -> Dict[str, Any]:
        ble_bridge_ok = False
        try:
            req = urllib.request.Request("http://127.0.0.1:5248/ble/status", method="GET")
            with urllib.request.urlopen(req, timeout=1.2) as resp:
                ble_bridge_ok = resp.status == 200
        except Exception:
            ble_bridge_ok = False
        return {
            "driver": self.driver_id,
            "name": self.display_name,
            "app_package": LED_APP_PACKAGE,
            "ble_direct_ready": ble_bridge_ok,
            "last_state": self._last_state,
        }

    def _try_ble_bridge(self, payload: Dict[str, Any]) -> Tuple[bool, str]:
        try:
            data = json.dumps(payload).encode("utf-8")
            req = urllib.request.Request(
                LOCAL_BLE_BRIDGE,
                data=data,
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            with urllib.request.urlopen(req, timeout=6.0) as resp:
                res = json.loads(resp.read().decode("utf-8") or "{}")
                if res.get("ok"):
                    return True, res.get("detail", "BLE 直连控制成功")
                return False, res.get("error", "BLE 桥接返回失败")
        except Exception as e:
            return False, str(e)

    def execute(self, action: str, params: Dict[str, Any]) -> Dict[str, Any]:
        power = params.get("power")
        color_text = params.get("color")
        brightness = params.get("brightness")
        mode = params.get("mode")

        rgb = parse_color_rgb(color_text)
        if not power and (rgb or brightness is not None or mode):
            power = "on"

        packets = build_elk_bledom_packets(power=power, rgb=rgb, brightness=brightness, mode=mode)
        ble_payload = {
            "power": power,
            "rgb": list(rgb) if rgb else None,
            "brightness": brightness,
            "mode": mode,
            "packets_hex": packets,
        }

        ok, detail = self._try_ble_bridge(ble_payload)
        if not ok and "not_found" in detail:
            # 宝莲灯 Pro 在后台独占单通道 BLE 时会自动阻断扫描，先释放再重试直连
            try:
                subprocess.run(["su", "-c", f"am force-stop {LED_APP_PACKAGE}"], timeout=5)
                time.sleep(1.2)
                ok, detail = self._try_ble_bridge(ble_payload)
            except Exception:
                pass
        if ok:
            self._update_state(power, color_text, brightness, mode)
            return {
                "ok": True,
                "channel": "ble_direct",
                "detail": detail,
                "state": self._last_state,
            }

        # 轨道 2：自动回退至宝莲灯 Pro App 界面操作
        if self._gui_runner is not None:
            desc_parts = []
            if power == "on":
                desc_parts.append("打开灯带开关")
            elif power == "off":
                desc_parts.append("关闭灯带开关")
            if color_text:
                desc_parts.append(f"将颜色调为{color_text}")
            if brightness is not None:
                desc_parts.append(f"将亮度调到{brightness}%")
            if mode:
                desc_parts.append(f"切换到{mode}模式")
            goal = "在宝莲灯 Pro 中" + ("、".join(desc_parts) if desc_parts else "检查灯带连接状态")
            gui_res = self._gui_runner(goal=goal, app_hint=LED_APP_PACKAGE, max_steps=5)
            if gui_res.get("ok"):
                self._update_state(power, color_text, brightness, mode)
            gui_res["channel"] = "app_gui_fallback"
            gui_res["ble_note"] = detail
            return gui_res

        return {
            "ok": False,
            "channel": "none",
            "error": f"BLE 直连未就绪（{detail}），且未挂载 GUI 兜底执行器",
        }

    def _update_state(self, power, color_text, brightness, mode) -> None:
        if power:
            self._last_state["power"] = power
        if color_text:
            self._last_state["color"] = color_text
        if brightness is not None:
            self._last_state["brightness"] = brightness
        if mode:
            self._last_state["mode"] = mode
