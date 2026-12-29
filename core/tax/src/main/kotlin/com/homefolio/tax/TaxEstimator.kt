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
    /**
     * Speculation loss left to carry forward (s.73, 4 years;
     * Chavanni gains.py carry_forward_speculative). Null when the
     * caller did not supply the year's speculative net gain -
     * unknown, never reported as zero.
     */
    val carryForwardSpeculativeLoss: BigDecimal? = null,
    /**
     * True when a sale of the year was left out for want of a
     * known cost/date (Chavanni carry_forward_unknown): such a
     * sale can change every carry-forward figure above.
     */
    val carryForwardUnknown: Boolean = false,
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
 * Set-off order (the Act does not prescribe one across rate buckets, so
 * this follows Chavanni's non-understating reading, labelled not
 * verified): gains/losses of the same term and rate are netted first;
 * each net loss then goes against the *lowest-taxed* eligible gain
 * first — s.112A gains (lower rate first; the exemption is applied
 * after losses, to the lowest-rate 112A gain first), then other
 * long/short special-rate gains by rate (long-term before short-term at
 * the same rate), slab-rate gains last. Long-term losses offset
 * long-term gains only; short-term losses offset any capital gain;
 * capital losses never offset other heads. Both loss orders
 * (short-term loss first / long-term loss first) are tried and the one
 * with more special-rate tax is used, with the slab gain left reported
 * as the larger of the two, so the estimate never understates either
 * reading. Unused losses are reported as carry-forward (up to 8 years,
 * only if the return is filed by the due date — not modelled).
 *
 * Not modelled: slab tax amount, basic-exemption shortfall adjustment for
 * resident individuals/HUFs, s.87A rebate (not available against 112A tax),
 * Chapter VI-A deductions, indexation options, marginal relief, advance-tax
 * interest, TDS credits.
 */
object TaxEstimator {

    private enum class PoolKind { LT_112A, LT_OTHER, ST_SPECIAL, SLAB }

    private data class Pool(val kind: PoolKind, val rate: BigDecimal?)

    private class Buckets(
        /** Net signed gain per pool (same term+rate already netted). */
        val net: Map<Pool, BigDecimal>,
        val broughtForwardShortTermLoss: BigDecimal,
        val broughtForwardLongTermLoss: BigDecimal,
    )

    private class SetOff(
        val taxableByRate: Map<BigDecimal, BigDecimal>,
        val baseTax: BigDecimal,
        val slabLeft: BigDecimal,
        val net112AAfterSetOff: BigDecimal,
        val exemptionUsed: BigDecimal,
        val exemptionLeft: BigDecimal,
        val carryForwardShortTermLoss: BigDecimal,
        val carryForwardLongTermLoss: BigDecimal,
    )

    private fun buckets(
        classified: List<ClassifiedGain>,
        broughtForwardShortTermLoss: BigDecimal,
        broughtForwardLongTermLoss: BigDecimal,
    ): Buckets {
        val net = mutableMapOf<Pool, BigDecimal>()
        fun add(kind: PoolKind, rate: BigDecimal?, gain: BigDecimal) {
            val pool = Pool(kind, rate)
            net[pool] = (net[pool] ?: BigDecimal.ZERO) + gain
        }
        for (c in classified) {
            val gain = c.gain ?: continue
            when {
                c.rateKind == RateKind.EXEMPT || c.rateKind == RateKind.UNKNOWN -> Unit
                c.eligible112A -> add(PoolKind.LT_112A, c.specialRate!!, gain)
                c.term == Term.LONG && c.rateKind == RateKind.SPECIAL ->
                    add(PoolKind.LT_OTHER, c.specialRate!!, gain)
                c.term == Term.SHORT && c.rateKind == RateKind.SPECIAL ->
                    add(PoolKind.ST_SPECIAL, c.specialRate!!, gain)
                else -> add(PoolKind.SLAB, null, gain) // incl. deemed-short specified MF
            }
        }
        return Buckets(net, broughtForwardShortTermLoss, broughtForwardLongTermLoss)
    }

    /** Positive pools in set-off order: lowest-taxed eligible gain first. */
    private fun poolsInOrder(net: Map<Pool, BigDecimal>): List<Pool> =
        net.filterValues { it.signum() > 0 }.keys.sortedWith(
            compareBy<Pool>(
                { it.kind != PoolKind.LT_112A },
                { it.rate ?: BigDecimal("999") }, // slab last
                { it.kind == PoolKind.ST_SPECIAL }, // long before short at same rate
            ),
        )

    private fun setOff(buckets: Buckets, exemptionLimit: BigDecimal): SetOff {
        val pools = poolsInOrder(buckets.net)

        fun run(shortFirst: Boolean): SetOff {
            val left = pools.associateWith { buckets.net.getValue(it) }.toMutableMap()
            var stLoss = buckets.broughtForwardShortTermLoss
            var ltLoss = buckets.broughtForwardLongTermLoss
            for ((pool, amount) in buckets.net) {
                if (amount.signum() < 0) {
                    if (pool.kind == PoolKind.LT_112A || pool.kind == PoolKind.LT_OTHER) {
                        ltLoss += amount.negate()
                    } else {
                        stLoss += amount.negate()
                    }
                }
            }

            fun apply(loss: BigDecimal, longTermOnly: Boolean): BigDecimal {
                var remaining = loss
                for (pool in pools) {
                    if (remaining.signum() == 0) break
                    if (longTermOnly &&
                        pool.kind != PoolKind.LT_112A && pool.kind != PoolKind.LT_OTHER
                    ) {
                        continue
                    }
                    val used = minOf(remaining, left.getValue(pool))
                    left[pool] = left.getValue(pool) - used
                    remaining -= used
                }
                return remaining
            }

            if (shortFirst) {
                stLoss = apply(stLoss, longTermOnly = false)
                ltLoss = apply(ltLoss, longTermOnly = true)
            } else {
                ltLoss = apply(ltLoss, longTermOnly = true)
                stLoss = apply(stLoss, longTermOnly = false)
            }

            // Exemption after losses, lowest-rate 112A gain first, so the
            // dearer gain stays taxed (FY 2024-25: 10% side first).
            var exemptionLeft = exemptionLimit
            var net112A = BigDecimal.ZERO
            val taxableByRate = sortedMapOf<BigDecimal, BigDecimal>()
            fun addTaxable(rate: BigDecimal, amount: BigDecimal) {
                if (amount.signum() > 0) {
                    taxableByRate[rate] = (taxableByRate[rate] ?: BigDecimal.ZERO) + amount
                }
            }
            for (pool in pools.filter { it.kind == PoolKind.LT_112A }) {
                val amount = left.getValue(pool)
                net112A += amount
                val sheltered = minOf(exemptionLeft, amount)
                exemptionLeft -= sheltered
                addTaxable(pool.rate!!, amount - sheltered)
            }
            for (pool in pools) {
                if (pool.kind == PoolKind.LT_OTHER || pool.kind == PoolKind.ST_SPECIAL) {
                    addTaxable(pool.rate!!, left.getValue(pool))
                }
            }
            val baseTax = taxableByRate.entries.fold(BigDecimal.ZERO) { acc, (rate, amount) ->
                acc + rate * amount
            }
            return SetOff(
                taxableByRate = taxableByRate,
                baseTax = baseTax,
                slabLeft = left[Pool(PoolKind.SLAB, null)] ?: BigDecimal.ZERO,
                net112AAfterSetOff = net112A,
                exemptionUsed = exemptionLimit - exemptionLeft,
                exemptionLeft = exemptionLeft,
                carryForwardShortTermLoss = stLoss,
                carryForwardLongTermLoss = ltLoss,
            )
        }

        val shortFirst = run(shortFirst = true)
        val longFirst = run(shortFirst = false)
        val chosen = if (longFirst.baseTax > shortFirst.baseTax) longFirst else shortFirst
        // Slab tax is not in baseTax; report the larger slab gain left by
        // either order so a loss diverted from slab gains is not hidden.
        return SetOff(
            taxableByRate = chosen.taxableByRate,
            baseTax = chosen.baseTax,
            slabLeft = maxOf(shortFirst.slabLeft, longFirst.slabLeft),
            net112AAfterSetOff = chosen.net112AAfterSetOff,
            exemptionUsed = chosen.exemptionUsed,
            exemptionLeft = chosen.exemptionLeft,
            carryForwardShortTermLoss = chosen.carryForwardShortTermLoss,
            carryForwardLongTermLoss = chosen.carryForwardLongTermLoss,
        )
    }

    fun estimate(
        lots: List<RealisedLot>,
        fy: FiscalYear,
        broughtForwardShortTermLoss: BigDecimal = BigDecimal.ZERO,
        broughtForwardLongTermLoss: BigDecimal = BigDecimal.ZERO,
        /** Net speculative (same-day) gain for [fy]; null = not computed. */
        speculativeNetGain: BigDecimal? = null,
        /** Sales of [fy] excluded before classification (unknown cost/date). */
        excludedSaleCount: Int = 0,
        /** Caller's surcharge rate on special-rate tax; capped at 15%. Null = not included. */
        surchargeRateOnSpecialTax: BigDecimal? = null,
    ): TaxEstimate {
        require(broughtForwardShortTermLoss.signum() >= 0 && broughtForwardLongTermLoss.signum() >= 0) {
            "Brought-forward losses must be given as positive amounts"
        }
        require(surchargeRateOnSpecialTax == null || surchargeRateOnSpecialTax.signum() >= 0) {
            "Surcharge rate must not be negative"
        }
        val warnings = mutableListOf<String>()
        val classified = GainsClassifier.classifyAll(lots.filter { it.saleDate in fy })
        val unknown = classified.filter { it.gain == null || it.rateKind == RateKind.UNKNOWN }
        if (unknown.isNotEmpty()) {
            warnings += "${unknown.size} lot(s) excluded from totals (unknown cost/date/FMV/STT): " +
                unknown.joinToString { it.lot.id }
        }
        classified.flatMap { it.warnings }.distinct().forEach { warnings += it }

        var exemptGain = BigDecimal.ZERO
        for (c in classified) {
            if (c.rateKind == RateKind.EXEMPT) c.gain?.let { exemptGain += it }
        }

        val buckets = buckets(classified, broughtForwardShortTermLoss, broughtForwardLongTermLoss)
        val exemptionLimit = TaxRulesCatalog.exemptionForFinancialYear(fy)
        val result = setOff(buckets, exemptionLimit)

        val lt112ARates = buckets.net.keys
            .filter { it.kind == PoolKind.LT_112A && buckets.net.getValue(it).signum() > 0 }
            .mapNotNull { it.rate }.distinct()
        if (lt112ARates.size > 1) {
            warnings += "FY ${fy.label} has 112A gains at two rates; the single exemption was " +
                "applied to the lower-rate bucket first and losses to the lowest-taxed " +
                "gains first. The statute does not specify this allocation order — " +
                "verify before filing."
        }

        val baseTax = result.baseTax
        val rulesNow = TaxRulesCatalog.forTransferDate(fy.end)
        val surcharge = if (surchargeRateOnSpecialTax == null) {
            warnings += "Surcharge not included (depends on total income; capped at 15% on " +
                "special-rate capital-gains tax)."
            BigDecimal.ZERO
        } else {
            baseTax * minOf(surchargeRateOnSpecialTax, rulesNow.specialRateSurchargeCap)
        }
        val cess = (baseTax + surcharge) * rulesNow.healthAndEducationCessRate

        val incomplete = unknown.isNotEmpty() || result.slabLeft.signum() > 0 ||
            surchargeRateOnSpecialTax == null ||
            warnings.any { it.contains("indexation", ignoreCase = true) }
        if (result.slabLeft.signum() > 0) {
            warnings += "Slab-rate short-term gain of ${result.slabLeft} is taxable at your slab; " +
                "its tax is not included in knownTax."
        }

        return TaxEstimate(
            financialYear = fy,
            classified = classified,
            net112AGainAfterSetOff = result.net112AAfterSetOff,
            exemptionLimit = exemptionLimit,
            exemptionUsed = result.exemptionUsed,
            exemptionHeadroom = result.exemptionLeft,
            taxableByRate = result.taxableByRate,
            slabTaxableGain = result.slabLeft,
            exemptGain = exemptGain,
            carryForwardShortTermLoss = result.carryForwardShortTermLoss,
            carryForwardLongTermLoss = result.carryForwardLongTermLoss,
            carryForwardSpeculativeLoss = speculativeNetGain?.let {
                maxOf(BigDecimal.ZERO, it.negate())
            },
            carryForwardUnknown = unknown.isNotEmpty() ||
                excludedSaleCount > 0,
            baseTaxKnown = baseTax,
            surcharge = surcharge,
            cess = cess,
            knownTax = baseTax + surcharge + cess,
            isComplete = !incomplete,
            unknownLotIds = unknown.map { it.lot.id },
            warnings = warnings.distinct(),
        )
    }

    /**
     * Most additional s.112A gain that could be realised in [fy] without
     * increasing the special-rate tax or the slab gain left after
     * set-off. This is the harvesting headroom: it can exceed the unused
     * exemption when unused losses would shelter more, and it can be
     * smaller than the unused exemption when a new 112A gain would pull
     * losses away from other taxed gains. Found from the same set-off
     * computation as [estimate], so the two cannot disagree. (The pure
     * unused exemption is [TaxEstimate.exemptionHeadroom].)
     */
    fun exemptionHeadroom(lots: List<RealisedLot>, fy: FiscalYear): BigDecimal {
        val classified = GainsClassifier.classifyAll(lots.filter { it.saleDate in fy })
        val base = buckets(classified, BigDecimal.ZERO, BigDecimal.ZERO)
        val exemptionLimit = TaxRulesCatalog.exemptionForFinancialYear(fy)
        val baseResult = setOff(base, exemptionLimit)
        val newPool = Pool(
            PoolKind.LT_112A,
            TaxRulesCatalog.forTransferDate(fy.end).equityLtcgRate,
        )

        fun taxUnchanged(paise: Long): Boolean {
            val net = base.net.toMutableMap()
            net[newPool] = (net[newPool] ?: BigDecimal.ZERO) +
                BigDecimal(paise).movePointLeft(2)
            val result = setOff(
                Buckets(net, base.broughtForwardShortTermLoss, base.broughtForwardLongTermLoss),
                exemptionLimit,
            )
            return result.baseTax <= baseResult.baseTax &&
                result.slabLeft <= baseResult.slabLeft
        }

        // Above the exemption plus every loss, a new gain is taxed
        // whatever the set-off order does.
        val losses = base.net.values.filter { it.signum() < 0 }.fold(BigDecimal.ZERO) { a, v -> a - v }
        var low = 0L
        var high = (exemptionLimit + losses).movePointRight(2).toLong() + 100
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (taxUnchanged(mid)) low = mid else high = mid - 1
        }
        return BigDecimal(low).movePointLeft(2)
    }
}
