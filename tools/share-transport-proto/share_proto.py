#!/usr/bin/env python3
"""Self-built screen-share transport prototype (design card §82.5).

A minimal end-to-end proof of the pipeline shape a fully
in-house transport would take — capture-side frame source ->
our own framing -> room relay -> receiver — built to MEASURE
what can be measured on one machine (framing/relay overhead,
per-relay throughput headroom) and to ground the written
conclusion about what cannot (WAN latency, NAT behaviour).

Wire format (all integers big-endian):
    magic   2B  'TC'
    type    1B  1 = video frame
    seq     4B  frame sequence number
    ts_us   8B  sender clock, microseconds
    len     4B  payload length
    payload ..  frame bytes (incompressible filler standing in
                for encoded H.264 output)

Roles (subcommands): relay | sender | receiver. Standard
library only. This is a feasibility sample, NOT production
code: no encryption, no congestion control, no NAT traversal —
those gaps are the point of the report it feeds.
"""

import argparse
import asyncio
import json
import os
import statistics
import struct
import sys
import time

HEADER = struct.Struct(">2sBIQI")
MAGIC = b"TC"
TYPE_VIDEO = 1

# Frame-size model for a 720x1280 @ 30fps share at ~1.5 Mbps:
# average frame ~6.1 KB, a keyframe (~48 KB) every 2 seconds.
AVG_FRAME = 6_250
KEY_FRAME = 48_000
KEY_EVERY = 60  # frames


def frame_payload(seq: int, filler: bytes) -> bytes:
    size = KEY_FRAME if seq % KEY_EVERY == 0 else AVG_FRAME
    reps = size // len(filler) + 1
    return (filler * reps)[:size]


async def read_exact(reader: asyncio.StreamReader, n: int) -> bytes:
    data = await reader.readexactly(n)
    return data


# ---------------------------------------------------------------- relay

class Room:
    def __init__(self) -> None:
        self.sender: asyncio.StreamWriter | None = None
        self.receivers: set[asyncio.StreamWriter] = set()
        self.bytes_forwarded = 0


class Relay:
    def __init__(self) -> None:
        self.rooms: dict[str, Room] = {}

    async def handle(self, reader: asyncio.StreamReader,
                     writer: asyncio.StreamWriter) -> None:
        try:
            hello = await read_exact(reader, 5)
            role, room_len = hello[0:1], hello[4]
            room_name = (await read_exact(reader, room_len)).decode()
            room = self.rooms.setdefault(room_name, Room())
            if role == b"S":
                room.sender = writer
                await self.pump(reader, room)
            else:
                room.receivers.add(writer)
                # Receivers send nothing; just hold the socket.
                await reader.read()
        except (asyncio.IncompleteReadError, ConnectionResetError):
            pass
        finally:
            writer.close()

    async def pump(self, reader: asyncio.StreamReader, room: Room) -> None:
        while True:
            header = await read_exact(reader, HEADER.size)
            magic, ftype, seq, ts_us, plen = HEADER.unpack(header)
            if magic != MAGIC:
                raise ValueError("bad magic")
            payload = await read_exact(reader, plen)
            packet = header + payload
            room.bytes_forwarded += len(packet) * max(1, len(room.receivers))
            dead = []
            for w in room.receivers:
                try:
                    w.write(packet)
                    await w.drain()
                except (ConnectionResetError, BrokenPipeError):
                    dead.append(w)
            for w in dead:
                room.receivers.discard(w)


async def run_relay(port: int) -> None:
    relay = Relay()
    server = await asyncio.start_server(relay.handle, "127.0.0.1", port)
    print(f"relay listening on 127.0.0.1:{port}", flush=True)
    async with server:
        await server.serve_forever()


# ---------------------------------------------------------------- sender

async def run_sender(port: int, room: str, seconds: float,
                     rate: float) -> None:
    reader, writer = await asyncio.open_connection("127.0.0.1", port)
    name = room.encode()
    writer.write(b"S" + b"\x00\x00\x00" + bytes([len(name)]) + name)
    await writer.drain()
    filler = os.urandom(8192)
    seq = 0
    deadline = time.monotonic() + seconds
    interval = 1.0 / (30.0 * rate)
    sent = 0
    bytes_sent = 0
    while time.monotonic() < deadline:
        payload = frame_payload(seq, filler)
        ts_us = time.time_ns() // 1000
        writer.write(HEADER.pack(MAGIC, TYPE_VIDEO, seq, ts_us,
                                 len(payload)) + payload)
        bytes_sent += HEADER.size + len(payload)
        sent += 1
        seq += 1
        if seq % 10 == 0:
            await writer.drain()
        await asyncio.sleep(interval)
    await writer.drain()
    writer.close()
    print(json.dumps({"role": "sender", "room": room, "frames": sent,
                      "bytes": bytes_sent,
                      "mbps": round(bytes_sent * 8 / seconds / 1e6, 3)}),
          flush=True)


# ---------------------------------------------------------------- receiver

async def run_receiver(port: int, room: str, seconds: float,
                       out: str) -> None:
    reader, writer = await asyncio.open_connection("127.0.0.1", port)
    name = room.encode()
    writer.write(b"R" + b"\x00\x00\x00" + bytes([len(name)]) + name)
    await writer.drain()
    latencies_ms: list[float] = []
    jitters: list[float] = []
    last_transit: float | None = None
    frames = 0
    bytes_got = 0
    last_seq: int | None = None
    lost = 0
    deadline = time.monotonic() + seconds
    try:
        while time.monotonic() < deadline:
            header = await asyncio.wait_for(
                read_exact(reader, HEADER.size), timeout=seconds)
            magic, ftype, seq, ts_us, plen = HEADER.unpack(header)
            if magic != MAGIC:
                raise ValueError("bad magic")
            await read_exact(reader, plen)
            now_us = time.time_ns() // 1000
            transit = (now_us - ts_us) / 1000.0  # ms
            latencies_ms.append(transit)
            if last_transit is not None:
                jitters.append(abs(transit - last_transit))
            last_transit = transit
            if last_seq is not None and seq > last_seq + 1:
                lost += seq - last_seq - 1
            last_seq = seq if last_seq is None else max(last_seq, seq)
            frames += 1
            bytes_got += HEADER.size + plen
    except (asyncio.IncompleteReadError, asyncio.TimeoutError,
            ConnectionResetError):
        pass
    writer.close()

    def pct(values: list[float], q: float) -> float:
        if not values:
            return 0.0
        values = sorted(values)
        idx = min(len(values) - 1, int(q * len(values)))
        return round(values[idx], 3)

    stats = {
        "role": "receiver", "room": room, "frames": frames,
        "bytes": bytes_got, "lost": lost,
        "latency_ms_avg": round(statistics.mean(latencies_ms), 3)
        if latencies_ms else 0.0,
        "latency_ms_p50": pct(latencies_ms, 0.50),
        "latency_ms_p95": pct(latencies_ms, 0.95),
        "latency_ms_max": round(max(latencies_ms), 3)
        if latencies_ms else 0.0,
        "jitter_ms_avg": round(statistics.mean(jitters), 3)
        if jitters else 0.0,
    }
    print(json.dumps(stats), flush=True)
    if out:
        with open(out, "a", encoding="utf-8") as fh:
            fh.write(json.dumps(stats) + "\n")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("role", choices=["relay", "sender", "receiver"])
    parser.add_argument("--port", type=int, default=17890)
    parser.add_argument("--room", default="proto")
    parser.add_argument("--seconds", type=float, default=20.0)
    parser.add_argument("--rate", type=float, default=1.0,
                        help="sender frame-rate multiplier")
    parser.add_argument("--out", default="")
    args = parser.parse_args()
    if args.role == "relay":
        asyncio.run(run_relay(args.port))
    elif args.role == "sender":
        asyncio.run(run_sender(args.port, args.room, args.seconds,
                               args.rate))
    else:
        asyncio.run(run_receiver(args.port, args.room, args.seconds,
                                 args.out))


if __name__ == "__main__":
    main()
