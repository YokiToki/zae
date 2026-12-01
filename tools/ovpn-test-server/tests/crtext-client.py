#!/usr/bin/env python3
"""Тестовый OpenVPN-клиент, умеющий отвечать на текстовый challenge (crtext).

Нужен для проверки того, что сервер действительно запрашивает challenge
(варианты static-challenge и otp) и что ответ клиента принимается.

Клиент запускает openvpn с management-интерфейсом, читает из него challenge
CR_TEXT и отправляет ответ командой `cr-response <base64>`.

Использование:
    crtext-client.py --profile profiles/client-otp.ovpn \\
                     --creds /tmp/creds.txt --answer 123456
    crtext-client.py --profile profiles/client-userpass.ovpn \\
                     --creds /tmp/creds.txt
"""
import argparse
import base64
import socket
import subprocess
import sys
import threading
import time


def parse_endpoint(value):
    host, _, port = value.rpartition(":")
    return host or "127.0.0.1", int(port)


def main():
    parser = argparse.ArgumentParser(description="Тестовый OpenVPN-клиент с поддержкой crtext")
    parser.add_argument("--profile", required=True, help="путь к .ovpn профилю")
    parser.add_argument("--creds", required=True, help="файл с логином/паролем (2 строки)")
    parser.add_argument("--answer", default="", help="ответ на challenge (base64-кодируется автоматически)")
    parser.add_argument("--management", default="127.0.0.1:7505", help="management-интерфейс openvpn")
    parser.add_argument("--timeout", type=int, default=60, help="таймаут ожидания, с")
    parser.add_argument("--no-answer", action="store_true", help="не отвечать на challenge")
    parser.add_argument("--verbose", action="store_true", help="печатать весь обмен с management-интерфейсом")
    args = parser.parse_args()

    host, port = parse_endpoint(args.management)
    command = [
        "openvpn",
        "--config", args.profile,
        "--auth-user-pass", args.creds,
        "--management", host, str(port),
        "--verb", "3",
    ]
    print("[client] запуск: {}".format(" ".join(command)), flush=True)
    process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)

    output = []

    def pump_stdout():
        for line in process.stdout:
            line = line.rstrip()
            output.append(line)
            if "Initialization Sequence Completed" in line:
                print("[client][openvpn] {}".format(line), flush=True)
            elif any(marker in line for marker in ("AUTH", "TLS Error", "SIGTERM", "SIGUSR1", "ERROR")):
                print("[client][openvpn] {}".format(line), flush=True)

    reader = threading.Thread(target=pump_stdout, daemon=True)
    reader.start()

    deadline = time.time() + args.timeout
    sock = None
    while time.time() < deadline:
        try:
            sock = socket.create_connection((host, port), timeout=2)
            break
        except OSError:
            if process.poll() is not None:
                print("[client] openvpn завершился с кодом {}".format(process.returncode), flush=True)
                for line in output[-20:]:
                    print("[client][openvpn] {}".format(line), flush=True)
                return 1
            # Короткая пауза: management-интерфейс должен быть занят ДО того,
            # как сервер пришлёт challenge, иначе сообщение будет потеряно
            time.sleep(0.001)
    if sock is None:
        print("[client] не удалось подключиться к management-интерфейсу", flush=True)
        process.kill()
        return 1

    sock.settimeout(0.5)
    buffer = b""
    answered = False
    connected = False
    challenge_seen = False
    pending_seen = False
    pending_seen_at = 0.0

    def send(line):
        if args.verbose:
            print("[client][mgmt<-] {}".format(line), flush=True)
        sock.sendall((line + "\r\n").encode())

    # Включаем уведомления о состоянии
    send("state on")
    send("state all")

    while time.time() < deadline:
        try:
            chunk = sock.recv(4096)
            if not chunk:
                break
            buffer += chunk
        except socket.timeout:
            chunk = b""

        while b"\n" in buffer:
            raw, _, buffer = buffer.partition(b"\n")
            line = raw.decode(errors="replace").strip()
            if not line:
                continue
            if args.verbose:
                print("[client][mgmt->] {}".format(line), flush=True)

            if line.startswith(">STATE:"):
                parts = line.split(",")
                state = parts[1] if len(parts) > 1 else ""
                print("[client] состояние: {}".format(state), flush=True)
                if state == "AUTH_PENDING":
                    challenge_seen = True
                    pending_seen = True
                    pending_seen_at = time.time()
                    print("[client] сервер запросил дополнительную аутентификацию (AUTH_PENDING)", flush=True)
                if state == "CONNECTED":
                    connected = True
            elif "CR_TEXT" in line:
                challenge_seen = True
                print("[client] получен challenge: {}".format(line), flush=True)
                if not args.no_answer and not answered:
                    encoded = base64.b64encode(args.answer.encode()).decode()
                    send("cr-response {}".format(encoded))
                    answered = True
                    print("[client] отправлен cr-response ({} байт)".format(len(args.answer)), flush=True)
            elif line.startswith(">AUTH:") or "AUTH_FAILED" in line:
                print("[client] {}".format(line), flush=True)

        if connected or any("Initialization Sequence Completed" in line for line in output):
            connected = True
            break

        # Страховка: если сервер уже запросил аутентификацию, а challenge
        # не пришёл (гонка с подключением к management-интерфейсу) —
        # отправляем ответ самостоятельно
        if pending_seen and not answered and not args.no_answer and args.answer:
            if time.time() - pending_seen_at > 2.0:
                encoded = base64.b64encode(args.answer.encode()).decode()
                send("cr-response {}".format(encoded))
                answered = True
                print("[client] ответ отправлен без полученного challenge (страховка)", flush=True)

    time.sleep(0.5)
    process.terminate()
    try:
        process.wait(timeout=5)
    except subprocess.TimeoutExpired:
        process.kill()

    print("[client] итог: challenge_seen={} answered={} connected={}".format(
        challenge_seen, answered, connected), flush=True)
    if not connected:
        print("[client] последние строки вывода openvpn:", flush=True)
        for line in output[-15:]:
            print("[client][openvpn] {}".format(line), flush=True)
    return 0 if connected else 2


if __name__ == "__main__":
    sys.exit(main())
