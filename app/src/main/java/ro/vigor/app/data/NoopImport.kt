package ro.vigor.app.data

import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream

/** O zi adusă din exportul CSV Noop / WHOOP (format „physiological_cycles.csv” + „sleeps.csv”). */
data class ImportedDay(
    val day: Long,              // începutul zilei locale (ziua în care te-ai trezit)
    val rhr: Int? = null,
    val hrv: Double? = null,
    val recovery: Int? = null,
    val strain: Double? = null, // scara 0–21
    val tempDev: Double? = null,
    val resp: Double? = null,
    val onset: Long? = null,
    val wake: Long? = null,
    val asleep: Int? = null,
    val inBed: Int? = null,
    val light: Int? = null,
    val deep: Int? = null,
    val rem: Int? = null,
    val awake: Int? = null,
    val eff: Int? = null,
) {
    /** Completează câmpurile goale cu cele din [o]. */
    fun merge(o: ImportedDay) = ImportedDay(
        day, rhr ?: o.rhr, hrv ?: o.hrv, recovery ?: o.recovery, strain ?: o.strain, tempDev ?: o.tempDev, resp ?: o.resp,
        onset ?: o.onset, wake ?: o.wake, asleep ?: o.asleep, inBed ?: o.inBed, light ?: o.light, deep ?: o.deep,
        rem ?: o.rem, awake ?: o.awake, eff ?: o.eff,
    )
}

object NoopImport {
    private val FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val zone = ZoneId.systemDefault()

    /** Citește un .zip (export Noop sau WHOOP) sau un singur .csv. */
    fun read(input: InputStream): List<ImportedDay> {
        val files = HashMap<String, String>()
        val buf = input.buffered()
        buf.mark(4)
        val sig = ByteArray(2); val n = buf.read(sig); buf.reset()
        if (n == 2 && sig[0] == 'P'.code.toByte() && sig[1] == 'K'.code.toByte()) {
            ZipInputStream(buf).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val name = e.name.substringAfterLast('/').lowercase()
                    if (!e.isDirectory && name.endsWith(".csv")) files[name] = z.readBytes().toString(Charsets.UTF_8)
                }
            }
        } else {
            val text = buf.readBytes().toString(Charsets.UTF_8)
            files[if (text.contains("Recovery score", true)) "physiological_cycles.csv" else "sleeps.csv"] = text
        }
        val out = HashMap<Long, ImportedDay>()
        files.entries.firstOrNull { it.key.contains("physiological") || it.key.contains("cycles") }?.let { parse(it.value, out, cycles = true) }
        files.entries.firstOrNull { it.key.contains("sleep") }?.let { parse(it.value, out, cycles = false) }
        return out.values.sortedBy { it.day }
    }

    private fun parse(text: String, out: HashMap<Long, ImportedDay>, cycles: Boolean) {
        val lines = text.replace("﻿", "").lines().filter { it.isNotBlank() }
        if (lines.size < 2) return
        val head = splitCsv(lines[0]).map { it.trim().lowercase() }
        fun idx(vararg keys: String) = head.indexOfFirst { h -> keys.any { h.startsWith(it) } }
        val iCycle = idx("cycle start time"); val iTz = idx("cycle timezone")
        val iOnset = idx("sleep onset"); val iWake = idx("wake onset"); val iNap = idx("nap")
        val iRec = idx("recovery score"); val iRhr = idx("resting heart rate"); val iHrv = idx("heart rate variability")
        val iTemp = idx("skin temp"); val iStrain = idx("day strain"); val iResp = idx("respiratory rate")
        val iAsleep = idx("asleep duration"); val iBed = idx("in bed duration"); val iLight = idx("light sleep")
        val iDeep = idx("deep (sws)", "deep"); val iRem = idx("rem duration"); val iAwake = idx("awake duration")
        val iEff = idx("sleep efficiency")
        for (line in lines.drop(1)) {
            val c = splitCsv(line)
            fun s(i: Int) = c.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() && it != "--" }
            fun d(i: Int) = s(i)?.replace(',', '.')?.toDoubleOrNull()
            if (iNap >= 0 && s(iNap)?.lowercase() == "true") continue
            val off = parseOffset(s(iTz))
            val onset = time(s(iOnset), off); val wake = time(s(iWake), off)
            val day = when {
                wake != null -> dayOf(wake)
                else -> {
                    val cs = s(iCycle)?.let { runCatching { LocalDateTime.parse(it.take(19), FMT) }.getOrNull() } ?: continue
                    // un ciclu WHOOP începe când adormi: dacă e seara, ziua lui e cea următoare
                    val date = if (cs.hour >= 12) cs.toLocalDate().plusDays(1) else cs.toLocalDate()
                    date.atStartOfDay(zone).toInstant().toEpochMilli()
                }
            }
            val row = ImportedDay(
                day = day,
                rhr = if (cycles) d(iRhr)?.toInt()?.takeIf { it in 25..120 } else null,
                hrv = if (cycles) d(iHrv)?.takeIf { it in 3.0..300.0 } else null,
                recovery = if (cycles) d(iRec)?.toInt()?.coerceIn(0, 100) else null,
                strain = if (cycles) d(iStrain)?.takeIf { it in 0.0..21.0 } else null,
                tempDev = if (cycles) d(iTemp)?.takeIf { it in -5.0..5.0 } else null,
                resp = d(iResp)?.takeIf { it in 5.0..40.0 },
                onset = onset, wake = wake,
                asleep = d(iAsleep)?.toInt(), inBed = d(iBed)?.toInt(),
                light = d(iLight)?.toInt(), deep = d(iDeep)?.toInt(), rem = d(iRem)?.toInt(), awake = d(iAwake)?.toInt(),
                eff = d(iEff)?.let { if (it <= 1.0) it * 100 else it }?.toInt()?.coerceIn(0, 100),
            )
            // somnul cel mai lung câștigă; restul se completează
            val prev = out[day]
            out[day] = if (prev == null) row
            else if (!cycles && (row.asleep ?: 0) > (prev.asleep ?: 0)) row.copy(rhr = prev.rhr, hrv = prev.hrv, recovery = prev.recovery, strain = prev.strain, tempDev = prev.tempDev).merge(prev)
            else prev.merge(row)
        }
    }

    private fun dayOf(ts: Long) = java.time.Instant.ofEpochMilli(ts).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    private fun parseOffset(tz: String?): ZoneOffset? {
        if (tz == null) return null
        val m = Regex("([+-])(\\d{1,2}):?(\\d{2})?").find(tz) ?: return if (tz.uppercase().startsWith("UTC") || tz == "Z") ZoneOffset.UTC else null
        val sign = if (m.groupValues[1] == "-") -1 else 1
        return runCatching { ZoneOffset.ofHoursMinutes(sign * m.groupValues[2].toInt(), sign * (m.groupValues[3].ifEmpty { "0" }.toInt())) }.getOrNull()
    }

    private fun time(s: String?, off: ZoneOffset?): Long? {
        if (s == null) return null
        val ldt = runCatching { LocalDateTime.parse(s.take(19).replace('T', ' '), FMT) }.getOrNull() ?: return null
        return if (off != null) ldt.toInstant(off).toEpochMilli() else ldt.atZone(zone).toInstant().toEpochMilli()
    }

    private fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                q && ch == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                ch == '"' -> q = !q
                ch == ',' && !q -> { out.add(sb.toString()); sb.clear() }
                else -> sb.append(ch)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }
}
