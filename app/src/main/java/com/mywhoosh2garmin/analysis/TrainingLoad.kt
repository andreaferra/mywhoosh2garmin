package com.mywhoosh2garmin.analysis

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Carico misto bici + palestra.
 *
 *  - Bici: Relative Effort di Strava (da frequenza cardiaca). Se manca, stima minuti × 1,2.
 *  - Palestra: il Relative Effort la sottostima (FC bassa), quindi si usa un sRPE stimato:
 *    minuti × sforzo / 4, con sforzo dal tipo di seduta (serie e kg da Garmin):
 *    gambe intensa (≥50% serie gambe e ≥6 t) 7, gambe moderata 6, mista (30–50%) 6, parte alta 5.
 *    Senza dettaglio serie: 5. Con /4 un'ora di gambe intensa vale come un'ora di rulli tirata.
 *  - Carico gambe: bici + palestra × quota di serie per le gambe.
 *
 * Nessuna dipendenza Android: testato in src/test.
 */
object TrainingLoad {

    enum class Kind { BIKE, GYM, OTHER }

    data class Activity(
        val id: String,
        val name: String,
        val start: LocalDateTime,
        val kind: Kind,
        val movingSec: Int,
        val relativeEffort: Double?,   // null se Strava non lo fornisce
        val distanceM: Double,
        val indoor: Boolean
    )

    /** Dettaglio di una seduta di palestra (da Garmin). */
    data class StrengthDetail(val start: LocalDateTime, val tonnageKg: Double, val legShare: Double, val sets: Int)

    enum class GymType(val label: String, val rpe: Double) {
        LEGS_HARD("Gambe intensa", 7.0),
        LEGS_MODERATE("Gambe moderata", 6.0),
        MIXED("Mista", 6.0),
        UPPER("Parte alta", 5.0),
        UNKNOWN("Senza dettaglio", 5.0)
    }

    data class Week(
        val start: LocalDate,
        val partial: Boolean,
        val bikeHours: Double,
        val gymHours: Double,
        val bikeLoad: Double,
        val gymLoad: Double,
        val legLoad: Double,
        val restDays: Int,
        val maxConsecutiveLegDays: Int,
        val gymShareRelativeEffort: Double?, // % palestra se si usasse solo il Relative Effort
        val gymShareMixed: Double?           // % palestra con il carico misto
    ) {
        val total get() = bikeLoad + gymLoad
    }

    data class TonnageTrend(val type: GymType, val recentAvgKg: Double?, val previousAvgKg: Double?, val recentCount: Int, val previousCount: Int) {
        val changePct: Double? get() =
            if (recentAvgKg != null && previousAvgKg != null && previousAvgKg > 0) (recentAvgKg / previousAvgKg - 1) * 100 else null
    }

    data class RideIntensity(val date: LocalDate, val name: String, val rePerHour: Double, val kmh: Double)

    data class Report(
        val today: LocalDate,
        val weeks: List<Week>,
        val acwr: Double?,
        val acwrLegs: Double?,
        val monotony: Double?,
        val strain: Double?,
        val acwrHistory: List<Pair<LocalDate, Double>>,
        val acwrLegsHistory: List<Pair<LocalDate, Double>>,
        val tonnage: List<TonnageTrend>,
        val longRides: List<RideIntensity>,
        val gymSessions: Int,
        val gymWithDetail: Int,
        val bikeEstimated: Int
    )

    fun classify(d: StrengthDetail?): GymType = when {
        d == null || d.sets == 0 -> GymType.UNKNOWN
        d.legShare >= 0.5 && d.tonnageKg >= 6000 -> GymType.LEGS_HARD
        d.legShare >= 0.5 -> GymType.LEGS_MODERATE
        d.legShare >= 0.3 -> GymType.MIXED
        else -> GymType.UPPER
    }

    /** Abbina le sedute Strava ai dettagli Garmin per orario d'inizio (±20 min). */
    fun matchDetail(start: LocalDateTime, details: List<StrengthDetail>): StrengthDetail? =
        details.minByOrNull { abs(Duration.between(start, it.start).toMinutes()) }
            ?.takeIf { abs(Duration.between(start, it.start).toMinutes()) <= 20 }

    fun compute(activities: List<Activity>, details: List<StrengthDetail>, today: LocalDate, weeksBack: Int = 10): Report {
        val firstMonday = today.with(DayOfWeek.MONDAY).minusWeeks((weeksBack - 1).toLong())
        val dataStart = firstMonday.minusDays(28) // per il cronico delle prime settimane
        val inRange = activities.filter { !it.start.toLocalDate().isBefore(dataStart) && !it.start.toLocalDate().isAfter(today) }

        class Day {
            var bike = 0.0; var gym = 0.0; var leg = 0.0
            var bikeMin = 0.0; var gymMin = 0.0; var gymRe = 0.0
            var legDay = false; var any = false
        }
        val days = HashMap<LocalDate, Day>()
        fun day(d: LocalDate) = days.getOrPut(d) { Day() }

        var bikeEstimated = 0
        var gymSessions = 0
        var gymWithDetail = 0
        val gymByType = mutableListOf<Triple<LocalDate, GymType, Double>>() // data, tipo, tonnellaggio
        val longRides = mutableListOf<RideIntensity>()

        for (a in inRange) {
            val d = day(a.start.toLocalDate())
            val minutes = a.movingSec / 60.0
            when (a.kind) {
                Kind.BIKE -> {
                    val re = a.relativeEffort ?: (minutes * 1.2).also { bikeEstimated++ }
                    d.bike += re; d.bikeMin += minutes; d.leg += re; d.legDay = true; d.any = true
                    if (!a.indoor && a.movingSec > 2 * 3600 && a.relativeEffort != null && a.distanceM > 0) {
                        val h = a.movingSec / 3600.0
                        longRides += RideIntensity(a.start.toLocalDate(), a.name, a.relativeEffort / h, a.distanceM / 1000 / h)
                    }
                }
                Kind.GYM -> {
                    gymSessions++
                    val detail = matchDetail(a.start, details)
                    if (detail != null) gymWithDetail++
                    val type = classify(detail)
                    val load = minutes * type.rpe / 4
                    val legShare = detail?.legShare ?: 0.0
                    d.gym += load; d.gymMin += minutes; d.gymRe += a.relativeEffort ?: 0.0
                    d.leg += load * legShare; d.any = true
                    if (legShare >= 0.5) d.legDay = true
                    if (detail != null && detail.tonnageKg > 0) gymByType += Triple(a.start.toLocalDate(), type, detail.tonnageKg)
                }
                Kind.OTHER -> d.any = true
            }
        }

        fun total(d: LocalDate) = days[d]?.let { it.bike + it.gym } ?: 0.0
        fun legs(d: LocalDate) = days[d]?.leg ?: 0.0
        fun avg(end: LocalDate, n: Int, f: (LocalDate) -> Double) = (0 until n).sumOf { f(end.minusDays(it.toLong())) } / n
        fun ratio(end: LocalDate, f: (LocalDate) -> Double): Double? {
            val chronic = avg(end, 28, f)
            return if (chronic > 0) avg(end, 7, f) / chronic else null
        }

        val weeks = (0 until weeksBack).map { i ->
            val start = firstMonday.plusWeeks(i.toLong())
            val ds = (0..6).map { start.plusDays(it.toLong()) }.filter { !it.isAfter(today) }
            val bike = ds.sumOf { days[it]?.bike ?: 0.0 }
            val gym = ds.sumOf { days[it]?.gym ?: 0.0 }
            val gymRe = ds.sumOf { days[it]?.gymRe ?: 0.0 }
            var run = 0; var maxRun = 0
            for (d in ds) { run = if (days[d]?.legDay == true) run + 1 else 0; maxRun = maxOf(maxRun, run) }
            Week(
                start = start,
                partial = ds.size < 7,
                bikeHours = ds.sumOf { days[it]?.bikeMin ?: 0.0 } / 60,
                gymHours = ds.sumOf { days[it]?.gymMin ?: 0.0 } / 60,
                bikeLoad = bike,
                gymLoad = gym,
                legLoad = ds.sumOf { legs(it) },
                restDays = ds.count { days[it]?.any != true },
                maxConsecutiveLegDays = maxRun,
                gymShareRelativeEffort = (bike + gymRe).takeIf { it > 0 }?.let { gymRe / it * 100 },
                gymShareMixed = (bike + gym).takeIf { it > 0 }?.let { gym / it * 100 }
            )
        }

        val last7 = (0..6).map { total(today.minusDays(it.toLong())) }
        val mean7 = last7.average()
        val sd7 = sqrt(last7.sumOf { (it - mean7) * (it - mean7) } / 7)
        val monotony = if (sd7 > 0) mean7 / sd7 else null

        // Rapporto 7/28 a fine di ogni settimana (o oggi per quella in corso)
        val history = weeks.map { w -> minOf(w.start.plusDays(6), today) }
        val acwrHistory = history.mapNotNull { d -> ratio(d, ::total)?.let { d to it } }
        val acwrLegsHistory = history.mapNotNull { d -> ratio(d, ::legs)?.let { d to it } }

        // Tonnellaggio medio per tipo: ultime 4 settimane vs le 4 precedenti
        val cut = today.minusDays(28)
        val tonnage = listOf(GymType.LEGS_HARD, GymType.LEGS_MODERATE, GymType.MIXED, GymType.UPPER).mapNotNull { t ->
            val recent = gymByType.filter { it.second == t && it.first.isAfter(cut) }.map { it.third }
            val prev = gymByType.filter { it.second == t && !it.first.isAfter(cut) && it.first.isAfter(cut.minusDays(28)) }.map { it.third }
            if (recent.isEmpty() && prev.isEmpty()) null
            else TonnageTrend(t, recent.takeIf { it.isNotEmpty() }?.average(), prev.takeIf { it.isNotEmpty() }?.average(), recent.size, prev.size)
        }

        return Report(
            today = today,
            weeks = weeks,
            acwr = ratio(today, ::total),
            acwrLegs = ratio(today, ::legs),
            monotony = monotony,
            strain = monotony?.let { last7.sum() * it },
            acwrHistory = acwrHistory,
            acwrLegsHistory = acwrLegsHistory,
            tonnage = tonnage,
            longRides = longRides.sortedBy { it.date },
            gymSessions = gymSessions,
            gymWithDetail = gymWithDetail,
            bikeEstimated = bikeEstimated
        )
    }

    /** Tipo di attività Strava → categoria. */
    fun kindOf(sportType: String?): Kind = when (sportType) {
        "Ride", "VirtualRide", "MountainBikeRide", "GravelRide", "EBikeRide", "EMountainBikeRide", "Velomobile" -> Kind.BIKE
        "WeightTraining", "Workout", "Crossfit", "HighIntensityIntervalTraining" -> Kind.GYM
        else -> Kind.OTHER
    }

    /** Quota di serie per le gambe da categoria/nome esercizio Garmin. */
    private val LEG_WORDS = listOf("SQUAT", "LUNGE", "DEADLIFT", "LEG", "CALF", "HIP", "GLUTE", "STEP", "BOX_JUMP", "PLYO", "SLED", "BRIDGE")
    fun isLegExercise(category: String?, name: String?): Boolean {
        val s = ((category ?: "") + " " + (name ?: "")).uppercase()
        return LEG_WORDS.any { s.contains(it) }
    }
}
