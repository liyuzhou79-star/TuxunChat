package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TcpayLogicTest {

    @Test
    fun `welcome amount is the tentative 200 default`() {
        // §85.0: tentative, never ratified — the server default and
        // this constant move together; the test pins the current
        // value so a silent drift is caught.
        assertEquals(200L, TcpayLogic.WELCOME_AMOUNT)
        assertEquals(1000L, TcpayLogic.MAX_TRANSFER)
        assertEquals(5000L, TcpayLogic.DAILY_SEND_MAX)
        assertEquals(24L, TcpayLogic.CLAIM_WINDOW_HOURS)
        assertEquals(40, TcpayLogic.NOTE_MAX)
    }

    @Test
    fun `amount parsing accepts digits only`() {
        assertEquals(7L, TcpayLogic.parseAmountInput("007"))
        assertEquals(1000L, TcpayLogic.parseAmountInput("1000"))
        assertNull(TcpayLogic.parseAmountInput(""))
        assertNull(TcpayLogic.parseAmountInput("   "))
        assertNull(TcpayLogic.parseAmountInput("12a"))
        assertNull(TcpayLogic.parseAmountInput("-5"))
        assertNull(TcpayLogic.parseAmountInput("1.5"))
        assertNull(TcpayLogic.parseAmountInput("99999999999999999999999999"))
    }

    @Test
    fun `amount check covers every client-side verdict`() {
        assertEquals(
            TcpayLogic.AmountCheck.EMPTY,
            TcpayLogic.checkAmount(null, 100L)
        )
        assertEquals(
            TcpayLogic.AmountCheck.NOT_POSITIVE,
            TcpayLogic.checkAmount(0L, 100L)
        )
        assertEquals(
            TcpayLogic.AmountCheck.OVER_SINGLE_MAX,
            TcpayLogic.checkAmount(1001L, 5000L)
        )
        assertEquals(
            TcpayLogic.AmountCheck.OVER_BALANCE,
            TcpayLogic.checkAmount(500L, 100L)
        )
        assertEquals(
            TcpayLogic.AmountCheck.OK,
            TcpayLogic.checkAmount(1000L, 1000L)
        )
        assertEquals(
            TcpayLogic.AmountCheck.OK,
            TcpayLogic.checkAmount(1L, 1L)
        )
        // Unknown balance never blocks the page — the server decides.
        assertEquals(
            TcpayLogic.AmountCheck.OK,
            TcpayLogic.checkAmount(500L, null)
        )
    }

    @Test
    fun `status parsing never lies about an unknown word`() {
        assertEquals(
            TcpayLogic.TransferStatus.PENDING,
            TcpayLogic.statusOf("pending")
        )
        assertEquals(
            TcpayLogic.TransferStatus.CLAIMED,
            TcpayLogic.statusOf("claimed")
        )
        assertEquals(
            TcpayLogic.TransferStatus.REFUNDED,
            TcpayLogic.statusOf("refunded")
        )
        // The server's lazy-settle may report an expired row this way.
        assertEquals(
            TcpayLogic.TransferStatus.REFUNDED,
            TcpayLogic.statusOf("expired")
        )
        assertEquals(
            TcpayLogic.TransferStatus.UNKNOWN,
            TcpayLogic.statusOf("banana")
        )
        assertEquals(
            TcpayLogic.TransferStatus.UNKNOWN,
            TcpayLogic.statusOf(null)
        )
    }

    @Test
    fun `display status flips pending to refunded past expiry`() {
        val now = 1_700_000_000_000L
        assertEquals(
            TcpayLogic.TransferStatus.REFUNDED,
            TcpayLogic.displayStatus(
                TcpayLogic.TransferStatus.PENDING,
                now - 1L, now
            )
        )
        assertEquals(
            TcpayLogic.TransferStatus.PENDING,
            TcpayLogic.displayStatus(
                TcpayLogic.TransferStatus.PENDING,
                now + 3_600_000L, now
            )
        )
        // Settled states never flip back.
        assertEquals(
            TcpayLogic.TransferStatus.CLAIMED,
            TcpayLogic.displayStatus(
                TcpayLogic.TransferStatus.CLAIMED,
                now - 1L, now
            )
        )
        assertEquals(
            TcpayLogic.TransferStatus.UNKNOWN,
            TcpayLogic.displayStatus(
                TcpayLogic.TransferStatus.UNKNOWN,
                0L, now
            )
        )
    }

    @Test
    fun `iso parsing handles postgrest instants and garbage`() {
        assertEquals(
            1_700_000_000_000L,
            TcpayLogic.parseIsoMs("2023-11-14T22:13:20Z")
        )
        assertEquals(0L, TcpayLogic.parseIsoMs("not-a-date"))
        assertEquals(0L, TcpayLogic.parseIsoMs(null))
        assertEquals(0L, TcpayLogic.parseIsoMs(""))
    }

    @Test
    fun `note sanitising trims and caps at 40 chars`() {
        assertEquals("谢谢", TcpayLogic.sanitizeNote("  谢谢  "))
        assertEquals(40, TcpayLogic.sanitizeNote("a".repeat(100)).length)
        assertEquals("", TcpayLogic.sanitizeNote("   "))
    }

    @Test
    fun `inbound kinds are the ones that put coins in`() {
        assertTrue(TcpayLogic.isInboundKind("welcome"))
        assertTrue(TcpayLogic.isInboundKind("transfer_in"))
        assertTrue(TcpayLogic.isInboundKind("transfer_refund"))
        assertTrue(TcpayLogic.isInboundKind("packet_refund"))
        assertFalse(TcpayLogic.isInboundKind("transfer_out"))
        assertFalse(TcpayLogic.isInboundKind("packet_out"))
        assertFalse(TcpayLogic.isInboundKind("mystery"))
    }

    @Test
    fun `month key groups ledger rows by local month`() {
        assertEquals("2023-11", TcpayLogic.monthKeyOf("2023-11-14T22:13:20Z"))
        assertEquals("", TcpayLogic.monthKeyOf("garbage"))
        assertEquals("", TcpayLogic.monthKeyOf(null))
    }

    @Test
    fun `missing schema signals are recognised by code and by text`() {
        // §88 F-T1: a missing tcpay table must read as "the server
        // still needs one step", never as a generic load failure.
        assertTrue(TcpayLogic.isSchemaMissing("PGRST205", null))
        assertTrue(TcpayLogic.isSchemaMissing("42P01", null))
        assertTrue(TcpayLogic.isSchemaMissing("pgrst205", null))
        assertTrue(TcpayLogic.isSchemaMissing("42P02", null))
        assertTrue(TcpayLogic.isSchemaMissing("42703", null))
        assertTrue(
            TcpayLogic.isSchemaMissing(
                null,
                "Could not find the table 'public.tcpay_wallets' in the schema cache"
            )
        )
        assertTrue(
            TcpayLogic.isSchemaMissing(
                null,
                "relation \"public.tcpay_ledger\" does not exist"
            )
        )
        // Anything else is not a missing schema: a refused call
        // (42501), a network blip and an unknown word stay unknown.
        assertFalse(TcpayLogic.isSchemaMissing("42501", "permission denied"))
        assertFalse(TcpayLogic.isSchemaMissing("PGRST202", "Could not find the function"))
        assertFalse(TcpayLogic.isSchemaMissing(null, "tcpay: insufficient balance"))
        assertFalse(TcpayLogic.isSchemaMissing(null, null))
        // §128.11: a missing function INSIDE a live RPC (42883)
        // is not a missing schema — pgcrypto's crypt() called
        // from tcpay_set_pay_password, while pgcrypto lives in
        // the extensions schema. The message names the missing
        // function while the request URL names the tcpay RPC;
        // neither half may read as "schema not run".
        assertFalse(
            TcpayLogic.isSchemaMissing(
                "42883",
                "function crypt(text, text) does not exist"
            )
        )
        assertFalse(
            TcpayLogic.isSchemaMissing(
                null,
                "function crypt(text, text) does not exist\n" +
                    "URL: https://example.invalid/rest/v1/rpc/tcpay_set_pay_password"
            )
        )
    }

    @Test
    fun `42883 crypt error inside a live PIN function is UNKNOWN, not RPC_MISSING`() {
        // §128.11: the 2026-12-04 02:25 report. The old
        // "(tcpay && does not exist)" branch read this as a
        // missing schema, so the PIN page showed "the server
        // still needs one step" while the real failure — a
        // missing crypt() — stayed hidden. The failure must
        // surface honestly (UNKNOWN), with the copyable detail
        // carrying the true cause.
        assertEquals(
            TcpayRepository.Failure.UNKNOWN,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(
                    typeName = "PostgrestRestException",
                    postgrestCode = "42883",
                    restError = "function crypt(text, text) does not exist",
                    restDescription = "Code: 42883\nHint: No function matches the given name and argument types.\nDetails: null",
                    message = "function crypt(text, text) does not exist\nCode: 42883\nHint: No function matches the given name and argument types.\nURL: https://example.invalid/rest/v1/rpc/tcpay_set_pay_password",
                )
            )
        )
    }

    @Test
    fun `a bare tcpay function name in an error URL is not RPC_MISSING`() {
        // §128.11: the old classifier matched bare tcpay_*
        // function-name substrings, but every error carries the
        // request URL — a plain failure mentioning tcpay_transfer
        // used to read as a missing schema too.
        assertEquals(
            TcpayRepository.Failure.UNKNOWN,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(
                    typeName = "PostgrestRestException",
                    postgrestCode = "500",
                    restError = "Internal Server Error",
                    restDescription = "Code: 500\nDetails: null",
                    message = "Internal Server Error\nURL: https://example.invalid/rest/v1/rpc/tcpay_transfer",
                )
            )
        )
    }

    @Test
    fun `genuine PGRST202 missing function is still RPC_MISSING`() {
        // §128.11: narrowing the classifier must not lose the
        // real case — a schema that never ran still reads as
        // "the server still needs one step".
        assertEquals(
            TcpayRepository.Failure.RPC_MISSING,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(
                    typeName = "PostgrestRestException",
                    postgrestCode = "PGRST202",
                    restError = "Could not find the function public.tcpay_set_pay_password in the schema cache",
                    restDescription = "Code: PGRST202\nHint: null\nDetails: null",
                    message = "Could not find the function public.tcpay_set_pay_password in the schema cache\nCode: PGRST202\nURL: https://example.invalid/rest/v1/rpc/tcpay_set_pay_password",
                )
            )
        )
    }

    @Test
    fun `check-in amount and grant cap are the tentative section-90 values`() {
        // §90.0: both tentative, never ratified — the server
        // check-in literal and this constant move together; the
        // test pins the current values so a silent drift is caught.
        assertEquals(10L, TcpayLogic.CHECKIN_AMOUNT)
        assertEquals(10000L, TcpayLogic.ADMIN_GRANT_MAX)
    }

    @Test
    fun `grant amount check rejects blank and non-positive amounts`() {
        assertEquals(
            TcpayLogic.GrantCheck.EMPTY,
            TcpayLogic.checkGrantAmount(null)
        )
        assertEquals(
            TcpayLogic.GrantCheck.NOT_POSITIVE,
            TcpayLogic.checkGrantAmount(0L)
        )
        assertEquals(
            TcpayLogic.GrantCheck.NOT_POSITIVE,
            TcpayLogic.checkGrantAmount(-5L)
        )
    }

    @Test
    fun `grant amount check caps at the single-grant maximum`() {
        assertEquals(
            TcpayLogic.GrantCheck.OK,
            TcpayLogic.checkGrantAmount(10000L)
        )
        assertEquals(
            TcpayLogic.GrantCheck.OVER_MAX,
            TcpayLogic.checkGrantAmount(10001L)
        )
    }

    @Test
    fun `grant amount check accepts one coin`() {
        assertEquals(
            TcpayLogic.GrantCheck.OK,
            TcpayLogic.checkGrantAmount(1L)
        )
    }

    @Test
    fun `check-in is an inbound ledger kind`() {
        assertTrue(TcpayLogic.isInboundKind("checkin"))
        assertTrue(TcpayLogic.isInboundKind("welcome"))
        assertFalse(TcpayLogic.isInboundKind("transfer_out"))
        assertFalse(TcpayLogic.isInboundKind("packet_out"))
    }

    // ---- Monthly statement (§95) ----

    private fun ledgerRow(
        id: String,
        delta: Long,
        createdAt: String?
    ) = TcpayLedgerRow(
        id = id,
        userId = "me",
        delta = delta,
        balanceAfter = 0L,
        kind = if (delta >= 0) "transfer_in" else "transfer_out",
        createdAt = createdAt
    )

    @Test
    fun `monthly summaries add income and expense per month, newest first`() {
        val rows = listOf(
            ledgerRow("a", 100, "2026-12-15T12:00:00Z"),
            ledgerRow("b", -30, "2026-12-15T12:00:00Z"),
            ledgerRow("c", 50, "2026-11-15T12:00:00Z"),
            ledgerRow("d", -20, "2026-11-15T12:00:00Z"),
            ledgerRow("e", 0, "2026-11-15T12:00:00Z")
        )
        val summaries = TcpayLogic.monthlySummaries(rows)
        assertEquals(listOf("2026-12", "2026-11"), summaries.map { it.monthKey })
        assertEquals(100L, summaries[0].income)
        assertEquals(30L, summaries[0].expense)
        assertEquals(70L, summaries[0].balance)
        // A zero-delta row changes nothing.
        assertEquals(50L, summaries[1].income)
        assertEquals(20L, summaries[1].expense)
        assertEquals(30L, summaries[1].balance)
    }

    @Test
    fun `monthly summaries are empty for an empty ledger and park unreadable dates last`() {
        assertTrue(TcpayLogic.monthlySummaries(emptyList()).isEmpty())
        val rows = listOf(
            ledgerRow("a", 10, "2026-12-15T12:00:00Z"),
            ledgerRow("b", 5, "garbage"),
            ledgerRow("c", -3, null)
        )
        val summaries = TcpayLogic.monthlySummaries(rows)
        assertEquals(listOf("2026-12", ""), summaries.map { it.monthKey })
        // Only row b (+5) lands in the "" group — row a's +10
        // belongs to 2026-12.
        assertEquals(5L, summaries[1].income)
        assertEquals(3L, summaries[1].expense)
    }

    @Test
    fun `month labels read in Chinese and in English, blank for a bad key`() {
        assertEquals(
            "2026年12月",
            TcpayLogic.monthLabel("2026-12", java.util.Locale.CHINESE)
        )
        assertEquals(
            "Dec 2026",
            TcpayLogic.monthLabel("2026-12", java.util.Locale.ENGLISH)
        )
        assertEquals("", TcpayLogic.monthLabel("garbage", java.util.Locale.ENGLISH))
        assertEquals("", TcpayLogic.monthLabel("", java.util.Locale.ENGLISH))
    }

    @Test
    fun `export dates format in the system zone and blank when unreadable`() {
        val expected = java.time.Instant.parse("2026-12-15T12:00:00Z")
            .atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
        val expectedText = "%04d-%02d-%02d %02d:%02d".format(
            expected.year, expected.monthValue, expected.dayOfMonth,
            expected.hour, expected.minute
        )
        assertEquals(expectedText, TcpayLogic.formatExportDate("2026-12-15T12:00:00Z"))
        assertEquals("", TcpayLogic.formatExportDate("garbage"))
        assertEquals("", TcpayLogic.formatExportDate(null))
    }

    @Test
    fun `export lines drop blank segments and always sign the amount`() {
        assertEquals(
            "2026-12-03 14:20 · 收到转账 · 张三 · +100金币 · 备注：生日快乐",
            TcpayLogic.exportLedgerLine(
                "2026-12-03 14:20", "收到转账", "张三", 100L,
                "生日快乐", "金币", "备注："
            )
        )
        // No counterparty, no note, negative amount.
        assertEquals(
            "2026-12-03 14:20 · 发出红包 · -50金币",
            TcpayLogic.exportLedgerLine(
                "2026-12-03 14:20", "发出红包", null, -50L,
                null, "金币", "备注："
            )
        )
        // A Latin unit takes a space; a blank date leaves no slot.
        assertEquals(
            "Received transfer · +100 coins",
            TcpayLogic.exportLedgerLine(
                "", "Received transfer", "", 100L,
                "", "coins", "Note: "
            )
        )
    }

    @Test
    fun `export text is the header, one blank line, then one line per row`() {
        assertEquals(
            "TuxunChat 账单 · 仅含已加载的 2 笔流水\n\n第一行\n第二行",
            TcpayLogic.buildLedgerExport(
                "TuxunChat 账单 · 仅含已加载的 2 笔流水",
                listOf("第一行", "第二行")
            )
        )
    }

    // ---- §117.7: wallet failure mapping + copyable detail ----
    //
    // A real RestException needs a live HttpResponse to construct,
    // so the PostgREST shapes below drive the pure core
    // (classifyTcpayFailureFacts / shortErrorDetailFacts) through
    // TcpayFailureFacts, built here the same way
    // extractTcpayFailureFacts builds them.

    private fun facts(
        typeName: String = "Exception",
        postgrestCode: String? = null,
        restError: String? = null,
        restDescription: String? = null,
        message: String? = null,
        isSerialization: Boolean = false,
        isNetwork: Boolean = false,
    ) = TcpayLogic.TcpayFailureFacts(
        typeName = typeName,
        postgrestCode = postgrestCode,
        restError = restError,
        restDescription = restDescription,
        messageFirstLine = message
            ?.lineSequence()?.firstOrNull()?.trim()
            ?.takeIf { it.isNotEmpty() },
        rawText = ((restDescription ?: "") + " " + (message ?: "")).lowercase(),
        isSerialization = isSerialization,
        isNetwork = isNetwork,
    )

    private fun postgrest205Facts() = facts(
        typeName = "PostgrestRestException",
        postgrestCode = "PGRST205",
        restError = "Could not find the table 'public.tcpay_wallets' in the schema cache",
        restDescription = "Code: PGRST205\nHint: null\nDetails: null",
        message = "Could not find the table 'public.tcpay_wallets' in the schema cache\n" +
            "Code: PGRST205\nHint: null\nDetails: null\n" +
            "URL: https://example.invalid/rest/v1/tcpay_wallets?select=*\n" +
            "Headers: {apikey=***}\nHttp Method: GET",
    )

    @Test
    fun `decode array mismatch maps to RPC_MISSING`() {
        assertEquals(
            TcpayRepository.Failure.RPC_MISSING,
            TcpayLogic.classifyTcpayFailure(
                kotlinx.serialization.SerializationException(
                    "Expected start of the array '[', but had '{' instead"
                )
            )
        )
    }

    @Test
    fun `decode object mismatch maps to RPC_MISSING`() {
        assertEquals(
            TcpayRepository.Failure.RPC_MISSING,
            TcpayLogic.classifyTcpayFailure(
                kotlinx.serialization.SerializationException(
                    "Expected start of the object '{', but had '[' instead"
                )
            )
        )
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @Test
    fun `missing field on a tcpay row maps to RPC_MISSING`() {
        assertEquals(
            TcpayRepository.Failure.RPC_MISSING,
            TcpayLogic.classifyTcpayFailure(
                kotlinx.serialization.MissingFieldException(
                    listOf("balance"),
                    "com.tuxunchat.android.data.TcpayWalletRow"
                )
            )
        )
    }

    @Test
    fun `postgrest PGRST205 facts map to RPC_MISSING`() {
        // §117.7 regression test for the 2026-12-03 18:20 wallet
        // screenshot: the code sits in PostgrestRestException.code
        // while RestException.error holds the human message. The
        // old code read the error as the code and matched the
        // description only, so a real PGRST205 fell to UNKNOWN.
        assertEquals(
            TcpayRepository.Failure.RPC_MISSING,
            TcpayLogic.classifyTcpayFailureFacts(postgrest205Facts())
        )
    }

    @Test
    fun `postgrest PGRST301 facts map to SESSION_EXPIRED`() {
        assertEquals(
            TcpayRepository.Failure.SESSION_EXPIRED,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(
                    typeName = "PostgrestRestException",
                    postgrestCode = "PGRST301",
                    restError = "JWT expired",
                    restDescription = "Code: PGRST301\nHint: null\nDetails: null",
                    message = "JWT expired\nCode: PGRST301\nHint: null\nDetails: null",
                )
            )
        )
    }

    @Test
    fun `jwt expired text maps to SESSION_EXPIRED`() {
        assertEquals(
            TcpayRepository.Failure.SESSION_EXPIRED,
            TcpayLogic.classifyTcpayFailure(Exception("JWT expired"))
        )
    }

    @Test
    fun `invalid jwt text maps to SESSION_EXPIRED`() {
        assertEquals(
            TcpayRepository.Failure.SESSION_EXPIRED,
            TcpayLogic.classifyTcpayFailure(Exception("Invalid JWT"))
        )
    }

    @Test
    fun `network error still maps to NETWORK`() {
        assertEquals(
            TcpayRepository.Failure.NETWORK,
            TcpayLogic.classifyTcpayFailure(
                Exception("Unable to resolve host \"wauzvnboblhmqgwudhiz.supabase.co\"")
            )
        )
    }

    @Test
    fun `insufficient balance still maps to INSUFFICIENT`() {
        assertEquals(
            TcpayRepository.Failure.INSUFFICIENT,
            TcpayLogic.classifyTcpayFailure(
                Exception("tcpay: insufficient balance")
            )
        )
    }

    @Test
    fun `detail for a postgrest error copies code and description never the URL`() {
        val detail = TcpayLogic.shortErrorDetailFacts(postgrest205Facts())
        assertEquals(
            "PostgrestRestException: Could not find the table 'public.tcpay_wallets' in the schema cache: Code: PGRST205",
            detail
        )
        assertFalse(detail.contains("http"))
        assertFalse(detail.contains("example.invalid"))
        assertFalse(detail.contains("user_id="))
        assertFalse(detail.contains("apikey"))
    }

    @Test
    fun `detail for a decode error copies only the first line`() {
        assertEquals(
            "SerializationException: Expected start of the array '[', but had '{' instead",
            TcpayLogic.shortErrorDetail(
                kotlinx.serialization.SerializationException(
                    "Expected start of the array '[', but had '{' instead\nsecond line"
                )
            )
        )
    }

    @Test
    fun `detail for a generic exception is the type name only`() {
        assertEquals(
            "Exception",
            TcpayLogic.shortErrorDetail(Exception("boom secret"))
        )
    }

    @Test
    fun `detail with an empty description has no empty fragment`() {
        assertEquals(
            "PostgrestRestException: Something broke",
            TcpayLogic.shortErrorDetailFacts(
                facts(
                    typeName = "PostgrestRestException",
                    restError = "Something broke",
                    restDescription = "",
                    message = "Something broke",
                )
            )
        )
    }

    @Test
    fun `no wallet row means no welcome open — that road stays NeedOpen`() {
        // §117.8: null is "never opened", not "welcome owed".
        assertFalse(TcpayLogic.needsWelcomeOpen(null))
    }

    @Test
    fun `a welcomed wallet never opens again`() {
        assertFalse(
            TcpayLogic.needsWelcomeOpen(
                TcpayRepository.WalletState(balance = 210L, welcomed = true)
            )
        )
    }

    @Test
    fun `a row that exists but never welcomed takes the open path`() {
        // §117.8 regression: a transfer claim creates the row
        // first (welcomed=false) — the plain read must not stop
        // there, or the 200 welcome coins are never granted.
        assertTrue(
            TcpayLogic.needsWelcomeOpen(
                TcpayRepository.WalletState(balance = 10L, welcomed = false)
            )
        )
    }

    // ---------- §121 钱包大版（v2.3.58） ----------

    @Test
    fun `pay pin is exactly six ascii digits`() {
        assertTrue(TcpayLogic.isValidPayPin("123456"))
        assertTrue(TcpayLogic.isValidPayPin("000000"))
        assertFalse(TcpayLogic.isValidPayPin(""))
        assertFalse(TcpayLogic.isValidPayPin("12345"))
        assertFalse(TcpayLogic.isValidPayPin("1234567"))
        assertFalse(TcpayLogic.isValidPayPin("12345a"))
        assertFalse(TcpayLogic.isValidPayPin("１２３４５６"))
    }

    @Test
    fun `streak bonus pays on multiples of 7 and 30, 30 takes only the big one`() {
        assertEquals(0L, TcpayLogic.streakBonusFor(0))
        assertEquals(0L, TcpayLogic.streakBonusFor(6))
        assertEquals(20L, TcpayLogic.streakBonusFor(7))
        assertEquals(20L, TcpayLogic.streakBonusFor(14))
        assertEquals(0L, TcpayLogic.streakBonusFor(29))
        assertEquals(100L, TcpayLogic.streakBonusFor(30))
        assertEquals(100L, TcpayLogic.streakBonusFor(60))
        assertEquals(0L, TcpayLogic.streakBonusFor(-3))
    }

    @Test
    fun `countdown text steps hours minutes seconds then expired`() {
        val expired = "已过期"
        assertEquals(
            expired,
            TcpayLogic.countdownText(1000L, 1000L, expired, "小时", "分钟", "秒")
        )
        assertEquals(
            expired,
            TcpayLogic.countdownText(999L, 1000L, expired, "小时", "分钟", "秒")
        )
        assertEquals(
            "2小时",
            TcpayLogic.countdownText(
                1000L + 2 * 3600_000L, 1000L, expired, "小时", "分钟", "秒"
            )
        )
        assertEquals(
            "1小时",
            TcpayLogic.countdownText(
                1000L + 3600_000L, 1000L, expired, "小时", "分钟", "秒"
            )
        )
        assertEquals(
            "59分钟",
            TcpayLogic.countdownText(
                1000L + 3599_000L, 1000L, expired, "小时", "分钟", "秒"
            )
        )
        assertEquals(
            "45秒",
            TcpayLogic.countdownText(
                1000L + 45_000L, 1000L, expired, "小时", "分钟", "秒"
            )
        )
    }

    @Test
    fun `pendingPeerId resolves the jump target from the server fields`() {
        // §151 F1: the server never returns peer_id — incoming rows
        // carry sender_id, outgoing transfers carry other_id, and an
        // outgoing packet's other_id is coalesce(peer_id, group_id),
        // so it stays untappable rather than risking a wrong jump.
        assertEquals(
            "sender-1",
            TcpayLogic.pendingPeerId(true, "transfer", null, "sender-1", null)
        )
        assertEquals(
            "sender-1",
            TcpayLogic.pendingPeerId(true, "packet", null, "sender-1", null)
        )
        assertEquals(
            "receiver-1",
            TcpayLogic.pendingPeerId(false, "transfer", null, null, "receiver-1")
        )
        assertNull(
            TcpayLogic.pendingPeerId(false, "packet", null, null, "someone-or-group")
        )
        assertNull(
            TcpayLogic.pendingPeerId(false, "gift", null, null, "someone-or-group")
        )
        // A peer_id in the payload, if the server ever adds one,
        // still wins on both legs.
        assertEquals(
            "peer-1",
            TcpayLogic.pendingPeerId(true, "transfer", "peer-1", "sender-1", null)
        )
        assertEquals(
            "peer-1",
            TcpayLogic.pendingPeerId(false, "transfer", "peer-1", null, "receiver-1")
        )
        // Nothing to resolve from at all.
        assertNull(
            TcpayLogic.pendingPeerId(true, "transfer", null, null, null)
        )
    }

    @Test
    fun `expiring soon is strictly under two hours and still alive`() {
        val now = 1_000_000L
        assertFalse(TcpayLogic.isExpiringSoon(now, now))
        assertTrue(TcpayLogic.isExpiringSoon(now + 1L, now))
        assertTrue(TcpayLogic.isExpiringSoon(now + 2 * 3600_000L, now))
        assertFalse(TcpayLogic.isExpiringSoon(now + 2 * 3600_000L + 1L, now))
        assertFalse(TcpayLogic.isExpiringSoon(now - 1L, now))
    }

    private fun ledgerRowByKind(
        kind: String,
        delta: Long = 0L,
        createdAt: String? = null
    ) = TcpayLedgerRow(
        id = "row-$kind",
        userId = "me",
        delta = delta,
        kind = kind,
        createdAt = createdAt
    )

    private val filterRows = listOf(
        "transfer_in", "transfer_out", "packet_in", "packet_out",
        "gift_in", "gift_out", "checkin", "checkin_bonus",
        "appreciation_in", "appreciation_out", "collect_in", "collect_out",
        "transfer_refund", "packet_refund", "welcome", "admin_grant",
        "cosmetic_out"
    ).map { ledgerRowByKind(it) }

    private fun filteredKinds(filter: TcpayLogic.LedgerFilter): Set<String> =
        TcpayLogic.filterLedgerRows(filterRows, filter).map { it.kind }.toSet()

    @Test
    fun `ledger filter keeps each family apart and refunds separate`() {
        assertEquals(filterRows.map { it.kind }.toSet(), filteredKinds(TcpayLogic.LedgerFilter.ALL))
        assertEquals(
            setOf(
                "transfer_in", "packet_in", "gift_in", "checkin",
                "checkin_bonus", "appreciation_in", "collect_in",
                "welcome", "admin_grant"
            ),
            filteredKinds(TcpayLogic.LedgerFilter.INCOME)
        )
        assertEquals(
            setOf(
                "transfer_out", "packet_out", "gift_out",
                "appreciation_out", "collect_out", "cosmetic_out"
            ),
            filteredKinds(TcpayLogic.LedgerFilter.OUTCOME)
        )
        assertEquals(
            setOf("transfer_in", "transfer_out"),
            filteredKinds(TcpayLogic.LedgerFilter.TRANSFER)
        )
        assertEquals(
            setOf("packet_in", "packet_out"),
            filteredKinds(TcpayLogic.LedgerFilter.PACKET)
        )
        assertEquals(
            setOf("gift_in", "gift_out"),
            filteredKinds(TcpayLogic.LedgerFilter.GIFT)
        )
        assertEquals(
            setOf("checkin", "checkin_bonus"),
            filteredKinds(TcpayLogic.LedgerFilter.CHECKIN)
        )
        assertEquals(
            setOf("appreciation_in", "appreciation_out"),
            filteredKinds(TcpayLogic.LedgerFilter.APPRECIATION)
        )
        assertEquals(
            setOf("transfer_refund", "packet_refund"),
            filteredKinds(TcpayLogic.LedgerFilter.REFUND)
        )
    }

    @Test
    fun `month chart bars cover six months oldest first and ignore old rows`() {
        val zone = java.time.ZoneId.systemDefault()
        val nowMs = System.currentTimeMillis()
        val thisMonth = java.time.Instant.ofEpochMilli(nowMs).toString()
        val prevMonth = java.time.YearMonth.now().minusMonths(1)
            .atDay(15).atStartOfDay(zone).toInstant().toString()
        val oldMonth = java.time.YearMonth.now().minusMonths(8)
            .atDay(15).atStartOfDay(zone).toInstant().toString()
        val rows = listOf(
            ledgerRowByKind("transfer_in", delta = 100L, createdAt = thisMonth),
            ledgerRowByKind("transfer_out", delta = -50L, createdAt = thisMonth),
            ledgerRowByKind("checkin", delta = 10L, createdAt = prevMonth),
            ledgerRowByKind("gift_out", delta = -20L, createdAt = prevMonth),
            ledgerRowByKind("transfer_in", delta = 1000L, createdAt = oldMonth)
        )
        val (bars, maxValue) = TcpayLogic.monthChartBars(rows, nowMs = nowMs)
        assertEquals(6, bars.size)
        assertEquals(100L, bars[5].income)
        assertEquals(50L, bars[5].expense)
        assertEquals(10L, bars[4].income)
        assertEquals(20L, bars[4].expense)
        assertEquals(0L, bars[0].income)
        assertEquals(0L, bars[0].expense)
        assertEquals(100L, maxValue)
    }

    @Test
    fun `month chart with no rows has max value zero`() {
        val (bars, maxValue) = TcpayLogic.monthChartBars(emptyList())
        assertEquals(6, bars.size)
        assertEquals(0L, maxValue)
    }

    @Test
    fun `collection title and amount rules`() {
        assertTrue(TcpayLogic.isValidCollectionTitle("周末聚餐 AA"))
        assertTrue(TcpayLogic.isValidCollectionTitle("x".repeat(40)))
        assertFalse(TcpayLogic.isValidCollectionTitle(""))
        assertFalse(TcpayLogic.isValidCollectionTitle("   "))
        assertFalse(TcpayLogic.isValidCollectionTitle("x".repeat(41)))
        assertTrue(TcpayLogic.isValidCollectionAmount(1L))
        assertTrue(TcpayLogic.isValidCollectionAmount(1000L))
        assertFalse(TcpayLogic.isValidCollectionAmount(0L))
        assertFalse(TcpayLogic.isValidCollectionAmount(1001L))
    }

    @Test
    fun `appreciation settings need six tiers in range and a short copy`() {
        val tiers = listOf(1L, 2L, 5L, 8L, 10L, 20L)
        assertTrue(TcpayLogic.isValidAppreciationSettings("", emptyList()))
        assertTrue(TcpayLogic.isValidAppreciationSettings("谢谢支持", tiers))
        assertFalse(TcpayLogic.isValidAppreciationSettings("x".repeat(61), tiers))
        assertFalse(TcpayLogic.isValidAppreciationSettings("", tiers.take(5)))
        assertFalse(TcpayLogic.isValidAppreciationSettings("", tiers + 30L))
        assertFalse(TcpayLogic.isValidAppreciationSettings("", listOf(0L, 2L, 5L, 8L, 10L, 20L)))
        assertFalse(
            TcpayLogic.isValidAppreciationSettings(
                "", listOf(1L, 2L, 5L, 8L, 10L, 10001L)
            )
        )
    }

    @Test
    fun `appreciation over the single cap is only past 1000`() {
        // The settings page allows tiers up to 10000, but the
        // server refuses a single appreciation over 1000 — the
        // pay page shows the limit line exactly in that gap.
        assertFalse(TcpayLogic.appreciationExceedsSingleCap(null))
        assertFalse(TcpayLogic.appreciationExceedsSingleCap(0L))
        assertFalse(TcpayLogic.appreciationExceedsSingleCap(1L))
        assertFalse(TcpayLogic.appreciationExceedsSingleCap(1000L))
        assertTrue(TcpayLogic.appreciationExceedsSingleCap(1001L))
        assertTrue(TcpayLogic.appreciationExceedsSingleCap(5000L))
        assertTrue(TcpayLogic.appreciationExceedsSingleCap(10000L))
    }

    @Test
    fun `cosmetic prices and keys`() {
        assertEquals(50L, TcpayLogic.cosmeticPrice("gold"))
        assertEquals(100L, TcpayLogic.cosmeticPrice("purple"))
        assertEquals(200L, TcpayLogic.cosmeticPrice("rainbow"))
        assertEquals(500L, TcpayLogic.cosmeticPrice("star"))
        assertEquals(null, TcpayLogic.cosmeticPrice("nope"))
        assertEquals(
            listOf("gold", "purple", "rainbow", "star"),
            TcpayLogic.cosmeticKeys
        )
    }

    @Test
    fun `v27-v29 verdicts map to their failures`() {
        assertEquals(
            TcpayRepository.Failure.WRONG_PIN,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(message = "tcpay: wrong pin")
            )
        )
        assertEquals(
            TcpayRepository.Failure.PIN_LOCKED,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(message = "tcpay: pin locked")
            )
        )
        assertEquals(
            TcpayRepository.Failure.WRONG_PACKET_PASSWORD,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(message = "tcpay: wrong packet password")
            )
        )
        assertEquals(
            TcpayRepository.Failure.FRESH_LOGIN,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(message = "tcpay: fresh login required")
            )
        )
        assertEquals(
            TcpayRepository.Failure.ALREADY_DONE,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(message = "tcpay: already owned")
            )
        )
        assertEquals(
            TcpayRepository.Failure.ALREADY_DONE,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(message = "tcpay: already paid")
            )
        )
    }

    @Test
    fun `v30 order verdicts map to their failures`() {
        assertEquals(
            TcpayRepository.Failure.ORDER_NOT_FOUND,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(message = "tcpay: order not found")
            )
        )
        assertEquals(
            TcpayRepository.Failure.ORDER_EXPIRED,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(message = "tcpay: order expired")
            )
        )
        assertEquals(
            TcpayRepository.Failure.ORDER_PAID,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(message = "tcpay: order paid")
            )
        )
        // §167.1: "tcpay: order paid" does NOT collide with
        // "tcpay: already paid" — the order functions never emit
        // "already", and this assert pins the other direction.
        assertEquals(
            TcpayRepository.Failure.ALREADY_DONE,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(message = "tcpay: already paid")
            )
        )
    }

    @Test
    fun `a missing v27-v29 function maps to RPC_MISSING`() {
        assertEquals(
            TcpayRepository.Failure.RPC_MISSING,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(
                    message = "Could not find the function " +
                        "public.tcpay_appreciate in the schema"
                )
            )
        )
        // §128.11: a bare "<fn> does not exist" is the 42883
        // shape — Postgres's own wording for a function missing
        // INSIDE a live RPC body (pgcrypto's crypt() called
        // from tcpay_set_pay_password) — and must NOT read as a
        // missing RPC. A genuinely missing RPC speaks PGRST202
        // ("could not find the function ... in the schema
        // cache"), which is the assert above. This assert used
        // to expect RPC_MISSING here; the v2.3.65 second-push CI
        // (run 47177127404) caught it, and the expectation was
        // corrected — the classifier was right.
        assertEquals(
            TcpayRepository.Failure.UNKNOWN,
            TcpayLogic.classifyTcpayFailureFacts(
                facts(message = "tcpay_pay_password_status does not exist")
            )
        )
    }

    // ---- §123.1: legacy-send fallback decision ----
    //
    // The repository falls back to the v19 send RPC only when the
    // `_pin` / `_pw` wrapper is missing AND no PIN or packet
    // password was in play. A PIN cannot exist on a server that
    // never ran schema-v27, so the fallback cannot bypass one;
    // a set packet password must never silently degrade to a
    // plain packet; any other failure stays put.

    @Test
    fun `fallback when wrapper missing and no pin or packet password`() {
        assertTrue(
            TcpayLogic.fallbackToLegacySend(
                TcpayRepository.Failure.RPC_MISSING, "", null
            )
        )
    }

    @Test
    fun `no fallback when a pin was entered`() {
        assertFalse(
            TcpayLogic.fallbackToLegacySend(
                TcpayRepository.Failure.RPC_MISSING, "123456", null
            )
        )
    }

    @Test
    fun `no fallback when a packet password was set`() {
        assertFalse(
            TcpayLogic.fallbackToLegacySend(
                TcpayRepository.Failure.RPC_MISSING, "", "hello"
            )
        )
    }

    @Test
    fun `no fallback on wrong pin`() {
        assertFalse(
            TcpayLogic.fallbackToLegacySend(
                TcpayRepository.Failure.WRONG_PIN, "", null
            )
        )
    }

    @Test
    fun `no fallback on network failure`() {
        assertFalse(
            TcpayLogic.fallbackToLegacySend(
                TcpayRepository.Failure.NETWORK, "", null
            )
        )
    }

    @Test
    fun `uncertain pay failures poll order status, verdicts do not`() {
        // §169.4: timeout / lost reply polls; a server verdict
        // (wrong PIN, short balance, expired, paid) never does.
        assertTrue(TcpayLogic.shouldPollOrderStatus("NETWORK"))
        assertTrue(TcpayLogic.shouldPollOrderStatus("UNKNOWN"))
        assertFalse(TcpayLogic.shouldPollOrderStatus("WRONG_PIN"))
        assertFalse(TcpayLogic.shouldPollOrderStatus("INSUFFICIENT"))
        assertFalse(TcpayLogic.shouldPollOrderStatus("ORDER_EXPIRED"))
        assertFalse(TcpayLogic.shouldPollOrderStatus("ORDER_PAID"))
        assertFalse(TcpayLogic.shouldPollOrderStatus("RPC_MISSING"))
    }

    @Test
    fun `no fallback on unknown failure`() {
        assertFalse(
            TcpayLogic.fallbackToLegacySend(
                TcpayRepository.Failure.UNKNOWN, "", null
            )
        )
    }
}
