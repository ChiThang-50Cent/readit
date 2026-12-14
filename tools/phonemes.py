#!/usr/bin/env python3
"""Extract Vietnamese pronunciations from the pinned SEA-G2P dictionary."""
import gzip
import hashlib
import pathlib
import struct
import urllib.request

REV = "b98ca19a1365662d70b06bf4e85dd97256629f65"
URL = f"https://raw.githubusercontent.com/pnnbao97/sea-g2p/{REV}/python/sea_g2p/sea_g2p.bin"
DEST = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/g2p.tsv.gz"


def main():
    cache = pathlib.Path(__file__).resolve().parents[1] / 'build/dep/sea_g2p.bin'
    if cache.exists():
        data = cache.read_bytes()
    else:
        with urllib.request.urlopen(URL, timeout=45) as response:
            data = response.read()
    if hashlib.sha256(data).hexdigest() != '4346e690d0711ebc5231e7a42c5c88aaf6e40377e894b4617c018fd81c6f4096':
        raise ValueError("unexpected SEA-G2P dictionary checksum")
    magic, version, strings, merged, common, offsets, mpos, cpos = struct.unpack_from("<4s7I", data)
    if magic != b"SEAP" or version not in (1, 2):
        raise ValueError("unsupported SEA-G2P dictionary")
    base = 48 if version == 2 else 32

    def string(index):
        if index >= strings:
            raise ValueError("invalid string index")
        start = base + struct.unpack_from("<I", data, offsets + index * 4)[0]
        return data[start:data.index(b"\0", start)].decode("utf-8")

    entries = {}
    for n in range(merged):
        key, value = struct.unpack_from("<2I", data, mpos + 8 * n)
        word, phone = string(key), string(value)
        if not phone.startswith("<en>"):
            entries[word] = phone
    for n in range(common):
        key, vi, _ = struct.unpack_from("<3I", data, cpos + 12 * n)
        word, phone = string(key), string(vi)
        if phone:
            entries[word] = phone
    DEST.parent.mkdir(parents=True, exist_ok=True)
    with DEST.open("wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, mtime=0) as out:
            for word, phone in sorted(entries.items()):
                if not any(c in word + phone for c in "\t\r\n"):
                    out.write(f"{word}\t{phone}\n".encode("utf-8"))
    print(f"Wrote {len(entries)} entries to {DEST}")


if __name__ == "__main__":
    main()
