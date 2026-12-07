package com.mywhoosh2garmin.processor;

/**
 * Fa risultare un file FIT come registrato da un dispositivo Garmin, così Garmin Connect
 * lo usa per Training Load, Training Effect, Recovery e Training Status.
 *
 * Modifica (solo in-place, la lunghezza del file non cambia):
 *  - file_id (msg 0): manufacturer = Garmin (1), product = productId, product_name svuotato
 *  - device_info (msg 23) del creatore (device_index = 0): stesse modifiche
 *  - CRC finale ricalcolato
 *
 * Fail-safe come FitFileProcessor: se il file non è come se lo aspetta (header anomalo, file
 * concatenati, CRC errato, campo manufacturer assente nel file_id, ...) restituisce i byte
 * originali con changed = false e il motivo in reason.
 *
 * Scritto in Java (non Kotlin) per poterlo compilare e testare fuori da Android: Kotlin lo
 * chiama normalmente, es. FitDeviceSpoofer.spoof(bytes, FitDeviceSpoofer.PRODUCT_EDGE_840).
 */
public final class FitDeviceSpoofer {

    public static final int MANUFACTURER_GARMIN = 1;

    // ID dal profilo FIT ufficiale (tipo garmin_product)
    public static final int PRODUCT_EDGE_530  = 3121;
    public static final int PRODUCT_EDGE_830  = 3122;
    public static final int PRODUCT_EDGE_1040 = 3843;
    public static final int PRODUCT_EDGE_840  = 4062;

    private static final int MSG_FILE_ID     = 0;
    private static final int MSG_DEVICE_INFO = 23;

    // file_id
    private static final int FID_MANUFACTURER = 1;
    private static final int FID_PRODUCT      = 2;
    private static final int FID_PRODUCT_NAME = 8;
    // device_info
    private static final int DI_DEVICE_INDEX  = 0;
    private static final int DI_MANUFACTURER  = 2;
    private static final int DI_PRODUCT       = 4;
    private static final int DI_PRODUCT_NAME  = 27;

    private FitDeviceSpoofer() {}

    public static final class Result {
        public final byte[] bytes;
        public final boolean changed;
        public final String reason;

        Result(byte[] bytes, boolean changed, String reason) {
            this.bytes = bytes;
            this.changed = changed;
            this.reason = reason;
        }
    }

    private static final class Def {
        final int global;
        final boolean bigEndian;
        final int[] num;
        final int[] size;
        final int dataSize; // campi normali + developer fields

        Def(int global, boolean bigEndian, int[] num, int[] size, int dataSize) {
            this.global = global;
            this.bigEndian = bigEndian;
            this.num = num;
            this.size = size;
            this.dataSize = dataSize;
        }

        /** Offset del campo dentro il messaggio dati (dopo il record header), -1 se assente. */
        int offsetOf(int fieldNum) {
            int off = 0;
            for (int i = 0; i < num.length; i++) {
                if (num[i] == fieldNum) return off;
                off += size[i];
            }
            return -1;
        }

        int sizeOf(int fieldNum) {
            for (int i = 0; i < num.length; i++) if (num[i] == fieldNum) return size[i];
            return -1;
        }
    }

    public static Result spoof(byte[] input, int productId) {
        if (input == null || input.length < 14) return unchanged(input, "file troppo corto");

        int headerSize = input[0] & 0xFF;
        if (headerSize != 12 && headerSize != 14) return unchanged(input, "header FIT anomalo");
        if (input[8] != '.' || input[9] != 'F' || input[10] != 'I' || input[11] != 'T') {
            return unchanged(input, "firma .FIT assente");
        }
        long dataSize = (input[4] & 0xFFL) | (input[5] & 0xFFL) << 8
                | (input[6] & 0xFFL) << 16 | (input[7] & 0xFFL) << 24;
        if (headerSize + dataSize + 2 != input.length) {
            return unchanged(input, "lunghezza incoerente (file concatenati o troncati)");
        }
        int end = headerSize + (int) dataSize;
        int storedCrc = (input[end] & 0xFF) | (input[end + 1] & 0xFF) << 8;
        if (crc(input, 0, end) != storedCrc) return unchanged(input, "CRC del file non valido");

        byte[] out = input.clone();
        Def[] defs = new Def[16];
        boolean fileIdPatched = false;
        int pos = headerSize;

        try {
            while (pos < end) {
                int rh = out[pos] & 0xFF;
                int local;
                if ((rh & 0x80) != 0) {
                    local = (rh >> 5) & 0x03; // compressed timestamp: sempre messaggio dati
                } else {
                    local = rh & 0x0F;
                    if ((rh & 0x40) != 0) { // definizione
                        boolean hasDev = (rh & 0x20) != 0;
                        boolean big = out[pos + 2] != 0;
                        int global = big
                                ? (out[pos + 3] & 0xFF) << 8 | (out[pos + 4] & 0xFF)
                                : (out[pos + 3] & 0xFF) | (out[pos + 4] & 0xFF) << 8;
                        int n = out[pos + 5] & 0xFF;
                        int[] num = new int[n];
                        int[] size = new int[n];
                        int total = 0;
                        int p = pos + 6;
                        for (int i = 0; i < n; i++, p += 3) {
                            num[i] = out[p] & 0xFF;
                            size[i] = out[p + 1] & 0xFF;
                            total += size[i];
                        }
                        if (hasDev) {
                            int nd = out[p] & 0xFF;
                            p++;
                            for (int i = 0; i < nd; i++, p += 3) total += out[p + 1] & 0xFF;
                        }
                        if (p > end) return unchanged(input, "definizione oltre la fine dei dati");
                        defs[local] = new Def(global, big, num, size, total);
                        pos = p;
                        continue;
                    }
                }

                Def d = defs[local];
                if (d == null) return unchanged(input, "messaggio senza definizione");
                int start = pos + 1;
                if (start + d.dataSize > end) return unchanged(input, "messaggio oltre la fine dei dati");

                if (d.global == MSG_FILE_ID) {
                    if (d.sizeOf(FID_MANUFACTURER) != 2) {
                        return unchanged(input, "file_id senza campo manufacturer");
                    }
                    writeU16(out, start + d.offsetOf(FID_MANUFACTURER), MANUFACTURER_GARMIN, d.bigEndian);
                    if (d.sizeOf(FID_PRODUCT) == 2) {
                        writeU16(out, start + d.offsetOf(FID_PRODUCT), productId, d.bigEndian);
                    }
                    clear(out, start, d, FID_PRODUCT_NAME);
                    fileIdPatched = true;
                } else if (d.global == MSG_DEVICE_INFO && d.sizeOf(DI_DEVICE_INDEX) == 1
                        && (out[start + d.offsetOf(DI_DEVICE_INDEX)] & 0xFF) == 0) {
                    if (d.sizeOf(DI_MANUFACTURER) == 2) {
                        writeU16(out, start + d.offsetOf(DI_MANUFACTURER), MANUFACTURER_GARMIN, d.bigEndian);
                    }
                    if (d.sizeOf(DI_PRODUCT) == 2) {
                        writeU16(out, start + d.offsetOf(DI_PRODUCT), productId, d.bigEndian);
                    }
                    clear(out, start, d, DI_PRODUCT_NAME);
                }
                pos = start + d.dataSize;
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            return unchanged(input, "struttura FIT non valida");
        }

        if (!fileIdPatched) return unchanged(input, "file_id non trovato");

        int c = crc(out, 0, end);
        out[end] = (byte) (c & 0xFF);
        out[end + 1] = (byte) (c >> 8);
        return new Result(out, true, "ok");
    }

    private static Result unchanged(byte[] input, String reason) {
        return new Result(input, false, reason);
    }

    private static void writeU16(byte[] b, int at, int value, boolean bigEndian) {
        if (bigEndian) {
            b[at] = (byte) (value >> 8);
            b[at + 1] = (byte) value;
        } else {
            b[at] = (byte) value;
            b[at + 1] = (byte) (value >> 8);
        }
    }

    /** Svuota un campo stringa (tutti zeri = stringa vuota valida). */
    private static void clear(byte[] b, int start, Def d, int fieldNum) {
        int off = d.offsetOf(fieldNum);
        if (off < 0) return;
        int s = d.sizeOf(fieldNum);
        for (int i = 0; i < s; i++) b[start + off + i] = 0;
    }

    private static final int[] CRC_TABLE = {
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400
    };

    static int crc(byte[] data, int from, int to) {
        int crc = 0;
        for (int i = from; i < to; i++) {
            int byteVal = data[i] & 0xFF;
            int tmp = CRC_TABLE[crc & 0xF];
            crc = (crc >> 4) & 0x0FFF;
            crc = crc ^ tmp ^ CRC_TABLE[byteVal & 0xF];
            tmp = CRC_TABLE[crc & 0xF];
            crc = (crc >> 4) & 0x0FFF;
            crc = crc ^ tmp ^ CRC_TABLE[(byteVal >> 4) & 0xF];
        }
        return crc;
    }
}
