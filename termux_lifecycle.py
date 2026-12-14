"""Client for AccessDroid's authenticated Termux lifecycle state."""

import argparse
import hashlib
import hmac
import json
import secrets
import socket
import struct
from pathlib import Path


class Lifecycle:
    def __init__(self, service: str, *, key_file: Path | None = None):
        self.service = service
        self.key_file = key_file or Path.home() / ".config/accessdroid/bridge.key"

    def _request(self, action: str, **fields) -> dict:
        key = self.key_file.read_bytes().strip()
        client_nonce = secrets.token_bytes(32)

        def proof(role: bytes, server_nonce: bytes) -> bytes:
            return hmac.digest(key, role + client_nonce + server_nonce, hashlib.sha256)

        payload = json.dumps({"action": action, "service": self.service, **fields}).encode()
        if len(payload) > 1024:
            raise ValueError("Lifecycle request exceeds 1024 bytes")
        with socket.create_connection(("127.0.0.1", 48723), timeout=2) as connection:
            with connection.makefile("rb") as response:
                connection.sendall(client_nonce)
                server_nonce = response.read(32)
                server_proof = response.read(32)
                if not hmac.compare_digest(server_proof, proof(b"server", server_nonce)):
                    raise RuntimeError("Could not authenticate AccessDroid")
                connection.sendall(proof(b"client", server_nonce))
                connection.sendall(struct.pack(">BI", 4, len(payload)) + payload)
                result = json.loads(response.read(4096))
        if result.get("ok") is not True:
            raise RuntimeError(result.get("error", "Lifecycle request failed"))
        return result

    def armed(self) -> bool:
        return self._request("status")["armed"]

    def arm(self) -> None:
        """Record an explicit start, not a process restart."""
        self._request("arm")

    def disarm(self) -> None:
        """Record an explicit stop before shutting the service down."""
        self._request("disarm")

    def register(self, port: int, health_path: str = "/health") -> None:
        """Arm monitoring with a loopback HTTP check and named recovery hook."""
        self._request("register", port=port, healthPath=health_path)

    def termux_exit(self) -> None:
        """Disarm every service for a deliberate Termux notification Exit."""
        self._request("termux-exit")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("status", "diagnostics", "arm", "disarm", "register", "termux-exit"))
    parser.add_argument("service", nargs="?")
    parser.add_argument("--port", type=int)
    parser.add_argument("--health-path", default="/health")
    arguments = parser.parse_args()
    if arguments.service is None and arguments.action != "termux-exit":
        parser.error("service is required")
    lifecycle = Lifecycle(arguments.service or "")
    try:
        if arguments.action == "status":
            print("armed" if lifecycle.armed() else "disarmed")
        elif arguments.action == "diagnostics":
            print(json.dumps(lifecycle._request("status")))
        elif arguments.action == "arm":
            lifecycle.arm()
        elif arguments.action == "disarm":
            lifecycle.disarm()
        elif arguments.action == "register":
            if arguments.port is None:
                parser.error("--port is required for register")
            lifecycle.register(arguments.port, arguments.health_path)
        else:
            lifecycle.termux_exit()
    except (OSError, RuntimeError, ValueError) as error:
        parser.exit(1, f"{error}\n")
