package com.mywhoosh2garmin.processor

import java.io.File

/**
 * Corregge un file FIT di MyWhoosh prima dell'upload su Garmin Connect:
 *
 *  1. Se il messaggio `session` ha avg_power / avg_heart_rate mancanti (0 o "invalid"),
 *     li calcola dai messaggi `record` e li scrive.
 *  2. Invalida il campo temperatura dei `record` (0x7F = "invalid" per sint8).
 *  3. (spoofGarminDevice) Dichiara il file come registrato da un Garmin Edge, così Garmin
 *     Connect lo usa per Training Load / Training Effect / Training Status. Vedi [FitDeviceSpoofer].
 *  4. Ricalcola il CRC del file.
 *
 * Tutte le modifiche sono *in-place* (stessa lunghezza del file): non si aggiungono
 * né rimuovono byte, quindi non serve ricostruire definizioni o data size.
 *
 * FAIL-SAFE: se il file non è strutturalmente quello che ci si aspetta (header, definizioni,
 * lunghezze incoerenti, file FIT concatenati...) il passo che non lo capisce lo lascia INVARIATO.
 * Meglio caricare un file non corretto che un file corrotto.
 */
class FitFileProcessor(
    private val stripTemperature: Boolean = true,
    private val spoofGarminDevice: Boolean = true,
    private val garminProductId: Int = FitDeviceSpoofer.PRODUCT_EDGE_840
) {

    data class ProcessResult(
        val outputFile: File,
        /** true se almeno un byte è stato modificato */
        val modified: Boolean,
        val avgPower: Int?,
        val avgHeartRate: Int?,
        val recordsProcessed: Int,
        /** true se il file ora risulta registrato da un dispositivo Garmin */
        val garminDeviceSpoofed: Boolean,
        /** Messaggi leggibili su cosa è stato fatto o perché il file è rimasto invariato */
        val notes: List<String>
    )

    fun process(inputFile: File, outputDir: File): Result<ProcessResult> {
        return try {
            val original = inputFile.readBytes()
            val outputFile = File(outputDir, "fixed_${inputFile.name}")

            // 1-2: fix medie e temperatura
            var failReason: String? = null
            val outcome: FitPatcher.Outcome? = try {
                FitPatcher(original, stripTemperature).run()
            } catch (e: FitPatcher.FitFormatException) {
                failReason = e.message ?: "formato non riconosciuto"
                null
            }

            var bytes = outcome?.bytes ?: original
            val notes = outcome?.notes?.toMutableList()
                ?: mutableListOf("Fix medie/temperatura non applicato: $failReason")
            var modified = (outcome?.patchCount ?: 0) > 0

            // 3: dispositivo Garmin (indipendente dal passo precedente)
            var spoofed = false
            if (spoofGarminDevice) {
                val spoof = FitDeviceSpoofer.spoof(bytes, garminProductId)
                if (spoof.changed) {
                    bytes = spoof.bytes
                    spoofed = true
                    modified = true
                    notes += "Dispositivo impostato su Garmin (product $garminProductId)"
                } else {
                    notes += "Dispositivo non modificato: ${spoof.reason} — l'attività non conterà nel Training Load"
                }
            }

            outputFile.writeBytes(bytes)
            Result.success(
                ProcessResult(
                    outputFile = outputFile,
                    modified = modified,
                    avgPower = outcome?.patchedAvgPower,
                    avgHeartRate = outcome?.patchedAvgHr,
                    recordsProcessed = outcome?.records ?: 0,
                    garminDeviceSpoofed = spoofed,
                    notes = notes
                )
            )
        } catch (e: Exception) {
            Result.failure(Exception("Errore elaborazione FIT: ${e.message ?: e.javaClass.simpleName}"))
        }
    }
}

/**
 * Parser/patcher binario del formato FIT (Garmin FIT protocol).
 * Visibile al modulo per poter essere testato su JVM senza dipendenze Android.
 */
internal class FitPatcher(
    private val src: ByteArray,
    private val stripTemperature: Boolean
) {

    class FitFormatException(message: String) : Exception(message)

    class Outcome(
        val bytes: ByteArray,
        val records: Int,
        val patchCount: Int,
        val patchedAvgPower: Int?,
        val patchedAvgHr: Int?,
        val notes: List<String>
    )

    private class FieldDef(val num: Int, val size: Int, val offset: Int)
    private class MsgDef(val globalNum: Int, val bigEndian: Boolean, val fields: List<FieldDef>, val totalSize: Int)
    private class Slot(val offset: Int, val size: Int, val bigEndian: Boolean, val value: Long)
    private class Patch(val offset: Int, val size: Int, val value: Long, val bigEndian: Boolean)

    private companion object {
        const val MESG_SESSION = 18
        const val MESG_RECORD = 20

        // record
        const val REC_HEART_RATE = 3
        const val REC_POWER = 7
        const val REC_TEMPERATURE = 13

        // session
        const val SES_AVG_HEART_RATE = 16
        const val SES_AVG_POWER = 20

        const val INVALID_U8 = 0xFFL
        const val INVALID_U16 = 0xFFFFL
        const val INVALID_S8 = 0x7FL
    }

    private val notes = mutableListOf<String>()

    fun run(): Outcome {
        // ── Header ────────────────────────────────────────────────────────────
        need(src.size >= 14, "file troppo corto")
        val headerSize = u8(0)
        need(headerSize == 12 || headerSize == 14, "header size inatteso: $headerSize")
        need(
            src[8] == '.'.code.toByte() && src[9] == 'F'.code.toByte() &&
                src[10] == 'I'.code.toByte() && src[11] == 'T'.code.toByte(),
            "firma .FIT assente"
        )
        val dataSizeLong = readUnsigned(4, 4, bigEndian = false)
        need(dataSizeLong in 1..(Int.MAX_VALUE - 16).toLong(), "data size non valido")
        val dataEnd = headerSize + dataSizeLong.toInt()
        need(dataEnd + 2 <= src.size, "data size oltre la fine del file")
        need(dataEnd + 2 == src.size, "file FIT concatenati o dati extra: non supportato")

        val storedCrc = readUnsigned(dataEnd, 2, bigEndian = false).toInt()
        val computedCrc = fitCrc(src, 0, dataEnd)
        if (storedCrc != computedCrc) notes += "CRC originale non valido: verrà ricalcolato"

        // ── Scansione messaggi ────────────────────────────────────────────────
        val defs = arrayOfNulls<MsgDef>(16)
        var pos = headerSize

        var records = 0
        var sumPower = 0L
        var cntPower = 0
        var sumHr = 0L
        var cntHr = 0

        var sessionCount = 0
        var sessPowerSlot: Slot? = null
        var sessHrSlot: Slot? = null
        val tempPatches = mutableListOf<Patch>()

        while (pos < dataEnd) {
            val h = u8(pos)
            when {
                // Data message con compressed timestamp header
                h and 0x80 != 0 -> {
                    val local = (h shr 5) and 0x03
                    val def = defs[local] ?: throw FitFormatException("data message senza definizione")
                    val base = pos + 1
                    need(base + def.totalSize <= dataEnd, "data message oltre la fine dei dati")
                    // record/session con timestamp compresso non vengono analizzati: meglio non toccare nulla
                    if (def.globalNum == MESG_RECORD || def.globalNum == MESG_SESSION) {
                        throw FitFormatException("record/session con compressed timestamp: non supportato")
                    }
                    pos = base + def.totalSize
                }

                // Definition message
                h and 0x40 != 0 -> {
                    val hasDev = (h and 0x20) != 0
                    val local = h and 0x0F
                    var p = pos + 1
                    need(p + 5 <= dataEnd, "definition message troncato")
                    p += 1 // reserved
                    val big = u8(p) == 1
                    p += 1
                    val global = readUnsigned(p, 2, big).toInt()
                    p += 2
                    val nFields = u8(p)
                    p += 1
                    need(p + nFields * 3 <= dataEnd, "definition message troncato (campi)")
                    val fields = ArrayList<FieldDef>(nFields)
                    var off = 0
                    for (i in 0 until nFields) {
                        val num = u8(p)
                        val size = u8(p + 1)
                        fields += FieldDef(num, size, off)
                        off += size
                        p += 3
                    }
                    if (hasDev) {
                        need(p + 1 <= dataEnd, "developer fields troncati")
                        val nDev = u8(p)
                        p += 1
                        need(p + nDev * 3 <= dataEnd, "developer fields troncati")
                        for (i in 0 until nDev) {
                            off += u8(p + 1) // solo la dimensione: i campi developer non ci servono
                            p += 3
                        }
                    }
                    defs[local] = MsgDef(global, big, fields, off)
                    pos = p
                }

                // Data message normale
                else -> {
                    val local = h and 0x0F
                    val def = defs[local] ?: throw FitFormatException("data message senza definizione")
                    val base = pos + 1
                    need(base + def.totalSize <= dataEnd, "data message oltre la fine dei dati")

                    when (def.globalNum) {
                        MESG_RECORD -> {
                            records++
                            for (f in def.fields) {
                                val at = base + f.offset
                                when {
                                    f.num == REC_POWER && f.size == 2 -> {
                                        val v = readUnsigned(at, 2, def.bigEndian)
                                        if (v != INVALID_U16) { sumPower += v; cntPower++ }
                                    }
                                    f.num == REC_HEART_RATE && f.size == 1 -> {
                                        val v = readUnsigned(at, 1, def.bigEndian)
                                        if (v != INVALID_U8 && v != 0L) { sumHr += v; cntHr++ }
                                    }
                                    f.num == REC_TEMPERATURE && f.size == 1 && stripTemperature -> {
                                        if (readUnsigned(at, 1, def.bigEndian) != INVALID_S8) {
                                            tempPatches += Patch(at, 1, INVALID_S8, def.bigEndian)
                                        }
                                    }
                                }
                            }
                        }
                        MESG_SESSION -> {
                            sessionCount++
                            for (f in def.fields) {
                                val at = base + f.offset
                                if (f.num == SES_AVG_POWER && f.size == 2) {
                                    sessPowerSlot = Slot(at, 2, def.bigEndian, readUnsigned(at, 2, def.bigEndian))
                                } else if (f.num == SES_AVG_HEART_RATE && f.size == 1) {
                                    sessHrSlot = Slot(at, 1, def.bigEndian, readUnsigned(at, 1, def.bigEndian))
                                }
                            }
                        }
                    }
                    pos = base + def.totalSize
                }
            }
        }
        need(pos == dataEnd, "parsing non allineato alla fine dei dati")

        // ── Decide le modifiche ───────────────────────────────────────────────
        val patches = mutableListOf<Patch>()
        var newAvgPower: Int? = null
        var newAvgHr: Int? = null

        if (sessionCount == 1) {
            val ps = sessPowerSlot
            if (ps == null) {
                notes += "Il messaggio session non ha il campo avg_power: non aggiungibile in-place"
            } else if ((ps.value == INVALID_U16 || ps.value == 0L) && cntPower > 0) {
                val avg = Math.round(sumPower.toDouble() / cntPower).toInt()
                if (avg > 0) {
                    patches += Patch(ps.offset, ps.size, avg.toLong(), ps.bigEndian)
                    newAvgPower = avg
                }
            }
            val hs = sessHrSlot
            if (hs == null) {
                notes += "Il messaggio session non ha il campo avg_heart_rate: non aggiungibile in-place"
            } else if ((hs.value == INVALID_U8 || hs.value == 0L) && cntHr > 0) {
                val avg = Math.round(sumHr.toDouble() / cntHr).toInt()
                if (avg in 1..254) {
                    patches += Patch(hs.offset, hs.size, avg.toLong(), hs.bigEndian)
                    newAvgHr = avg
                }
            }
        } else {
            notes += "Messaggi session trovati: $sessionCount (attesi 1): medie non toccate"
        }
        patches += tempPatches

        if (newAvgPower != null) notes += "avg_power impostata a $newAvgPower W"
        if (newAvgHr != null) notes += "avg_heart_rate impostata a $newAvgHr bpm"
        if (tempPatches.isNotEmpty()) notes += "Temperatura invalidata in ${tempPatches.size} record"

        if (patches.isEmpty()) {
            notes += "Nessuna modifica necessaria"
            return Outcome(src.copyOf(), records, 0, null, null, notes)
        }

        // ── Applica e ricalcola il CRC ────────────────────────────────────────
        val out = src.copyOf()
        for (p in patches) writeUnsigned(out, p.offset, p.size, p.value, p.bigEndian)
        val crc = fitCrc(out, 0, dataEnd)
        out[dataEnd] = (crc and 0xFF).toByte()
        out[dataEnd + 1] = ((crc shr 8) and 0xFF).toByte()

        return Outcome(out, records, patches.size, newAvgPower, newAvgHr, notes)
    }

    // ── Helper ────────────────────────────────────────────────────────────────

    private fun need(cond: Boolean, msg: String) {
        if (!cond) throw FitFormatException(msg)
    }

    private fun u8(i: Int): Int = src[i].toInt() and 0xFF

    private fun readUnsigned(offset: Int, size: Int, bigEndian: Boolean): Long {
        var v = 0L
        if (bigEndian) {
            for (i in 0 until size) v = (v shl 8) or (src[offset + i].toLong() and 0xFF)
        } else {
            for (i in size - 1 downTo 0) v = (v shl 8) or (src[offset + i].toLong() and 0xFF)
        }
        return v
    }

    private fun writeUnsigned(dst: ByteArray, offset: Int, size: Int, value: Long, bigEndian: Boolean) {
        for (i in 0 until size) {
            val b = ((value shr (8 * i)) and 0xFF).toByte()
            if (bigEndian) dst[offset + size - 1 - i] = b else dst[offset + i] = b
        }
    }
}

/** CRC-16 del formato FIT (algoritmo dal FIT SDK), calcolato su [start, start+length). */
internal fun fitCrc(data: ByteArray, start: Int, length: Int): Int {
    val table = intArrayOf(
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400
    )
    var crc = 0
    for (i in start until start + length) {
        val b = data[i].toInt() and 0xFF
        var tmp = table[crc and 0xF]
        crc = (crc shr 4) and 0x0FFF
        crc = crc xor tmp xor table[b and 0xF]
        tmp = table[crc and 0xF]
        crc = (crc shr 4) and 0x0FFF
        crc = crc xor tmp xor table[(b shr 4) and 0xF]
    }
    return crc
}
