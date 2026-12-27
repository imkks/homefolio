package com.homefolio.app.data.importing

import com.homefolio.app.data.mapper.ImportIdentityResolver
import com.homefolio.app.data.mapper.MappingContext
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.ingest.CasTextParsers
import com.homefolio.ingest.ExistingTransaction
import com.homefolio.ingest.InstrumentRef
import com.homefolio.ingest.ParseResult
import com.homefolio.ingest.ParsedHolding
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.PdfTextExtractor
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.TabularParsers
import com.homefolio.ingest.TxType
import com.homefolio.ingest.XlsxImport
import com.homefolio.ingest.isPasswordProtectedPdf
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.Fee
import com.homefolio.model.Instrument
import com.homefolio.model.Interest
import com.homefolio.model.OpeningLot
import com.homefolio.model.Person
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.security.MessageDigest
import java.util.UUID

/**
 * Real statement import glue: format detection by content (never by
 * file name alone), dispatch to the core:ingest parsers, dedup input
 * derived from the live ledger, and identity resolution that matches
 * or creates people/accounts/instruments for a preview.
 *
 * Nothing here writes to the database. Planned reference data is
 * collected by [StatementIdentityResolver] and inserted by the import
 * repository inside the commit transaction, so abandoning a preview
 * leaves no trace.
 */

enum class StatementFormat { PDF, XLSX, CSV }

object StatementFormatDetector {
    /** Magic bytes win; extension/mime are only a tie-breaker for text. */
    fun detect(bytes: ByteArray, fileName: String?, mimeType: String?): StatementFormat {
        if (bytes.size >= 4 &&
            bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte()
        ) {
            return StatementFormat.PDF
        }
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            return StatementFormat.XLSX
        }
        val name = fileName?.lowercase().orEmpty()
        return when {
            name.endsWith(".pdf") || mimeType == "application/pdf" -> StatementFormat.PDF
            name.endsWith(".xlsx") ||
                mimeType == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" ->
                StatementFormat.XLSX
            else -> StatementFormat.CSV
        }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

class StatementParser(private val pdfExtractor: PdfTextExtractor) {

    fun isEncryptedPdf(bytes: ByteArray): Boolean = isPasswordProtectedPdf(bytes)

    /**
     * Parse picked bytes. For PDFs [password] may be null (unprotected)
     * or the user/saved password; a wrong one throws
     * [com.homefolio.ingest.WrongPdfPasswordException] and nothing is
     * written. CSV/XLSX auto-detect the broker format from headers.
     */
    fun parse(
        bytes: ByteArray,
        fileName: String?,
        mimeType: String?,
        password: CharArray? = null,
    ): ParseResult =
        when (StatementFormatDetector.detect(bytes, fileName, mimeType)) {
            StatementFormat.PDF -> {
                val extracted = pdfExtractor.extract(bytes, password)
                val result = CasTextParsers.parseText(extracted.fullText)
                result.copy(warnings = extracted.warnings + result.warnings)
            }
            StatementFormat.XLSX -> XlsxImport.parse(bytes)
            StatementFormat.CSV -> TabularParsers.parseCsv(bytes)
        }
}

/**
 * Ledger events as dedup input. The stored ingest fingerprint
 * (`ingest:<sha256>` dedup key) is passed through, so re-importing the
 * same statement classifies every row Duplicate exactly; material
 * fields are also filled for near-match conflict detection.
 */
fun existingTransactions(data: PortfolioData): List<ExistingTransaction> {
    val reversedIds = data.events.filterIsInstance<Reversal>()
        .map { it.reversesEventId }.toSet()
    return data.events
        .filter { it !is Reversal && it.id !in reversedIds }
        .map { event ->
            val instrument = data.instrumentsById[event.meta.instrumentId]
            val isMutualFund = instrument?.assetClass == AssetClass.MUTUAL_FUND
            val (type, quantity, price, amount) = when (event) {
                is Buy -> Quad(
                    if (isMutualFund) TxType.PURCHASE else TxType.BUY,
                    event.quantity, event.pricePerUnit,
                    event.resolvedTotalCost?.amount,
                )
                is Sell -> Quad(
                    if (isMutualFund) TxType.REDEMPTION else TxType.SELL,
                    event.quantity, event.pricePerUnit,
                    event.resolvedProceeds?.amount,
                )
                is Dividend -> Quad(TxType.DIVIDEND, event.quantityHeld, null, event.amount.amount)
                is Interest -> Quad(TxType.INTEREST, null, null, event.amount.amount)
                is Fee -> Quad(TxType.CHARGE, null, null, event.amount.amount)
                is TransferIn -> Quad(
                    TxType.TRANSFER_IN, event.quantity, event.costPerUnit,
                    event.resolvedTotalCost?.amount,
                )
                is TransferOut -> Quad(TxType.TRANSFER_OUT, event.quantity, null, null)
                is OpeningLot -> Quad(
                    if (isMutualFund) TxType.PURCHASE else TxType.BUY,
                    event.quantity, event.costPerUnit,
                    event.resolvedTotalCost?.amount,
                )
                else -> Quad(null, null, null, null)
            }
            val account = data.accountsById[event.meta.accountId]
            val person = data.peopleById[event.meta.personId]
            ExistingTransaction(
                id = event.id.toString(),
                // Source is not recoverable from the dedup key; the
                // fingerprint match is what near-match rules rely on.
                source = SourceKind.UNKNOWN,
                instrument = InstrumentRef(
                    isin = instrument?.isin,
                    symbol = instrument?.symbol,
                    name = instrument?.name,
                    folioMasked = if (account?.type == AccountType.MF_FOLIO) {
                        account.identifierMasked
                    } else {
                        null
                    },
                ),
                accountMasked = account?.identifierMasked,
                panMasked = person?.panMasked,
                type = type,
                tradeDate = event.meta.businessDate,
                quantity = quantity,
                price = price,
                amount = amount,
                currency = "INR",
                fingerprint = event.meta.dedupKey
                    ?.removePrefix("ingest:")
                    ?.takeIf { it.length == 64 },
            )
        }
}

private data class Quad(
    val type: TxType?,
    val quantity: java.math.BigDecimal?,
    val price: java.math.BigDecimal?,
    val amount: java.math.BigDecimal?,
)

/** Last four PAN digits from any masked form (XXXXX1234F, ••••••4821). */
internal fun maskedPanSuffix(masked: String?): String? =
    masked?.filter { it.isDigit() }?.takeLast(4)?.takeIf { it.length == 4 }

/** Display/storage masked form used across the app: ••••••4821. */
internal fun displayMaskedPan(masked: String?): String? =
    maskedPanSuffix(masked)?.let { "••••••$it" }

/**
 * Matches parsed rows to stored people/accounts/instruments, creating
 * deterministic-id reference data for anything new. Deterministic ids
 * (name-based UUIDs) make re-imports resolve to the same rows even
 * before the first commit lands, and INSERT-IGNORE keeps it safe.
 */
class StatementIdentityResolver(
    private val data: PortfolioData,
    private val source: SourceKind,
) : ImportIdentityResolver {

    val plannedPeople = linkedMapOf<UUID, Person>()
    val plannedAccounts = linkedMapOf<UUID, Account>()
    val plannedInstruments = linkedMapOf<UUID, Instrument>()

    override fun resolve(transaction: ParsedTransaction): MappingContext? =
        resolve(transaction.panMasked, transaction.accountMasked, transaction.instrument)

    fun resolve(holding: ParsedHolding): MappingContext? =
        resolve(holding.panMasked, holding.accountMasked, holding.instrument)

    private fun resolve(
        panMasked: String?,
        accountMasked: String?,
        ref: InstrumentRef,
    ): MappingContext? {
        if (ref.identityKey() == null) return null
        val person = resolvePerson(panMasked)
        val instrument = resolveInstrument(ref)
        val account = resolveAccount(person, accountMasked ?: ref.folioMasked, instrument.assetClass)
        return MappingContext(
            accountId = account.id,
            instrumentId = instrument.id,
            personId = person.id,
        )
    }

    private fun resolvePerson(panMasked: String?): Person {
        val suffix = maskedPanSuffix(panMasked)
        val known = data.people + plannedPeople.values
        if (suffix != null) {
            known.firstOrNull { maskedPanSuffix(it.panMasked) == suffix }?.let { return it }
            // Sample/manual accounts carry the masked identifier.
            val accountPersonId = (data.accounts + plannedAccounts.values)
                .firstOrNull { maskedPanSuffix(it.identifierMasked) == suffix }
                ?.personId
            known.firstOrNull { it.id == accountPersonId }?.let { return it }
            val person = Person(
                id = deterministicId("person:pan:$suffix"),
                displayName = "Holder ••$suffix",
                panMasked = displayMaskedPan(panMasked),
                relationship = "Statement holder",
            )
            plannedPeople[person.id] = person
            return person
        }
        // No PAN on the statement: attribute to the only known person,
        // or a single default holder created for imports.
        known.singleOrNull()?.let { return it }
        known.firstOrNull { it.relationship == "Statement holder" }?.let { return it }
        val person = Person(
            id = deterministicId("person:import-default"),
            displayName = "You",
            relationship = "Statement holder",
        )
        plannedPeople[person.id] = person
        return person
    }

    private fun resolveAccount(
        person: Person,
        maskedRef: String?,
        assetClass: AssetClass,
    ): Account {
        val known = data.accounts + plannedAccounts.values
        if (maskedRef != null) {
            known.firstOrNull {
                it.personId == person.id && it.identifierMasked == maskedRef
            }?.let { return it }
        }
        val type = when (source) {
            SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS,
            SourceKind.MFCENTRAL_CAS, SourceKind.KUVERA -> AccountType.MF_FOLIO
            SourceKind.NSDL_CAS, SourceKind.CDSL_CAS,
            SourceKind.ZERODHA_TRADEBOOK, SourceKind.UPSTOX -> AccountType.DEMAT
            SourceKind.GROWW -> if (assetClass == AssetClass.MUTUAL_FUND) {
                AccountType.MF_FOLIO
            } else {
                AccountType.DEMAT
            }
            else -> AccountType.OTHER
        }
        val label = buildString {
            append(sourceLabel(source))
            if (maskedRef != null) append(" ").append(maskedRef)
        }
        known.firstOrNull { it.personId == person.id && it.label == label }?.let { return it }
        val account = Account(
            id = deterministicId("account:${person.id}:$type:${maskedRef ?: label}"),
            personId = person.id,
            type = type,
            label = label,
            institution = sourceLabel(source),
            identifierMasked = maskedRef,
        )
        plannedAccounts[account.id] = account
        return account
    }

    private fun resolveInstrument(ref: InstrumentRef): Instrument {
        val known = data.instruments + plannedInstruments.values
        ref.isin?.uppercase()?.let { isin ->
            known.firstOrNull { it.isin?.uppercase() == isin }?.let { return it }
        }
        // Symbol/name matching must never merge two different ISINs
        // (same ticker reused, same fund name in another plan): only
        // match a known instrument whose ISIN is absent or identical.
        val refIsin = ref.isin?.trim()?.uppercase()?.ifEmpty { null }
        fun isinCompatible(knownIsin: String?): Boolean =
            refIsin == null || knownIsin.isNullOrBlank() ||
                knownIsin.trim().uppercase() == refIsin
        ref.symbol?.trim()?.uppercase()?.let { symbol ->
            known.firstOrNull {
                it.symbol?.uppercase() == symbol && isinCompatible(it.isin)
            }?.let { return it }
        }
        val name = ref.name?.trim()?.takeIf { it.isNotEmpty() }
        if (name != null) {
            known.firstOrNull {
                it.name.equals(name, ignoreCase = true) && isinCompatible(it.isin)
            }?.let { return it }
        }
        val displayName = name ?: ref.symbol ?: ref.isin ?: "Unknown instrument"
        val isinUpper = ref.isin?.trim()?.uppercase()
        val isGrowwMf = source == SourceKind.GROWW && (
            ref.folioMasked != null ||
                (ref.symbol.isNullOrBlank() && isinUpper?.startsWith("INF") == true) ||
                (ref.symbol.isNullOrBlank() &&
                    displayName.contains("FUND", ignoreCase = true) &&
                    !displayName.contains("ETF", ignoreCase = true))
            )
        val isDematMf = source in setOf(SourceKind.NSDL_CAS, SourceKind.CDSL_CAS) &&
            isinUpper?.startsWith("INF") == true &&
            (ref.folioMasked != null ||
                (displayName.contains("FUND", ignoreCase = true) &&
                    !displayName.contains("ETF", ignoreCase = true)))
        val assetClass = when {
            com.homefolio.tax.SgbTranches.lookup(ref.isin, ref.symbol) != null ||
                displayName.contains("GOLDBOND", ignoreCase = true) ||
                displayName.contains("SGB", ignoreCase = true) -> AssetClass.SGB
            source in MF_SOURCES || isGrowwMf || isDematMf -> AssetClass.MUTUAL_FUND
            source in EQUITY_SOURCES -> AssetClass.EQUITY
            else -> AssetClass.OTHER
        }
        val instrument = Instrument(
            id = deterministicId("instrument:${ref.identityKey()}"),
            assetClass = assetClass,
            name = displayName,
            isin = isinUpper,
            symbol = ref.symbol?.trim()?.uppercase(),
        )
        plannedInstruments[instrument.id] = instrument
        return instrument
    }

    companion object {
        private val MF_SOURCES = setOf(
            SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS,
            SourceKind.MFCENTRAL_CAS, SourceKind.KUVERA,
        )
        private val EQUITY_SOURCES = setOf(
            SourceKind.NSDL_CAS, SourceKind.CDSL_CAS,
            SourceKind.ZERODHA_TRADEBOOK, SourceKind.UPSTOX, SourceKind.GROWW,
        )

        fun deterministicId(key: String): UUID =
            UUID.nameUUIDFromBytes("homefolio:$key".toByteArray(Charsets.UTF_8))

        fun sourceLabel(source: SourceKind): String = when (source) {
            SourceKind.CAMS_CAS -> "CAMS"
            SourceKind.KFINTECH_CAS -> "KFintech"
            SourceKind.MFCENTRAL_CAS -> "MFCentral"
            SourceKind.NSDL_CAS -> "NSDL"
            SourceKind.CDSL_CAS -> "CDSL"
            SourceKind.ZERODHA_TRADEBOOK -> "Zerodha"
            SourceKind.GROWW -> "Groww"
            SourceKind.KUVERA -> "Kuvera"
            SourceKind.UPSTOX -> "Upstox"
            SourceKind.GENERIC_CSV -> "Imported CSV"
            SourceKind.XLSX -> "Imported spreadsheet"
            SourceKind.UNKNOWN -> "Imported statement"
        }
    }
}
