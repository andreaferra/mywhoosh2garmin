package com.mywhoosh2garmin.processor

import java.io.File

// Harness JVM: esegue il vero FitFileProcessor su un file e stampa l'esito.
fun main(args: Array<String>) {
    val input = File(args[0])
    val outDir = File(args[1]).also { it.mkdirs() }
    val r = FitFileProcessor(spoofGarminDevice = false).process(input, outDir) // qui si testa solo il fix; lo spoofer ha i suoi test
    if (r.isFailure) {
        println("FAILURE ${r.exceptionOrNull()?.message}")
        return
    }
    val v = r.getOrNull()!!
    println("modified=${v.modified}")
    println("avgPower=${v.avgPower}")
    println("avgHr=${v.avgHeartRate}")
    println("records=${v.recordsProcessed}")
    println("out=${v.outputFile.absolutePath}")
    v.notes.forEach { println("note=$it") }
}
