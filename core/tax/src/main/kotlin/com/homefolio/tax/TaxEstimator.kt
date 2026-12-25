package com.homefolio.tax

import java.math.BigDecimal
import java.time.LocalDate

data class TaxEstimate(
    val financialYear: FiscalYear,
    val classified: List<ClassifiedGain>,
    /** Net s.112A-type gain after loss set-off, before the annual exemption. */
    val net112AGainAfterSetOff: BigDecimal,
    val exemptionLimit: BigDecimal,
    val exemptionUsed: BigDecimal,
    /** Remaining annual exemption that could shelter further 112A gains this FY. */
    val exemptionHeadroom: BigDecimal,
    /** Taxable amount by special rate fraction, after set-off and exemption. */
    val taxableByRate: Map<BigDecimal, BigDecimal>,
    /** Remaining short-term gain taxed at slab; its tax is NOT in [knownTax]. */
    val slabTaxableGain: BigDecimal,
    /** Exempt gains (e.g. qualifying SGB redemption), reported, not taxed. */
    val exemptGain: BigDecimal,
    val carryForwardShortTermLoss: BigDecimal,
    val carryForwardLongTermLoss: BigDecimal,
    /** Tax at special rates, before surcharge/cess. */
    val baseTaxKnown: BigDecimal,
    val surcharge: BigDecimal,
    val cess: BigDecimal,
    /** base + surcharge + cess for the special-rate part only. */
    val knownTax: BigDecimal,
    /** False when slab gains, unknown lots, indexation options etc. mean the total is partial. */
    val isComplete: Boolean,
    val unknownLotIds: List<String>,
    val warnings: List<String>,
    val disclaimer: String = TaxDisclaimer.ESTIMATE_ONLY,
    val rulesCheckedDate: LocalDate = TaxRulesCatalog.RULES_CHECKED_DATE,
)

/**
 * FY capital-gains estimate with loss set-off.
 *
 * Set-off order (documented choice, flagged where the law is silent):
 * long-term losses offset long-term gains only; short-term losses offset
 * short-term gains first, then long-term gains; capital losses never
 * offset other heads. Within long-term buckets, losses and the s.112A
 * exemption are applied to the higher-rate bucket first — this matters
 * only in FY 2024-25 (10% vs 12.5% buckets, one Rs 1,25,000 exemption for
 * the whole year) and the statute does not specify the allocation order,
 * so that year's split must be verified. Unused losses are reported as
 * carry-forward (up to 8 years, only if the return is filed by the due
 * date — not modelled).
 *
 * Not modelled: slab tax amount, basic-exemption shortfall adjustment for
 * resident individuals/HUFs, s.87A rebate (not available against 112A tax),
 * Chapter VI-A deductions, indexation options, marginal relief, advance-tax
 * interest, TDS credits.
 */
object TaxEstimator {

    fun estimate(
        lots: List<RealisedLot>,
        fy: FiscalYear,
        broughtForwardShortTermLoss: BigDecimal = BigDecimal.ZERO,
        broughtForwardLongTermLoss: BigDecimal = BigDecimal.ZERO,
        /** Caller's surcharge rate on special-rate tax; capped at 15%. Null = not included. */
        surchargeRateOnSpecialTax: BigDecimal? = null,
    ): TaxEstimate {
        require(broughtForwardShortTermLoss.signum() >= 0 && broughtForwardLongTermLoss.signum() >= 0) {
            "Brought-forward losses must be given as positive amounts"
        }
        val warnings = mutableListOf<String>()
        val classified = GainsClassifier.classifyAll(lots.filter { it.saleDate in fy })
        val unknown = classified.filter { it.gain == null || it.rateKind == RateKind.UNKNOWN }
        if (unknown.isNotEmpty()) {
            warnings += "${unknown.size} lot(s) excluded from totals (unknown cost/date/FMV/STT): " +
                unknown.joinToString { it.lot.id }
        }
        classified.flatMap { it.warnings }.distinct().forEach { warnings += it }

        // Signed net buckets.
        val lt112A = sortedMapOf<BigDecimal, BigDecimal>()   // rate -> net gain
        val ltOther = sortedMapOf<BigDecimal, BigDecimal>()
        val stSpecial = sortedMapOf<BigDecimal, BigDecimal>()
        var stSlab = BigDecimal.ZERO
        var exemptGain = BigDecimal.ZERO

        fun add(map: MutableMap<BigDecimal, BigDecimal>, rate: BigDecimal, gain: BigDecimal) {
            map[rate] = (map[rate] ?: BigDecimal.ZERO) + gain
        }

        for (c in classified) {
            val gain = c.gain ?: continue
            when {
                c.rateKind == RateKind.EXEMPT -> exemptGain += gain
                c.rateKind == RateKind.UNKNOWN -> Unit // already warned
                c.eligible112A -> add(lt112A, c.specialRate!!, gain)
                c.term == Term.LONG && c.rateKind == RateKind.SPECIAL ->
                    add(ltOther, c.specialRate!!, gain)
                (c.term == Term.SHORT) && c.rateKind == RateKind.SPECIAL ->
                    add(stSpecial, c.specialRate!!, gain)
                else -> stSlab += gain // slab ST incl. deemed-short specified MF
            }
        }

        // Extract loss pools from negative buckets.
        var ltLoss = broughtForwardLongTermLoss
        var stLoss = broughtForwardShortTermLoss
        for (map in listOf(lt112A, ltOther)) {
            for ((rate, net) in map.toMap()) if (net.signum() < 0) {
                ltLoss += net.negate(); map[rate] = BigDecimal.ZERO
            }
        }
        for ((rate, net) in stSpecial.toMap()) if (net.signum() < 0) {
            stLoss += net.negate(); stSpecial[rate] = BigDecimal.ZERO
        }
        if (stSlab.signum() < 0) { stLoss += stSlab.negate(); stSlab = BigDecimal.ZERO }

        // Long-term buckets in offset order: 112A higher rate, other, 112A lower rate.
        fun ltBucketsInOrder(): List<MutableMap.MutableEntry<BigDecimal, BigDecimal>> {
            val a = lt112A.entries.sortedByDescending { it.key }
            val o = ltOther.entries.sortedByDescending { it.key }
            return if (a.isEmpty()) o else listOf(a.first()) + o + a.drop(1)
        }

        fun offsetLt(loss: BigDecimal): BigDecimal {
            var remaining = loss
            for (entry in ltBucketsInOrder()) {
                if (remaining.signum() == 0) break
                val used = minOf(remaining, entry.value)
                entry.setValue(entry.value - used); remaining -= used
            }
            return remaining
        }

        ltLoss = offsetLt(ltLoss)

        // Short-term losses: ST buckets first (special-rate before slab —
        // a documented choice, since slab rate is unknown here), then LT.
        for (entry in stSpecial.entries.sortedByDescending { it.key }) {
            if (stLoss.signum() == 0) break
            val used = minOf(stLoss, entry.value)
            entry.setValue(entry.value - used); stLoss -= used
        }
        if (stLoss.signum() > 0) {
            val used = minOf(stLoss, stSlab); stSlab -= used; stLoss -= used
        }
        if (stLoss.signum() > 0) stLoss = offsetLt(stLoss)

        val net112A = lt112A.values.fold(BigDecimal.ZERO, BigDecimal::add)
        val exemptionLimit = TaxRulesCatalog.exemptionForFinancialYear(fy)
        var exemptionLeft = exemptionLimit
        val taxableByRate = sortedMapOf<BigDecimal, BigDecimal>()
        fun addTaxable(rate: BigDecimal, amount: BigDecimal) {
            if (amount.signum() > 0) taxableByRate[rate] = (taxableByRate[rate] ?: BigDecimal.ZERO) + amount
        }
        // Exemption to higher-rate 112A bucket first (FY 2024-25 allocation
        // order is not specified in law — flagged in README).
        for ((rate, net) in lt112A.entries.sortedByDescending { it.key }) {
            val sheltered = minOf(exemptionLeft, net)
            exemptionLeft -= sheltered
            addTaxable(rate, net - sheltered)
        }
        for ((rate, net) in ltOther) addTaxable(rate, net)
        for ((rate, net) in stSpecial) addTaxable(rate, net)

        if (lt112A.keys.size > 1) {
            warnings += "FY ${fy.label} has 112A gains at two rates; the single exemption was " +
                "applied to the higher-rate bucket first. The statute does not specify this " +
                "allocation order — verify before filing."
        }

        val baseTax = taxableByRate.entries.fold(BigDecimal.ZERO) { acc, (rate, amount) ->
            acc + rate * amount
        }
        val rulesNow = TaxRulesCatalog.forTransferDate(fy.end)
        val surcharge = if (surchargeRateOnSpecialTax == null) {
            warnings += "Surcharge not included (depends on total income; capped at 15% on " +
                "special-rate capital-gains tax)."
            BigDecimal.ZERO
        } else {
            baseTax * minOf(surchargeRateOnSpecialTax, rulesNow.specialRateSurchargeCap)
        }
        val cess = (baseTax + surcharge) * rulesNow.healthAndEducationCessRate

        val incomplete = unknown.isNotEmpty() || stSlab.signum() > 0 ||
            warnings.any { it.contains("indexation", ignoreCase = true) }
        if (stSlab.signum() > 0) {
            warnings += "Slab-rate short-term gain of $stSlab is taxable at your slab; " +
                "its tax is not included in knownTax."
        }

        return TaxEstimate(
            financialYear = fy,
            classified = classified,
            net112AGainAfterSetOff = net112A,
            exemptionLimit = exemptionLimit,
            exemptionUsed = exemptionLimit - exemptionLeft,
            exemptionHeadroom = exemptionLeft,
            taxableByRate = taxableByRate,
            slabTaxableGain = stSlab,
            exemptGain = exemptGain,
            carryForwardShortTermLoss = stLoss,
            carryForwardLongTermLoss = ltLoss,
            baseTaxKnown = baseTax,
            surcharge = surcharge,
            cess = cess,
            knownTax = baseTax + surcharge + cess,
            isComplete = !incomplete,
            unknownLotIds = unknown.map { it.lot.id },
            warnings = warnings.distinct(),
        )
    }

    /** Remaining s.112A exemption headroom for the FY given realised lots so far. */
    fun exemptionHeadroom(lots: List<RealisedLot>, fy: FiscalYear): BigDecimal =
        estimate(lots, fy).exemptionHeadroom
}
