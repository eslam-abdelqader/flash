#!/usr/bin/env python3
"""Rewrite an APK zip with a fixed timestamp on every entry, so two builds from the
same source and key produce the same bytes. Entry order and compression are kept,
which matters: resources.arsc must stay stored and .so files must stay stored."""
import sys
import zipfile

FIXED = (1980, 1, 1, 0, 0, 0)


def main(src, dst):
    with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w") as zout:
        for info in zin.infolist():
            data = zin.read(info.filename)
            out = zipfile.ZipInfo(info.filename, date_time=FIXED)
            out.compress_type = info.compress_type
            out.external_attr = info.external_attr
            out.internal_attr = info.internal_attr
            out.create_system = 0
            zout.writestr(out, data)
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 3:
        print("usage: normalize_zip.py in.apk out.apk", file=sys.stderr)
        sys.exit(2)
    sys.exit(main(sys.argv[1], sys.argv[2]))
