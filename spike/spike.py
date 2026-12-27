"""Phase 0 spike: discover Gree AC on LAN, bind, dump status."""
import asyncio
import logging
import sys

from greeclimate.discovery import Discovery
from greeclimate.device import Device

logging.basicConfig(level=logging.DEBUG if "-v" in sys.argv else logging.INFO)


async def main():
    discovery = Discovery(timeout=5)
    devices = await discovery.scan(wait_for=5, bcast_ifaces=None)
    print(f"found {len(devices)} device(s)")
    for info in devices:
        print("INFO:", vars(info))
        dev = Device(info)
        await dev.bind()
        print("KEY:", dev.device_cipher.key if dev.device_cipher else None,
              "CIPHER:", type(dev.device_cipher).__name__)
        await dev.update_state()
        print("STATE:", dev.raw_properties)


asyncio.run(main())
