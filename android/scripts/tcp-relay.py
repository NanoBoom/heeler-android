"""Relay 127.0.0.1:LOCAL_PORT to REMOTE_HOST:REMOTE_PORT.

macOS's Local Network privacy blocks Homebrew's adb from reaching LAN devices
("No route to host") but lets Apple's own Python through, so adb connects to
loopback and this relay carries the bytes. Run with /usr/bin/python3.

usage: tcp-relay.py LOCAL_PORT REMOTE_HOST REMOTE_PORT
"""
import socket
import sys
import threading


def pump(src: socket.socket, dst: socket.socket) -> None:
    try:
        while data := src.recv(65536):
            dst.sendall(data)
    except OSError:
        pass
    finally:
        for s in (src, dst):
            try:
                s.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass


def main() -> None:
    local_port, host, port = int(sys.argv[1]), sys.argv[2], int(sys.argv[3])
    server = socket.socket()
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind(("127.0.0.1", local_port))
    server.listen()
    print(f"relay 127.0.0.1:{local_port} -> {host}:{port}", flush=True)
    while True:
        client, _ = server.accept()
        try:
            upstream = socket.create_connection((host, port), timeout=10)
            upstream.settimeout(None)
        except OSError as error:
            print(f"upstream failed: {error}", flush=True)
            client.close()
            continue
        for a, b in ((client, upstream), (upstream, client)):
            threading.Thread(target=pump, args=(a, b), daemon=True).start()


if __name__ == "__main__":
    main()
