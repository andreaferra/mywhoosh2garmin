package com.mywhoosh2garmin.win.fit;

import java.util.ArrayList;
import java.util.List;

/**
 * Corregge un file FIT di MyWhoosh prima dell'upload su Garmin Connect.
 * Porting 1:1 del FitFileProcessor Kotlin della versione Android:
 *
 *  1. Se il messaggio `session` ha avg_power / avg_heart_rate mancanti (0 o "invalid"),
 *     li calcola dai messaggi `record` e li scrive.
 *  2. Invalida il campo temperatura dei `record` (0x7F = "invalid" per sint8).
 *  3. (spoofGarminDevice) Dichiara il file come registrato da un Garmin Edge, così Garmin
 *     Connect lo usa per Training Load / Training Effect / Training Status. Vedi {@link FitDeviceSpoofer}.
 *  4. Ricalcola il CRC del file.
 *
 * Modifiche solo in-place (stessa lunghezza). FAIL-SAFE: il passo che non capisce il file
 * lo lascia invariato. Meglio caricare un file non corretto che un file corrotto.
 */
public final class FitFileProcessor {

    private final boolean stripTemperature;
    private final boolean spoofGarminDevice;
    private final int garminProductId;

    public FitFileProcessor(boolean stripTemperature, boolean spoofGarminDevice, int garminProductId) {
        this.stripTemperature = stripTemperature;
        this.spoofGarminDevice = spoofGarminDevice;
        this.garminProductId = garminProductId;
    }

    public FitFileProcessor(boolean spoofGarminDevice) {
        this(true, spoofGarminDevice, FitDeviceSpoofer.PRODUCT_EDGE_840);
    }

    public record ProcessResult(
            byte[] bytes,
            /* true se almeno un byte è stato modificato */
            boolean modified,
            Integer avgPower,
            Integer avgHeartRate,
            int recordsProcessed,
            /* true se il file ora risulta registrato da un dispositivo Garmin */
            boolean garminDeviceSpoofed,
            List<String> notes) {
    }

    public ProcessResult process(byte[] original) {
        // 1-2: fix medie e temperatura
        FitPatcher.Outcome outcome = null;
        String failReason = null;
        try {
            outcome = new FitPatcher(original, stripTemperature).run();
        } catch (FitPatcher.FitFormatException | ArrayIndexOutOfBoundsException e) {
            failReason = e.getMessage() != null ? e.getMessage() : "formato non riconosciuto";
        }

        byte[] bytes = outcome != null ? outcome.bytes : original.clone();
        List<String> notes = new ArrayList<>();
        if (outcome != null) {
            notes.addAll(outcome.notes);
        } else {
            notes.add("File lasciato invariato: " + failReason);
        }
        boolean modified = outcome != null && outcome.patchCount > 0;

        // 3: dispositivo Garmin (indipendente dal passo precedente)
        boolean spoofed = false;
        if (spoofGarminDevice) {
            FitDeviceSpoofer.Result spoof = FitDeviceSpoofer.spoof(bytes, garminProductId);
            if (spoof.changed) {
                bytes = spoof.bytes;
                spoofed = true;
                modified = true;
                notes.add("Dispositivo impostato su Garmin (product " + garminProductId + ")");
            } else {
                notes.add("Dispositivo non modificato: " + spoof.reason
                        + " — l'attività non conterà nel Training Load");
            }
        }

        return new ProcessResult(
                bytes,
                modified,
                outcome != null ? outcome.patchedAvgPower : null,
                outcome != null ? outcome.patchedAvgHr : null,
                outcome != null ? outcome.records : 0,
                spoofed,
                List.copyOf(notes));
    }

    /** CRC-16 del formato FIT (algoritmo dal FIT SDK), calcolato su [start, start+length). */
    static int fitCrc(byte[] data, int start, int length) {
        int[] table = {
            0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
            0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400
        };
        int crc = 0;
        for (int i = start; i < start + length; i++) {
            int b = data[i] & 0xFF;
            int tmp = table[crc & 0xF];
            crc = (crc >> 4) & 0x0FFF;
            crc = crc ^ tmp ^ table[b & 0xF];
            tmp = table[crc & 0xF];
            crc = (crc >> 4) & 0x0FFF;
            crc = crc ^ tmp ^ table[(b >> 4) & 0xF];
        }
        return crc;
    }

    /** Parser/patcher binario del formato FIT. */
    static final class FitPatcher {

        static final class FitFormatException extends Exception {
            FitFormatException(String message) {
                super(message);
            }
        }

        static final class Outcome {
            final byte[] bytes;
            final int records;
            final int patchCount;
            final Integer patchedAvgPower;
            final Integer patchedAvgHr;
            final List<String> notes;

            Outcome(byte[] bytes, int records, int patchCount, Integer patchedAvgPower,
                    Integer patchedAvgHr, List<String> notes) {
                this.bytes = bytes;
                this.records = records;
                this.patchCount = patchCount;
                this.patchedAvgPower = patchedAvgPower;
                this.patchedAvgHr = patchedAvgHr;
                this.notes = notes;
            }
        }

        private record FieldDef(int num, int size, int offset) {}
        private record MsgDef(int globalNum, boolean bigEndian, List<FieldDef> fields, int totalSize) {}
        private record Slot(int offset, int size, boolean bigEndian, long value) {}
        private record Patch(int offset, int size, long value, boolean bigEndian) {}

        private static final int MESG_SESSION = 18;
        private static final int MESG_RECORD = 20;
        // record
        private static final int REC_HEART_RATE = 3;
        private static final int REC_POWER = 7;
        private static final int REC_TEMPERATURE = 13;
        // session
        private static final int SES_AVG_HEART_RATE = 16;
        private static final int SES_AVG_POWER = 20;

        private static final long INVALID_U8 = 0xFFL;
        private static final long INVALID_U16 = 0xFFFFL;
        private static final long INVALID_S8 = 0x7FL;

        private final byte[] src;
        private final boolean stripTemperature;
        private final List<String> notes = new ArrayList<>();

        FitPatcher(byte[] src, boolean stripTemperature) {
            this.src = src;
            this.stripTemperature = stripTemperature;
        }

        Outcome run() throws FitFormatException {
            // ── Header ───────────────────────────────────────────────────────
            need(src.length >= 14, "file troppo corto");
            int headerSize = u8(0);
            need(headerSize == 12 || headerSize == 14, "header size inatteso: " + headerSize);
            need(src[8] == '.' && src[9] == 'F' && src[10] == 'I' && src[11] == 'T', "firma .FIT assente");
            long dataSizeLong = readUnsigned(4, 4, false);
            need(dataSizeLong >= 1 && dataSizeLong <= Integer.MAX_VALUE - 16L, "data size non valido");
            int dataEnd = headerSize + (int) dataSizeLong;
            need(dataEnd + 2 <= src.length, "data size oltre la fine del file");
            need(dataEnd + 2 == src.length, "file FIT concatenati o dati extra: non supportato");

            int storedCrc = (int) readUnsigned(dataEnd, 2, false);
            int computedCrc = fitCrc(src, 0, dataEnd);
            if (storedCrc != computedCrc) notes.add("CRC originale non valido: verrà ricalcolato");

            // ── Scansione messaggi ───────────────────────────────────────────
            MsgDef[] defs = new MsgDef[16];
            int pos = headerSize;

            int records = 0;
            long sumPower = 0;
            int cntPower = 0;
            long sumHr = 0;
            int cntHr = 0;

            int sessionCount = 0;
            Slot sessPowerSlot = null;
            Slot sessHrSlot = null;
            List<Patch> tempPatches = new ArrayList<>();

            while (pos < dataEnd) {
                int h = u8(pos);
                if ((h & 0x80) != 0) {
                    // Data message con compressed timestamp header
                    int local = (h >> 5) & 0x03;
                    MsgDef def = defs[local];
                    if (def == null) throw new FitFormatException("data message senza definizione");
                    int base = pos + 1;
                    need(base + def.totalSize() <= dataEnd, "data message oltre la fine dei dati");
                    // record/session con timestamp compresso non vengono analizzati: meglio non toccare nulla
                    if (def.globalNum() == MESG_RECORD || def.globalNum() == MESG_SESSION) {
                        throw new FitFormatException("record/session con compressed timestamp: non supportato");
                    }
                    pos = base + def.totalSize();
                } else if ((h & 0x40) != 0) {
                    // Definition message
                    boolean hasDev = (h & 0x20) != 0;
                    int local = h & 0x0F;
                    int p = pos + 1;
                    need(p + 5 <= dataEnd, "definition message troncato");
                    p += 1; // reserved
                    boolean big = u8(p) == 1;
                    p += 1;
                    int global = (int) readUnsigned(p, 2, big);
                    p += 2;
                    int nFields = u8(p);
                    p += 1;
                    need(p + nFields * 3 <= dataEnd, "definition message troncato (campi)");
                    List<FieldDef> fields = new ArrayList<>(nFields);
                    int off = 0;
                    for (int i = 0; i < nFields; i++) {
                        int num = u8(p);
                        int size = u8(p + 1);
                        fields.add(new FieldDef(num, size, off));
                        off += size;
                        p += 3;
                    }
                    if (hasDev) {
                        need(p + 1 <= dataEnd, "developer fields troncati");
                        int nDev = u8(p);
                        p += 1;
                        need(p + nDev * 3 <= dataEnd, "developer fields troncati");
                        for (int i = 0; i < nDev; i++) {
                            off += u8(p + 1); // solo la dimensione: i campi developer non ci servono
                            p += 3;
                        }
                    }
                    defs[local] = new MsgDef(global, big, fields, off);
                    pos = p;
                } else {
                    // Data message normale
                    int local = h & 0x0F;
                    MsgDef def = defs[local];
                    if (def == null) throw new FitFormatException("data message senza definizione");
                    int base = pos + 1;
                    need(base + def.totalSize() <= dataEnd, "data message oltre la fine dei dati");

                    if (def.globalNum() == MESG_RECORD) {
                        records++;
                        for (FieldDef f : def.fields()) {
                            int at = base + f.offset();
                            if (f.num() == REC_POWER && f.size() == 2) {
                                long v = readUnsigned(at, 2, def.bigEndian());
                                if (v != INVALID_U16) {
                                    sumPower += v;
                                    cntPower++;
                                }
                            } else if (f.num() == REC_HEART_RATE && f.size() == 1) {
                                long v = readUnsigned(at, 1, def.bigEndian());
                                if (v != INVALID_U8 && v != 0L) {
                                    sumHr += v;
                                    cntHr++;
                                }
                            } else if (f.num() == REC_TEMPERATURE && f.size() == 1 && stripTemperature) {
                                if (readUnsigned(at, 1, def.bigEndian()) != INVALID_S8) {
                                    tempPatches.add(new Patch(at, 1, INVALID_S8, def.bigEndian()));
                                }
                            }
                        }
                    } else if (def.globalNum() == MESG_SESSION) {
                        sessionCount++;
                        for (FieldDef f : def.fields()) {
                            int at = base + f.offset();
                            if (f.num() == SES_AVG_POWER && f.size() == 2) {
                                sessPowerSlot = new Slot(at, 2, def.bigEndian(), readUnsigned(at, 2, def.bigEndian()));
                            } else if (f.num() == SES_AVG_HEART_RATE && f.size() == 1) {
                                sessHrSlot = new Slot(at, 1, def.bigEndian(), readUnsigned(at, 1, def.bigEndian()));
                            }
                        }
                    }
                    pos = base + def.totalSize();
                }
            }
            need(pos == dataEnd, "parsing non allineato alla fine dei dati");

            // ── Decide le modifiche ──────────────────────────────────────────
            List<Patch> patches = new ArrayList<>();
            Integer newAvgPower = null;
            Integer newAvgHr = null;

            if (sessionCount == 1) {
                Slot ps = sessPowerSlot;
                if (ps == null) {
                    notes.add("Il messaggio session non ha il campo avg_power: non aggiungibile in-place");
                } else if ((ps.value() == INVALID_U16 || ps.value() == 0L) && cntPower > 0) {
                    int avg = (int) Math.round((double) sumPower / cntPower);
                    if (avg > 0) {
                        patches.add(new Patch(ps.offset(), ps.size(), avg, ps.bigEndian()));
                        newAvgPower = avg;
                    }
                }
                Slot hs = sessHrSlot;
                if (hs == null) {
                    notes.add("Il messaggio session non ha il campo avg_heart_rate: non aggiungibile in-place");
                } else if ((hs.value() == INVALID_U8 || hs.value() == 0L) && cntHr > 0) {
                    int avg = (int) Math.round((double) sumHr / cntHr);
                    if (avg >= 1 && avg <= 254) {
                        patches.add(new Patch(hs.offset(), hs.size(), avg, hs.bigEndian()));
                        newAvgHr = avg;
                    }
                }
            } else {
                notes.add("Messaggi session trovati: " + sessionCount + " (attesi 1): medie non toccate");
            }
            patches.addAll(tempPatches);

            if (newAvgPower != null) notes.add("avg_power impostata a " + newAvgPower + " W");
            if (newAvgHr != null) notes.add("avg_heart_rate impostata a " + newAvgHr + " bpm");
            if (!tempPatches.isEmpty()) notes.add("Temperatura invalidata in " + tempPatches.size() + " record");

            if (patches.isEmpty()) {
                notes.add("Nessuna modifica necessaria");
                return new Outcome(src.clone(), records, 0, null, null, notes);
            }

            // ── Applica e ricalcola il CRC ───────────────────────────────────
            byte[] out = src.clone();
            for (Patch p : patches) writeUnsigned(out, p.offset(), p.size(), p.value(), p.bigEndian());
            int crc = fitCrc(out, 0, dataEnd);
            out[dataEnd] = (byte) (crc & 0xFF);
            out[dataEnd + 1] = (byte) ((crc >> 8) & 0xFF);

            return new Outcome(out, records, patches.size(), newAvgPower, newAvgHr, notes);
        }

        // ── Helper ───────────────────────────────────────────────────────────

        private static void need(boolean cond, String msg) throws FitFormatException {
            if (!cond) throw new FitFormatException(msg);
        }

        private int u8(int i) {
            return src[i] & 0xFF;
        }

        private long readUnsigned(int offset, int size, boolean bigEndian) {
            long v = 0;
            if (bigEndian) {
                for (int i = 0; i < size; i++) v = (v << 8) | (src[offset + i] & 0xFFL);
            } else {
                for (int i = size - 1; i >= 0; i--) v = (v << 8) | (src[offset + i] & 0xFFL);
            }
            return v;
        }

        private static void writeUnsigned(byte[] dst, int offset, int size, long value, boolean bigEndian) {
            for (int i = 0; i < size; i++) {
                byte b = (byte) ((value >> (8 * i)) & 0xFF);
                if (bigEndian) dst[offset + size - 1 - i] = b;
                else dst[offset + i] = b;
            }
        }
    }
}
