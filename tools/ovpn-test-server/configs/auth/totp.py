#!/usr/bin/env python3
"""Расчёт и проверка TOTP-кодов (RFC 6238) для тестового OpenVPN-сервера ZAE.

Используется только стандартная библиотека Python, поэтому дополнительные
пакеты (pyotp и т.п.) в образе не нужны.

Секрет хранения в otp.txt может быть:
  * base32 (стандартный вид, как в аутентификаторах) — 32 символа A-Z2-7;
  * hex (то, что генерирует generate-keys.sh) — 40 шестнадцатеричных символов.

Использование:
    totp.py current <secret>            — напечатать текущий 6-значный код
    totp.py verify  <secret> <code>     — код верный (0) или нет (1)
"""
import base64
import hashlib
import hmac
import struct
import sys
import time

# Размер окна (в шагах по 30 секунд): допускаем предыдущий и следующий код
WINDOW = 1
STEP = 30
DIGITS = 6


def decode_secret(secret: str) -> bytes:
    """Декодирует секрет из base32 или hex представления в байты."""
    value = "".join(secret.split()).upper()
    if len(value) % 2 == 0 and all(c in "0123456789ABCDEF" for c in value):
        return bytes.fromhex(value)
    padding = "=" * ((8 - len(value) % 8) % 8)
    return base64.b32decode(value + padding, casefold=True)


def code_at(secret: str, counter: int) -> str:
    """Считает TOTP-код для заданного счётчика (число 30-секундных интервалов)."""
    key = decode_secret(secret)
    digest = hmac.new(key, struct.pack(">Q", counter), hashlib.sha1).digest()
    offset = digest[-1] & 0x0F
    truncated = struct.unpack(">I", digest[offset:offset + 4])[0] & 0x7FFFFFFF
    return "{:0{width}d}".format(truncated % (10 ** DIGITS), width=DIGITS)


def current_code(secret: str, now: float = None) -> str:
    moment = time.time() if now is None else now
    return code_at(secret, int(moment) // STEP)


def verify_code(secret: str, response: str, window: int = WINDOW) -> bool:
    """Проверяет ответ клиента, допуская окно +/- window интервалов."""
    response = response.strip()
    if not response.isdigit():
        return False
    counter = int(time.time()) // STEP
    for shift in range(-window, window + 1):
        if hmac.compare_digest(code_at(secret, counter + shift), response):
            return True
    return False


def main(argv):
    if len(argv) < 3:
        print(__doc__, file=sys.stderr)
        return 2
    command = argv[1]
    secret = argv[2]
    if command == "current":
        print(current_code(secret))
        return 0
    if command == "verify":
        if len(argv) < 4:
            print("Нужен код для проверки", file=sys.stderr)
            return 2
        return 0 if verify_code(secret, argv[3]) else 1
    print("Неизвестная команда: {}".format(command), file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
