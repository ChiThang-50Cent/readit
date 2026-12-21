#!/usr/bin/env python3
"""Extract Vietnamese and English pronunciations from the pinned SEA-G2P dictionary."""
import array
import gzip
import hashlib
import pathlib
import re
import struct
import sys
import tempfile
import urllib.request

REV = "b98ca19a1365662d70b06bf4e85dd97256629f65"
ROOT = pathlib.Path(__file__).resolve().parents[1]
BIN_URL = f"https://raw.githubusercontent.com/pnnbao97/sea-g2p/{REV}/python/sea_g2p/sea_g2p.bin"
TOP_URL = f"https://raw.githubusercontent.com/pnnbao97/sea-g2p/{REV}/src/lang/en/top_words.rs"
BIN_SHA256 = "4346e690d0711ebc5231e7a42c5c88aaf6e40377e894b4617c018fd81c6f4096"
TOP_SHA256 = "6c303c0fff81e6150fd07e96d41573b625a8a8cd8ff8e3a151e3f6f40904dddf"
DEST = ROOT / "app/src/main/assets/g2p.tsv.gz"
EN_DEST = ROOT / "app/src/main/assets/g2p-en.bin.gz"
EN_MAGIC = b"EG2P"
EN_VERSION = 1


def read_verified(url, cache, expected_sha256, label):
    if cache.exists():
        data = cache.read_bytes()
        if hashlib.sha256(data).hexdigest() == expected_sha256:
            return data
        cache.unlink()
    with urllib.request.urlopen(url, timeout=45) as response:
        data = response.read()
    if hashlib.sha256(data).hexdigest() != expected_sha256:
        raise ValueError(f"unexpected {label} checksum")
    cache.parent.mkdir(parents=True, exist_ok=True)
    temporary = cache.with_suffix(cache.suffix + ".tmp")
    temporary.write_bytes(data)
    temporary.replace(cache)
    return data


def read_bin():
    return read_verified(BIN_URL, ROOT / "build/dep/sea_g2p.bin", BIN_SHA256, "SEA-G2P dictionary")


def read_top_words():
    cache = ROOT / "build/dep/en_top_words.rs"
    data = read_verified(TOP_URL, cache, TOP_SHA256, "SEA-G2P top words")
    text = data.decode("utf-8")
    body = text[text.index("["):text.index("].into_iter")]
    return set(re.findall(r'"([^"]*)"', body))


def common_phone(vi, en):
    if en != "":
        return en.replace("<en>", "").strip()
    if vi != "":
        return vi.strip()
    return en.replace("<en>", "").strip()


def main():
    data = read_bin()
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

    top_words = read_top_words()
    common_rows = []
    for n in range(common):
        key, vi, en = struct.unpack_from("<3I", data, cpos + 12 * n)
        word = string(key)
        common_rows.append((word, common_phone(string(vi), string(en))))
    common_rows.sort(key=lambda item: item[0].encode("utf-8"))
    common_keys = [word.encode("utf-8") for word, _ in common_rows]
    if any(left > right for left, right in zip(common_keys, common_keys[1:])):
        raise ValueError("common word rows are not sorted")

    entry_offsets = array.array("I", [0])
    top_offsets = array.array("I", [0])
    with tempfile.TemporaryFile() as records, tempfile.TemporaryFile() as top_records:
        count = 0
        common_index = 0
        previous_word = None

        def emit(word, phone):
            nonlocal count
            record = word.encode("utf-8") + b"\0" + phone.encode("utf-8") + b"\0"
            records.write(record)
            entry_offsets.append(entry_offsets[-1] + len(record))
            count += 1

        for n in range(merged):
            key, phone_id = struct.unpack_from("<2I", data, mpos + 8 * n)
            word = string(key)
            word_bytes = word.encode("utf-8")
            if previous_word is not None and word_bytes < previous_word:
                raise ValueError("merged dictionary rows are not sorted")
            previous_word = word_bytes
            while common_index < len(common_rows) and common_rows[common_index][0].encode("utf-8") < word_bytes:
                emit(common_rows[common_index][0], common_rows[common_index][1])
                common_index += 1
            if common_index < len(common_rows) and common_rows[common_index][0].encode("utf-8") == word_bytes:
                common_index += 1
            emit(word, string(phone_id).replace("<en>", "").strip())
        while common_index < len(common_rows):
            emit(common_rows[common_index][0], common_rows[common_index][1])
            common_index += 1

        top_sorted = sorted(top_words, key=lambda word: word.encode("utf-8"))
        for word in top_sorted:
            record = word.encode("utf-8") + b"\0"
            top_records.write(record)
            top_offsets.append(top_offsets[-1] + len(record))

        if sys.byteorder != "little":
            entry_offsets.byteswap()
            top_offsets.byteswap()
        with EN_DEST.open("wb") as raw:
            with gzip.GzipFile(filename="", mode="wb", fileobj=raw, mtime=0) as out:
                out.write(EN_MAGIC + struct.pack("<III", EN_VERSION, count, len(top_sorted)))
                out.write(entry_offsets.tobytes())
                records.seek(0)
                while True:
                    chunk = records.read(1024 * 1024)
                    if not chunk:
                        break
                    out.write(chunk)
                out.write(top_offsets.tobytes())
                top_records.seek(0)
                while True:
                    chunk = top_records.read(1024 * 1024)
                    if not chunk:
                        break
                    out.write(chunk)
    print(f"Wrote {count} English entries and {len(top_sorted)} top words to {EN_DEST}")


if __name__ == "__main__":
    main()
