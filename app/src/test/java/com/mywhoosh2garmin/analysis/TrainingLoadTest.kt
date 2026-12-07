package com.mywhoosh2garmin.analysis

import com.mywhoosh2garmin.analysis.TrainingLoad.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Dati reali Strava (1/10–7/12/2026) e serie palestra: i valori attesi vengono dal calcolo
 * indipendente in Python fatto in chat (stesso metodo).
 */
class TrainingLoadTest {

    private fun a(id: String, ts: String, kind: Kind, sec: Int, re: Double, distM: Double, indoor: Boolean) =
        TrainingLoad.Activity(id, id, LocalDateTime.parse(ts + ":00"), kind, sec, re, distM, indoor)

    private val activities = listOf(
        a("21256936430", "2026-12-07T05:23", Kind.GYM, 3162, 7.0, 0.0, false),
        a("21245484950", "2026-12-06T05:58", Kind.GYM, 5823, 20.0, 0.0, false),
        a("21233456966", "2026-12-05T06:37", Kind.BIKE, 3410, 78.0, 18600.0, true),
        a("21226046430", "2026-12-04T13:11", Kind.BIKE, 3234, 35.0, 15800.0, true),
        a("21200818799", "2026-12-02T10:18", Kind.BIKE, 8610, 234.0, 51100.0, false),
        a("21184762573", "2026-12-01T05:27", Kind.GYM, 3114, 8.0, 0.0, false),
        a("21173015435", "2026-11-30T05:30", Kind.GYM, 3471, 12.0, 0.0, false),
        a("21161594915", "2026-11-29T06:17", Kind.GYM, 4517, 14.0, 0.0, false),
        a("21149934644", "2026-11-28T06:36", Kind.BIKE, 3302, 64.0, 0.0, true),
        a("21149750326", "2026-11-28T06:13", Kind.BIKE, 1310, 7.0, 0.0, true),
        a("21127598092", "2026-11-26T05:32", Kind.GYM, 3065, 10.0, 0.0, false),
        a("21106494842", "2026-11-24T10:03", Kind.BIKE, 10334, 296.0, 60100.0, false),
        a("21090895961", "2026-11-23T05:26", Kind.GYM, 3058, 8.0, 0.0, false),
        a("21066210733", "2026-11-21T06:09", Kind.GYM, 3497, 9.0, 0.0, false),
        a("21054700434", "2026-11-20T05:31", Kind.GYM, 2942, 12.0, 0.0, false),
        a("21030362772", "2026-11-18T06:42", Kind.GYM, 370, 1.0, 0.0, false),
        a("21030261556", "2026-11-18T05:26", Kind.GYM, 3256, 10.0, 0.0, false),
        a("21021520585", "2026-11-17T13:54", Kind.BIKE, 451, 0.0, 2500.0, true),
        a("21021520604", "2026-11-17T13:06", Kind.BIKE, 2714, 39.0, 13900.0, true),
        a("21020281754", "2026-11-17T11:21", Kind.BIKE, 3595, 119.0, 25000.0, true),
        a("20992580686", "2026-11-15T06:02", Kind.GYM, 4909, 13.0, 0.0, false),
        a("20982985202", "2026-11-14T06:49", Kind.BIKE, 3366, 78.0, 17900.0, true),
        a("20955712358", "2026-11-12T05:30", Kind.GYM, 3077, 13.0, 0.0, false),
        a("20933600473", "2026-11-10T12:00", Kind.BIKE, 9571, 293.0, 56100.0, false),
        a("20916207604", "2026-11-09T05:23", Kind.GYM, 3642, 8.0, 0.0, false),
        a("20890360574", "2026-11-07T05:56", Kind.GYM, 3765, 11.0, 0.0, false),
        a("20878556161", "2026-11-06T05:24", Kind.GYM, 3639, 13.0, 0.0, false),
        a("20865480455", "2026-11-05T05:31", Kind.GYM, 2282, 6.0, 0.0, false),
        a("20842152777", "2026-11-03T10:40", Kind.BIKE, 10235, 240.0, 62600.0, false),
        a("20825014333", "2026-11-02T05:38", Kind.GYM, 2577, 7.0, 0.0, false),
        a("20799300074", "2026-10-31T06:15", Kind.BIKE, 6400, 100.0, 38400.0, false),
        a("20786907419", "2026-10-30T05:28", Kind.GYM, 3100, 10.0, 0.0, false),
        a("20773970526", "2026-10-29T05:24", Kind.GYM, 2950, 7.0, 0.0, false),
        a("20764647199", "2026-10-28T13:05", Kind.BIKE, 2900, 84.0, 16400.0, false),
        a("20746241298", "2026-10-27T05:30", Kind.GYM, 3202, 9.0, 0.0, false),
        a("20720766724", "2026-10-25T06:20", Kind.BIKE, 3846, 55.0, 24800.0, false),
        a("20707774955", "2026-10-24T05:31", Kind.GYM, 5039, 16.0, 0.0, false),
        a("20686279555", "2026-10-22T09:55", Kind.BIKE, 10624, 239.0, 63900.0, false),
        a("20655999726", "2026-10-20T05:25", Kind.GYM, 3507, 9.0, 0.0, false),
        a("20646150848", "2026-10-19T12:59", Kind.BIKE, 3331, 64.0, 18700.0, false),
        a("20642692682", "2026-10-19T05:28", Kind.GYM, 2543, 5.0, 0.0, false),
        a("20616166582", "2026-10-17T05:52", Kind.GYM, 3693, 9.0, 0.0, false),
        a("20604088823", "2026-10-16T05:33", Kind.GYM, 2828, 10.0, 0.0, false),
        a("20549338091", "2026-10-12T05:29", Kind.GYM, 3063, 12.0, 0.0, false),
        a("20536049850", "2026-10-11T06:14", Kind.GYM, 3016, 7.0, 0.0, false),
        a("20523626664", "2026-10-10T06:18", Kind.BIKE, 6923, 103.0, 40700.0, false),
        a("20510855716", "2026-10-09T05:34", Kind.GYM, 2630, 6.0, 0.0, false),
        a("20497738207", "2026-10-08T05:23", Kind.GYM, 3162, 14.0, 0.0, false),
        a("20486515642", "2026-10-07T11:13", Kind.BIKE, 3759, 118.0, 25800.0, true),
        a("20469045249", "2026-10-06T05:24", Kind.GYM, 3308, 8.0, 0.0, false),
        a("20441851647", "2026-10-04T06:23", Kind.GYM, 3413, 11.0, 0.0, false),
        a("20427782263", "2026-10-03T05:50", Kind.GYM, 4292, 10.0, 0.0, false),
        a("20418405316", "2026-10-02T09:58", Kind.BIKE, 9650, 220.0, 58700.0, false),
        a("20401894270", "2026-10-01T05:29", Kind.GYM, 2926, 9.0, 0.0, false),
    )

    // Inizio spostato di 2 minuti: verifica anche l'abbinamento per orario
    private val details = listOf(
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-12-07T05:23:00").plusMinutes(2), 1890.0, 0.0000, 21),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-12-06T05:58:00").plusMinutes(2), 9859.0, 0.4444, 36),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-12-01T05:27:00").plusMinutes(2), 2985.0, 0.0000, 18),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-30T05:30:00").plusMinutes(2), 3900.0, 0.8857, 35),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-29T06:17:00").plusMinutes(2), 11245.0, 0.5758, 33),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-26T05:32:00").plusMinutes(2), 2100.0, 0.8750, 32),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-23T05:26:00").plusMinutes(2), 6985.0, 0.0000, 23),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-21T06:09:00").plusMinutes(2), 3254.0, 0.0000, 26),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-20T05:31:00").plusMinutes(2), 8640.0, 0.8696, 23),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-18T05:26:00").plusMinutes(2), 5545.0, 0.0000, 20),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-15T06:02:00").plusMinutes(2), 6966.0, 0.5741, 54),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-12T05:30:00").plusMinutes(2), 9000.0, 1.0000, 19),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-09T05:23:00").plusMinutes(2), 4148.0, 0.0000, 18),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-07T05:56:00").plusMinutes(2), 3900.0, 0.8378, 37),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-06T05:24:00").plusMinutes(2), 8360.0, 0.7600, 25),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-05T05:31:00").plusMinutes(2), 2192.0, 0.0000, 18),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-11-02T05:38:00").plusMinutes(2), 3804.0, 0.0000, 18),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-30T05:28:00").plusMinutes(2), 2975.0, 1.0000, 28),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-29T05:24:00").plusMinutes(2), 3520.0, 0.0000, 23),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-27T05:30:00").plusMinutes(2), 8680.0, 0.7273, 22),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-24T05:31:00").plusMinutes(2), 12092.0, 0.5278, 36),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-20T05:25:00").plusMinutes(2), 3750.0, 0.9688, 32),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-19T05:28:00").plusMinutes(2), 2920.0, 0.0000, 14),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-17T05:52:00").plusMinutes(2), 3709.0, 0.0000, 22),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-16T05:33:00").plusMinutes(2), 3600.0, 1.0000, 28),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-12T05:29:00").plusMinutes(2), 5548.0, 0.8889, 18),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-11T06:14:00").plusMinutes(2), 3600.0, 1.0000, 31),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-09T05:34:00").plusMinutes(2), 2582.0, 0.0000, 14),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-08T05:23:00").plusMinutes(2), 6920.0, 1.0000, 19),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-06T05:24:00").plusMinutes(2), 3762.0, 0.0476, 21),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-04T06:23:00").plusMinutes(2), 7838.0, 0.8261, 23),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-03T05:50:00").plusMinutes(2), 4300.0, 0.6579, 38),
        TrainingLoad.StrengthDetail(LocalDateTime.parse("2026-10-01T05:29:00").plusMinutes(2), 3838.0, 0.0000, 24),
    )

    private val report = TrainingLoad.compute(activities, details, LocalDate.parse("2026-12-07"))

    private fun week(start: String) = report.weeks.first { it.start == LocalDate.parse(start) }

    @Test fun abbinaTutteLeSeduteConDettaglio() {
        assertEquals(34, report.gymSessions)
        assertEquals(33, report.gymWithDetail) // la seduta di 6 minuti del 18/11 non ha serie
    }

    @Test fun caricoSettimanale() {
        assertEquals(347.0, week("2026-11-30").bikeLoad, 0.5)
        assertEquals(297.0, week("2026-11-30").gymLoad, 0.5)
        assertEquals(639.0, week("2026-11-23").total, 0.5)
        assertEquals(680.0, week("2026-11-09").total, 0.5)
        assertEquals(224.0, week("2026-10-12").total, 0.5)
        assertEquals(1, week("2026-11-30").restDays)
        assertEquals(2, week("2026-11-30").maxConsecutiveLegDays)
    }

    @Test fun quotaPalestra() {
        assertEquals(10.0, week("2026-11-30").gymShareRelativeEffort!!, 0.6)
        assertEquals(46.0, week("2026-11-30").gymShareMixed!!, 0.6)
    }

    @Test fun rapporto7su28EMonotonia() {
        assertEquals(1.06, report.acwr!!, 0.005)
        assertEquals(0.93, report.acwrLegs!!, 0.005)
        assertEquals(1.24, report.monotony!!, 0.005)
        assertEquals(771.0, report.strain!!, 1.0)
    }

    @Test fun usciteLunghe() {
        assertEquals(6, report.longRides.size)
        val dec2 = report.longRides.first { it.date == LocalDate.parse("2026-12-02") }
        assertEquals(98.0, dec2.rePerHour, 0.5)
        assertEquals(21.4, dec2.kmh, 0.05)
    }

    @Test fun classificazione() {
        assertEquals(TrainingLoad.GymType.LEGS_HARD, TrainingLoad.classify(TrainingLoad.StrengthDetail(LocalDateTime.MIN, 9000.0, 1.0, 19)))
        assertEquals(TrainingLoad.GymType.LEGS_MODERATE, TrainingLoad.classify(TrainingLoad.StrengthDetail(LocalDateTime.MIN, 3900.0, 0.89, 35)))
        assertEquals(TrainingLoad.GymType.MIXED, TrainingLoad.classify(TrainingLoad.StrengthDetail(LocalDateTime.MIN, 9859.0, 0.44, 36)))
        assertEquals(TrainingLoad.GymType.UPPER, TrainingLoad.classify(TrainingLoad.StrengthDetail(LocalDateTime.MIN, 1890.0, 0.0, 21)))
        assertEquals(TrainingLoad.GymType.UNKNOWN, TrainingLoad.classify(null))
        assertNotNull(TrainingLoad.matchDetail(LocalDateTime.parse("2026-12-07T05:23:00"), details))
    }

    @Test fun esercizi() {
        assertEquals(true, TrainingLoad.isLegExercise("SQUAT", "LEG_PRESS"))
        assertEquals(true, TrainingLoad.isLegExercise("LUNGE", null))
        assertEquals(false, TrainingLoad.isLegExercise("BENCH_PRESS", "DUMBBELL_BENCH_PRESS"))
        assertEquals(TrainingLoad.Kind.BIKE, TrainingLoad.kindOf("VirtualRide"))
        assertEquals(TrainingLoad.Kind.GYM, TrainingLoad.kindOf("WeightTraining"))
    }
}
