#!/data/data/com.termux/files/usr/bin/python
"""房间与全屋智能设备统一抽象层（预留米家生态插件接口）"""
from abc import ABC, abstractmethod
from typing import Any, Dict, List


class SmartDeviceDriver(ABC):
    """所有智能设备驱动的统一基类"""

    driver_id: str = "base"
    display_name: str = "基础设备"

    @abstractmethod
    def status(self) -> Dict[str, Any]:
        """返回设备在线状态与元数据"""

    @abstractmethod
    def execute(self, action: str, params: Dict[str, Any]) -> Dict[str, Any]:
        """执行具体控制动作"""


class MijiaPlaceholderDriver(SmartDeviceDriver):
    """米家生态预留驱动：后续购入米家设备后接入 python-miio / mijiaAPI"""

    driver_id = "mijia"
    display_name = "米家生态（预留接口）"

    def status(self) -> Dict[str, Any]:
        return {
            "driver": self.driver_id,
            "configured": False,
            "note": "已预留米家局域网 Token / 云端接口，购入设备后配置即可即插即用",
        }

    def execute(self, action: str, params: Dict[str, Any]) -> Dict[str, Any]:
        return {
            "ok": False,
            "error": "米家设备尚未绑定，请先在配置中填入米家设备信息",
        }


class SmartHomeRegistry:
    """统一设备注册中心"""

    def __init__(self) -> None:
        self._drivers: Dict[str, SmartDeviceDriver] = {}
        self.register(MijiaPlaceholderDriver())

    def register(self, driver: SmartDeviceDriver) -> None:
        self._drivers[driver.driver_id] = driver

    def get(self, driver_id: str) -> SmartDeviceDriver | None:
        return self._drivers.get(driver_id)

    def list_status(self) -> List[Dict[str, Any]]:
        return [d.status() for d in self._drivers.values()]
