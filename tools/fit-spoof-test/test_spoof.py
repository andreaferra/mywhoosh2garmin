"""Test di FitDeviceSpoofer: genera FIT sintetici, li passa al Java, verifica con fitdecode.

Uso: python3 test_spoof.py <cartella con le classi compilate>
"""
import struct, subprocess, sys, tempfile, os
import fitdecode

CLASSES = sys.argv[1]
results = []

def check(name, cond):
    results.append((name, bool(cond)))
    print(("PASS " if cond else "FAIL ") + name)

# ---- writer FIT minimale (indipendente dal codice Java) ----
def crc16(data):
    t = [0x0000,0xCC01,0xD801,0x1400,0xF001,0x3C00,0x2800,0xE401,
         0xA001,0x6C00,0x7800,0xB401,0x5000,0x9C01,0x8801,0x4400]
    c = 0
    for b in data:
        tmp = t[c & 0xF]; c = (c >> 4) & 0x0FFF; c ^= tmp ^ t[b & 0xF]
        tmp = t[c & 0xF]; c = (c >> 4) & 0x0FFF; c ^= tmp ^ t[(b >> 4) & 0xF]
    return c

def definition(local, glob, fields, big=False, dev=None):
    """fields: lista (num, size, base_type)"""
    hdr = 0x40 | local | (0x20 if dev else 0)
    e = '>' if big else '<'
    out = bytes([hdr, 0, 1 if big else 0]) + struct.pack(e + 'H', glob) + bytes([len(fields)])
    for n, s, bt in fields:
        out += bytes([n, s, bt])
    if dev:
        out += bytes([len(dev)])
        for n, s, idx in dev:
            out += bytes([n, s, idx])
    return out

def data(local, payload, compressed_offset=None):
    if compressed_offset is not None:
        return bytes([0x80 | (local << 5) | compressed_offset]) + payload
    return bytes([local]) + payload

def fit_file(body, header14=True, bad_crc=False):
    if header14:
        h = struct.pack('<BBHI4s', 14, 0x20, 2132, len(body), b'.FIT')
        h += struct.pack('<H', crc16(h))
    else:
        h = struct.pack('<BBHI4s', 12, 0x10, 2132, len(body), b'.FIT')
    f = h + body
    c = crc16(f)
    if bad_crc:
        c ^= 0xFFFF
    return f + struct.pack('<H', c)

TS = 1100000000

def standard_body(big=False, with_dev=False, compressed=False, fid_manufacturer=True):
    e = '>' if big else '<'
    b = b''
    # file_id: type, manufacturer, product, serial, time_created, product_name(16)
    fid_fields = [(0, 1, 0x00)]
    payload = struct.pack('B', 4)
    if fid_manufacturer:
        fid_fields.append((1, 2, 0x84))
        payload += struct.pack(e + 'H', 255)  # development
    fid_fields += [(2, 2, 0x84), (3, 4, 0x8C), (4, 4, 0x86), (8, 16, 0x07)]
    payload += struct.pack(e + 'HII', 1, 12345, TS) + b'MyWhoosh'.ljust(16, b'\0')
    b += definition(0, 0, fid_fields, big) + data(0, payload)

    # device_info: device_index, manufacturer, product, product_name(16)
    di_fields = [(0, 1, 0x02), (2, 2, 0x84), (4, 2, 0x84), (27, 16, 0x07)]
    b += definition(1, 23, di_fields, big)
    b += data(1, struct.pack(e + 'BHH', 0, 255, 1) + b'MyWhoosh'.ljust(16, b'\0'))   # creatore
    b += data(1, struct.pack(e + 'BHH', 1, 89, 7) + b'TacxNeo'.ljust(16, b'\0'))     # sensore

    if with_dev:
        # developer_data_id + field_description
        b += definition(2, 207, [(3, 1, 0x02)], big) + data(2, bytes([0]))
        b += definition(3, 206, [(0, 1, 0x02), (1, 1, 0x02), (2, 1, 0x02), (3, 8, 0x07)], big)
        b += data(3, bytes([0, 0, 0x02]) + b'temp'.ljust(8, b'\0'))

    # record: timestamp, heart_rate, power (+ dev field opzionale)
    dev = [(0, 1, 0)] if with_dev else None
    b += definition(4, 20, [(253, 4, 0x86), (3, 1, 0x02), (7, 2, 0x84)], big, dev)
    for i in range(30):
        b += data(4, struct.pack(e + 'IBH', TS + i, 120 + i, 200 + i) + (bytes([33]) if with_dev else b''))
    if compressed:
        # record senza timestamp, header compresso
        b += definition(2, 20, [(3, 1, 0x02), (7, 2, 0x84)], big)  # tipo locale 0-3 per header compresso
        for i in range(5):
            b += data(2, struct.pack(e + 'BH', 150, 250), compressed_offset=(i + 1) & 0x1F)
    # session
    b += definition(6, 18, [(253, 4, 0x86), (0, 1, 0x00), (7, 4, 0x86)], big)
    b += data(6, struct.pack(e + 'IBI', TS + 30, 0, 30000))
    return b

def run(fit_bytes):
    d = tempfile.mkdtemp()
    src, dst = os.path.join(d, 'in.fit'), os.path.join(d, 'out.fit')
    open(src, 'wb').write(fit_bytes)
    out = subprocess.run(['java', '-cp', CLASSES, 'SpoofCli', src, dst],
                         capture_output=True, text=True, check=True).stdout.strip().splitlines()[-1]
    return out, open(dst, 'rb').read()

def decode(b):
    msgs = []
    with fitdecode.FitReader(b, check_crc=fitdecode.CrcCheck.RAISE) as r:
        for f in r:
            if isinstance(f, fitdecode.FitDataMessage):
                msgs.append(f)
    return msgs

def val(m, name):
    return m.get_value(name, fallback=None)

def verify_spoofed(label, original, status, out):
    check(f'{label}: segnalato come modificato', 'changed=true' in status)
    check(f'{label}: lunghezza invariata', len(out) == len(original))
    msgs = decode(out)  # solleva se il CRC è sbagliato
    check(f'{label}: CRC valido per fitdecode', True)
    fid = [m for m in msgs if m.name == 'file_id'][0]
    check(f'{label}: file_id manufacturer=garmin', val(fid, 'manufacturer') == 'garmin')
    check(f'{label}: file_id product=edge_840', val(fid, 'garmin_product') in ('edge_840', 4062)
          or val(fid, 'product') in ('edge_840', 4062))
    check(f'{label}: file_id product_name vuoto', not val(fid, 'product_name'))
    check(f'{label}: serial invariato', val(fid, 'serial_number') == 12345)
    dis = [m for m in msgs if m.name == 'device_info']
    creator = [m for m in dis if val(m, 'device_index') in (0, 'creator')][0]
    sensor = [m for m in dis if val(m, 'device_index') == 1][0]
    check(f'{label}: device_info creatore=garmin', val(creator, 'manufacturer') == 'garmin')
    check(f'{label}: device_info sensore invariato',
          val(sensor, 'manufacturer') == 'tacx' and val(sensor, 'product_name') == 'TacxNeo')
    orig = decode(original)
    rec_o = [(val(m, 'heart_rate'), val(m, 'power')) for m in orig if m.name == 'record']
    rec_n = [(val(m, 'heart_rate'), val(m, 'power')) for m in msgs if m.name == 'record']
    check(f'{label}: record identici ({len(rec_n)})', rec_o == rec_n and len(rec_n) > 0)

for label, kw, h14 in [
    ('little-endian', {}, True),
    ('big-endian', {'big': True}, True),
    ('header 12 byte', {}, False),
    ('developer fields', {'with_dev': True}, True),
    ('compressed timestamp', {'compressed': True}, True),
    ('tutto insieme', {'big': True, 'with_dev': True, 'compressed': True}, True),
]:
    f = fit_file(standard_body(**kw), header14=h14)
    status, out = run(f)
    verify_spoofed(label, f, status, out)

# casi in cui NON deve toccare nulla
for label, f in [
    ('CRC errato', fit_file(standard_body(), bad_crc=True)),
    ('file_id senza manufacturer', fit_file(standard_body(fid_manufacturer=False))),
    ('file concatenati', fit_file(standard_body()) + fit_file(standard_body())),
    ('file troncato', fit_file(standard_body())[:-20]),
    ('non è un FIT', b'hello world, not a fit file at all'),
]:
    status, out = run(f)
    check(f'{label}: non modificato', 'changed=false' in status and out == f)

# idempotenza: passare due volte dà lo stesso risultato
f = fit_file(standard_body())
_, once = run(f)
_, twice = run(once)
check('idempotente', once == twice)

ok = sum(1 for _, c in results if c)
print(f'\n{ok}/{len(results)} controlli passati')
sys.exit(0 if ok == len(results) else 1)
