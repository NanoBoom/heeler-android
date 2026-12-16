"""Terminate TLS on LISTEN_PORT and relay the bytes to 127.0.0.1:TARGET_PORT.

test-tailnet.sh runs it beside Headscale: Tailscale clients reach a DERP
relay only over TLS, and Headscale's embedded DERP speaks plain HTTP. The
DERP map pins this relay's self-signed certificate by its SHA-256
(`sha256-raw:` in the node's CertName), so clients need no trust store entry.

usage: tls-relay.py LISTEN_PORT TARGET_PORT CERT KEY
"""
import asyncio
import ssl
import sys


async def pump(reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
    try:
        while data := await reader.read(65536):
            writer.write(data)
            await writer.drain()
    except (ConnectionError, ssl.SSLError):
        pass
    finally:
        writer.close()


async def main() -> None:
    listen_port, target_port, cert, key = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3], sys.argv[4]
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(cert, key)

    async def serve(reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        try:
            target_reader, target_writer = await asyncio.open_connection("127.0.0.1", target_port)
        except OSError:
            writer.close()
            return
        await asyncio.gather(pump(reader, target_writer), pump(target_reader, writer))

    server = await asyncio.start_server(serve, "0.0.0.0", listen_port, ssl=context)
    async with server:
        await server.serve_forever()


asyncio.run(main())
