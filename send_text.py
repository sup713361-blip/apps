"""Отправляет текст на часы в приложение Reader (по Bluetooth, с компьютера).

    python send_text.py text.txt --address AA:BB:CC:DD:EE:FF

Приложение Reader на часах должно быть открыто; скрипт ждёт, пока оно откроется.
До 4094 байт текста (около 2000 русских букв), остальное обрезается.
"""
import argparse
import asyncio
import sys

from wp2apps import channel
from wp2apps.cli import cache_key, cached_key

MAGIC = b"r1"
CHUNK = 120  # сообщение до 128 байт минус "r1D"
LIMIT = 4094


def load(path: str) -> bytes:
    text = sys.stdin.read() if path == "-" else open(path, encoding="utf-8").read()
    data = text.replace("\r\n", "\n").strip().encode("utf-8")
    if len(data) > LIMIT:
        print(f"Текст длиннее {LIMIT} байт, лишнее обрезано.")
    return data[:LIMIT].decode("utf-8", "ignore").encode("utf-8")  # не режем букву пополам


async def push(ch: channel.Channel, data: bytes) -> None:
    await ch.send(MAGIC + b"B", timeout=5)
    for i in range(0, len(data), CHUNK):
        await ch.send(MAGIC + b"D" + data[i : i + CHUNK], timeout=5)
    await ch.send(MAGIC + b"E", timeout=5)


async def run(ch: channel.Channel, target: str, data: bytes) -> bool:
    key = None
    for attempt in range(90):  # около 3 минут
        ch.poll = 1.0
        try:
            await ch.recv(timeout=1.0)  # подключается и при первом запуске привязывает сессию
        except TimeoutError:
            pass
        if ch.key and ch.key != key:
            key = ch.key
            cache_key(target, key)  # в следующий раз без окна «Paired»
        try:
            await push(ch, data)
            return True
        except (channel.NoApp, TimeoutError, ValueError):
            if attempt == 0:
                print("Открой приложение Reader на часах, жду...")
            await asyncio.sleep(1)
    return False


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("file", help="текстовый файл в UTF-8 или - для stdin")
    p.add_argument("--address", help="адрес часов из `wp2apps scan`")
    p.add_argument("--hci-port", type=int, help="порт эмулятора вместо часов")
    a = p.parse_args()
    if not a.address and not a.hci_port:
        p.error("нужен --address или --hci-port")
    target = f"ble:{a.address}" if a.address else f"hci:{a.hci_port}"
    ch = channel.Channel(address=a.address, hci_port=a.hci_port)
    ch.key = cached_key(target)
    ok = asyncio.run(run(ch, target, load(a.file)))
    print("Готово, текст на часах." if ok else "Не получилось: приложение не открылось.")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
