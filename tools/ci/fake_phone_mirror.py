#!/usr/bin/env python3
"""Acts as a phone showing its screen on the TV, for the emulator test.

Asks with POST /api/v1/mirror, then sends an H.264 clip (Annex B, one slice per frame) over
the mirror connection, as MirrorSender does on a phone (see MirrorStream.java).

usage: fake_phone_mirror.py <tv host> <token> <clip.h264> <seconds> [width height]
"""
import json
import re
import socket
import struct
import sys
import time
import urllib.request

MAGIC = 0x50524A4D
FLAG_CONFIG, FLAG_KEY, FLAG_FORMAT, FLAG_END = 1, 2, 4, 8


def frames(clip):
    """(flags, data) for each frame: SPS+PPS as the config, then one picture per frame."""
    starts = [m.start() for m in re.finditer(b"\x00\x00\x01", clip)]
    # Four-byte start codes: the NAL begins one byte earlier
    starts = [s - 1 if s > 0 and clip[s - 1] == 0 else s for s in starts]
    nals = [clip[a:b] for a, b in zip(starts, starts[1:] + [len(clip)])]
    config, pending, out = b"", b"", []
    for nal in nals:
        kind = nal[nal.index(b"\x00\x00\x01") + 3] & 0x1F
        if kind in (7, 8) and not out and not pending:
            config += nal
        elif kind in (1, 5):
            out.append((FLAG_KEY if kind == 5 else 0, pending + nal))
            pending = b""
        else:
            pending += nal
    return config, out


def send(sock, flags, pts, data):
    sock.sendall(struct.pack(">iBq", len(data), flags, pts) + data)


def main():
    host, token, path, seconds = sys.argv[1], sys.argv[2], sys.argv[3], float(sys.argv[4])
    width, height = (int(sys.argv[5]), int(sys.argv[6])) if len(sys.argv) > 6 else (640, 360)
    body = json.dumps({"sender": "Celular CI", "token": token, "kind": "screen"}).encode()
    req = urllib.request.Request("http://%s:47900/api/v1/mirror" % host, body,
                                 {"Content-Type": "application/json"})
    answer = json.load(urllib.request.urlopen(req, timeout=10))
    print("mirror: %s" % json.dumps(answer), flush=True)
    config, pictures = frames(open(path, "rb").read())
    sock = socket.create_connection((host, answer["port"]), timeout=10)
    sock.sendall(struct.pack(">ii", MAGIC, 1) + answer["session"].encode("ascii"))
    send(sock, FLAG_FORMAT, 0, struct.pack(">iii", width, height, 0))
    send(sock, FLAG_CONFIG, 0, config)
    start, n = time.monotonic(), 0
    while time.monotonic() - start < seconds:
        flags, data = pictures[n % len(pictures)]
        send(sock, flags, int(n * 1e6 / 15), data)
        n += 1
        time.sleep(max(0.0, start + n / 15.0 - time.monotonic()))
    send(sock, FLAG_END, 0, b"")
    sock.close()
    print("sent %d frames" % n, flush=True)


if __name__ == "__main__":
    main()
