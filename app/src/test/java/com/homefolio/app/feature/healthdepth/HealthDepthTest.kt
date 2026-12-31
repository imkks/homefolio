package com.homefolio.app.feature.healthdepth

import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.Person
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HealthDepthTest {

    private fun uuid(n: Int): UUID =
        UUID.fromString("00000000-0000-4000-8000-" + n.toString().padStart(12, '0'))

    private fun bd(text: String) = BigDecimal(text)

    // ------------------------------------------------------------- labels
    @Test
    fun `account label masks raw identifiers and PRAN`() {
        assertEquals(
            "HDFC · ••••4821",
            AccountLabels.label("HDFC", "123456784821"),
        )
        assertEquals(
            "NPS Tier I · ••••9012",
            AccountLabels.label("NPS Tier I", "1101234569012", AccountType.NPS),
        )
        assertEquals(
            "Zerodha · ••••••4821",
            AccountLabels.label("Zerodha", "••••••4821"),
        )
        assertEquals("Demat", AccountLabels.label(null, null, AccountType.DEMAT))
    }

    // ----------------------------------------------------------- staleness
    @Test
    fun `statement limits and coverage gaps`() {
        assertEquals(35, Staleness.statementLimitDays("cas_cams"))
        assertEquals(35, Staleness.statementLimitDays("zerodha_tradebook"))
        assertEquals(90, Staleness.statementLimitDays("chavanni_csv"))
        assertNull(Staleness.statementLimitDays("groww"))
        assertEquals(3, Staleness.feedLimitDays("sync-nav"))
        val gaps = Staleness.coverageGaps(
            listOf(
                LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 1, 31),
                LocalDate.of(2026, 2, 1) to LocalDate.of(2026, 2, 28),
                LocalDate.of(2026, 4, 1) to LocalDate.of(2026, 4, 30),
            ),
        )
        assertEquals(1, gaps.size)
        assertEquals(LocalDate.of(2026, 3, 1), gaps.single().start)
        assertEquals(31L, gaps.single().days)
    }

    // ------------------------------------------------------ corporate acts
    @Test
    fun `strict purpose parser never guesses`() {
        assertEquals(
            1 to 1,
            CorporateActions.parsePurpose("BONUS 1:1").bonusRatio,
        )
        assertEquals(
            1 to 2,
            CorporateActions.parsePurpose("Bonus 2:4").bonusRatio,
        )
        assertEquals(
            5 to 1,
            CorporateActions.parsePurpose(
                "Face value split from Rs 10 to Re 2",
            ).splitRatio,
        )
        assertEquals(
            1 to 10,
            CorporateActions.parsePurpose("CNSLDATN RE1 TO RS10").splitRatio,
        )
        // Consolidation that lowers face value: refuse to guess.
        assertTrue(
            CorporateActions.parsePurpose("Consolidation from Rs 10 to Re 1")
                .unparseable,
        )
        assertEquals(
            CorporateActions.NoticeKind.DEMERGER,
            CorporateActions.parsePurpose("Demerger of steel business").notice,
        )
        assertTrue(CorporateActions.parsePurpose("Dividend Rs 5").unparseable)
        // Category hint demands both sides.
        assertTrue(
            CorporateActions.parsePurpose("BONUS 1:1", "split_and_bonus")
                .unparseable,
        )
    }

    @Test
    fun `fraction preview and unusual bonus warning`() {
        val preview = CorporateActions.fractionPreview(bd("10"), 1, 3, isBonus = true)
        assertEquals(0, bd("13").compareTo(preview.wholeUnitsAfter))
        assertTrue(preview.fractionDropped.signum() > 0)
        assertNotNull(preview.note)
        assertNotNull(CorporateActions.unusualWarning(3, 1, isBonus = true))
        assertNull(CorporateActions.unusualWarning(1, 1, isBonus = true))
        assertNotNull(
            CorporateActions.dateNote(
                LocalDate.of(2026, 1, 10), LocalDate.of(2026, 3, 1),
            ),
        )
    }

    @Test
    fun `coverage summary is honest when no feed has run`() {
        val coverage = CorporateActions.coverageSummary(
            heldEquityIsins = listOf("INE002A01018", null, null),
            heldEquitySymbols = listOf("RELIANCE", "TCS", null),
        )
        assertEquals(3, coverage.heldEquityCount)
        assertEquals(1, coverage.isinCoveredCount)
        assertEquals(1, coverage.symbolOnlyCount)
        assertEquals(1, coverage.uncoveredCount)
        assertTrue(coverage.summaryText.contains("not checked automatically"))
    }

    // ---------------------------------------------------------- change sets
    @Test
    fun `change set validation fingerprint expected and already recorded`() {
        val instrumentId = uuid(1)
        val op = ChangeSets.Op.CorporateAction(
            instrumentId = instrumentId,
            instrumentName = "Reliance",
            isBonus = true,
            numerator = 1,
            denominator = 1,
            exDate = LocalDate.of(2026, 6, 1),
        )
        assertTrue(ChangeSets.validate(listOf(op)).isEmpty())
        assertTrue(
            ChangeSets.validate(
                listOf(op.copy(isBonus = false, numerator = 1, denominator = 1)),
            ).isNotEmpty(),
        )
        assertEquals(
            ChangeSets.fingerprint(listOf(op)),
            ChangeSets.fingerprint(listOf(op.copy(evidence = "other"))),
        )
        val edit = ChangeSets.Op.TransactionEdit(
            eventId = uuid(2),
            expectedQuantity = bd("10"),
            expectedDate = LocalDate.of(2026, 1, 1),
            newQuantity = bd("12"),
            newAmount = null,
            newDate = null,
        )
        assertTrue(
            ChangeSets.expectedMismatches(edit, bd("10"), LocalDate.of(2026, 1, 1))
                .isEmpty(),
        )
        assertEquals(
            2,
            ChangeSets.expectedMismatches(edit, bd("9"), LocalDate.of(2026, 1, 2))
                .size,
        )
        val recorded = Bonus(
            meta = EventMeta(
                accountId = uuid(3),
                instrumentId = instrumentId,
                businessDate = LocalDate.of(2026, 6, 20),
            ),
            ratioNumerator = 2,
            ratioDenominator = 2,
        )
        assertTrue(ChangeSets.alreadyRecorded(op, listOf(recorded)))
        assertFalse(
            ChangeSets.alreadyRecorded(
                op.copy(exDate = LocalDate.of(2027, 6, 1)),
                listOf(recorded),
            ),
        )
    }

    // ---------------------------------------------------------------- alerts
    @Test
    fun `alert config bounds mirror chavanni`() {
        assertTrue(Alerts.validateConfig(Alerts.Config()).isEmpty())
        assertTrue(
            Alerts.validateConfig(
                Alerts.Config(concentrationMaxPct = bd("0.5")),
            ).isNotEmpty(),
        )
        assertTrue(
            Alerts.validateConfig(
                Alerts.Config(headroomWindowStartMmDd = null),
            ).isNotEmpty(),
        )
        assertEquals(
            LocalDate.of(2026, 3, 1),
            Alerts.mmDdToFyDate("03-01", LocalDate.of(2025, 4, 1)),
        )
        assertNull(Alerts.mmDdToFyDate("02-30", LocalDate.of(2025, 4, 1)))
        // 02-29 valid config, clamps to 02-28 in a non-leap FY.
        assertEquals(
            LocalDate.of(2026, 2, 28),
            Alerts.mmDdToFyDate("02-29", LocalDate.of(2025, 4, 1)),
        )
        assertTrue(
            Alerts.validateConfig(
                Alerts.Config(headroomWindowStartMmDd = "02-29"),
            ).isEmpty(),
        )
    }

    @Test
    fun `concentration alert and unknown valuation`() {
        val today = LocalDate.of(2026, 12, 28)
        val alerts = Alerts.evaluate(
            Alerts.Config(),
            Alerts.Inputs(
                today = today,
                holdings = listOf(
                    Alerts.HoldingWeight(uuid(1), "Big", bd("600")),
                    Alerts.HoldingWeight(uuid(2), "Small", bd("400")),
                ),
            ),
        )
        assertEquals(2, alerts.size)
        assertTrue(alerts.first().title.contains("Big"))
        val unknown = Alerts.evaluate(
            Alerts.Config(),
            Alerts.Inputs(
                today = today,
                holdings = listOf(
                    Alerts.HoldingWeight(uuid(1), "Unpriced", null),
                ),
            ),
        )
        assertEquals(1, unknown.size)
        assertTrue(unknown.single().figureUnknown)
    }

    @Test
    fun `statement feed review and headroom alerts with lifecycle`() {
        val today = LocalDate.of(2026, 3, 15)
        val alerts = Alerts.evaluate(
            Alerts.Config(),
            Alerts.Inputs(
                today = today,
                statements = listOf(
                    Alerts.StatementFact(
                        "cas_cams", LocalDate.of(2026, 1, 1),
                    ),
                ),
                holdings = (9..12).map {
                    Alerts.HoldingWeight(uuid(it), "Fund$it", bd("25"))
                },
                feedDataDates = mapOf("sync-nav" to LocalDate.of(2026, 3, 1)),
                pendingCorporateActionReviews = 2,
                headroomInr = bd("80000"),
            ),
        )
        assertEquals(
            setOf(
                Alerts.RuleId.STATEMENT_STALE,
                Alerts.RuleId.PRICE_FEED_STALE,
                Alerts.RuleId.CORPORATE_ACTION_REVIEW,
                Alerts.RuleId.LTCG_112A_HEADROOM,
            ),
            alerts.map { it.ruleId }.toSet(),
        )
        val visible = Alerts.visible(
            alerts,
            dismissedKeys = setOf(alerts.first().dedupKey),
            snoozedUntil = mapOf(alerts[1].dedupKey to today.plusDays(10)),
            today = today,
        )
        assertEquals(alerts.size - 2, visible.size)
    }

    @Test
    fun `balance incomplete body and dedup fingerprint`() {
        val today = LocalDate.of(2026, 12, 28)
        fun eval(holdings: List<Alerts.HoldingWeight>) = Alerts.evaluate(
            Alerts.Config(),
            Alerts.Inputs(today = today, holdings = holdings),
        ).single()
        val balanceOnly = eval(
            listOf(
                Alerts.HoldingWeight(
                    uuid(1), "Priced", bd("100"), balanceIncomplete = true,
                ),
            ),
        )
        assertTrue(balanceOnly.body.contains("incomplete balance"))
        assertTrue(!balanceOnly.body.contains("no current price"))
        val mixed = eval(
            listOf(
                Alerts.HoldingWeight(uuid(1), "Priced", bd("100"), balanceIncomplete = true),
                Alerts.HoldingWeight(uuid(2), "Unpriced", null),
            ),
        )
        assertTrue(mixed.body.contains("no current price or may have"))
        // A newly incomplete holding changes the dedup key, so a
        // dismissal of the old alert does not hide it.
        assertTrue(balanceOnly.dedupKey != mixed.dedupKey)
    }

    @Test
    fun `concentration pct rounds half even and headroom wording`() {
        val today = LocalDate.of(2026, 3, 15)
        // 245/1000 = 24.5% exactly at 1dp boundary -> half-even 24.5
        // stays; use 25.25% -> 25.2 half-even (25.3 half-up).
        val alerts = Alerts.evaluate(
            Alerts.Config(concentrationMaxPct = bd("25")),
            Alerts.Inputs(
                today = today,
                holdings = listOf(
                    Alerts.HoldingWeight(uuid(1), "Big", bd("2525")),
                    Alerts.HoldingWeight(uuid(2), "Rest", bd("7475")),
                ),
                headroomInr = bd("80000"),
            ),
        )
        val conc = alerts.first { it.ruleId == Alerts.RuleId.HOLDING_CONCENTRATION }
        assertTrue(conc.body.contains("25.2%"), conc.body)
        val headroom = alerts.first { it.ruleId == Alerts.RuleId.LTCG_112A_HEADROOM }
        assertTrue(headroom.body.contains("is above your threshold"))
        assertTrue(!headroom.body.contains("at or above"))
    }

    @Test
    fun `each coverage gap alerts with its own dedup key`() {
        val today = LocalDate.of(2026, 12, 28)
        val alerts = Alerts.evaluate(
            Alerts.Config(),
            Alerts.Inputs(
                today = today,
                statements = listOf(
                    Alerts.StatementFact(
                        sourceKind = "cas_cams",
                        latestImportDate = today,
                        coverage = listOf(
                            LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 1, 31),
                            LocalDate.of(2026, 3, 1) to LocalDate.of(2026, 3, 31),
                            LocalDate.of(2026, 5, 1) to LocalDate.of(2026, 5, 31),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(2, alerts.size)
        assertEquals(2, alerts.map { it.dedupKey }.toSet().size)
    }

    // ----------------------------------------------------------- reconcile
    @Test
    fun `reconcile match mismatch cant compare and hint`() {
        val personId = uuid(1)
        val demat = Account(uuid(2), personId, AccountType.DEMAT, "Demat")
        val folio = Account(uuid(3), personId, AccountType.MF_FOLIO, "Folio")
        val instrumentId = uuid(4)
        val accounts = mapOf(demat.id to demat, folio.id to folio)
        val names = mapOf(instrumentId to "Reliance")
        val match = Reconcile.compute(
            balances = listOf(
                Reconcile.StatementBalance(
                    demat.id, instrumentId, LocalDate.of(2026, 3, 31), bd("100"),
                ),
            ),
            accountsById = accounts,
            instrumentNames = names,
            computedUnitsAt = { _, _, _ -> bd("100") },
        ).single()
        assertEquals(Reconcile.Status.MATCH, match.status)

        val mismatch = Reconcile.compute(
            balances = listOf(
                Reconcile.StatementBalance(
                    demat.id, instrumentId, LocalDate.of(2026, 3, 31), bd("200"),
                ),
            ),
            accountsById = accounts,
            instrumentNames = names,
            computedUnitsAt = { _, _, _ -> bd("100") },
        ).single()
        assertEquals(Reconcile.Status.MISMATCH, mismatch.status)
        assertTrue(mismatch.corporateActionHint!!.contains("1:1 bonus"))

        // Multi-date: one account, two statement dates — each date
        // is its own check against the ledger on that date; the
        // older date is not silently dropped for the latest.
        val multiDate = Reconcile.compute(
            balances = listOf(
                Reconcile.StatementBalance(
                    demat.id, instrumentId, LocalDate.of(2026, 3, 31), bd("100"),
                ),
                Reconcile.StatementBalance(
                    demat.id, instrumentId, LocalDate.of(2026, 2, 28), bd("90"),
                ),
            ),
            accountsById = accounts,
            instrumentNames = names,
            computedUnitsAt = { _, _, asOf ->
                if (asOf == LocalDate.of(2026, 2, 28)) bd("90") else bd("100")
            },
        )
        assertEquals(2, multiDate.size)
        assertTrue(multiDate.all { it.status == Reconcile.Status.MATCH })
        // Latest date first within the holding.
        assertEquals(LocalDate.of(2026, 3, 31), multiDate.first().asOf)
        assertEquals(LocalDate.of(2026, 2, 28), multiDate.last().asOf)

        // Exact repeat of account + instrument + date: last wins.
        val repeated = Reconcile.compute(
            balances = listOf(
                Reconcile.StatementBalance(
                    folio.id, instrumentId, LocalDate.of(2026, 3, 31), bd("50"),
                ),
                Reconcile.StatementBalance(
                    folio.id, instrumentId, LocalDate.of(2026, 3, 31), bd("100"),
                ),
            ),
            accountsById = accounts,
            instrumentNames = names,
            computedUnitsAt = { _, _, _ -> bd("100") },
        )
        assertEquals(Reconcile.Status.MATCH, repeated.single().status)

        // Two demat accounts of one person: a date both share is
        // summed; a date only one has cannot be totalled for the
        // person and stays can't-compare, never a partial total.
        val broker = Account(uuid(5), personId, AccountType.DEMAT, "Broker")
        val dematAccounts = accounts + (broker.id to broker)
        val grouped = Reconcile.compute(
            balances = listOf(
                Reconcile.StatementBalance(
                    demat.id, instrumentId, LocalDate.of(2026, 3, 31), bd("60"),
                ),
                Reconcile.StatementBalance(
                    broker.id, instrumentId, LocalDate.of(2026, 3, 31), bd("40"),
                ),
                Reconcile.StatementBalance(
                    demat.id, instrumentId, LocalDate.of(2026, 2, 28), bd("60"),
                ),
            ),
            accountsById = dematAccounts,
            instrumentNames = names,
            computedUnitsAt = { accountId, _, _ ->
                if (accountId == demat.id) bd("60") else bd("40")
            },
        )
        assertEquals(2, grouped.size)
        val summed = grouped.first { it.asOf == LocalDate.of(2026, 3, 31) }
        assertEquals(Reconcile.Status.MATCH, summed.status)
        assertEquals(2, summed.breakdown.size)
        val leftover = grouped.first { it.asOf == LocalDate.of(2026, 2, 28) }
        assertEquals(Reconcile.Status.CANT_COMPARE, leftover.status)

        // No shared date at all across demat accounts: one
        // can't-compare row, balances never added up.
        val noCommonDate = Reconcile.compute(
            balances = listOf(
                Reconcile.StatementBalance(
                    demat.id, instrumentId, LocalDate.of(2026, 3, 31), bd("60"),
                ),
                Reconcile.StatementBalance(
                    broker.id, instrumentId, LocalDate.of(2026, 2, 28), bd("40"),
                ),
            ),
            accountsById = dematAccounts,
            instrumentNames = names,
            computedUnitsAt = { _, _, _ -> bd("100") },
        )
        assertEquals(
            Reconcile.Status.CANT_COMPARE,
            noCommonDate.single().status,
        )
    }

    @Test
    fun `possible double count needs snapshot versus trades`() {
        val personId = uuid(1)
        val demat = Account(uuid(2), personId, AccountType.DEMAT, "Demat")
        val broker = Account(uuid(3), personId, AccountType.DEMAT, "Broker")
        val instrumentId = uuid(4)
        val events = listOf(
            OpeningLot(
                meta = EventMeta(
                    accountId = demat.id,
                    instrumentId = instrumentId,
                    personId = personId,
                    businessDate = LocalDate.of(2026, 3, 31),
                ),
                quantity = bd("100"),
            ),
            Buy(
                meta = EventMeta(
                    accountId = broker.id,
                    instrumentId = instrumentId,
                    personId = personId,
                    businessDate = LocalDate.of(2026, 1, 5),
                ),
                quantity = bd("100"),
                totalCost = Money(bd("10000")),
            ),
        )
        val found = Reconcile.possibleDoubleCounts(
            holdings = listOf(
                Triple(demat.id, instrumentId, bd("100")),
                Triple(broker.id, instrumentId, bd("100")),
            ),
            accountsById = mapOf(demat.id to demat, broker.id to broker),
            instrumentNames = mapOf(instrumentId to "Reliance"),
            events = events,
        )
        assertEquals(1, found.size)
    }

    // ------------------------------------------------------ instrument depth
    @Test
    fun `nps validation tier class pran and split`() {
        val (details, error) = InstrumentDepth.validateNps(
            "SM001", "HDFC Pension", "Scheme E", "Tier 1",
        )
        assertNull(error)
        assertEquals("I", details!!.tier)
        assertTrue(details.locked)
        assertEquals("HDFC Pension NPS Scheme E - Tier I", details.defaultName())
        assertNotNull(
            InstrumentDepth.validateNps("x", "HDFC", "E", "I").second,
        )
        assertEquals("••••••••9012", InstrumentDepth.maskPran("110123459012"))
        assertNull(InstrumentDepth.maskPran("ABCDEFGHIJKL"))
        assertNull(
            InstrumentDepth.contributionSplitError(
                bd("1000"), bd("600"), bd("400"), null,
            ),
        )
        assertNotNull(
            InstrumentDepth.contributionSplitError(
                bd("1000"), bd("600"), bd("300"), null,
            ),
        )
    }

    @Test
    fun `fd terms and stale reasons`() {
        val (terms, error) = InstrumentDepth.validateFdTerms(
            "FD/123456", "7.10", "2027-01-01", LocalDate.of(2026, 1, 1),
        )
        assertNull(error)
        assertEquals("••••3456", terms!!.referenceMasked)
        assertNotNull(
            InstrumentDepth.validateFdTerms(null, "101", null, null).second,
        )
        assertNotNull(
            InstrumentDepth.validateFdTerms(
                null, null, "2025-01-01", LocalDate.of(2026, 1, 1),
            ).second,
        )
        assertNotNull(
            InstrumentDepth.fdStaleReason(
                asOf = LocalDate.of(2026, 6, 1),
                maturityDate = LocalDate.of(2026, 1, 1),
                lastInterestOrSnapshot = LocalDate.of(2026, 5, 1),
                firstContribution = LocalDate.of(2025, 1, 1),
            ),
        )
        assertNull(
            InstrumentDepth.fdStaleReason(
                asOf = LocalDate.of(2026, 6, 1),
                maturityDate = LocalDate.of(2027, 1, 1),
                lastInterestOrSnapshot = LocalDate.of(2026, 5, 1),
                firstContribution = LocalDate.of(2025, 1, 1),
            ),
        )
    }

    @Test
    fun `sgb accrued and clean price`() {
        val issue = LocalDate.of(2020, 1, 1)
        // On a coupon date accrued is zero; mid-period it is positive.
        assertEquals(
            0,
            BigDecimal.ZERO.compareTo(
                InstrumentDepth.sgbAccruedInterest(
                    issue, bd("4000"), bd("2.5"), null, LocalDate.of(2020, 7, 1),
                )!!,
            ),
        )
        val accrued = InstrumentDepth.sgbAccruedInterest(
            issue, bd("4000"), bd("2.5"), null, LocalDate.of(2020, 4, 1),
        )!!
        assertTrue(accrued.signum() > 0)
        val (clean, known) = InstrumentDepth.sgbCleanPrice(
            bd("6000"), issue, bd("4000"), bd("2.5"), null,
            LocalDate.of(2020, 4, 1),
        )
        assertTrue(known)
        assertEquals(0, bd("6000").subtract(accrued).compareTo(clean))
        val (unchanged, basisKnown) = InstrumentDepth.sgbCleanPrice(
            bd("6000"), null, null, null, null, LocalDate.of(2020, 4, 1),
        )
        assertFalse(basisKnown)
        assertEquals(0, bd("6000").compareTo(unchanged))
    }

    @Test
    fun `provident summary and monthly repeat dates`() {
        val ok = InstrumentDepth.providentSummary(
            bd("100000"), bd("8000"), bd("0"), bd("108000"),
        )
        assertEquals(0, bd("108000").compareTo(ok.derivedBalance))
        assertNotNull(ok.invested)
        val unexplained = InstrumentDepth.providentSummary(
            bd("0"), bd("0"), bd("5000"), bd("108000"),
        )
        assertNull(unexplained.invested)
        val dates = InstrumentDepth.monthlyDates(
            LocalDate.of(2026, 1, 31), 3,
            existingDates = setOf(LocalDate.of(2026, 2, 28)),
        )
        assertEquals(
            listOf(LocalDate.of(2026, 1, 31), LocalDate.of(2026, 3, 31)),
            dates,
        )
        assertEquals(
            LocalDate.of(2026, 2, 28),
            InstrumentDepth.duplicateDate(LocalDate.of(2026, 1, 31)),
        )
    }

    // ---------------------------------------------------------------- people
    @Test
    fun `joint routing reassign plan and suggestions`() {
        val a = uuid(1)
        val b = uuid(2)
        val c = uuid(3)
        assertEquals(
            PeopleDepth.JointDecision.REFUSED,
            PeopleDepth.jointRouting(setOf(a, b), c, manual = true).first,
        )
        assertEquals(
            PeopleDepth.JointDecision.ALLOWED_WITH_WARNING,
            PeopleDepth.jointRouting(setOf(a, b), c, manual = false).first,
        )
        assertEquals(
            PeopleDepth.JointDecision.ALLOWED,
            PeopleDepth.jointRouting(setOf(a, b), a, manual = true).first,
        )
        val nps1 = Account(uuid(4), a, AccountType.NPS, "NPS I", identifierMasked = "••••9012")
        val nps2 = Account(uuid(5), a, AccountType.NPS, "NPS II", identifierMasked = "••••9012")
        val demat = Account(uuid(6), a, AccountType.DEMAT, "Demat")
        assertEquals(
            setOf(nps1.id, nps2.id),
            PeopleDepth.reassignAccountIds(nps1, listOf(nps1, nps2, demat)).toSet(),
        )
        val suggestions = PeopleDepth.suggestions(
            people = listOf(
                Person(a, "Keshav Kumar", panMasked = "ABC****F"),
                Person(b, "Keshav K", panMasked = "ABC****F"),
                Person(c, "Meera", panMasked = "XYZ****A"),
            ),
            accounts = listOf(
                Account(uuid(7), a, AccountType.MF_FOLIO, "Folio", identifierMasked = "••••4821"),
                Account(uuid(8), c, AccountType.MF_FOLIO, "Folio 2", identifierMasked = "••••4821"),
            ),
        )
        assertEquals(
            setOf("merge_person", "possible_joint"),
            suggestions.map { it.kind }.toSet(),
        )
        assertTrue(
            PeopleDepth.similarNames(
                "Parag Parikh Flexi Cap Fund",
                "Parag Parikh Flexi Cap",
            ),
        )
    }
}
