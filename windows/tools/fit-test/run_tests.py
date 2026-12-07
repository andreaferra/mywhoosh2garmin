#!/usr/bin/env python3
"""Genera FIT sintetici, li passa al vero FitFileProcessor (porting Java, versione Windows) e verifica
l'output con controlli indipendenti: CRC (implementazione separata), diff byte-a-byte e parsing fitdecode.

Uso: python3 run_tests.py <cartella classi compilate>   (vedi README)"""
import math, os, struct, subprocess, sys, tempfile
import fitdecode

HERE = os.path.dirname(os.path.abspath(__file__))
CLASSES = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "classes")

# ── CRC FIT, implementazione separata da quella Java (variante bitwise) ─────────────────
def fit_crc_bitwise(data: bytes) -> int:
    # Stessa funzione del FIT SDK, ma calcolata con la tabella a nibble scritta diversamente
    tbl = [0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
           0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400]
    crc = 0
    for byte in data:
        for nib in (byte & 0xF, byte >> 4):
            crc = ((crc >> 4) & 0x0FFF) ^ tbl[crc & 0xF] ^ tbl[nib]
    return crc

# ── Builder FIT ───────────────────────────────────────────────────────────────────────────
U8, S8, U16, U32, ENUM = 0x02, 0x01, 0x84, 0x86, 0x00

def definition(local, global_num, fields, big=False, dev=None):
    h = 0x40 | (0x20 if dev else 0) | local
    out = bytes([h, 0, 1 if big else 0]) + struct.pack(">H" if big else "<H", global_num) + bytes([len(fields)])
    for num, size, btype in fields:
        out += bytes([num, size, btype])
    if dev:
        out += bytes([len(dev)])
        for num, size, idx in dev:
            out += bytes([num, size, idx])
    return out

def data(local, payload: bytes):
    return bytes([local]) + payload

def build(body: bytes, bad_crc=False) -> bytes:
    h12 = struct.pack("<BBHI4s", 14, 0x20, 2132, len(body), b".FIT")
    header = h12 + struct.pack("<H", fit_crc_bitwise(h12))
    crc = fit_crc_bitwise(header + body)
    if bad_crc:
        crc ^= 0x1234
    return header + body + struct.pack("<H", crc)

def rnd(x):  # arrotondamento half-up come Math.round
    return int(math.floor(x + 0.5))

POWER = [0, 100, 200, 250, 300, 0, 150, 180, 220, 260]
HR    = [120, 130, 0xFF, 140, 150, 0xFF, 160, 155, 145, 135]
EXP_POWER = rnd(sum(POWER) / len(POWER))
valid_hr = [h for h in HR if h != 0xFF]
EXP_HR = rnd(sum(valid_hr) / len(valid_hr))

def std_body(session_power=0xFFFF, session_hr=0xFF, temp=3, big_session=False, n_sessions=1,
             dev_in_record=False, compressed_event=False):
    b = b""
    b += definition(0, 0, [(0, 1, ENUM), (1, 2, U16), (4, 4, U32)])
    b += data(0, struct.pack("<BHI", 4, 255, 900))
    rec_fields = [(253, 4, U32), (3, 1, U8), (7, 2, U16), (13, 1, S8)]
    b += definition(1, 20, rec_fields, dev=[(0, 4, 0)] if dev_in_record else None)
    if compressed_event:
        b += definition(2, 21, [(0, 1, ENUM), (1, 1, ENUM)])
    for i in range(10):
        payload = struct.pack("<IBHb", 1000 + i, HR[i], POWER[i], temp)
        if dev_in_record:
            payload += b"\xDE\xAD\xBE\xEF"
        b += data(1, payload)
        if compressed_event and i == 4:
            b += bytes([0x80 | (2 << 5) | 5]) + bytes([0, 0])  # compressed timestamp header
    e = ">" if big_session else "<"
    b += definition(3, 18, [(253, 4, U32), (7, 4, U32), (5, 1, ENUM), (16, 1, U8), (20, 2, U16)], big=big_session)
    for _ in range(n_sessions):
        b += data(3, struct.pack(e + "IIBBH", 1010, 600000, 2, session_hr, session_power))
    return b

# ── Esecuzione del processor Java ───────────────────────────────────────────────────────
def run_processor(fit_bytes: bytes, name: str):
    d = tempfile.mkdtemp()
    inp = os.path.join(d, name)
    open(inp, "wb").write(fit_bytes)
    r = subprocess.run(["java", "-cp", CLASSES, "FitTestMain", inp, os.path.join(d, "out")], capture_output=True, text=True)
    kv, notes = {}, []
    for line in r.stdout.splitlines():
        if line.startswith("note="):
            notes.append(line[5:])
        elif "=" in line:
            k, v = line.split("=", 1)
            kv[k] = v
        elif line.startswith("FAILURE"):
            kv["failure"] = line
    if "out" not in kv:
        raise RuntimeError(f"processor non ha prodotto output:\nSTDOUT:{r.stdout}\nSTDERR:{r.stderr[-800:]}")
    return kv, notes, open(kv["out"], "rb").read()

# ── Verifiche ─────────────────────────────────────────────────────────────────────────────
failures = []
def check(cond, msg):
    print(("   OK   " if cond else "   FAIL ") + msg)
    if not cond:
        failures.append(msg)

def crc_ok(b: bytes) -> bool:
    return struct.unpack("<H", b[-2:])[0] == fit_crc_bitwise(b[:-2])

def diff_offsets(a: bytes, b: bytes):
    assert len(a) == len(b)
    return [i for i in range(len(a)) if a[i] != b[i]]

def fitdecode_values(b: bytes):
    path = tempfile.mktemp(suffix=".fit")
    open(path, "wb").write(b)
    sess, temps, powers = [], [], []
    with fitdecode.FitReader(path, check_crc=fitdecode.CrcCheck.RAISE) as fr:
        for fr_ in fr:
            if isinstance(fr_, fitdecode.FitDataMessage):
                if fr_.name == "session":
                    sess.append((fr_.get_value("avg_power", fallback=None), fr_.get_value("avg_heart_rate", fallback=None)))
                elif fr_.name == "record":
                    temps.append(fr_.get_value("temperature", fallback=None))
                    powers.append(fr_.get_value("power", fallback=None))
    return sess, temps, powers

def case(title):
    print(f"\n== {title}")

# 1 ─ caso base ────────────────────────────────────────────────────────────────────────────
case("1. Base little-endian: medie mancanti + temperatura")
orig = build(std_body())
kv, notes, out = run_processor(orig, "base.fit")
check(kv["modified"] == "true", "modified=true")
check(len(out) == len(orig), "lunghezza invariata")
check(crc_ok(out), "CRC finale valido (verifica indipendente)")
sess, temps, powers = fitdecode_values(out)
check(sess == [(EXP_POWER, EXP_HR)], f"fitdecode: session avg_power={EXP_POWER}, avg_hr={EXP_HR} (letto {sess})")
check(all(t is None for t in temps), f"fitdecode: temperatura invalida in tutti i record (letto {set(temps)})")
check(powers == POWER, "potenze dei record intatte")
check(kv["avgPower"] == str(EXP_POWER) and kv["avgHr"] == str(EXP_HR), "avgPower/avgHr riportati dal processor")
check(kv["records"] == "10", "10 record contati")
# confronto con originale: fitdecode sull'originale deve vedere temp=3 e medie None
s0, t0, _ = fitdecode_values(orig)
check(set(t0) == {3} and s0 == [(None, None)], "sanity: originale aveva temp=3 e medie assenti")
# diff: solo 10 temp + 2 byte potenza + 1 byte hr + 2 byte CRC
d = diff_offsets(orig, out)
check(len(d) <= 10 + 2 + 1 + 2, f"byte modificati solo dove atteso ({len(d)})")

# 2 ─ big-endian + developer fields ───────────────────────────────────────────────────────
case("2. Session big-endian + developer fields nei record")
orig = build(std_body(big_session=True, dev_in_record=True))
kv, notes, out = run_processor(orig, "bigdev.fit")
check(kv["modified"] == "true", "modified=true")
check(crc_ok(out), "CRC finale valido")
# individua session data: ultimi 2+? byte: payload = I I B B H (big) -> H = ultimi 2 byte prima del CRC
payload = out[-2 - 12:-2]
ts, el, sport, hr, pw = struct.unpack(">IIBBH", payload)
check(pw == EXP_POWER and hr == EXP_HR, f"big-endian: avg_power={pw}, avg_hr={hr}")
dev_bytes_ok = out.count(b"\xDE\xAD\xBE\xEF") == 10
check(dev_bytes_ok, "developer data dei 10 record intatta")
d = diff_offsets(orig, out)
check(len(d) <= 10 + 2 + 1 + 2, f"byte modificati solo dove atteso ({len(d)})")

# 3 ─ valori session già validi ───────────────────────────────────────────────────────────
case("3. Medie già presenti: non vanno sovrascritte")
orig = build(std_body(session_power=150, session_hr=140))
kv, notes, out = run_processor(orig, "valid.fit")
check(crc_ok(out), "CRC valido")
sess, temps, _ = fitdecode_values(out)
check(sess == [(150, 140)], f"medie originali preservate (letto {sess})")
check(all(t is None for t in temps), "temperatura comunque invalidata")
check(kv["avgPower"] == "null" and kv["avgHr"] == "null", "nessuna media riportata come modificata")

# 4 ─ compressed timestamp su messaggio non-record ────────────────────────────────────────
case("4. Compressed timestamp header su messaggio evento")
orig = build(std_body(compressed_event=True))
kv, notes, out = run_processor(orig, "comp.fit")
check(kv["modified"] == "true" and crc_ok(out), "elaborato correttamente, CRC valido")
sess, temps, _ = fitdecode_values(out)
check(sess == [(EXP_POWER, EXP_HR)], f"medie corrette dopo il compressed header (letto {sess})")

# 5 ─ CRC originale errato ────────────────────────────────────────────────────────────────
case("5. CRC originale errato")
orig = build(std_body(), bad_crc=True)
kv, notes, out = run_processor(orig, "badcrc.fit")
check(crc_ok(out), "CRC ricalcolato valido")
check(any("CRC originale non valido" in n for n in notes), "nota sul CRC originale presente")

# 6 ─ due session ─────────────────────────────────────────────────────────────────────────
case("6. Due messaggi session: medie non toccate")
orig = build(std_body(n_sessions=2))
kv, notes, out = run_processor(orig, "twosess.fit")
check(crc_ok(out), "CRC valido")
sess, temps, _ = fitdecode_values(out)
check(sess == [(None, None), (None, None)], f"medie lasciate com'erano (letto {sess})")
check(all(t is None for t in temps), "temperatura comunque invalidata")
check(any("session trovati: 2" in n for n in notes), "nota sui 2 session presente")

# 7 ─ niente da fare ─────────────────────────────────────────────────────────────────────
case("7. File già a posto: output identico")
body = std_body(session_power=150, session_hr=140, temp=0x7F)
orig = build(body)
kv, notes, out = run_processor(orig, "noop.fit")
check(kv["modified"] == "false" and out == orig, "modified=false, byte identici")

# 8 ─ file non valido: fail-safe ──────────────────────────────────────────────────────────
case("8. File corrotti: devono uscire INVARIATI")
good = build(std_body())
bad_cases = {
    "troncato": good[:-20],
    "garbage": os.urandom(300),
    "data size gonfiato": good[:4] + struct.pack("<I", len(good) * 3) + good[8:],
    "senza firma .FIT": good[:8] + b"XXXX" + good[12:],
    "dati extra in coda": good + b"\x00\x01\x02\x03",
    "troppo corto": b"\x0e\x20",
}
for label, blob in bad_cases.items():
    try:
        kv, notes, out = run_processor(blob, "bad.fit")
        check(out == blob and kv.get("modified") == "false" and any("invariato" in n for n in notes),
              f"{label}: output identico all'input, nessun crash")
    except Exception as e:
        check(False, f"{label}: eccezione {e}")

# 9 ─ definizione mancante per un data message ────────────────────────────────────────────
case("9. Data message senza definizione")
b = std_body()
broken = build(data(5, b"\x00\x00") + b)
kv, notes, out = run_processor(broken, "nodef.fit")
check(out == broken and kv.get("modified") == "false", "invariato")

print("\n" + ("TUTTI I TEST OK" if not failures else f"{len(failures)} TEST FALLITI:\n - " + "\n - ".join(failures)))
sys.exit(1 if failures else 0)
