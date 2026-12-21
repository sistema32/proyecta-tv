#!/usr/bin/env python3
"""Exit 0 if the middle of a screenshot (an 8-bit RGB or RGBA PNG, as adb screencap makes) is
dark, else 1. Plain Python, so CI needs no imaging library.

    png_dark.py screenshot.png [max_brightness]
"""
import struct
import sys
import zlib


def read_png(path):
    data = open(path, "rb").read()
    assert data[:8] == b"\x89PNG\r\n\x1a\n", "not a PNG"
    pos, idat, width, height, channels = 8, b"", 0, 0, 0
    while pos < len(data):
        length, kind = struct.unpack(">I4s", data[pos:pos + 8])
        chunk = data[pos + 8:pos + 8 + length]
        pos += 12 + length
        if kind == b"IHDR":
            width, height, depth, color, _, _, interlace = struct.unpack(">IIBBBBB", chunk)
            assert depth == 8 and color in (2, 6) and interlace == 0, "unsupported PNG"
            channels = 3 if color == 2 else 4
        elif kind == b"IDAT":
            idat += chunk
        elif kind == b"IEND":
            break
    raw = zlib.decompress(idat)
    stride = width * channels
    rows, prev, i = [], bytearray(stride), 0
    for _ in range(height):
        f = raw[i]
        line = bytearray(raw[i + 1:i + 1 + stride])
        i += 1 + stride
        for x in range(stride):
            a = line[x - channels] if x >= channels else 0
            b = prev[x]
            c = prev[x - channels] if x >= channels else 0
            if f == 1:
                line[x] = (line[x] + a) & 255
            elif f == 2:
                line[x] = (line[x] + b) & 255
            elif f == 3:
                line[x] = (line[x] + (a + b) // 2) & 255
            elif f == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[x] = (line[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        rows.append(line)
        prev = line
    return width, height, channels, rows


def main():
    limit = int(sys.argv[2]) if len(sys.argv) > 2 else 40
    width, height, channels, rows = read_png(sys.argv[1])
    brightest = 0
    # The middle of the screen: a timer or message would be at the top
    for y in range(height // 3, 2 * height // 3, 4):
        row = rows[y]
        for x in range(width // 4, 3 * width // 4, 4):
            o = x * channels
            brightest = max(brightest, row[o], row[o + 1], row[o + 2])
    print("brightest in the middle:", brightest)
    sys.exit(0 if brightest < limit else 1)


if __name__ == "__main__":
    main()
