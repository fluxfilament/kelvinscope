#!/usr/bin/env python3
"""Write a Kelvinscope snapshot as a FLIR-style radiometric JPEG, then check
that readers other than ours get the same temperatures out of it.

The question behind it: can a snapshot be one ordinary JPEG that any gallery
shows, while exiftool, flyr, Thermimage and FLIR's own software still find the
measurement inside? FLIR's radiometric JPEG does exactly that - the picture is
the JPEG itself, the sensor counts and the conversion parameters sit in an FFF
blob split across APP1 "FLIR" segments. The format has no published
specification. Everything here follows exiftool's reading of it
(lib/Image/ExifTool/FLIR.pm) and the layout of the JPEGs the FLIR ONE app
2.20.1 saves, so the output is only as good as those readers find it. FLIR's
own software is not tested by this script.

What goes into the file:
  - the picture: the snapshot card if given, else a grey rendering of the counts;
  - EXIF: Software and the time the snapshot was taken;
  - FFF record RawData (0x01): the counts, turned the way the card is, on the
    Planck coefficients' scale (USB counts x 4), as a 16-bit PNG stored low
    byte first like FLIR's own (or as plain little-endian words, --raw-format raw);
  - FFF record CameraInfo (0x20): emissivity, reflected temperature, IR window,
    air, Planck R1/B/F/O/R2, at exiftool's offsets, little-endian;
  - FFF record 0x4B53: the PGM header as key=value lines, for what FLIR's format
    has no field for (the user's correction above all). Readers should skip a
    record type they do not know; --no-extra leaves it out to tell if one does not.

Usage, from the repository root:
  python3 tools/fff_write_check.py SNAPSHOT.pgm [--card CARD.png] [-o OUT.jpg]
      [--raw-format png|raw] [--no-extra] [--exiftool PATH] [--write-only]
  python3 tools/fff_write_check.py SNAPSHOT.pgm --check SHARED-thermal.jpg [--exiftool PATH]

--check reads a JPEG the app wrote ("Share as Thermal JPEG", or the samples
FlirJpegTest leaves in app/build/flir-jpeg/) instead of writing one, and runs
the same checks against the PGM it was made from, with the emissivity and
reflected temperature of the .json beside it when they were edited.

Needs Pillow. The checks use exiftool when found (--exiftool, $EXIFTOOL or
PATH; an unpacked release tarball runs with plain perl, no install needed) and
flyr when importable (pip install flyr). A reader that is not there is
reported as skipped, never as passed. Exit status 1 if any check fails.
"""
import argparse
import datetime as dt
import io
import json
import math
import os
import shutil
import struct
import subprocess
import sys
import zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import fff_parse  # noqa: E402  (our own reader, for the read-back check)

try:
    from PIL import Image
except ImportError:
    sys.exit("needs Pillow: pip install pillow")

# Planck.kt: the USB stream carries a quarter of the scale the coefficients
# are calibrated against; FLIR's JPEGs hold the full scale.
USB_SCALE = 4

# What the FLIR ONE app writes into CameraInfo for the air, and what Kelvinscope
# assumes: 1 m, 50 % humidity, FLIR's own transmission coefficients. At 20 C
# they give the air transmission 0.9957 that Planck.kt uses.
FLIR_ONE_AIR = dict(distance=1.0, humidity=0.5,
                    alpha1=0.006569, alpha2=0.01262,
                    beta1=-0.002276, beta2=-0.006677, x=1.9)

RAW_DATA, CAMERA_INFO = 0x01, 0x20
KELVINSCOPE_RECORD = 0x4B53  # "KS"; no reader knows this type
CAMERA_INFO_SIZE = 2476      # as the FLIR ONE app writes it
CREATOR = b"Kelvinscope"
CHUNK = 65524                # FLIR ONE app: APP1 length 65534 = 2 + 8 header + 65524
# The FLIR ONE app's index has 14 slots, the unused ones zero. Not just looks:
# flyr 5.1 reads index entry n at offset 32 * n from the start of the blob
# instead of after the 64-byte header, so it sees only the first count - 2
# entries. FLIR's spare slots hide that; without them flyr misses CameraInfo.
INDEX_SLOTS = 14

REQUIRED = ("r1", "b", "f", "o", "r2", "emissivity", "reflected_k",
            "window_transmission", "window_k", "air_k", "air_transmission")


# ---------------------------------------------------------------- the snapshot

def read_pgm(path):
    """The 16-bit PGM RawCounts.kt writes: counts plus key=value comments."""
    data = open(path, "rb").read()
    at = 0

    def line():
        nonlocal at
        end = data.index(b"\n", at)
        text = data[at:end].decode("utf-8")
        at = end + 1
        return text

    if line() != "P5":
        raise ValueError(f"{path}: not a binary PGM")
    meta, tokens = {}, []
    while len(tokens) < 3:
        text = line()
        if text.startswith("#"):
            key, eq, value = text[1:].strip().partition("=")
            if eq:
                meta[key] = value
        else:
            tokens += text.split()
    width, height = int(tokens[0]), int(tokens[1])
    if tokens[2] != "65535":
        raise ValueError(f"{path}: not a 16-bit PGM")
    counts = list(struct.unpack(f">{width * height}H", data[at:at + 2 * width * height]))
    missing = [k for k in REQUIRED if k not in meta]
    if missing:
        raise ValueError(f"{path}: no {', '.join(missing)} in the header")
    return width, height, counts, meta


def orient(raw, width, height, rotation, mirrored):
    """RawCounts.orient: turn clockwise by rotation, then mirror left to right."""
    r = rotation % 360
    out_w, out_h = (width, height) if r % 180 == 0 else (height, width)
    out = [0] * len(raw)
    for y in range(height):
        for x in range(width):
            cx, cy = 2 * x + 1 - width, 2 * y + 1 - height
            rx, ry = {90: (-cy, cx), 180: (-cx, -cy), 270: (cy, -cx)}.get(r, (cx, cy))
            if mirrored:
                rx = -rx
            out[(ry + out_h - 1) // 2 * out_w + (rx + out_w - 1) // 2] = raw[y * width + x]
    return out_w, out_h, out


class KelvinscopeModel:
    """Planck.kt's conversion for counts on the full scale, without the correction."""

    def __init__(self, meta):
        g = lambda k: float(meta[k])  # noqa: E731
        self.r1, self.b, self.f, self.o, self.r2 = g("r1"), g("b"), g("f"), g("o"), g("r2")
        e, t, w = g("emissivity"), g("air_transmission"), g("window_transmission")
        air = self.black_body(g("air_k"))
        self.gain = e * t * w * t
        self.stray = ((1 - e) / e * self.black_body(g("reflected_k"))
                      + (1 - t) / (e * t) * air
                      + (1 - w) / (e * t * w) * self.black_body(g("window_k"))
                      + (1 - t) / (e * t * w * t) * air)
        self.correction = (float(meta.get("correction_gain", 1)),
                           float(meta.get("correction_offset", 0)))

    def black_body(self, kelvin):
        return self.r1 / (self.r2 * (math.exp(self.b / kelvin) - self.f)) - self.o

    def celsius(self, counts):
        obj = counts / self.gain - self.stray
        ratio = self.r1 / (self.r2 * (obj + self.o)) + self.f
        return self.b / math.log(ratio) - 273.15 if ratio > 0 else float("nan")


def flir_tau(air_k, distance, humidity, alpha1, alpha2, beta1, beta2, x):
    """FLIR's transmission of half the path through air (exiftool, Thermimage)."""
    t = air_k - 273.15
    h2o = humidity * math.exp(1.5587 + 0.06939 * t - 0.00027816 * t ** 2 + 0.00000068455 * t ** 3)
    s = -math.sqrt(distance / 2)
    return (x * math.exp(s * (alpha1 + beta1 * math.sqrt(h2o)))
            + (1 - x) * math.exp(s * (alpha2 + beta2 * math.sqrt(h2o))))


def raw2temp(raw, tags):
    """Thermimage's raw2temp on exiftool's numbers (-n: temperatures in C)."""
    k = lambda name: tags[name] + 273.15  # noqa: E731
    r1, r2, b, f, o = (tags[n] for n in ("PlanckR1", "PlanckR2", "PlanckB", "PlanckF", "PlanckO"))
    e, w = tags["Emissivity"], tags["IRWindowTransmission"]
    tau = flir_tau(k("AtmosphericTemperature"), tags["ObjectDistance"], tags["RelativeHumidity"],
                   tags["AtmosphericTransAlpha1"], tags["AtmosphericTransAlpha2"],
                   tags["AtmosphericTransBeta1"], tags["AtmosphericTransBeta2"],
                   tags["AtmosphericTransX"])
    bb = lambda kelvin: r1 / (r2 * (math.exp(b / kelvin) - f)) - o  # noqa: E731
    air = bb(k("AtmosphericTemperature"))
    stray = ((1 - e) / e * bb(k("ReflectedApparentTemperature"))
             + (1 - tau) / (e * tau) * air
             + (1 - w) / (e * tau * w) * bb(k("IRWindowTemperature"))
             + (1 - tau) / (e * tau * w * tau) * air)
    obj = raw / (e * tau * w * tau) - stray
    return b / math.log(r1 / (r2 * (obj + o)) + f) - 273.15


# ------------------------------------------------------------------ the writer

def png16(width, height, values, low_byte_first):
    """A 16-bit greyscale PNG. FLIR cameras store the words low byte first
    (exiftool: "the wrong byte order"), so an ordinary decoder reads them
    swapped and FLIR readers swap them back; low_byte_first does the same."""
    fmt = ("<" if low_byte_first else ">") + f"{width}H"
    filtered, prev = bytearray(), bytes(2 * width)
    for y in range(height):
        row = struct.pack(fmt, *values[y * width:(y + 1) * width])
        candidates = (
            (0, row),
            (1, bytes((row[i] - (row[i - 2] if i >= 2 else 0)) & 0xFF for i in range(len(row)))),
            (2, bytes((row[i] - prev[i]) & 0xFF for i in range(len(row)))),
        )
        kind, best = min(candidates, key=lambda c: sum(v if v < 128 else 256 - v for v in c[1]))
        filtered += bytes([kind]) + best
        prev = row

    def chunk(tag, body):
        return struct.pack(">I", len(body)) + tag + body + struct.pack(">I", zlib.crc32(tag + body))

    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 16, 0, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(bytes(filtered), 9))
            + chunk(b"IEND", b""))


def raw_data_record(width, height, values, raw_format):
    """RawData: 16 little-endian words of header, then the image. Subtype 3 is
    PNG, 2 plain little-endian words. Word 0 = 2 marks the byte order."""
    head = struct.pack("<16H", 2, width, height, 0, 0, 0, width - 1, 0, height - 1,
                       0, 0, 0, 0, 0, 0, 0)
    if raw_format == "png":
        return 3, head + png16(width, height, values, low_byte_first=True)
    return 2, head + struct.pack(f"<{width * height}H", *values)


def camera_info_record(width, height, meta, values, taken_at, model):
    rec = bytearray(CAMERA_INFO_SIZE)

    def put(at, fmt, *v):
        struct.pack_into("<" + fmt, rec, at, *v)

    g = lambda k: float(meta[k])  # noqa: E731
    air = FLIR_ONE_AIR
    put(0x00, "HHH", 2, width, height)  # 2 = byte-order mark
    put(0x0C, "II", width - 1, height - 1)
    put(0x20, "ffffff", g("emissivity"), air["distance"], g("reflected_k"),
        g("air_k"), g("window_k"), g("window_transmission"))
    put(0x3C, "f", air["humidity"])
    put(0x58, "fff", g("r1"), g("b"), g("f"))
    put(0x70, "fffff", air["alpha1"], air["alpha2"], air["beta1"], air["beta2"], air["x"])
    # Camera range, clip, warn and saturation limits as the FLIR ONE app states them.
    put(0x90, "8f", 393.15, 233.15, 423.15, 213.15, 393.15, 233.15, 423.15, 213.15)
    if model:
        rec[0xD4:0xD4 + 31] = model.encode("latin-1")[:31].ljust(31, b"\0")
    put(0x308, "if", int(round(g("o"))), g("r2"))
    ordered = sorted(values)
    put(0x310, "HH", ordered[0], ordered[-1])
    put(0x338, "II", ordered[len(ordered) // 2], ordered[-1] - ordered[0])
    if taken_at is not None and taken_at.utcoffset() is not None:
        # Unix time, milliseconds, then minutes *west* of UTC (exiftool's reading).
        put(0x384, "IIh", int(taken_at.timestamp()), 0,
            -int(taken_at.utcoffset().total_seconds() // 60))
    return bytes(rec)


def build_fff(records):
    """FFF blob: 64-byte header, then the record index, then the records.
    Header and index big-endian, like the FLIR ONE app's APP1 data."""
    slots = max(INDEX_SLOTS, len(records) + 2)
    index_at = 0x40
    data_at = index_at + 32 * slots
    head = bytearray(0x40)
    head[0:4] = b"FFF\0"
    head[4:4 + len(CREATOR)] = CREATOR
    struct.pack_into(">IIII", head, 0x14, 100, index_at, slots, 2)
    index, body = bytearray(), bytearray()
    for kind, sub, version, data in records:
        # type, subtype, version, index id, offset, length, parent, object, checksum (0 = none)
        index += struct.pack(">HHIIIIIII", kind, sub, version, 1,
                             data_at + len(body), len(data), 0, 0, 0)
        body += data
    index += bytes(32 * (slots - len(records)))  # empty slots: record type 0
    return bytes(head + index + body)


def flir_segments(fff):
    parts = [fff[i:i + CHUNK] for i in range(0, len(fff), CHUNK)]
    if len(parts) > 256:
        raise ValueError("FFF blob too large for 256 APP1 chunks")
    # "FLIR\0", one byte (1 in FLIR's files), chunk number, number of the last chunk
    return [b"\xff\xe1" + struct.pack(">H", 2 + 8 + len(p)) + b"FLIR\0\x01" + bytes([i, len(parts) - 1]) + p
            for i, p in enumerate(parts)]


def picture(card, width, height, values, taken_at):
    if card:
        img = Image.open(card).convert("RGB")
    else:
        lo, hi = min(values), max(values)
        span = max(1, hi - lo)
        img = Image.frombytes("L", (width, height), bytes((v - lo) * 255 // span for v in values))
        img = img.resize((width * 8, height * 8), Image.NEAREST).convert("RGB")
    exif = Image.Exif()
    exif[0x0131] = "Kelvinscope"  # Software
    if taken_at is not None:
        sub = exif.get_ifd(0x8769)
        sub[0x9003] = taken_at.strftime("%Y:%m:%d %H:%M:%S")  # DateTimeOriginal, local
        z = taken_at.strftime("%z")
        if z:
            sub[0x9011] = z[:3] + ":" + z[3:]                  # OffsetTimeOriginal
    buf = io.BytesIO()
    img.save(buf, "JPEG", quality=95, exif=exif)
    return buf.getvalue()


def after_app_segments(jpeg, segments):
    """Insert after SOI and the APPn segments Pillow wrote (JFIF, EXIF), as FLIR does."""
    if jpeg[:2] != b"\xff\xd8":
        raise ValueError("not a JPEG")
    i = 2
    while jpeg[i] == 0xFF and 0xE0 <= jpeg[i + 1] <= 0xEF:
        i += 2 + struct.unpack(">H", jpeg[i + 2:i + 4])[0]
    return jpeg[:i] + b"".join(segments) + jpeg[i:]


def expected(pgm):
    """What a file made from the PGM should hold: counts turned and on the full scale."""
    width, height, counts, meta = read_pgm(pgm)
    w, h, oriented = orient(counts, width, height, int(meta.get("rotation", 0)),
                            meta.get("mirrored") == "true")
    full = [min(65535, v * USB_SCALE) for v in oriented]
    return w, h, full, meta


def existing(pgm, jpeg):
    """--check: a file written elsewhere (the app's FlirJpeg), PNG RawData assumed."""
    w, h, full, meta = expected(pgm)
    markup = os.path.splitext(pgm)[0] + ".json"
    if os.path.exists(markup):
        with open(markup, encoding="utf-8") as fh:
            edited = json.load(fh)
        if edited.get("emissivity") is not None:
            meta["emissivity"] = str(edited["emissivity"])
        if edited.get("reflected_c") is not None:
            meta["reflected_k"] = str(edited["reflected_c"] + 273.15)
    return dict(width=w, height=h, full=full, meta=meta, raw_format="png",
                raw_image_bytes=None, fff_bytes=len(fff_parse.collect_fff(open(jpeg, "rb").read())),
                jpeg_bytes=os.path.getsize(jpeg))


def write(pgm, card, out, raw_format, extra, model):
    w, h, full, meta = expected(pgm)
    taken_at = dt.datetime.fromisoformat(meta["taken_at"]) if meta.get("taken_at") else None
    subtype, raw_rec = raw_data_record(w, h, full, raw_format)
    records = [(RAW_DATA, subtype, 101, raw_rec),
               (CAMERA_INFO, 1, 116, camera_info_record(w, h, meta, full, taken_at, model))]
    if extra:
        text = "".join(f"{k}={v}\n" for k, v in meta.items())
        records.append((KELVINSCOPE_RECORD, 1, 100, text.encode("utf-8")))
    fff = build_fff(records)
    jpeg = after_app_segments(picture(card, w, h, full, taken_at), flir_segments(fff))
    with open(out, "wb") as fh:
        fh.write(jpeg)
    return dict(width=w, height=h, full=full, meta=meta, raw_format=raw_format,
                raw_image_bytes=len(raw_rec) - 32, fff_bytes=len(fff), jpeg_bytes=len(jpeg))


# ------------------------------------------------------------------ the checks

class Report:
    def __init__(self):
        self.failed = False

    def line(self, status, name, detail=""):
        self.failed |= status == "FAIL"
        print(f"  {status:4} {name}" + (f": {detail}" if detail else ""))


def close(a, b, rel=1e-5):
    return abs(a - b) <= rel * max(1.0, abs(b))


def expected_tags(exp):
    m = exp["meta"]
    g = lambda k: float(m[k])  # noqa: E731
    air = FLIR_ONE_AIR
    return {
        "Emissivity": g("emissivity"), "ObjectDistance": air["distance"],
        "ReflectedApparentTemperature": g("reflected_k") - 273.15,
        "AtmosphericTemperature": g("air_k") - 273.15,
        "IRWindowTemperature": g("window_k") - 273.15,
        "IRWindowTransmission": g("window_transmission"),
        "RelativeHumidity": air["humidity"],
        "PlanckR1": g("r1"), "PlanckB": g("b"), "PlanckF": g("f"),
        "PlanckO": round(g("o")), "PlanckR2": g("r2"),
        "AtmosphericTransAlpha1": air["alpha1"], "AtmosphericTransAlpha2": air["alpha2"],
        "AtmosphericTransBeta1": air["beta1"], "AtmosphericTransBeta2": air["beta2"],
        "AtmosphericTransX": air["x"],
        "RawThermalImageWidth": exp["width"], "RawThermalImageHeight": exp["height"],
    }


def decode_raw_image(blob):
    """Values from a RawData image: PNG words swapped back, or exiftool's TIFF."""
    img = Image.open(io.BytesIO(blob))
    flat = getattr(img, "get_flattened_data", None) or img.getdata  # Pillow 14 drops getdata
    values = list(flat())
    if blob.startswith(b"\x89PNG"):
        values = [((v >> 8) | (v << 8)) & 0xFFFF for v in values]
    return img.size, values


def compare_values(report, name, got, want):
    if got == want:
        report.line("OK", name, f"{len(want)} values identical")
    else:
        diff = sum(1 for a, b in zip(got, want) if a != b) + abs(len(got) - len(want))
        report.line("FAIL", name, f"{diff} of {len(want)} values differ")


def compare_temperatures(report, name, got, want):
    pairs = [(a, b) for a, b in zip(got, want) if not (math.isnan(a) or math.isnan(b))]
    if len(pairs) != len(want):
        report.line("FAIL", name, f"{len(want) - len(pairs)} values missing or NaN")
        return
    worst = max(abs(a - b) for a, b in pairs)
    lo, hi = min(b for _, b in pairs), max(b for _, b in pairs)
    status = "OK" if worst <= 0.05 else "FAIL"
    report.line(status, name, f"max |diff| {worst:.4f} C over {len(pairs)} pixels, scene {lo:.2f}...{hi:.2f} C")


def check_self(report, out, exp, want_c):
    data = open(out, "rb").read()
    fff = fff_parse.collect_fff(data)
    order = fff_parse.byte_order(fff)
    found = {kind: fff[off:off + n] for kind, _sub, off, n in fff_parse.records(fff, order)}
    info = fff_parse.camera_info(found[CAMERA_INFO])
    tags = expected_tags(exp)
    bad = [k for k in info if k in tags and not close(info[k] - (273.15 if k.endswith("Temperature") else 0), tags[k])]
    report.line("FAIL" if bad else "OK", "fff_parse: CameraInfo", ", ".join(bad) or f"{len(info)} fields as written")
    size, values = decode_raw_image(found[RAW_DATA][32:]) if exp["raw_format"] == "png" else (
        (exp["width"], exp["height"]),
        list(struct.unpack(f"<{exp['width'] * exp['height']}H", found[RAW_DATA][32:])))
    compare_values(report, "fff_parse: RawData", values, exp["full"])


def fff_raw_image(path):
    """The PNG inside RawData, or None."""
    fff = fff_parse.collect_fff(open(path, "rb").read())
    order = fff_parse.byte_order(fff)
    for kind, _sub, off, n in fff_parse.records(fff, order):
        if kind == RAW_DATA:
            return fff[off + 32:off + n]
    return None


def find_exiftool(given):
    path = given or os.environ.get("EXIFTOOL") or shutil.which("exiftool")
    if not path:
        return None
    return [path] if os.access(path, os.X_OK) else ["perl", path]


def check_exiftool(report, out, exp, want_c, command):
    if command is None:
        report.line("SKIP", "exiftool", "not found: --exiftool PATH or $EXIFTOOL")
        return
    meta = json.loads(subprocess.run(command + ["-j", "-n", out], check=True,
                                     capture_output=True, text=True).stdout)[0]
    version = subprocess.run(command + ["-ver"], capture_output=True, text=True).stdout.strip()
    for key in ("Warning", "Error"):
        if key in meta:
            report.line("FAIL", f"exiftool {version}: {key}", str(meta[key]))
    tags = expected_tags(exp)
    missing = [k for k in tags if k not in meta]
    bad = [f"{k}={meta[k]} (want {tags[k]})" for k in tags if k in meta and not close(float(meta[k]), tags[k])]
    report.line("FAIL" if missing or bad else "OK", f"exiftool {version}: FLIR tags",
                "; ".join(bad + [f"no {k}" for k in missing]) or f"{len(tags)} tags as written")
    want_type = "PNG" if exp["raw_format"] == "png" else "TIFF"
    got_type = meta.get("RawThermalImageType")
    report.line("OK" if got_type == want_type else "FAIL", "exiftool: RawThermalImageType", str(got_type))
    if meta.get("CreatorSoftware") != CREATOR.decode():
        report.line("FAIL", "exiftool: CreatorSoftware", str(meta.get("CreatorSoftware")))
    blob = subprocess.run(command + ["-b", "-RawThermalImage", out], check=True, capture_output=True).stdout
    if not blob:
        report.line("FAIL", "exiftool: RawThermalImage", "nothing extracted")
        return
    size, values = decode_raw_image(blob)
    compare_values(report, "exiftool: RawThermalImage", values, exp["full"])
    if not missing:
        numbers = {k: float(meta[k]) for k in tags}  # exiftool's JSON quotes some small floats
        got_c = [raw2temp(v, numbers) for v in values]
        compare_temperatures(report, "exiftool + Thermimage formula vs Kelvinscope", got_c, want_c)


def check_flyr(report, out, exp, want_c):
    try:
        import flyr
    except ImportError:
        report.line("SKIP", "flyr", "not importable: pip install flyr, or run with a Python that has it")
        return
    try:
        celsius = flyr.unpack(out).celsius
    except Exception as e:  # noqa: BLE001 - any failure is the finding
        report.line("FAIL", "flyr", f"{type(e).__name__}: {e}")
        return
    if celsius.shape != (exp["height"], exp["width"]):
        report.line("FAIL", "flyr: size", f"{celsius.shape[1]}x{celsius.shape[0]}")
        return
    try:
        from importlib.metadata import version
        name = f"flyr {version('flyr')}"
    except Exception:  # noqa: BLE001 - only the label
        name = "flyr"
    compare_temperatures(report, f"{name}: celsius vs Kelvinscope",
                         [float(v) for v in celsius.flatten()], want_c)


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("pgm", help="the snapshot's raw/*.pgm")
    ap.add_argument("--card", help="the snapshot card PNG for the visible picture")
    ap.add_argument("-o", "--out", help="output JPEG (default: next to the PGM, -flir.jpg)")
    ap.add_argument("--raw-format", choices=("png", "raw"), default="png")
    ap.add_argument("--no-extra", action="store_true", help="leave out the Kelvinscope record")
    ap.add_argument("--camera-model", default="", help="CameraModel string; empty by default")
    ap.add_argument("--exiftool", help="exiftool script or binary")
    ap.add_argument("--write-only", action="store_true")
    ap.add_argument("--check", metavar="JPEG", help="check this JPEG (made from the PGM) instead of writing one")
    args = ap.parse_args()

    if args.check:
        out = args.check
        exp = existing(args.pgm, out)
        raw = fff_raw_image(out)
        exp["raw_image_bytes"] = len(raw) if raw is not None else 0
    else:
        out = args.out or os.path.splitext(args.pgm)[0] + "-flir.jpg"
        exp = write(args.pgm, args.card, out, args.raw_format, not args.no_extra, args.camera_model)
    m = exp["meta"]
    print(f"{out}: {exp['jpeg_bytes']} bytes, FFF {exp['fff_bytes']} bytes, "
          f"raw {exp['width']}x{exp['height']} as {exp['raw_format']} ({exp['raw_image_bytes']} bytes)")
    if args.write_only:
        return 0

    report = Report()
    print("notes:")
    tau = flir_tau(float(m["air_k"]), **FLIR_ONE_AIR)
    status = "OK" if abs(tau - float(m["air_transmission"])) < 5e-5 else "WARN"
    print(f"  {status:4} air transmission: FLIR's model gives {tau:.5f} from 1 m / 50 % / "
          f"{float(m['air_k']) - 273.15:.1f} C, the snapshot used {float(m['air_transmission'])}")
    limit = exp["width"] * exp["height"] * 2
    if exp["raw_format"] == "png":
        status = "OK" if exp["raw_image_bytes"] <= limit else "WARN"
        print(f"  {status:4} PNG size {exp['raw_image_bytes']} bytes vs width*height*2 = {limit}: "
              "flyr reads no more than that many bytes of it")
    model = KelvinscopeModel(m)
    want_c = [model.celsius(v) for v in exp["full"]]
    gain, offset = model.correction
    if (gain, offset) != (1.0, 0.0):
        lo, hi = min(want_c), max(want_c)
        print(f"  NOTE correction x{gain} {offset:+} C is Kelvinscope's own: FLIR readers show "
              f"{lo:.2f}...{hi:.2f} C where Kelvinscope shows {gain * lo + offset:.2f}...{gain * hi + offset:.2f} C")
    print("checks (temperatures without the correction):")
    check_self(report, out, exp, want_c)
    check_exiftool(report, out, exp, want_c, find_exiftool(args.exiftool))
    check_flyr(report, out, exp, want_c)
    return 1 if report.failed else 0


if __name__ == "__main__":
    sys.exit(main())
