package com.tuxunchat.android.ui

import com.tuxunchat.android.data.RedeemLogic
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Static structure guards for two real-device crash classes that unit
 * logic tests cannot see (both first-frame crashes, found on v2.0.1):
 *
 * 1. A vertically scrollable composable measured with an infinite max
 *    height throws IllegalStateException. That happens when a
 *    scrollable (the full-page EmptyState, a verticalScroll column, a
 *    nested lazy list) is placed inside a LazyColumn/LazyVerticalGrid
 *    item, because lazy items are measured with unbounded height.
 *    Guard: scan every lazy item/items/itemsIndexed block in the main
 *    sources and forbid scrollable or lazy children inside it.
 *
 * 2. "Can only use lower 16 bits for requestCode": the activity
 *    result registry generates request codes above 0xFFFF by design,
 *    and a FragmentActivity host rejects them in
 *    startActivityForResult. Guard: no direct startActivityForResult
 *    call sites anywhere (everything goes through launchers), and
 *    MainActivity must stay a plain ComponentActivity.
 */
class StructureGuardTest {

    private fun mainSourceRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        repeat(9) {
            val current = dir ?: return@repeat
            for (candidate in listOf(
                File(current, "app/src/main/java/com/tuxunchat/android"),
                File(current, "src/main/java/com/tuxunchat/android")
            )) {
                if (candidate.isDirectory) return candidate
            }
            dir = current.parentFile
        }
        fail("could not locate main source root from ${System.getProperty("user.dir")}")
        error("unreachable")
    }

    /** §110: lowercase hex MD5 of a file, for pinning shipped files by content. */
    private fun md5Hex(file: File): String {
        val digest = java.security.MessageDigest.getInstance("MD5")
        val bytes = digest.digest(file.readBytes())
        // Bytes are signed in Kotlin — mask before formatting, or
        // 0xFF would come out as "ffffffff".
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun mainKotlinFiles(): List<File> =
        mainSourceRoot().walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()

    /** Removes comments and string/char literal contents so brace matching and token search see code only. */
    private fun stripCommentsAndStrings(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        val n = src.length
        fun blank(c: Char) {
            out.append(if (c == '\n') '\n' else ' ')
        }
        while (i < n) {
            val c = src[i]
            when {
                c == '/' && i + 1 < n && src[i + 1] == '/' -> {
                    while (i < n && src[i] != '\n') {
                        blank(src[i])
                        i++
                    }
                }
                c == '/' && i + 1 < n && src[i + 1] == '*' -> {
                    blank(src[i]); blank(src[i + 1]); i += 2
                    var depth = 1
                    while (i < n && depth > 0) {
                        if (src[i] == '/' && i + 1 < n && src[i + 1] == '*') {
                            blank(src[i]); blank(src[i + 1]); i += 2; depth++
                        } else if (src[i] == '*' && i + 1 < n && src[i + 1] == '/') {
                            blank(src[i]); blank(src[i + 1]); i += 2; depth--
                        } else {
                            blank(src[i]); i++
                        }
                    }
                }
                c == '"' && i + 2 < n && src[i + 1] == '"' && src[i + 2] == '"' -> {
                    blank(src[i]); blank(src[i + 1]); blank(src[i + 2]); i += 3
                    while (i < n && !(src[i] == '"' && i + 2 < n && src[i + 1] == '"' && src[i + 2] == '"')) {
                        blank(src[i]); i++
                    }
                    if (i < n) {
                        blank(src[i]); blank(src[i + 1]); blank(src[i + 2]); i += 3
                    }
                }
                c == '"' -> {
                    blank(src[i]); i++
                    while (i < n && src[i] != '"') {
                        if (src[i] == '\\' && i + 1 < n) {
                            blank(src[i]); blank(src[i + 1]); i += 2
                        } else {
                            blank(src[i]); i++
                        }
                    }
                    if (i < n) {
                        blank(src[i]); i++
                    }
                }
                c == '\'' -> {
                    blank(src[i]); i++
                    while (i < n && src[i] != '\'') {
                        if (src[i] == '\\' && i + 1 < n) {
                            blank(src[i]); blank(src[i + 1]); i += 2
                        } else {
                            blank(src[i]); i++
                        }
                    }
                    if (i < n) {
                        blank(src[i]); i++
                    }
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    /** Index of the closing delimiter matching the opener at [openIndex], or -1. */
    private fun matchDelimiter(text: String, openIndex: Int, open: Char, close: Char): Int {
        var depth = 0
        var i = openIndex
        while (i < text.length) {
            when (text[i]) {
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    /** All brace blocks belonging to lazy item/items/itemsIndexed calls in [cleaned]. */
    private fun lazyItemBlocks(cleaned: String): List<IntRange> {
        val blocks = mutableListOf<IntRange>()
        val token = Regex("""\bitemsIndexed\b|\bitems\b|\bitem\b""")
        for (match in token.findAll(cleaned)) {
            var i = match.range.last + 1
            while (i < cleaned.length && cleaned[i].isWhitespace()) i++
            if (i < cleaned.length && cleaned[i] == '(') {
                val closeParen = matchDelimiter(cleaned, i, '(', ')')
                if (closeParen < 0) continue
                i = closeParen + 1
                while (i < cleaned.length && cleaned[i].isWhitespace()) i++
            }
            if (i < cleaned.length && cleaned[i] == '{') {
                val closeBrace = matchDelimiter(cleaned, i, '{', '}')
                if (closeBrace > 0) blocks.add(i..closeBrace)
            }
        }
        return blocks
    }

    @Test
    fun noScrollableOrLazyInsideLazyItems() {
        val forbidden = listOf(
            "EmptyState(", "verticalScroll", "horizontalScroll",
            "LazyColumn(", "LazyVerticalGrid(", "LazyRow(", "LazyHorizontalGrid(",
            "ScrollPage("
        )
        val violations = mutableListOf<String>()
        for (file in mainKotlinFiles()) {
            val cleaned = stripCommentsAndStrings(file.readText())
            for (block in lazyItemBlocks(cleaned)) {
                val body = cleaned.substring(block)
                for (token in forbidden) {
                    if (body.contains(token)) {
                        violations.add(
                            "${file.name}: lazy item block contains '$token' " +
                                "(scrollable inside a lazy item crashes with infinite-height constraints)"
                        )
                    }
                }
            }
        }
        assertTrue(violations.joinToString("\n"), violations.isEmpty())
    }

    @Test
    fun emptyStateContentStaysNonScrollable() {
        val common = mainKotlinFiles().firstOrNull { it.name == "Common.kt" }
            ?: fail("Common.kt not found").let { error("unreachable") }
        val cleaned = stripCommentsAndStrings(common.readText())
        val funStart = cleaned.indexOf("fun EmptyStateContent")
        assertTrue("EmptyStateContent must exist in Common.kt", funStart >= 0)
        val brace = cleaned.indexOf('{', funStart)
        val end = matchDelimiter(cleaned, brace, '{', '}')
        val body = cleaned.substring(brace, end + 1)
        assertTrue(
            "EmptyStateContent must not scroll or host a lazy list",
            !body.contains("verticalScroll") && !body.contains("LazyColumn")
        )
    }

    @Test
    fun noDirectStartActivityForResult() {
        val offenders = mainKotlinFiles()
            .filter { stripCommentsAndStrings(it.readText()).contains("startActivityForResult") }
            .map { it.name }
        assertTrue(
            "direct startActivityForResult call sites (use ActivityResultLauncher): $offenders",
            offenders.isEmpty()
        )
    }

    @Test
    fun mainActivityStaysComponentActivity() {
        val main = mainKotlinFiles().firstOrNull { it.name == "MainActivity.kt" }
            ?: fail("MainActivity.kt not found").let { error("unreachable") }
        val cleaned = stripCommentsAndStrings(main.readText())
        assertTrue(
            "MainActivity must extend ComponentActivity",
            cleaned.contains("class MainActivity : ComponentActivity()")
        )
        assertTrue(
            "MainActivity must not extend FragmentActivity/AppCompatActivity " +
                "(their startActivityForResult rejects registry request codes above 0xFFFF)",
            !cleaned.contains(": FragmentActivity()") && !cleaned.contains(": AppCompatActivity()")
        )
    }

    /**
     * §22: every exit out of the app (system camera, pickers,
     * permission dialogs, settings, browser, share sheet) must go
     * through util/SafeLaunch, which swallows the refusal
     * exceptions vendor ROMs throw (Meizu camera SecurityException,
     * v2.0.2 field crash). A raw `.launch(` or `startActivity(`
     * anywhere else is a crash waiting for the wrong ROM.
     * Coroutine `scope.launch(` is not an external launch.
     */
    @Test
    fun externalLaunchesGoThroughSafeLaunch() {
        val safeCall = Regex("""SafeLaunch\s*\.\s*(launch|startActivity)\s*\(""")
        // Any coroutine-scope receiver (scope, viewModelScope,
        // lifecycleScope, ...) is an in-process launch, not an exit.
        val scopeCall = Regex("""[A-Za-z_]*[Ss]cope\s*\.\s*launch\s*\(""")
        val rawLaunch = Regex("""\.\s*launch\s*\(""")
        val rawStart = Regex("""startActivity\s*\(""")
        val violations = mutableListOf<String>()
        for (file in mainKotlinFiles()) {
            if (file.name == "SafeLaunch.kt") continue
            var cleaned = stripCommentsAndStrings(file.readText())
            cleaned = safeCall.replace(cleaned, "SAFELAUNCH(")
            cleaned = scopeCall.replace(cleaned, "SCOPELAUNCH(")
            if (rawLaunch.containsMatchIn(cleaned)) {
                violations.add(
                    "${file.name}: raw .launch( outside SafeLaunch " +
                        "(external launches must not throw)"
                )
            }
            if (rawStart.containsMatchIn(cleaned)) {
                violations.add(
                    "${file.name}: raw startActivity( outside SafeLaunch " +
                        "(external launches must not throw)"
                )
            }
        }
        assertTrue(violations.joinToString("\n"), violations.isEmpty())
    }

    /**
     * §27.2: supabase-kt caches realtime channels by name, and
     * calling postgresChangeFlow on an already-joined channel
     * throws IllegalStateException — the v2.1.1 false "crash" that
     * popped up on every restart and re-login. Guards: flows are
     * created only inside the three repositories; the chat and
     * group repositories must subscribe through the idempotent
     * SubscriptionRegistry; and every repository scope must route
     * background failures to CrashGuard.backgroundHandler (a log
     * file), never to the crash-record path.
     */
    @Test
    fun realtimeFlowsStayBehindTheSubscriptionRegistry() {
        val flowHomes = setOf(
            "ChatRepository.kt", "GroupRepository.kt", "MomentsRepository.kt",
            // §59.5 (v2.3.0): the interaction watcher is the one
            // other flow home — a single dedicated class with the
            // same discipline (per-account idempotent start,
            // CrashGuard scope), not a scattered call site.
            "InteractionWatcher.kt"
        )
        val idempotentHomes = setOf("ChatRepository.kt", "GroupRepository.kt")
        for (file in mainKotlinFiles()) {
            val cleaned = stripCommentsAndStrings(file.readText())
            if (cleaned.contains("postgresChangeFlow")) {
                assertTrue(
                    "${file.name}: postgresChangeFlow outside the repositories",
                    file.name in flowHomes
                )
            }
            if (file.name in flowHomes) {
                assertTrue(
                    "${file.name}: repository scope must carry " +
                        "CrashGuard.backgroundHandler",
                    cleaned.contains("backgroundHandler")
                )
            }
            if (file.name in idempotentHomes) {
                assertTrue(
                    "${file.name}: subscribeRealtime must register with " +
                        "the SubscriptionRegistry before creating flows",
                    cleaned.contains("subscriptionRegistry.register")
                )
            }
        }
    }

    /**
     * U4 guard (§30.2): the admin menu content may only be composed
     * from the confirmed-Admin branch of the tri-state check, and
     * the settings entry must keep its failed-state retry row — a
     * failed check must never again silently read as "not admin".
     */
    @Test
    fun adminMenuStaysBehindTheTriStateCheck() {
        val root = mainSourceRoot()
        val adminScreens = stripCommentsAndStrings(
            File(root, "ui/me/AdminScreens.kt").readText()
        )
        assertTrue(
            "AdminScreens: AdminMenuContent must be composed from the " +
                "AdminCheck.Admin branch only",
            Regex("""AdminCheck\.Admin\s*->\s*AdminMenuContent\(""")
                .containsMatchIn(adminScreens)
        )
        assertTrue(
            "AdminScreens: AdminMenuContent should have exactly one " +
                "call site plus its declaration",
            Regex("""AdminMenuContent\(""").findAll(adminScreens).count() == 2
        )
        val meScreens = stripCommentsAndStrings(
            File(root, "ui/me/MeScreens.kt").readText()
        )
        assertTrue(
            "MeScreens: the settings entry must use the tri-state " +
                "adminCheck, not the Boolean shortcut",
            meScreens.contains("adminCheck()")
        )
        assertTrue(
            "MeScreens: a failed admin check must surface the retry " +
                "row instead of hiding the entry",
            meScreens.contains("admin_check_failed_row")
        )
    }

    /** String literal contents of [src], with comments skipped (for the W1 guard). */
    private fun stringLiterals(src: String): List<String> {
        val literals = mutableListOf<String>()
        var i = 0
        val n = src.length
        while (i < n) {
            val c = src[i]
            when {
                c == '/' && i + 1 < n && src[i + 1] == '/' -> {
                    while (i < n && src[i] != '\n') i++
                }
                c == '/' && i + 1 < n && src[i + 1] == '*' -> {
                    i += 2
                    var depth = 1
                    while (i < n && depth > 0) {
                        if (src[i] == '/' && i + 1 < n && src[i + 1] == '*') {
                            i += 2; depth++
                        } else if (src[i] == '*' && i + 1 < n && src[i + 1] == '/') {
                            i += 2; depth--
                        } else {
                            i++
                        }
                    }
                }
                c == '"' -> {
                    i++
                    val sb = StringBuilder()
                    while (i < n && src[i] != '"') {
                        if (src[i] == '\\' && i + 1 < n) {
                            sb.append(src[i]); sb.append(src[i + 1]); i += 2
                        } else {
                            sb.append(src[i]); i++
                        }
                    }
                    if (i < n) i++
                    literals.add(sb.toString())
                }
                c == '\'' -> {
                    i++
                    while (i < n && src[i] != '\'') {
                        if (src[i] == '\\' && i + 1 < n) i += 2 else i++
                    }
                    if (i < n) i++
                }
                else -> i++
            }
        }
        return literals
    }

    /** The brace-matched body of the function whose name starts at [funStart] in [cleaned]. */
    private fun functionBody(cleaned: String, funStart: Int): String {
        val parenOpen = cleaned.indexOf('(', funStart)
        val parenClose = matchDelimiter(cleaned, parenOpen, '(', ')')
        val braceOpen = cleaned.indexOf('{', parenClose)
        val braceClose = matchDelimiter(cleaned, braceOpen, '{', '}')
        return cleaned.substring(braceOpen, braceClose + 1)
    }

    /**
     * D2 guard (§32.2): group-management RPC parameter objects are
     * built ONLY in GroupRpcParams — a `put("p_…")` literal back in
     * GroupRepository is exactly how the parameter names drifted
     * from the schema for five releases.
     */
    @Test
    fun groupRpcParamsStayCentralized() {
        val root = mainSourceRoot()
        val repoRaw = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "GroupRepository: RPC params must come from GroupRpcParams, " +
                "never from inline put(\"p_…\") literals",
            !repoRaw.contains("put(\"p_")
        )
        assertTrue(
            "GroupRepository: the five admin RPCs must route through " +
                "GroupRpcParams",
            repoRaw.contains("GroupRpcParams.memberRole") &&
                repoRaw.contains("GroupRpcParams.memberMute") &&
                repoRaw.contains("GroupRpcParams.allMuted") &&
                repoRaw.contains("GroupRpcParams.transferOwnership") &&
                repoRaw.contains("GroupRpcParams.announcement")
        )
    }

    /**
     * D1/D19 guard (§32.4): bindAccount must drop the outgoing
     * account's in-memory repository state BEFORE the stores are
     * rebound to the incoming account, and the repositories must
     * keep their reset/stop entry points.
     */
    @Test
    fun accountSwitchResetsStateBeforeRebinding() {
        val root = mainSourceRoot()
        val app = stripCommentsAndStrings(
            File(root, "TuxunChatApp.kt").readText()
        )
        val funStart = app.indexOf("fun bindAccount(")
        assertTrue("TuxunChatApp: bindAccount must exist", funStart >= 0)
        val region = app.substring(funStart)
        val resetChat = region.indexOf("chat.resetSessionState()")
        val resetGroups = region.indexOf("groups.resetSessionState()")
        val stopMoments = region.indexOf("moments.stopWatching()")
        val voidPreviews = region.indexOf("previews.invalidateAll()")
        val scopeSet = region.indexOf("AccountScope.set(")
        val firstStoreBind = region.indexOf(".bindAccount(")
        assertTrue(
            "TuxunChatApp.bindAccount: all three state resets must run",
            resetChat >= 0 && resetGroups >= 0 && stopMoments >= 0
        )
        assertTrue(
            "TuxunChatApp.bindAccount: the preview assembler must be " +
                "voided too (§36.1) — its decryptions are the outgoing " +
                "account's plaintext",
            voidPreviews >= 0
        )
        assertTrue(
            "TuxunChatApp.bindAccount: resets must precede the scope " +
                "switch and every store rebind",
            scopeSet > resetChat && scopeSet > resetGroups &&
                scopeSet > stopMoments && scopeSet > voidPreviews &&
                firstStoreBind > resetChat &&
                firstStoreBind > resetGroups && firstStoreBind > stopMoments &&
                firstStoreBind > voidPreviews
        )
        val groupRepo = stripCommentsAndStrings(
            File(root, "data/GroupRepository.kt").readText()
        )
        assertTrue(
            "GroupRepository: stopSync/resetSessionState must exist",
            groupRepo.contains("fun stopSync(") &&
                groupRepo.contains("fun resetSessionState(")
        )
        val chatRepo = stripCommentsAndStrings(
            File(root, "data/ChatRepository.kt").readText()
        )
        assertTrue(
            "ChatRepository: stopSync/resetSessionState must exist",
            chatRepo.contains("fun stopSync(") &&
                chatRepo.contains("fun resetSessionState(")
        )
        val momentsRepo = stripCommentsAndStrings(
            File(root, "data/MomentsRepository.kt").readText()
        )
        assertTrue(
            "MomentsRepository: stopWatching must exist",
            momentsRepo.contains("fun stopWatching(")
        )
    }

    /**
     * U1/U5 guard (§32.5): the app-lock unlock screen and the
     * startup gate's error state must stay scrollable — on a small
     * screen or at large font sizes an unscrollable gate locks the
     * user out of their own app.
     */
    @Test
    fun gateScreensStayScrollable() {
        val root = mainSourceRoot()
        val lock = stripCommentsAndStrings(
            File(root, "ui/me/AppLockScreens.kt").readText()
        )
        val funStart = lock.indexOf("fun AppLockUnlockScreen")
        assertTrue("AppLockScreens: unlock screen must exist", funStart >= 0)
        assertTrue(
            "AppLockUnlockScreen: the root column must scroll",
            functionBody(lock, funStart).contains("verticalScroll")
        )
        val main = stripCommentsAndStrings(
            File(root, "MainActivity.kt").readText()
        )
        val gateStart = main.indexOf("if (gate == Gate.Loading)")
        assertTrue("MainActivity: the loading gate must exist", gateStart >= 0)
        assertTrue(
            "MainActivity: the gate error column must scroll",
            main.substring(gateStart, minOf(gateStart + 2500, main.length))
                .contains("verticalScroll")
        )
    }

    /**
     * W1 guard (§32.7): no hardcoded Chinese string literals in
     * the moments screens — every user-visible string goes through
     * resources (zh + en), or the English UI leaks Chinese again.
     */
    @Test
    fun momentsScreensHaveNoHardcodedChinese() {
        val root = mainSourceRoot()
        val cjk = Regex("[\\u4e00-\\u9fff]")
        for (rel in listOf(
            "ui/discover/MomentsScreen.kt",
            "ui/discover/MomentsComposeScreen.kt"
        )) {
            val literals = stringLiterals(File(root, rel).readText())
            val offenders = literals.filter { cjk.containsMatchIn(it) }
            assertTrue(
                "$rel: hardcoded Chinese literals must live in string " +
                    "resources instead: $offenders",
                offenders.isEmpty()
            )
        }
    }

    /**
     * U4 guard, data side (§30.2): amIAdmin is a thin shortcut over
     * the tri-state adminCheck; the old catch-all that returned
     * false on any error must not come back.
     */
    @Test
    fun amIAdminStaysAThinTriStateShortcut() {
        val root = mainSourceRoot()
        val repo = stripCommentsAndStrings(
            File(root, "data/AdminRepository.kt").readText()
        )
        assertTrue(
            "AdminRepository: the tri-state adminCheck must exist",
            repo.contains("suspend fun adminCheck(): AdminCheck")
        )
        assertTrue(
            "AdminRepository: amIAdmin must delegate to adminCheck",
            repo.contains("adminCheck() == AdminCheck.Admin")
        )
        assertTrue(
            "AdminRepository: no unnamed catch-all may swallow errors " +
                "back into a default value",
            !repo.contains("catch (_: Exception)")
        )
    }

    /**
     * §33.2 guard: the seven per-account JSON stores stay on the
     * atomic-write + generation-guard rails (D10/D11/D15) — a store
     * that goes back to a bare File.writeText can tear the file on a
     * crash mid-write, and one that drops the bind generation can
     * publish the previous account's rows after a switch.
     */
    @Test
    fun storesStayAtomicAndGenerationGuarded() {
        val root = mainSourceRoot()
        for (rel in listOf(
            "data/LocalChatStore.kt",
            "data/GroupStore.kt",
            "data/DraftsStore.kt",
            "data/RemarksStore.kt",
            "data/TagsStore.kt",
            "data/FavoritesStore.kt",
            "data/StickersStore.kt"
        )) {
            val src = File(root, rel).readText()
            assertTrue(
                "$rel: persists must go through AtomicFiles",
                src.contains("AtomicFiles.writeTextAtomic")
            )
            assertTrue(
                "$rel: a corrupt file must be preserved, not discarded",
                src.contains("AtomicFiles.preserveCorrupt")
            )
            assertTrue(
                "$rel: loads must be generation-guarded against account switches",
                src.contains("bindGeneration")
            )
        }
    }

    /**
     * W2/W5 guard (§33.5): the repositories and the group chat
     * screen that were swept in v2.2.2 must not grow hardcoded
     * Chinese string literals again — user-facing text lives in
     * string resources so the English UI stays English.
     */
    @Test
    fun sweptFilesHaveNoHardcodedChinese() {
        val root = mainSourceRoot()
        val cjk = Regex("[\\u4e00-\\u9fff]")
        for (rel in listOf(
            "data/AuthRepository.kt",
            "data/GroupRepository.kt",
            "data/MomentsRepository.kt",
            "crypto/KeyRecovery.kt",
            "ui/groups/GroupChatScreen.kt"
        )) {
            val literals = stringLiterals(File(root, rel).readText())
            val offenders = literals.filter { cjk.containsMatchIn(it) }
            assertTrue(
                "$rel: hardcoded Chinese literals must live in string " +
                    "resources instead: $offenders",
                offenders.isEmpty()
            )
        }
    }

    /**
     * §34 guards: schema-v14 (S15 attempts table + the moments RLS
     * sinking) must ship at the repo root with every piece in
     * place; the client-side moments filter (the second layer)
     * must stay — the server policy replaces nothing on the
     * client; and the activation page must know the rate-limit
     * wording so a lockout is never shown as a wrong code.
     */
    @Test
    fun schemaV14ShipsAndSecondLayerStays() {
        val root = mainSourceRoot()
        var dir: File? = root
        var schema: File? = null
        repeat(9) {
            val current = dir ?: return@repeat
            val candidate = File(current, "schema-v14.sql")
            if (schema == null && candidate.isFile) schema = candidate
            dir = current.parentFile
        }
        assertTrue("schema-v14.sql must exist at the repo root", schema != null)
        val sql = schema!!.readText()
        for (needle in listOf(
            "invite_redeem_attempts",
            "moments_pair_blocked",
            "\"moments_read\"",
            "\"moment_likes_read\"",
            "\"moment_comments_read\"",
            "\"moment_likes_insert\"",
            "\"moment_comments_insert\"",
            "\"moments_images_read\"",
            RedeemLogic.RATE_LIMITED_MARKER
        )) {
            assertTrue("schema-v14.sql must contain $needle", sql.contains(needle))
        }
        val momentsRepo = File(root, "data/MomentsRepository.kt").readText()
        assertTrue(
            "the client-side moments filter is the second layer and stays",
            momentsRepo.contains("canSeeMoment")
        )
        val activation = File(root, "ui/auth/ActivationScreen.kt").readText()
        assertTrue(
            "the activation page must surface the rate-limit wording",
            activation.contains("auth_activation_limited")
        )
    }

    /**
     * §34.3 F1–F3 guard: the group invite picker, the shared
     * detail scaffold and the QR card renderer were swept free of
     * hardcoded Chinese in v2.2.3 — they must not grow it back.
     */
    @Test
    fun patrolFixesHaveNoHardcodedChinese() {
        val root = mainSourceRoot()
        val cjk = Regex("[\\u4e00-\\u9fff]")
        for (rel in listOf(
            "ui/groups/GroupManageScreens.kt",
            "ui/common/Common.kt",
            "util/QrBitmap.kt"
        )) {
            val literals = stringLiterals(File(root, rel).readText())
            val offenders = literals.filter { cjk.containsMatchIn(it) }
            assertTrue(
                "$rel: hardcoded Chinese literals must live in string " +
                    "resources instead: $offenders",
                offenders.isEmpty()
            )
        }
    }

    /**
     * D11 guard (§33.2): KeyVault.hasIdentity must require an actual
     * key pair on disk, not just a non-null uid — the uid-only check
     * is what made key generation silently skip after a restore.
     */
    @Test
    fun keyVaultHasIdentityRequiresTheKeyPair() {
        val root = mainSourceRoot()
        val vault = stripCommentsAndStrings(
            File(root, "crypto/KeyVault.kt").readText()
        )
        val funStart = vault.indexOf("fun hasIdentity()")
        assertTrue("KeyVault: hasIdentity must exist", funStart >= 0)
        // hasIdentity is an expression-bodied one-liner; check the
        // declaration window instead of a brace-matched body.
        val declaration = vault.substring(
            funStart, minOf(funStart + 160, vault.length)
        )
        assertTrue(
            "KeyVault: hasIdentity must check the key pair itself",
            declaration.contains("loadKeyPair() != null")
        )
    }

    /**
     * §35 guards (v2.2.4 polish sweep): quote summaries resolve
     * through the shared main_summary_* resources with the legacy
     * constants as fallback — and the zh resource values must stay
     * byte-identical to those constants, or old snapshots and the
     * Chinese UI drift apart. The group-row decode default stays
     * blank with the display fallback in GroupLogic. The three
     * label colons stay on the shared label_separator resource —
     * the full-width colon U+FF1A sits outside the CJK range the
     * older guards scan, which is exactly how it slipped through.
     * The unknown-name floor resolves through resources, and the
     * empty group-avatar tile takes its glyph from resources.
     */
    @Test
    fun polishSweepStaysLocalized() {
        val root = mainSourceRoot()
        // 1) TextEnvelope routes the kind summaries through resources.
        val envelope = File(root, "data/TextEnvelope.kt").readText()
        for (key in listOf(
            "main_summary_image", "main_summary_voice",
            "main_summary_video", "main_summary_undecryptable"
        )) {
            assertTrue(
                "TextEnvelope: summarize must resolve R.string.$key",
                envelope.contains("R.string.$key")
            )
        }
        // The zh values of the shared summary resources must equal
        // the legacy constants byte for byte.
        val coreFile = File(root, "../../../../res/values/strings_core.xml")
            .canonicalFile
        assertTrue(
            "strings_core.xml must be locatable from the source root",
            coreFile.isFile
        )
        val core = coreFile.readText()
        for ((key, value) in listOf(
            "main_summary_image" to "[图片]",
            "main_summary_voice" to "[语音]",
            "main_summary_video" to "[视频]",
            "main_summary_loc" to "[位置]",
            "main_summary_call" to "[通话]",
            "main_summary_undecryptable" to "这条消息解不开",
            "label_separator" to "："
        )) {
            assertTrue(
                "strings_core zh: $key must stay \"$value\"",
                core.contains("<string name=\"$key\">$value</string>")
            )
        }
        // ChatHistoryScreen must not render the location constant
        // directly — it resolves through the resource like the rest.
        val history = File(root, "ui/chats/ChatHistoryScreen.kt").readText()
        assertTrue(
            "ChatHistoryScreen: the location summary must resolve " +
                "through R.string.main_summary_loc",
            history.contains("R.string.main_summary_loc")
        )
        // 2) GroupRow decode default stays blank; displayName falls
        // back through the notification label resource.
        val models = File(root, "data/Models.kt").readText()
        val groupRowStart = models.indexOf("data class GroupRow")
        assertTrue("Models: GroupRow must exist", groupRowStart >= 0)
        val groupRowHead = models.substring(
            groupRowStart, minOf(groupRowStart + 700, models.length)
        )
        assertTrue(
            "Models: GroupRow.name decode default must stay blank (§35.1)",
            groupRowHead.contains("val name: String = \"\"")
        )
        val groupLogic = File(root, "data/GroupLogic.kt").readText()
        assertTrue(
            "GroupLogic: displayName must fall back to notif_group_fallback",
            groupLogic.contains("val GroupRow.displayName") &&
                groupLogic.contains("R.string.notif_group_fallback")
        )
        // 3) No full-width colon literals in the three swept files.
        for (rel in listOf(
            "ui/main/MainScreen.kt",
            "ui/chats/ChatBubbles.kt",
            "ui/groups/GroupChatScreen.kt"
        )) {
            val literals = stringLiterals(File(root, rel).readText())
            val offenders = literals.filter { it.contains('：') }
            assertTrue(
                "$rel: label colons must come from " +
                    "R.string.label_separator: $offenders",
                offenders.isEmpty()
            )
        }
        // 4) The unknown-name floor resolves through resources.
        val displayNames = File(root, "data/DisplayNames.kt").readText()
        assertTrue(
            "DisplayNames: the unknown label must resolve through " +
                "chat_peer_fallback",
            displayNames.contains("R.string.chat_peer_fallback")
        )
        // 5) The empty group-avatar tile takes its glyph from resources.
        val groupAvatarLiterals = stringLiterals(
            File(root, "ui/common/GroupAvatar.kt").readText()
        )
        assertTrue(
            "GroupAvatar: no hardcoded group glyph",
            groupAvatarLiterals.none { it.contains("群") }
        )
    }

    /**
     * §36.1 guard: conversation-row previews are decrypted by the
     * preview assembler on a background dispatcher. A
     * `remember(last…)` block in MainScreen is the synchronous
     * shape coming back — box opens on the main thread during
     * composition, exactly what v2.2.5 removed. Each of the three
     * row kinds must hold exactly one assembler request site, and
     * the ledger's generation guard must stay in the data layer.
     */
    @Test
    fun conversationPreviewsStayAsync() {
        val root = mainSourceRoot()
        val main = stripCommentsAndStrings(
            File(root, "ui/main/MainScreen.kt").readText()
        )
        assertTrue(
            "MainScreen: no synchronous remember(last…) decryption " +
                "may come back — previews go through the assembler",
            !main.contains("remember(last")
        )
        assertTrue(
            "MainScreen: the three conversation rows must each " +
                "request their preview from the assembler",
            Regex("""previews\.request\(""").findAll(main).count() == 3
        )
        assertTrue(
            "MainScreen: rows must read the assembler's state flow",
            main.contains("app.previews.states")
        )
        val assembler = File(root, "data/PreviewAssembler.kt").readText()
        assertTrue(
            "PreviewAssembler: the ledger and its generation guard " +
                "must stay (account-switch voiding lives there)",
            assembler.contains("class PreviewLedger") &&
                assembler.contains("fun invalidateAll()") &&
                assembler.contains("generation != this.generation")
        )
    }

    /**
     * §36.2 guard: the friend profile's WeChat-parity additions —
     * the call row must stay behind the site-wide calls flag
     * (hiding the entry is the flag's whole point) and reuse the
     * chat screen's call labels, and the friend-since row must
     * resolve its label through resources.
     */
    @Test
    fun friendProfileParityAdditionsStayWired() {
        val root = mainSourceRoot()
        val profile = File(root, "ui/contacts/FriendProfileScreen.kt").readText()
        assertTrue(
            "FriendProfileScreen: the call entry must exist and be " +
                "gated by the site calls flag",
            profile.contains("onStartCall") &&
                profile.contains("callsEnabled")
        )
        assertTrue(
            "FriendProfileScreen: call buttons reuse the chat " +
                "screen's bilingual call labels",
            profile.contains("R.string.chat_call_voice") &&
                profile.contains("R.string.chat_call_video")
        )
        assertTrue(
            "FriendProfileScreen: the friend-since row resolves " +
                "through R.string.profile_friend_since",
            profile.contains("R.string.profile_friend_since")
        )
        // §36.3 patrol: the tag list's full-width comma is the
        // same defect class as the §35 full-width colon — it must
        // resolve through the bilingual separator resource.
        assertTrue(
            "FriendProfileScreen: the tag separator resolves " +
                "through R.string.list_comma_separator",
            profile.contains("R.string.list_comma_separator")
        )
        val literals = stringLiterals(
            File(root, "ui/contacts/FriendProfileScreen.kt").readText()
        )
        assertTrue(
            "FriendProfileScreen: no full-width comma literals",
            literals.none { it.contains('，') }
        )
    }

    /**
     * §37 guards: the friend-moments gate must run before any
     * moments query (a blocked page must not even fetch), the
     * common-groups assembly must never fan out per group, the new
     * screens must not grow hardcoded Chinese, and the profile page
     * must keep both new entries wired.
     */
    @Test
    fun friendMomentsGateRunsBeforeAnyMomentsQuery() {
        val root = mainSourceRoot()
        val repo = stripCommentsAndStrings(
            File(root, "data/MomentsRepository.kt").readText()
        )
        val loadStart = repo.indexOf("fun loadAuthorMoments")
        val thumbsStart = repo.indexOf("fun authorThumbPaths")
        val inboxStart = repo.indexOf("fun loadInteractions")
        assertTrue(
            "MomentsRepository: loadAuthorMoments/authorThumbPaths must exist",
            loadStart >= 0 && thumbsStart > loadStart && inboxStart > thumbsStart
        )
        val loadRegion = repo.substring(loadStart, thumbsStart)
        val gateAt = loadRegion.indexOf("canSeeMoment")
        val queryAt = loadRegion.indexOf(".from(")
        assertTrue(
            "loadAuthorMoments: the canSeeMoment gate must run before " +
                "the first moments query (blocked means never fetched)",
            gateAt >= 0 && queryAt > gateAt
        )
        val thumbsRegion = repo.substring(thumbsStart, inboxStart)
        val thumbsGateAt = thumbsRegion.indexOf("canSeeMoment")
        val thumbsQueryAt = thumbsRegion.indexOf(".from(")
        assertTrue(
            "authorThumbPaths: thumbnails pass the same gate first — " +
                "no side door around the permission check",
            thumbsGateAt >= 0 && thumbsQueryAt > thumbsGateAt
        )
    }

    @Test
    fun commonGroupsAssemblyNeverFansOut() {
        val root = mainSourceRoot()
        val repo = stripCommentsAndStrings(
            File(root, "data/GroupRepository.kt").readText()
        )
        val start = repo.indexOf("fun commonGroupsWith")
        assertTrue("GroupRepository: commonGroupsWith must exist", start >= 0)
        val sectionEnd = repo.indexOf("fun loadKeyRows", start)
        val region = repo.substring(start, if (sectionEnd > start) sectionEnd else repo.length)
        assertTrue(
            "commonGroupsWith: assembly is batched (peer ids + one " +
                "member query); a per-group loadMembers loop is the " +
                "fan-out this page was designed against",
            !region.contains("loadMembers(")
        )
        assertTrue(
            "commonGroupsWith: must assemble through GroupLogic.commonGroups",
            region.contains("GroupLogic.commonGroups(")
        )
    }

    @Test
    fun friendProfileExtrasHaveNoHardcodedChinese() {
        val root = mainSourceRoot()
        val cjk = Regex("[\\u4e00-\\u9fff]")
        val literals = stringLiterals(
            File(root, "ui/contacts/FriendProfileExtras.kt").readText()
        )
        val offenders = literals.filter { cjk.containsMatchIn(it) }
        assertTrue(
            "FriendProfileExtras.kt: hardcoded Chinese literals must " +
                "live in string resources instead: $offenders",
            offenders.isEmpty()
        )
    }

    @Test
    fun friendProfileKeepsBothNewEntriesWired() {
        val root = mainSourceRoot()
        val screen = File(root, "ui/contacts/FriendProfileScreen.kt").readText()
        assertTrue(
            "FriendProfileScreen: the mutual-groups entry must stay wired",
            screen.contains("onOpenCommonGroups") && screen.contains("commonGroupsWith")
        )
        assertTrue(
            "FriendProfileScreen: the moments entry must stay wired",
            screen.contains("onOpenFriendMoments") && screen.contains("authorThumbPaths")
        )
    }

    /**
     * §38 guard: the incoming-call ringtone choice stays wired end
     * to end — the per-account store key, the settings picker
     * (through SafeLaunch, never a raw launch), and the incoming
     * page resolving through the fallback logic instead of ringing
     * the raw stored value or only the default.
     */
    @Test
    fun callRingtoneStaysWiredWithFallback() {
        val root = mainSourceRoot()
        val store = File(root, "settings/SettingsStore.kt").readText()
        assertTrue(
            "SettingsStore: the ringtone must live under a per-account key",
            store.contains("call_ringtone_uri_") &&
                store.contains("KEY_CALL_RINGTONE")
        )
        assertTrue(
            "SettingsStore: the legacy global ringtone key must be adopted on bind",
            store.contains("adopt(prefs, KEY_CALL_RINGTONE")
        )
        val meScreens = File(root, "ui/me/MeScreens.kt").readText()
        assertTrue(
            "MeScreens: the ringtone picker intent must exist",
            meScreens.contains("ACTION_RINGTONE_PICKER")
        )
        val squashed = meScreens.replace(Regex("\\s+"), " ")
        assertTrue(
            "MeScreens: the ringtone picker must go through SafeLaunch",
            squashed.contains("SafeLaunch.launch( ringtonePicker, pickerIntent")
        )
        assertTrue(
            "MeScreens: picking must persist through the settings store",
            meScreens.contains("setCallRingtoneUri")
        )
        val callScreens = File(root, "ui/call/CallScreens.kt").readText()
        assertTrue(
            "CallScreens: the incoming page must read the stored ringtone choice",
            callScreens.contains("callRingtoneUri")
        )
        assertTrue(
            "CallScreens: ringing must resolve through the §38.4 fallback logic",
            callScreens.contains("resolveCallRingtoneUri")
        )
        val logic = File(root, "util/RingtoneLogic.kt").readText()
        assertTrue(
            "RingtoneLogic: the fallback decision must stay in the pure logic",
            logic.contains("effectiveCustomUri") && logic.contains("storedResolvable")
        )
    }

    /**
     * §39 guards (large-font / small-screen patrol): the auth
     * flow's primary buttons size with heightIn — a fixed height
     * can clip the label at fontScale 1.3; the tallest dialogs
     * keep a scrollable text area so their confirm buttons stay
     * reachable on short screens (M3 AlertDialog never scrolls
     * its text slot by itself); the member-picker dialogs cap
     * their lists with heightIn instead of forcing 400dp; the
     * attach panel is tall enough for both rows at fontScale 1.3.
     */
    @Test
    fun largeFontPatrolFixesStay() {
        val root = mainSourceRoot()
        for (rel in listOf(
            "ui/auth/AuthScreen.kt",
            "ui/auth/ActivationScreen.kt",
            "ui/auth/KeyRecoveryScreen.kt"
        )) {
            val src = File(root, rel).readText()
            assertTrue(
                "$rel: primary buttons must not go back to a fixed 56.dp height",
                !src.contains(".height(56.dp)")
            )
            assertTrue(
                "$rel: primary buttons must keep heightIn(min = 56.dp)",
                src.contains("heightIn(min = 56.dp)")
            )
        }
        for (rel in listOf(
            "ui/discover/MomentsComposeScreen.kt",
            "ui/groups/GroupChatScreen.kt"
        )) {
            val src = File(root, rel).readText()
            assertTrue(
                "$rel: picker dialogs must cap lists with heightIn, " +
                    "not a fixed 400.dp",
                !src.contains(".height(400.dp)")
            )
        }
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        val attachAt = bubbles.indexOf("visible = attachOpen")
        assertTrue("ChatBubbles: the attach panel must exist", attachAt >= 0)
        assertTrue(
            "ChatBubbles: every attach page keeps the §39.3 height " +
                "so the second row's labels are not clipped at fontScale 1.3 " +
                "(§81.2 supersedes the §76.3 third row: the panel is " +
                "paged, two rows per page at 202.dp, pages of eight)",
            bubbles.contains(".height(202.dp)") &&
                bubbles.contains("attachItems.chunked(8)") &&
                !bubbles.contains("296.dp")
        )
        val destroy = stripCommentsAndStrings(
            File(root, "ui/me/DataExportDestroyScreen.kt").readText()
        )
        for (funName in listOf("fun WipePasswordDialog", "fun WipeReceiptDialog")) {
            val start = destroy.indexOf(funName)
            assertTrue(
                "DataExportDestroyScreen: $funName must exist", start >= 0
            )
            assertTrue(
                "DataExportDestroyScreen: $funName text area must scroll",
                functionBody(destroy, start).contains("verticalScroll")
            )
        }
        val transfer = stripCommentsAndStrings(
            File(root, "ui/me/DataTransfer.kt").readText()
        )
        for (funName in listOf("fun ExportPasswordDialog", "fun ImportPasswordDialog")) {
            val start = transfer.indexOf(funName)
            assertTrue("DataTransfer: $funName must exist", start >= 0)
            assertTrue(
                "DataTransfer: $funName text area must scroll",
                functionBody(transfer, start).contains("verticalScroll")
            )
        }
        val me = stripCommentsAndStrings(
            File(root, "ui/me/MeScreens.kt").readText()
        )
        val choiceStart = me.indexOf("fun ChoiceDialog")
        assertTrue("MeScreens: ChoiceDialog must exist", choiceStart >= 0)
        assertTrue(
            "MeScreens: ChoiceDialog options must scroll",
            functionBody(me, choiceStart).contains("verticalScroll")
        )
        // The rule string is referenced twice; the dialog's own
        // reference is the last one (the first is a form hint).
        val tchatAt = me.lastIndexOf("me_tchatid_rule")
        assertTrue("MeScreens: the TChatID dialog must exist", tchatAt >= 0)
        assertTrue(
            "MeScreens: the TChatID dialog text area must scroll",
            me.substring(maxOf(0, tchatAt - 700), tchatAt)
                .contains("verticalScroll")
        )
        val lock = stripCommentsAndStrings(
            File(root, "ui/me/AppLockScreens.kt").readText()
        )
        val settingsStart = lock.indexOf("fun AppLockSettingsScreen")
        assertTrue(
            "AppLockScreens: AppLockSettingsScreen must exist", settingsStart >= 0
        )
        val settingsBody = functionBody(lock, settingsStart)
        assertTrue(
            "AppLockScreens: all three PIN dialogs keep scrollable text",
            Regex("verticalScroll").findAll(settingsBody).count() >= 3
        )
    }

    /**
     * §40 guard: the in-call button row must size itself through
     * CallButtonLayout — at the old fixed sizes the video row
     * needed 344dp and clipped its end buttons on ≤320dp windows.
     * All three call pages must take their vertical metrics from
     * CallPageMetrics inside a BoxWithConstraints — the old fixed
     * spacers pushed the answer row off short landscape /
     * split-screen heights, where the flexible spacer can only
     * shrink to zero.
     */
    @Test
    fun callPagesStayAdaptive() {
        val root = mainSourceRoot()
        val calls = stripCommentsAndStrings(
            File(root, "ui/call/CallScreens.kt").readText()
        )
        assertTrue(
            "CallScreens: the in-call row must size through CallButtonLayout",
            calls.contains("CallButtonLayout.forWidth(")
        )
        assertTrue(
            "CallScreens: all three pages must use CallPageMetrics",
            Regex("""CallPageMetrics\.forHeight\(""").findAll(calls).count() == 3
        )
        assertTrue(
            "CallScreens: all three pages plus the §76.2 mini " +
                "window must measure themselves with BoxWithConstraints",
            Regex("""BoxWithConstraints\(""").findAll(calls).count() == 4
        )
        // Inside InCallPage no button may go back to a hardcoded
        // size; every size comes from the chosen tier. (The
        // incoming/outgoing CallActionButton keeps its own 72.dp —
        // it lives outside InCallPage.)
        val inCallStart = calls.indexOf("fun InCallPage")
        assertTrue("CallScreens: InCallPage must exist", inCallStart >= 0)
        val inCallBody = functionBody(calls, inCallStart)
        assertTrue(
            "CallScreens: InCallPage buttons must not hardcode sizes",
            !inCallBody.contains(".size(56.dp)") &&
                !inCallBody.contains(".size(72.dp)") &&
                !inCallBody.contains(".size(26.dp)") &&
                !inCallBody.contains(".size(32.dp)")
        )
        assertTrue(
            "CallScreens: InCallPage must consume the tier sizes",
            inCallBody.contains("buttonSizes.smallButtonDp") &&
                inCallBody.contains("buttonSizes.hangupButtonDp") &&
                inCallBody.contains("buttonSizes.rowPaddingDp")
        )
    }

    /**
     * §41 guard: the two dialog text areas the full-patrol round
     * found unscrolled — the group announcement editor (a
     * multi-line field plus a hint, §39 F4's class) and the
     * full-text site announcement (up to 500 chars, far taller
     * than the screen at fontScale 1.3) — must keep their text
     * areas scrollable so the buttons stay reachable.
     */
    @Test
    fun patrolDialogTextsStayScrollable() {
        val root = mainSourceRoot()
        val manage = stripCommentsAndStrings(
            File(root, "ui/groups/GroupManageScreens.kt").readText()
        )
        val annAt = manage.indexOf("gmanage_announcement_title")
        assertTrue(
            "GroupManageScreens: the announcement dialog must exist",
            annAt >= 0
        )
        assertTrue(
            "GroupManageScreens: the announcement dialog text area " +
                "must scroll (§41 F1)",
            manage.substring(annAt, minOf(annAt + 700, manage.length))
                .contains("verticalScroll")
        )
        val main = stripCommentsAndStrings(
            File(root, "ui/main/MainScreen.kt").readText()
        )
        val siteAt = main.lastIndexOf("site_announcement_title")
        assertTrue(
            "MainScreen: the full announcement dialog must exist",
            siteAt >= 0
        )
        assertTrue(
            "MainScreen: the full announcement dialog text must " +
                "scroll (§41 F2)",
            main.substring(siteAt, minOf(siteAt + 700, main.length))
                .contains("verticalScroll")
        )
    }

    /**
     * §42 guard: the manual server-file cleanup page stays wired
     * end to end — route, data-page entry, the password gate in
     * front of deletion, and the own-folder-only listing/deletion
     * boundary in the repository.
     */
    @Test
    fun serverCleanupStaysWiredAndGated() {
        val root = mainSourceRoot()
        val activity = File(root, "MainActivity.kt").readText()
        assertTrue(
            "MainActivity: the server_cleanup route must exist",
            activity.contains("composable(\"server_cleanup\")")
        )
        assertTrue(
            "MainActivity: the data page must navigate to server_cleanup",
            activity.contains("navigate(\"server_cleanup\")")
        )
        val meScreens = File(root, "ui/me/MeScreens.kt").readText()
        assertTrue(
            "MeScreens: the data page must carry the cleanup entry",
            meScreens.contains("cleanup_title") &&
                meScreens.contains("onOpenServerCleanup")
        )
        val screen = File(root, "ui/me/ServerCleanupScreen.kt").readText()
        assertTrue(
            "ServerCleanupScreen: deletion must pass the password gate",
            screen.contains("verifyLoginPassword")
        )
        assertTrue(
            "ServerCleanupScreen: deletion must only be reachable " +
                "from the password dialog's verified callback",
            screen.contains("CleanupPasswordDialog(") &&
                screen.indexOf("onVerified = {") >= 0 &&
                screen.indexOf("onVerified = {") <
                screen.indexOf("repository.deleteFiles")
        )
        assertTrue(
            "ServerCleanupScreen: the consequences copy must be in " +
                "the confirmation dialog",
            screen.contains("cleanup_confirm_body")
        )
        val repo = File(root, "data/ServerFiles.kt").readText()
        assertTrue(
            "ServerFiles: listing must start at my own folder only",
            repo.contains("list(me)") && repo.contains("list(\"\$me/\$folder\")")
        )
        assertTrue(
            "ServerFiles: deletion must re-check the own-folder boundary",
            repo.contains("ownPathsOnly")
        )
    }

    /**
     * §43 guard: the main shell counts the status-bar inset once.
     * The shell Scaffold has no topBar, so by default it hands the
     * content a status-bar-high top padding, while every tab's own
     * TopAppBar pads for the status bar again — the double count
     * that left a blank band above the "TuxunChat" title on the
     * owner's device. The fix lives in the shell (its
     * contentWindowInsets excludes the status bars); it must not
     * be reverted or moved into per-tab patches.
     */
    @Test
    fun mainShellCountsStatusBarInsetOnce() {
        val root = mainSourceRoot()
        val main = stripCommentsAndStrings(
            File(root, "ui/main/MainScreen.kt").readText()
        )
        val shellStart = main.indexOf("fun MainScreen(")
        assertTrue("MainScreen: the shell composable must exist", shellStart >= 0)
        val shellEnd = main.indexOf("private fun ChatsTab", shellStart)
        assertTrue("MainScreen: ChatsTab must follow the shell", shellEnd > shellStart)
        val shell = main.substring(shellStart, shellEnd)
        assertTrue(
            "MainScreen: the shell Scaffold must narrow its " +
                "contentWindowInsets (§43)",
            shell.contains("contentWindowInsets")
        )
        assertTrue(
            "MainScreen: the shell must exclude the status bars from " +
                "the insets it hands down, so each tab's TopAppBar " +
                "pads for the status bar exactly once (§43)",
            shell.contains("exclude(WindowInsets.statusBars)")
        )
    }

    /**
     * §44 spacing ruler: the minority values the v2.2.13 audit
     * converged must not creep back — the group-manage list scrolls
     * via contentPadding (never a modifier padding that clips the
     * scroll window), the auth forms use the app-wide 12.dp form
     * rhythm (not the old 14.dp outlier), and the encryption-info
     * text cards use the 16.dp content-card inset (not 20.dp).
     */
    @Test
    fun spacingRulerStaysConverged() {
        val root = mainSourceRoot()
        val groupManage = stripCommentsAndStrings(
            File(root, "ui/groups/GroupManageScreens.kt").readText()
        )
        assertTrue(
            "GroupManageScreens: the manage list must pad via " +
                "contentPadding (§44 F3)",
            groupManage.contains("contentPadding = PaddingValues(16.dp)")
        )
        assertTrue(
            "GroupManageScreens: the manage list must not shrink its " +
                "scroll window with a modifier padding (§44 F3)",
            !groupManage.contains(".fillMaxSize()\n            .padding(16.dp)")
        )
        for (name in listOf(
            "ui/auth/AuthScreen.kt",
            "ui/auth/ActivationScreen.kt",
            "ui/auth/KeyRecoveryScreen.kt"
        )) {
            val src = stripCommentsAndStrings(File(root, name).readText())
            assertTrue(
                "$name: form columns use the app-wide 12.dp rhythm, " +
                    "not the 14.dp outlier (§44 F4)",
                !src.contains("spacedBy(14.dp)")
            )
        }
        val me = stripCommentsAndStrings(
            File(root, "ui/me/MeScreens.kt").readText()
        )
        val cardStart = me.indexOf("private fun EncryptionCard")
        assertTrue("MeScreens: EncryptionCard must exist", cardStart >= 0)
        val cardEnd = me.indexOf("@Composable", cardStart + 10)
        assertTrue("MeScreens: a composable must follow EncryptionCard", cardEnd > cardStart)
        val cardBody = me.substring(cardStart, cardEnd)
        assertTrue(
            "MeScreens: EncryptionCard is a text-only content card and " +
                "uses the 16.dp content inset (§44 F5)",
            cardBody.contains("Modifier.padding(16.dp)")
        )
        assertTrue(
            "MeScreens: EncryptionCard must not return to the 20.dp " +
                "form-card inset (§44 F5)",
            !cardBody.contains("padding(20.dp)")
        )
    }

    /**
     * §45 motion/feedback ruler: the minority values the v2.2.14
     * audit converged must not creep back — the server-cleanup
     * loading state is centred like every other full-page loading
     * state, in-button spinners are 20.dp (never the 18.dp
     * outlier), and the conversation long-press menu items vibrate
     * at the same level as the same action's other entry points
     * (pin L2 like the chat-info switch, mark-read / delete L1
     * like the swipe confirmations), in the peer-row and group-row
     * menus and in the self-chat row's pin-only menu.
     */
    @Test
    fun motionFeedbackRulerStaysConverged() {
        val root = mainSourceRoot()
        val cleanup = stripCommentsAndStrings(
            File(root, "ui/me/ServerCleanupScreen.kt").readText()
        )
        val loadingAt = cleanup.indexOf("CleanupUiState.Loading ->")
        assertTrue("ServerCleanupScreen: Loading branch must exist", loadingAt >= 0)
        val loadingWindow = cleanup.substring(
            loadingAt, minOf(loadingAt + 600, cleanup.length)
        )
        assertTrue(
            "ServerCleanupScreen: the loading state must be centred " +
                "like every other full-page loading state (§45 F1)",
            loadingWindow.contains("contentAlignment = Alignment.Center")
        )
        val destroy = stripCommentsAndStrings(
            File(root, "ui/me/DataExportDestroyScreen.kt").readText()
        )
        assertTrue(
            "DataExportDestroyScreen: in-button spinners are 20.dp, " +
                "not the 18.dp outlier (§45 F2)",
            !destroy.contains("size(18.dp)")
        )
        val main = stripCommentsAndStrings(
            File(root, "ui/main/MainScreen.kt").readText()
        )
        // Each needle names one long-press menu item; both menus
        // (peer row and group row) must carry the converged haptic
        // in the item's onClick block.
        val expectations = listOf(
            Triple("R.string.main_unpin", "perform(HapticLevel.L2)", 3),
            Triple("R.string.main_mark_read", "perform(HapticLevel.L1)", 2),
            Triple("R.string.main_delete_conv", "perform(HapticLevel.L1)", 2)
        )
        for ((needle, haptic, expectedMenus) in expectations) {
            var found = 0
            var from = 0
            while (true) {
                val at = main.indexOf(needle, from)
                if (at < 0) break
                val before = main.substring(maxOf(0, at - 200), at)
                if (before.contains("DropdownMenuItem")) {
                    found++
                    val window = main.substring(
                        at, minOf(at + 500, main.length)
                    )
                    assertTrue(
                        "MainScreen: the $needle long-press menu item " +
                            "must vibrate with $haptic like the same " +
                            "action's other entry point (§45 F3)",
                        window.contains(haptic)
                    )
                }
                from = at + needle.length
            }
            assertTrue(
                "MainScreen: expected $expectedMenus long-press menus " +
                    "carrying $needle, found $found (§45 F3)",
                found == expectedMenus
            )
        }
    }

    /**
     * §46 large-volume fixes: the four pressure points the v2.2.15
     * audit repaired must not regress — the identity vault serves
     * its unwrapped pair from memory (not one Keystore unwrap per
     * decrypted message), the C2 stale-key probe reads only the
     * peer's newest text rows, ensureMyKeys asks the server for
     * only my key rows, and receipt stamping is batched locally
     * and on the server (never a per-row loop again).
     */
    @Test
    fun pressureFixesStayInPlace() {
        val root = mainSourceRoot()
        val vault = stripCommentsAndStrings(
            File(root, "crypto/KeyVault.kt").readText()
        )
        assertTrue(
            "KeyVault: the unwrapped pair must be cached in memory (§46 F1)",
            vault.contains("cachedPair") && vault.contains("cachedForUid == uid")
        )
        assertTrue(
            "KeyVault: bindAccount must drop the cache and store() " +
                "must re-seed it (§46 F1)",
            vault.contains("cachedPair = null") &&
                vault.contains("cachedPair = keyPair")
        )
        val chat = stripCommentsAndStrings(
            File(root, "ui/chats/ChatScreen.kt").readText()
        )
        assertTrue(
            "ChatScreen: the C2 probe must use the bounded probe " +
                "slice (§46 F2)",
            chat.contains("KeyProbeLogic.probeSlice(messages, peerId)")
        )
        assertTrue(
            "ChatScreen: the old whole-history probe scan must not " +
                "come back (§46 F2)",
            !chat.contains("incoming.any")
        )
        val groups = stripCommentsAndStrings(
            File(root, "data/GroupRepository.kt").readText()
        )
        assertTrue(
            "GroupRepository: ensureMyKeys must fetch only my key " +
                "rows, server-filtered (§46 F3)",
            groups.contains("loadKeyRows(groupId, me)")
        )
        val store = stripCommentsAndStrings(
            File(root, "data/LocalChatStore.kt").readText()
        )
        assertTrue(
            "LocalChatStore: the batch update must exist (§46 F4)",
            store.contains("suspend fun updateLocalMany")
        )
        val chatRepo = stripCommentsAndStrings(
            File(root, "data/ChatRepository.kt").readText()
        )
        assertTrue(
            "ChatRepository: markRead must stamp via the batch " +
                "plan (§46 F4)",
            chatRepo.contains("ReceiptStampPlan.plan(targets)") &&
                chatRepo.contains("updateLocalMany")
        )
        assertTrue(
            "ChatRepository: the per-row receipt loop must not " +
                "come back (§46 F4)",
            !chatRepo.contains("for (target in targets)")
        )
        assertTrue(
            "ChatRepository: merged rows must get their delivered " +
                "stamps via the batch path (§46 F4)",
            chatRepo.contains("markDeliveredBatch(")
        )
    }

    /**
     * §47 (v2.2.16): accessibility ruler. The three icon buttons whose
     * tap targets had been shrunk below the M3 minimum (failed-send
     * retry in both chat screens, quote-clear in the input bar) must
     * stay standard-size IconButtons, and the theme's key text colour
     * pairs — recomputed from the hex literals in Theme.kt — must stay
     * above the WCAG floors (body text 4.5:1, non-text outline 3:1,
     * avatar letter pairs 4.5:1).
     */
    @Test
    fun accessibilityRulerStaysInPlace() {
        val root = mainSourceRoot()
        val shrunkRetry = Regex(
            "onClick\\s*=\\s*onRetry,\\s*modifier\\s*=\\s*Modifier\\.size\\(20\\.dp\\)"
        )
        val bubbles = stripCommentsAndStrings(
            File(root, "ui/chats/ChatBubbles.kt").readText()
        )
        assertTrue(
            "ChatBubbles: the retry button must exist (§47 F1)",
            bubbles.contains("onClick = onRetry")
        )
        assertTrue(
            "ChatBubbles: the retry tap target must not shrink again (§47 F1)",
            !shrunkRetry.containsMatchIn(bubbles)
        )
        assertTrue(
            "ChatBubbles: the quote-clear button must exist (§47 F3)",
            bubbles.contains("onClick = onClearQuote")
        )
        assertTrue(
            "ChatBubbles: the quote-clear tap target must not shrink " +
                "again (§47 F3)",
            !Regex(
                "onClick\\s*=\\s*onClearQuote,\\s*modifier\\s*=\\s*" +
                    "Modifier\\.size\\(28\\.dp\\)"
            ).containsMatchIn(bubbles)
        )
        val groupChat = stripCommentsAndStrings(
            File(root, "ui/groups/GroupChatScreen.kt").readText()
        )
        assertTrue(
            "GroupChatScreen: the retry tap target must not shrink " +
                "again (§47 F2)",
            groupChat.contains("onClick = onRetry") &&
                !shrunkRetry.containsMatchIn(groupChat)
        )

        // Contrast, computed from the actual Theme.kt hex values.
        val theme = File(root, "ui/theme/Theme.kt").readText()
        fun scheme(from: String, to: String): Map<String, Long> {
            val block = theme.substring(
                theme.indexOf(from), theme.indexOf(to)
            )
            return Regex("(\\w+) = Color\\(0x([0-9A-Fa-f]{8})\\)")
                .findAll(block)
                .associate { it.groupValues[1] to it.groupValues[2].toLong(16) }
        }
        val light = scheme("private val LightColors", "private val DarkColors")
        val dark = scheme("private val DarkColors", "private val AppTypography")
        fun luminance(argb: Long): Double {
            fun channel(v: Long): Double {
                val s = v / 255.0
                return if (s <= 0.04045) s / 12.92
                else Math.pow((s + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channel(argb shr 16 and 0xFF) +
                0.7152 * channel(argb shr 8 and 0xFF) +
                0.0722 * channel(argb and 0xFF)
        }
        fun contrast(a: Long, b: Long): Double {
            val la = luminance(a)
            val lb = luminance(b)
            val hi = maxOf(la, lb)
            val lo = minOf(la, lb)
            return (hi + 0.05) / (lo + 0.05)
        }
        // (foreground, backgrounds it is read on) per scheme.
        val textPairs = listOf(
            Triple("onSurface", listOf("surface", "background"), 4.5),
            Triple(
                "onSurfaceVariant",
                listOf(
                    "surface", "background", "surfaceVariant",
                    "surfaceContainerLowest", "surfaceContainerHigh",
                    "primaryContainer"
                ),
                4.5
            ),
            Triple("onPrimaryContainer", listOf("primaryContainer"), 4.5),
            Triple("onSecondaryContainer", listOf("secondaryContainer"), 4.5),
            Triple("onErrorContainer", listOf("errorContainer"), 4.5),
            Triple("error", listOf("surface", "background"), 4.5),
            Triple("primary", listOf("surface", "background"), 4.5),
            Triple("onPrimary", listOf("primary"), 4.5),
            Triple("outline", listOf("surface", "background"), 3.0)
        )
        for ((schemeName, colors) in listOf("light" to light, "dark" to dark)) {
            for ((fg, bgs, floor) in textPairs) {
                val fgValue = colors[fg]
                assertTrue("Theme $schemeName: missing $fg", fgValue != null)
                for (bg in bgs) {
                    val bgValue = colors[bg]
                    assertTrue("Theme $schemeName: missing $bg", bgValue != null)
                    val ratio = contrast(fgValue!!, bgValue!!)
                    assertTrue(
                        "Theme $schemeName: $fg on $bg is " +
                            String.format("%.2f", ratio) +
                            ":1, below the $floor:1 floor (§47)",
                        ratio >= floor
                    )
                }
            }
        }
        // Avatar placeholder letter pairs (same order in both lists).
        fun colorList(marker: String): List<Long> {
            val start = theme.indexOf(marker)
            val block = theme.substring(start, theme.indexOf("\n    )", start))
            return Regex("Color\\(0x([0-9A-Fa-f]{8})\\)")
                .findAll(block)
                .map { it.groupValues[1].toLong(16) }
                .toList()
        }
        val pairs = listOf(
            colorList("val lightContainers") to colorList("val lightContent"),
            colorList("val darkContainers") to colorList("val darkContent")
        )
        for ((containers, contents) in pairs) {
            assertTrue(
                "AvatarPalette: container/content lists must pair up",
                containers.size == contents.size && containers.isNotEmpty()
            )
            for (i in containers.indices) {
                val ratio = contrast(contents[i], containers[i])
                assertTrue(
                    "AvatarPalette pair $i is " +
                        String.format("%.2f", ratio) +
                        ":1, below the 4.5:1 floor (§47)",
                    ratio >= 4.5
                )
            }
        }
    }

    /**
     * §48 (v2.2.17): copy and terminology ruler. Parses every string
     * resource in both languages and locks the convergences of the
     * wording pass: one word per concept (账号, never 帐号; friends,
     * never contacts, for the people in search/export), one sentence
     * shape per feedback class (没找到, 已保存, 正在X… busy labels),
     * the English sign-in family (never Log in/Log out outside the
     * frozen about_log history), straight English quotes, the dead
     * keys stay deleted, and byte sizes go through the one shared
     * formatter instead of per-screen rounding.
     */
    @Test
    fun copyRulerStaysConverged() {
        val root = mainSourceRoot()
        val resDir = File(root, "../../../../res").canonicalFile
        fun valuesByKey(dir: String): Map<String, String> {
            val out = mutableMapOf<String, String>()
            File(resDir, dir).listFiles { f -> f.name.startsWith("strings") }
                ?.forEach { f ->
                    Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
                        .findAll(f.readText())
                        .forEach { out[it.groupValues[1]] = it.groupValues[2] }
                }
            return out
        }
        val zh = valuesByKey("values")
        val en = valuesByKey("values-en")
        assertTrue("zh/en key sets must stay identical (§48.4)", zh.keys == en.keys)

        val liveZh = zh.filterKeys { !it.startsWith("about_log") }
        val liveEn = en.filterKeys { !it.startsWith("about_log") }
        for ((key, value) in liveZh) {
            assertTrue("zh $key: 账号 is the only form (§48 F1)", !value.contains("帐号"))
            assertTrue("zh $key: search misses read 没找到 (§48 F5)", !value.contains("没有找到"))
            assertTrue("zh $key: saves read 已保存 (§48 F4)", !value.contains("保存好了"))
            assertTrue("zh $key: people are 好友, not 联系人 (§48 F3)", !value.contains("联系人"))
        }
        val busy = mapOf(
            "auth_logging_in" to "正在登录…",
            "admin_saving" to "正在保存…",
            "account_changing" to "正在保存…",
            "admin_generating" to "正在生成…",
            "moments_video_loading" to "正在加载视频…"
        )
        for ((key, want) in busy) {
            assertTrue("zh $key: busy labels read 正在X… (§48 F6)", zh[key] == want)
        }
        for ((key, value) in liveEn) {
            assertTrue(
                "en $key: straight quotes only (§48 F13)",
                !value.contains('’') && !value.contains('‘') &&
                    !value.contains('“') && !value.contains('”')
            )
            assertTrue(
                "en $key: the verb family is sign in/out (§48 F2)",
                !Regex("\\bLog (in|out)\\b|\\bLogging (in|out)\\b").containsMatchIn(value)
            )
        }
        assertTrue("en auth_login is Sign in (§48 F2)", en["auth_login"] == "Sign in")
        assertTrue("en settings_logout is Sign out (§48 F2)", en["settings_logout"] == "Sign out")
        assertTrue("zh search_contacts is 好友 (§48 F3)", zh["search_contacts"] == "好友")

        val dead = listOf(
            "group_announcement_saved", "broadcast_sending", "scan_foreign_title",
            "scan_foreign_body", "settings_chat_sub", "settings_storage_sub",
            "settings_chat_desc", "wipe_pick_contact", "wipe_execute_failed",
            "cleanup_kind_file", "admin_clip_label", "common_send", "common_edit",
            "common_you", "common_me", "common_unknown", "crash_notice",
            "chat_moments_video_failed", "chat_files_month", "group_image",
            "tags_created"
        )
        for (key in dead) {
            assertTrue("dead key $key stays deleted in zh (§48 F15)", key !in zh)
            assertTrue("dead key $key stays deleted in en (§48 F15)", key !in en)
        }

        val meScreens = File(root, "ui/me/MeScreens.kt").readText()
        val adminScreens = File(root, "ui/me/AdminScreens.kt").readText()
        val cleanup = File(root, "ui/me/ServerCleanupScreen.kt").readText()
        for ((name, text) in listOf(
            "MeScreens" to meScreens, "AdminScreens" to adminScreens,
            "ServerCleanupScreen" to cleanup
        )) {
            assertTrue("$name: sizes go through ByteSize (§48 F12)", text.contains("ByteSize"))
            assertTrue("$name: no private GB rounding (§48 F12)", !text.contains("%.2f GB"))
        }
    }

    /**
     * §49 (v2.2.18): weak-network resilience ruler. The whole-request
     * timeout must stay explicit in Backend; a 1:1 send must read
     * its row back by natural key before it may be marked failed
     * (a landed insert must never become a duplicate on retry);
     * the network-error check must stay the one shared
     * implementation; and a failed Moments image cell must stay
     * tappable-to-retry.
     */
    @Test
    fun resilienceRulerStaysInPlace() {
        val root = mainSourceRoot()
        val backend = stripCommentsAndStrings(
            File(root, "data/Backend.kt").readText()
        )
        assertTrue(
            "Backend: the request timeout must stay explicit (§49 F1)",
            backend.contains("requestTimeout = 300.seconds")
        )
        val chatRepo = stripCommentsAndStrings(
            File(root, "data/ChatRepository.kt").readText()
        )
        assertTrue(
            "ChatRepository: the landed-row read-back must exist (§49 F2)",
            chatRepo.contains("fun findLandedRow(") &&
                chatRepo.contains("fun swapInLanded(")
        )
        val swapStart = chatRepo.indexOf("fun insertAndSwap(")
        val swapEnd = chatRepo.indexOf("fun imagePlainBytes(", swapStart)
        assertTrue(
            "ChatRepository: insertAndSwap must be locatable (§49 F2)",
            swapStart >= 0 && swapEnd > swapStart
        )
        val swapBody = chatRepo.substring(swapStart, swapEnd)
        val readBackAt = swapBody.indexOf("findLandedRow(client, local)")
        val failMarkAt = swapBody.indexOf("failed = true")
        assertTrue(
            "ChatRepository: insertAndSwap must read back before " +
                "marking failed (§49 F2)",
            readBackAt >= 0 && failMarkAt > readBackAt
        )
        for (name in listOf(
            "AdminRepository.kt", "AuthRepository.kt",
            "FriendsRepository.kt", "GroupRepository.kt",
            "MomentsRepository.kt"
        )) {
            val text = stripCommentsAndStrings(File(root, "data/$name").readText())
            assertTrue(
                "$name: network checks go through NetErrorLogic (§49 F4)",
                text.contains("NetErrorLogic.isNetworkError")
            )
            assertTrue(
                "$name: no private isNetwork copy may come back (§49 F4)",
                !text.contains("fun isNetwork")
            )
        }
        val moments = stripCommentsAndStrings(
            File(root, "ui/discover/MomentsScreen.kt").readText()
        )
        val cellStart = moments.indexOf("private fun MomentImageCell")
        assertTrue(
            "MomentsScreen: MomentImageCell must be locatable (§49 F3)",
            cellStart >= 0
        )
        val cellBody = moments.substring(cellStart, minOf(cellStart + 4500, moments.length))
        assertTrue(
            "MomentsScreen: a failed image cell retries on tap (§49 F3)",
            cellBody.contains("retryTick")
        )
    }

    @Test
    fun permissionFlowStaysWired() {
        val root = mainSourceRoot()
        // §50 F1: the three settings deep-link surfaces re-check the
        // real permission on ON_RESUME.
        val scan = stripCommentsAndStrings(
            File(root, "ui/contacts/ScanScreen.kt").readText()
        )
        assertTrue(
            "ScanScreen: camera permission re-checks on resume (§50 F1)",
            scan.contains("LifecycleEventObserver") &&
                scan.contains("Lifecycle.Event.ON_RESUME") &&
                scan.contains("hasPermission = true")
        )
        val bubbles = stripCommentsAndStrings(
            File(root, "ui/chats/ChatBubbles.kt").readText()
        )
        assertTrue(
            "ChatBubbles: mic permission re-checks on resume (§50 F1)",
            bubbles.contains("LifecycleEventObserver") &&
                bubbles.contains("Lifecycle.Event.ON_RESUME") &&
                bubbles.contains("micGranted = true")
        )
        // §50 F4: a failed recorder start with the permission really
        // gone surfaces the denied guide.
        val pressStart = bubbles.indexOf("fun pressStart()")
        assertTrue(
            "ChatBubbles: pressStart must be locatable (§50 F4)",
            pressStart >= 0
        )
        val pressBody = bubbles.substring(
            pressStart, minOf(pressStart + 1600, bubbles.length)
        )
        val startAt = pressBody.indexOf("recorder.start()")
        val guideAt = pressBody.indexOf("deniedGuide = true", startAt)
        assertTrue(
            "ChatBubbles: failed start with no permission shows the guide (§50 F4)",
            startAt >= 0 && guideAt > startAt &&
                pressBody.contains("hasMicPermission(context)")
        )
        val me = stripCommentsAndStrings(
            File(root, "ui/me/MeScreens.kt").readText()
        )
        val notifStart = me.indexOf("fun SettingsNotificationsScreen")
        assertTrue(
            "MeScreens: notifications screen must be locatable (§50 F1)",
            notifStart >= 0
        )
        val notifBody = me.substring(
            notifStart, minOf(notifStart + 3000, me.length)
        )
        assertTrue(
            "MeScreens: notification status re-checks on resume (§50 F1)",
            notifBody.contains("Lifecycle.Event.ON_RESUME") &&
                notifBody.contains("app.notifier.permissionGranted()")
        )
        // §50 F2: both outgoing call gates in MainActivity answer a
        // microphone denial with the shared toast wording.
        val main = stripCommentsAndStrings(
            File(root, "MainActivity.kt").readText()
        )
        val micToastCount = main.split("R.string.call_mic_permission_needed").size - 1
        assertTrue(
            "MainActivity: both outgoing gates toast on mic denial (§50 F2)",
            micToastCount >= 2
        )
        // §50 F3: the group chat asks for COARSE only, in the same
        // single-permission shape as the 1:1 chat.
        val group = stripCommentsAndStrings(
            File(root, "ui/groups/GroupChatScreen.kt").readText()
        )
        assertTrue(
            "GroupChatScreen: no multi-permission location request (§50 F3)",
            !group.contains("RequestMultiplePermissions")
        )
        assertTrue(
            "GroupChatScreen: shared fetch-and-send location step (§50 F3)",
            group.contains("fun fetchAndSendGroupLocation()") &&
                group.contains("ActivityResultContracts.RequestPermission()")
        )
    }

    /**
     * §51 guard: the upgrade/resilience fixes stay wired — the
     * destroy schedule writes atomically and preserves + reports a
     * damaged file like every other store, every store reports its
     * recovery into StoreRecovery, the settings store carries a
     * corruption handler and the account-forgetting cleanup, the
     * registry recovery reaches the notice through its callback,
     * and the one-time notice itself is shown from MainActivity.
     */
    @Test
    fun resilienceFixesStayWired() {
        val root = mainSourceRoot()

        val destroy = stripCommentsAndStrings(
            File(root, "data/DataDestroy.kt").readText()
        )
        assertTrue(
            "DataDestroy: the schedule persists atomically (§51 F1)",
            destroy.contains("AtomicFiles.writeTextAtomic")
        )
        assertTrue(
            "DataDestroy: a damaged schedule is preserved and reported (§51 F1/F2)",
            destroy.contains("AtomicFiles.preserveCorrupt") &&
                destroy.contains("StoreRecovery.record")
        )

        // Every JSON store reports its corruption recovery (§51 F2).
        val reportingStores = listOf(
            "data/LocalChatStore.kt" to "StoreRecovery.CHAT",
            "data/GroupStore.kt" to "StoreRecovery.GROUP",
            "data/FavoritesStore.kt" to "StoreRecovery.FAVORITES",
            "data/DraftsStore.kt" to "StoreRecovery.DRAFTS",
            "data/RemarksStore.kt" to "StoreRecovery.REMARKS",
            "data/StickersStore.kt" to "StoreRecovery.STICKERS",
            "data/TagsStore.kt" to "StoreRecovery.TAGS"
        )
        for ((path, label) in reportingStores) {
            val text = stripCommentsAndStrings(File(root, path).readText())
            assertTrue(
                "$path: recovery is recorded for the notice (§51 F2)",
                text.contains("StoreRecovery.record") && text.contains(label)
            )
        }

        val settings = stripCommentsAndStrings(
            File(root, "settings/SettingsStore.kt").readText()
        )
        assertTrue(
            "SettingsStore: the DataStore has a corruption handler (§51 F4)",
            settings.contains("ReplaceFileCorruptionHandler") &&
                settings.contains("StoreRecovery.recordInMemory")
        )
        assertTrue(
            "SettingsStore: account removal clears the scoped keys (§51 F3)",
            settings.contains("fun forgetAccount(")
        )

        val auth = stripCommentsAndStrings(
            File(root, "data/AuthRepository.kt").readText()
        )
        assertTrue(
            "AuthRepository: a preserved registry fires the recovery callback (§51 F2)",
            auth.contains("onRegistryRecovered")
        )
        val app = stripCommentsAndStrings(
            File(root, "TuxunChatApp.kt").readText()
        )
        assertTrue(
            "TuxunChatApp: the registry callback records into the notice (§51 F2)",
            app.contains("StoreRecovery.record") &&
                app.contains("StoreRecovery.ACCOUNTS")
        )

        val main = stripCommentsAndStrings(
            File(root, "MainActivity.kt").readText()
        )
        assertTrue(
            "MainActivity: the recovery notice reads and clears the pending set (§51 F2)",
            main.contains("StoreRecovery.pending") &&
                main.contains("StoreRecovery.clear") &&
                main.contains("R.string.recovery_title")
        )
        assertTrue(
            "MainActivity: account deletion also forgets the settings keys (§51 F3)",
            main.contains("settings.forgetAccount")
        )
        val me = stripCommentsAndStrings(
            File(root, "ui/me/MeScreens.kt").readText()
        )
        assertTrue(
            "MeScreens: account removal also forgets the settings keys (§51 F3)",
            me.contains("settings.forgetAccount")
        )
    }

    /**
     * §52 guard: the security/privacy fixes stay wired — leftover
     * plaintext export temps are swept at cold start, intent-extra
     * ids are shape-checked before they reach navigation, and the
     * standing invariants hold: no logging calls and no service-role
     * material anywhere in the main sources.
     */
    @Test
    fun securityFixesStayWired() {
        val root = mainSourceRoot()

        val mainRaw = File(root, "MainActivity.kt").readText()
        val main = stripCommentsAndStrings(mainRaw)
        assertTrue(
            "MainActivity: leftover wipe-export temps are swept at startup (§52 F1)",
            mainRaw.contains("wipe-export-") && main.contains("cacheDir.listFiles()")
        )
        assertTrue(
            "MainActivity: intent-extra ids are shape-checked (§52 F2)",
            main.contains("IntentIds.isPlausibleId")
        )

        val intentIds = File(root, "util/IntentIds.kt")
        assertTrue("IntentIds exists (§52 F2)", intentIds.exists())
        val intentIdsText = stripCommentsAndStrings(intentIds.readText())
        assertTrue(
            "IntentIds: the shape rule is the conservative charset (§52 F2)",
            intentIdsText.contains("fun isPlausibleId(") &&
                intentIdsText.contains("MAX_LENGTH") &&
                intentIdsText.contains("value.all")
        )

        // Standing invariants over the whole main source tree.
        val allSources = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()
        assertTrue("main sources exist", allSources.isNotEmpty())
        for (file in allSources) {
            val raw = file.readText()
            val text = stripCommentsAndStrings(raw)
            assertTrue(
                "${file.name}: no stack-trace printing anywhere (§52)",
                !text.contains("printStackTrace")
            )
            assertTrue(
                "${file.name}: no android.util.Log anywhere (§52)",
                !Regex("""android\.util\.Log\b""").containsMatchIn(text)
            )
            assertTrue(
                "${file.name}: no service-role material anywhere (§52)",
                !raw.contains("service_role") && !raw.contains("serviceRole")
            )
        }

        val config = File(root, "data/SupabaseConfig.kt").readText()
        assertTrue(
            "SupabaseConfig: only the publishable key ships in the binary (§52)",
            config.contains("sb_publishable")
        )
    }

    @Test
    fun notificationFixesStayWired() {
        val root = mainSourceRoot()
        fun occurrences(text: String, needle: String): Int =
            text.split(needle).size - 1

        // F1: marking read drops the conversation's notification.
        val chatRepo = stripCommentsAndStrings(
            File(root, "data/ChatRepository.kt").readText()
        )
        assertTrue(
            "ChatRepository.markRead cancels the peer notification (§53 F1)",
            chatRepo.contains("notifier?.cancelFor(peerId)")
        )
        val groupRepo = stripCommentsAndStrings(
            File(root, "data/GroupRepository.kt").readText()
        )
        assertTrue(
            "GroupRepository has the markRead wrapper (§53 F1)",
            groupRepo.contains("fun markRead(groupId: String)")
        )
        assertTrue(
            "GroupRepository cancels the group notification in markRead and clearLocalGroup (§53 F1/F4)",
            occurrences(groupRepo, "notifier?.cancelForGroup(groupId)") >= 2
        )

        // F2: hiding a conversation drops its notification (four row actions).
        // Since §99 the four actions funnel through deleteConversation,
        // the cancels are pinned there once per side, and the four entry
        // points are pinned by their onRequestDelete() calls.
        val mainScreen = stripCommentsAndStrings(
            File(root, "ui/main/MainScreen.kt").readText()
        )
        assertTrue(
            "MainScreen: peer hide actions cancel the peer notification (§53 F2)",
            occurrences(mainScreen, "app.notifier.cancelFor(conv.summary.peerId)") == 1 &&
                occurrences(mainScreen, "onRequestDelete()") == 4
        )
        assertTrue(
            "MainScreen: group hide actions cancel the group notification (§53 F2)",
            occurrences(mainScreen, "app.notifier.cancelForGroup(conv.summary.groupId)") == 1
        )
        assertTrue(
            "MainScreen: group mark-read goes through the repository (§53 F1)",
            occurrences(mainScreen, "app.groups.markRead(groupId)") >= 2 &&
                !mainScreen.contains("app.groupStore.markRead(groupId)")
        )

        // F3: an actual account change clears the outgoing account's notifications.
        val notifier = stripCommentsAndStrings(
            File(root, "util/MessageNotifier.kt").readText()
        )
        assertTrue(
            "MessageNotifier.cancelAllMessages exists (§53 F3)",
            notifier.contains("fun cancelAllMessages()") && notifier.contains("cancelAll()")
        )
        val app = stripCommentsAndStrings(
            File(root, "TuxunChatApp.kt").readText()
        )
        assertTrue(
            "TuxunChatApp.bindAccount clears notifications on a real account change (§53 F3)",
            app.contains("notifier.cancelAllMessages()")
        )

        // F5: a mention breaks a group's mute at the gate, fed per-row.
        val notifyRules = stripCommentsAndStrings(
            File(root, "util/ProfileLogic.kt").readText()
        )
        assertTrue(
            "NotifyRules.shouldNotifyGroup has the mention exception (§53 F5)",
            notifyRules.contains("mentionsMe") &&
                notifyRules.contains("groupMuted && !mentionsMe")
        )
        assertTrue(
            "GroupRepository feeds the per-row mention into the gate (§53 F5)",
            groupRepo.contains("mentionsMe = detectMention(row, me)") &&
                groupRepo.contains("mentionsMe = mentionsMe")
        )
    }

    /**
     * §54: the media-pipeline fixes — sticker fidelity, viewer
     * resolution, video cover orientation, voice audio focus, the
     * sticker-pack cap and the image-read OOM boundary. These are
     * wiring facts a logic test cannot see; if a future refactor
     * drops one, this guard goes red instead of the behaviour
     * silently regressing.
     */
    @Test
    fun mediaFixesStayWired() {
        val root = mainSourceRoot()
        fun occurrences(text: String, needle: String): Int =
            text.split(needle).size - 1

        // F1: sticker intake exists and both sticker pickers go through it.
        val stickerIntake = stripCommentsAndStrings(
            File(root, "util/StickerIntake.kt").readText()
        )
        assertTrue(
            "StickerIntake has the sniff/decision/prepare trio (§54 F1)",
            stickerIntake.contains("fun sniffFormat(") &&
                stickerIntake.contains("fun shouldPreserve(") &&
                stickerIntake.contains("fun prepareStickerBytes(")
        )
        val chatScreen = stripCommentsAndStrings(
            File(root, "ui/chats/ChatScreen.kt").readText()
        )
        assertTrue(
            "ChatScreen sticker picker goes through StickerIntake (§54 F1)",
            chatScreen.contains("StickerIntake.readAndPrepare")
        )
        val groupScreen = stripCommentsAndStrings(
            File(root, "ui/groups/GroupChatScreen.kt").readText()
        )
        assertTrue(
            "GroupChatScreen sticker picker goes through StickerIntake (§54 F1)",
            groupScreen.contains("StickerIntake.readAndPrepare")
        )

        // F3: the video cover honours the rotation metadata.
        val videoIntake = stripCommentsAndStrings(
            File(root, "util/VideoIntake.kt").readText()
        )
        assertTrue(
            "VideoIntake applies METADATA_KEY_VIDEO_ROTATION to the cover (§54 F3)",
            videoIntake.contains("METADATA_KEY_VIDEO_ROTATION")
        )

        // F4: voice playback holds transient audio focus with speech attributes.
        val voicePlayer = stripCommentsAndStrings(
            File(root, "util/VoicePlayer.kt").readText()
        )
        assertTrue(
            "VoicePlayer requests transient focus and sets audio attributes (§54 F4)",
            voicePlayer.contains("requestAudioFocus") &&
                voicePlayer.contains("AUDIOFOCUS_GAIN_TRANSIENT") &&
                voicePlayer.contains("setAudioAttributes")
        )

        // F5: the sticker-pack cap is enforced, not just declared.
        val stickersStore = stripCommentsAndStrings(
            File(root, "data/StickersStore.kt").readText()
        )
        assertTrue(
            "StickersStore.add enforces MAX_STICKERS (§54 F5)",
            occurrences(stickersStore, "MAX_STICKERS") >= 2 &&
                stickersStore.contains("data.files.size >= MAX_STICKERS")
        )

        // F2: every viewer hand-off decodes bounded at 2048; no
        // unbounded full decode remains on a viewer path.
        val bubbles = stripCommentsAndStrings(
            File(root, "ui/chats/ChatBubbles.kt").readText()
        )
        assertTrue(
            "ChatBubbles hands the viewer a 2048 decode (§54 F2)",
            bubbles.contains("decodeBounded(it, 2048)")
        )
        assertTrue(
            "GroupChatScreen hands the viewer a 2048 decode (§54 F2)",
            groupScreen.contains("decodeBounded(it, 2048)")
        )
        val favorites = stripCommentsAndStrings(
            File(root, "ui/me/FavoritesScreen.kt").readText()
        )
        assertTrue(
            "FavoritesScreen hands the viewer a 2048 decode (§54 F2)",
            favorites.contains("decodeBounded(it, 2048)")
        )
        val filesScreen = stripCommentsAndStrings(
            File(root, "ui/chats/ChatFilesScreen.kt").readText()
        )
        val historyScreen = stripCommentsAndStrings(
            File(root, "ui/chats/ChatHistoryScreen.kt").readText()
        )
        assertTrue(
            "Files/history viewer decodes are bounded at 2048 (§54 F2)",
            filesScreen.contains("decodeBounded(it, 2048)") &&
                historyScreen.contains("decodeBounded(it, 2048)") &&
                !filesScreen.contains("BitmapFactory.decodeByteArray(it, 0, it.size)") &&
                !historyScreen.contains("BitmapFactory.decodeByteArray(it, 0, it.size)")
        )

        // F6: the raw reads in ImageShrink catch Throwable (OOM is an Error).
        val shrink = stripCommentsAndStrings(
            File(root, "util/ImageShrink.kt").readText()
        )
        val readStart = shrink.indexOf("fun readAndShrink(")
        val readEnd = shrink.indexOf("fun shrinkToJpeg(", readStart)
        assertTrue(
            "ImageShrink.readAndShrink catches Throwable on the raw read (§54 F6)",
            readStart >= 0 && readEnd > readStart &&
                shrink.substring(readStart, readEnd).contains("catch (e: Throwable)")
        )
        val avatarStart = shrink.indexOf("fun readAndMakeAvatar(")
        assertTrue(
            "ImageShrink.readAndMakeAvatar catches Throwable on the raw read (§54 F6)",
            avatarStart >= 0 &&
                shrink.substring(avatarStart).contains("catch (e: Throwable)")
        )
    }

    /**
     * §55 input & draft patrol: the eight fixes stay wired — text
     * caps at every user-text surface, the effectively-blank gate,
     * the recalled-quote drop, userId-keyed mentions, the picker
     * refresh, draft clearing on conversation/group removal, and
     * the own-message scroll-to-bottom in both message lists.
     */
    @Test
    fun inputFixesStayWired() {
        val root = mainSourceRoot()
        fun occurrences(text: String, needle: String): Int =
            text.split(needle).size - 1

        // F6/F7: the shared text rules exist with the design-card caps.
        val textLimits = stripCommentsAndStrings(
            File(root, "util/TextLimits.kt").readText()
        )
        assertTrue(
            "TextLimits carries the three caps and both rules (§55 F6/F7)",
            textLimits.contains("const val MESSAGE_MAX = 4096") &&
                textLimits.contains("const val MOMENT_MAX = 2000") &&
                textLimits.contains("const val COMMENT_MAX = 500") &&
                textLimits.contains("fun countCodePoints(") &&
                textLimits.contains("fun overLimit(") &&
                textLimits.contains("fun isEffectivelyBlank(")
        )
        // F7: draft normalize uses the same blank rule.
        val draftsStore = stripCommentsAndStrings(
            File(root, "data/DraftsStore.kt").readText()
        )
        assertTrue(
            "DraftLogic.normalize treats zero-width-only drafts as blank (§55 F7)",
            draftsStore.contains("TextLimits.isEffectivelyBlank(text)")
        )

        // F3/F6/F7/F8 on the one-to-one surface.
        val chatScreen = stripCommentsAndStrings(
            File(root, "ui/chats/ChatScreen.kt").readText()
        )
        assertTrue(
            "ChatScreen send gates on blank + cap and drops recalled quotes (§55 F3/F6/F7)",
            chatScreen.contains("TextLimits.isEffectivelyBlank(text)") &&
                chatScreen.contains("TextLimits.overLimit(") &&
                chatScreen.contains("TextEnvelope.liveQuote(")
        )
        assertTrue(
            "ChatScreen message list scrolls my newest message into view (§55 F8)",
            chatScreen.contains("listState.scrollToItem(0)") &&
                chatScreen.contains("entry.message.senderId == myId")
        )

        // F3/F4/F5/F6/F7/F8 on the group surface.
        val groupScreen = stripCommentsAndStrings(
            File(root, "ui/groups/GroupChatScreen.kt").readText()
        )
        assertTrue(
            "GroupChatScreen send gates on blank + cap and drops recalled quotes (§55 F3/F6/F7)",
            groupScreen.contains("TextLimits.isEffectivelyBlank(text)") &&
                groupScreen.contains("TextLimits.overLimit(") &&
                groupScreen.contains("TextEnvelope.liveQuote(")
        )
        assertTrue(
            "Group mentions are keyed by userId and filtered by surviving name text (§55 F4)",
            groupScreen.contains("pendingMentions + (member.userId to name)") &&
                groupScreen.contains(".filterValues { name -> text.contains(")
        )
        assertTrue(
            "Mention picker refreshes its member list on open (§55 F5)",
            groupScreen.contains("LaunchedEffect(mentionPickerOpen)")
        )
        assertTrue(
            "Group message list scrolls my newest message into view (§55 F8)",
            groupScreen.contains("listState.scrollToItem(0)") &&
                groupScreen.contains("entry.message.senderId == myId")
        )

        // F7: the send pill does not light for zero-width-only text.
        val bubbles = stripCommentsAndStrings(
            File(root, "ui/chats/ChatBubbles.kt").readText()
        )
        assertTrue(
            "Send pill visibility uses the effectively-blank rule (§55 F7)",
            bubbles.contains("isEffectivelyBlank(input.text)")
        )

        // F6: the remaining text surfaces enforce their caps.
        val broadcast = stripCommentsAndStrings(
            File(root, "ui/contacts/BroadcastScreen.kt").readText()
        )
        val compose = stripCommentsAndStrings(
            File(root, "ui/discover/MomentsComposeScreen.kt").readText()
        )
        val moments = stripCommentsAndStrings(
            File(root, "ui/discover/MomentsScreen.kt").readText()
        )
        assertTrue(
            "Broadcast / moment post / moment comment enforce TextLimits caps (§55 F6)",
            broadcast.contains("TextLimits.overLimit(") &&
                compose.contains("TextLimits.overLimit(") &&
                compose.contains("TextLimits.MOMENT_MAX") &&
                moments.contains("TextLimits.overLimit(") &&
                moments.contains("TextLimits.COMMENT_MAX")
        )

        // F1: deleting a conversation clears its draft at all four
        // list spots (peer/group × swipe/menu). Since §99 the four
        // spots funnel through deleteConversation, so the draft
        // clear is pinned there once per side, and the four entry
        // points are pinned by their onRequestDelete() calls.
        val mainScreen = stripCommentsAndStrings(
            File(root, "ui/main/MainScreen.kt").readText()
        )
        assertTrue(
            "Conversation deletion clears the draft at all four spots (§55 F1)",
            occurrences(mainScreen, "app.drafts.setDraft(") == 2 &&
                mainScreen.contains("DraftLogic.peerKey(conv.summary.peerId)") &&
                mainScreen.contains("DraftLogic.groupKey(conv.summary.groupId)") &&
                occurrences(mainScreen, "onRequestDelete()") == 4
        )

        // F2: group removal clears the group draft via the hook.
        val groupRepo = stripCommentsAndStrings(
            File(root, "data/GroupRepository.kt").readText()
        )
        val appFile = stripCommentsAndStrings(
            File(root, "TuxunChatApp.kt").readText()
        )
        assertTrue(
            "clearLocalGroup fires onGroupCleared and the app wires it to drafts (§55 F2)",
            groupRepo.contains("var onGroupCleared") &&
                groupRepo.contains("onGroupCleared?.invoke(groupId)") &&
                appFile.contains("groups.onGroupCleared = ")
        )
    }

    @Test
    fun searchFixesStayWired() {
        val root = mainSourceRoot()

        // F4: one shared matching rule with width folding.
        val searchLogic = stripCommentsAndStrings(
            File(root, "data/SearchLogic.kt").readText()
        )
        assertTrue(
            "SearchLogic folds full/half width in one place (§56 F4)",
            searchLogic.contains("fun normalizeForSearch(") &&
                searchLogic.contains("normalizeForSearch(text).contains(") &&
                searchLogic.contains("normalizeForSearch(flat).indexOf(")
        )
        val friendsRepo = stripCommentsAndStrings(
            File(root, "data/FriendsRepository.kt").readText()
        )
        assertTrue(
            "People search folds the query before filtering (§56 F4)",
            friendsRepo.contains("SearchLogic.normalizeForSearch(rawQuery)")
        )
        val adminScreens = stripCommentsAndStrings(
            File(root, "ui/me/AdminSiteScreens.kt").readText()
        )
        assertTrue(
            "Admin user search uses the shared rule (§56 F4)",
            adminScreens.contains("SearchLogic.matches(row.username, q)") &&
                adminScreens.contains("SearchLogic.matches(row.shownTChatId, q)")
        )

        // F1/F2/F3/F5/F6/F7 on the global search page.
        val searchScreen = stripCommentsAndStrings(
            File(root, "ui/chats/SearchScreen.kt").readText()
        )
        assertTrue(
            "Global search never surfaces recalled one-to-one text (§56 F1)",
            searchScreen.contains("if (message.isRecalled) continue")
        )
        assertTrue(
            "Global search covers group records too (§56 F2)",
            searchScreen.contains("app.groupStore.messages.collectAsState()") &&
                searchScreen.contains("app.groups.decryptEnvelope(message)") &&
                searchScreen.contains("RecordRow.Group(")
        )
        assertTrue(
            "Record hits jump to the message via ChatJumpBus (§56 F3)",
            searchScreen.contains("ChatJumpBus.request(") &&
                searchScreen.contains("isGroup = false") &&
                searchScreen.contains("isGroup = true")
        )
        assertTrue(
            "Recent searches can be cleared from the page (§56 F5)",
            searchScreen.contains("app.settings.clearRecentSearches()")
        )
        assertTrue(
            "Record scan is debounced and cooperatively cancellable (§56 F6)",
            searchScreen.contains("delay(200)") &&
                searchScreen.contains("currentCoroutineContext().ensureActive()")
        )
        assertTrue(
            "Records of ex-friends stay searchable via topped-up profiles (§56 F7)",
            searchScreen.contains("extraProfiles") &&
                searchScreen.contains("friendsById + extraProfiles")
        )

        // F5: the store side of clearing.
        val settingsStore = stripCommentsAndStrings(
            File(root, "settings/SettingsStore.kt").readText()
        )
        assertTrue(
            "SettingsStore can clear recent searches (§56 F5)",
            settingsStore.contains("fun clearRecentSearches()") &&
                settingsStore.contains("it.remove(recentSearchesKey())")
        )
    }

    /**
     * §57 guard: the call signaling / state-machine fixes stay wired —
     * bounded ringing, caller-only "ended" rows, duplicate-invite and
     * glare handling, the cancel/accept race window, account-change
     * teardown, controller-owned toggles and the kept-awake call page.
     */
    @Test
    fun callStateMachineFixesStayWired() {
        val root = mainSourceRoot()

        // The three pure policies exist in one Android-free file.
        val callLogic = stripCommentsAndStrings(
            File(root, "data/CallLogic.kt").readText()
        )
        assertTrue(
            "CallLogic holds the three §57 policies",
            callLogic.contains("object CallTimeoutPolicy") &&
                callLogic.contains("object CallGlarePolicy") &&
                callLogic.contains("object CallRacePolicy") &&
                callLogic.contains("RING_TIMEOUT_MS: Long = 60_000L")
        )

        val controller = stripCommentsAndStrings(
            File(root, "data/CallController.kt").readText()
        )
        assertTrue(
            "Ringing is armed through the timeout policy (§57 F1)",
            controller.contains("fun armRingTimeout()") &&
                controller.contains("CallTimeoutPolicy.appliesTo(") &&
                controller.contains("CallTimeoutPolicy.RING_TIMEOUT_MS")
        )
        assertTrue(
            "The caller side is tracked for single-sided logging (§57 F2)",
            controller.contains("private var iAmCaller: Boolean = false") &&
                controller.contains("if (iAmCaller) {")
        )
        assertTrue(
            "Glare resolves through the yield policy (§57 F4)",
            controller.contains("CallGlarePolicy.yields(me, from)")
        )
        assertTrue(
            "A crossed cancel only ends a young call (§57 F5)",
            controller.contains("CallRacePolicy.cancelEndsYoungCall(")
        )
        assertTrue(
            "Signals claim the call's captured owner identity (§57 F6)",
            controller.contains("private var callOwnerId: String? = null") &&
                controller.contains("val me = callOwnerId ?: myId() ?: return") &&
                controller.contains("fun endForAccountChange()")
        )
        assertTrue(
            "The controller owns the three toggle truths (§57 F7)",
            controller.contains("val muted: StateFlow<Boolean> = _muted") &&
                controller.contains("val speakerOn: StateFlow<Boolean> = _speakerOn") &&
                controller.contains("val cameraOn: StateFlow<Boolean> = _cameraOn")
        )

        val app = stripCommentsAndStrings(
            File(root, "TuxunChatApp.kt").readText()
        )
        assertTrue(
            "Account changes end a live call before rebinding (§57 F6)",
            app.contains("callController.endForAccountChange()")
        )

        val callScreens = stripCommentsAndStrings(
            File(root, "ui/call/CallScreens.kt").readText()
        )
        assertTrue(
            "The in-call page reads the controller's toggles (§57 F7)",
            callScreens.contains("controller.muted.collectAsState()") &&
                callScreens.contains("controller.speakerOn.collectAsState()") &&
                callScreens.contains("controller.cameraOn.collectAsState()")
        )
        assertTrue(
            "The in-call page keeps the screen awake (§57 F8)",
            callScreens.contains("FLAG_KEEP_SCREEN_ON")
        )
    }

    /**
     * §58 guard: the multi-select alignment fixes stay wired — system
     * lines are classified out of the selection on both chat pages,
     * the selection prunes itself when a row stops being selectable,
     * the 100-row cap refuses with words, entering multi-select
     * closes the input panels, and the row tint animates.
     */
    @Test
    fun multiSelectAlignmentStaysWired() {
        val root = mainSourceRoot()

        val logic = stripCommentsAndStrings(
            File(root, "data/MultiSelectLogic.kt").readText()
        )
        assertTrue(
            "The selection cap is a named constant (§58.2)",
            logic.contains("const val MAX_SELECT = 100")
        )
        assertTrue(
            "The selection can prune itself (§58.3 F2)",
            logic.contains("fun prune(")
        )

        val chat = stripCommentsAndStrings(
            File(root, "ui/chats/ChatScreen.kt").readText()
        )
        assertTrue(
            "One-to-one rows are classified before they can be selected (§58.1)",
            chat.contains("systemTextIds") &&
                chat.contains("decoded.isPat || decoded.isCallLog") &&
                chat.contains("item.message.id in selectableIds")
        )
        assertTrue(
            "One-to-one selection prunes and caps (§58.2/§58.3 F2/F3)",
            chat.contains("MultiSelectLogic.prune(") &&
                chat.contains("MultiSelectLogic.atCap(selectedIds)")
        )
        assertTrue(
            "Entering one-to-one multi-select closes the panels (§58.3 F4)",
            chat.contains("attachOpen = false") &&
                chat.contains("emojiOpen = false")
        )

        val group = stripCommentsAndStrings(
            File(root, "ui/groups/GroupChatScreen.kt").readText()
        )
        assertTrue(
            "Group rows are classified before they can be selected (§58.1)",
            group.contains("systemTextIds") &&
                group.contains("app.groups.decryptEnvelope(message)") &&
                group.contains("item.message.id in selectableIds")
        )
        assertTrue(
            "Group selection prunes and caps (§58.2/§58.3 F2/F3)",
            group.contains("MultiSelectLogic.prune(") &&
                group.contains("MultiSelectLogic.atCap(selectedIds)")
        )
        assertTrue(
            "Entering group multi-select closes the panels (§58.3 F4)",
            group.contains("attachOpen = false") &&
                group.contains("emojiOpen = false")
        )

        val bubbles = stripCommentsAndStrings(
            File(root, "ui/chats/ChatBubbles.kt").readText()
        )
        assertTrue(
            "The selected-row tint animates (§58.3 F5)",
            bubbles.contains("val rowTint by") &&
                bubbles.contains("animateColorAsState(")
        )

        val resDir = File(root, "../../../../res").canonicalFile
        val zhCore = File(resDir, "values/strings_core.xml").readText()
        val enCore = File(resDir, "values-en/strings_core.xml").readText()
        assertTrue(
            "The cap message exists in both languages (§58.2)",
            zhCore.contains("name=\"chat_multi_limit\"") &&
                enCore.contains("name=\"chat_multi_limit\"")
        )
    }

    /**
     * v2.3.0 wiring guards (§59): the session package, the login
     * repair package, the item-21 copy sweep and the headline
     * feature joints must not silently fall out of the tree.
     */
    @Test
    fun v230WiringStaysInPlace() {
        val root = mainSourceRoot()

        // §59.21 session package: snapshot sync + persist-before-
        // switch + classified import, all wired from the app.
        val authRepo = File(root, "data/AuthRepository.kt").readText()
        assertTrue(
            "Snapshot sync watcher exists (§59.21)",
            authRepo.contains("startSessionSnapshotSync") &&
                authRepo.contains("updateSessionSnapshot")
        )
        assertTrue(
            "Switch persists the current session first (§59.21)",
            authRepo.contains("persistCurrentSessionSnapshot")
        )
        assertTrue(
            "Cold-start import is outcome-classified (§59.21)",
            authRepo.contains("tryImportSavedSession") &&
                authRepo.contains("SnapshotImportOutcome")
        )
        assertTrue(
            "The app starts the snapshot sync (§59.21)",
            File(root, "TuxunChatApp.kt").readText()
                .contains("startSessionSnapshotSync()")
        )

        // §59.23 login repair: legacy-domain fallback constant +
        // both classifiers on the login path.
        assertTrue(
            "Legacy auth domain constant exists (§59.23)",
            File(root, "util/Validation.kt").readText()
                .contains("LEGACY_AUTH_EMAIL_DOMAIN")
        )
        assertTrue(
            "Login uses the fallback + error classifiers (§59.23)",
            authRepo.contains("LoginFallbackLogic") &&
                authRepo.contains("LoginErrorLogic")
        )

        // §59.22: no user-facing string VALUE may say the old word
        // for the login name again (key names are internal).
        val resDir = File(root, "../../../../res").canonicalFile
        val stringTag = Regex(
            "<string name=\"[^\"]+\"[^>]*>(.*?)</string>",
            RegexOption.DOT_MATCHES_ALL
        )
        for (dirName in listOf("values", "values-en")) {
            val dir = File(resDir, dirName)
            val files = dir.listFiles { f -> f.name.endsWith(".xml") }
                ?: emptyArray()
            for (file in files) {
                for (match in stringTag.findAll(file.readText())) {
                    val value = match.groupValues[1]
                    assertTrue(
                        "No banned login-name word in values (§59.22): " +
                            file.name,
                        !value.contains("\u7528\u6237\u540d") &&
                            !value.contains("\u7528\u6236\u540d")
                    )
                    if (dirName == "values-en") {
                        assertTrue(
                            "No 'username' word in en values (§59.22): " +
                                file.name,
                            !Regex("\\busername\\b", RegexOption.IGNORE_CASE)
                                .containsMatchIn(value)
                        )
                    }
                }
            }
        }

        // §59 headline joints.
        assertTrue(
            "Spoiler ranges are trim-shifted before sending (§59.18)",
            File(root, "ui/chats/ChatScreen.kt").readText()
                .contains("shiftForTrimmedText")
        )
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "Main screen starts the watcher and lands friend codes (§59.5/11)",
            mainScreen.contains("interactionWatcher.start") &&
                mainScreen.contains("OpenFriendCodeBus")
        )
        assertTrue(
            "Friend codes are dual-generation (§59.11 addendum)",
            File(root, "util/QrContent.kt").readText().let {
                it.contains("friendCodeId") && it.contains("parseIdentifier")
            }
        )
        val manifest = File(root, "../../../../AndroidManifest.xml")
            .canonicalFile.readText()
        assertTrue(
            "Manifest carries the friend-code link + projection permission",
            manifest.contains("android:scheme=\"tuxunchat\"") &&
                manifest.contains("FOREGROUND_SERVICE_MEDIA_PROJECTION")
        )
    }

    /**
     * v2.3.1 wiring guards (§59.24): the short-video page's
     * joints — and above all the controlled WebView exception:
     * exactly ONE file in the whole app may touch a WebView, and
     * it must stay the video page's player.
     */
    @Test
    fun v231VideoWiringStaysInPlace() {
        val root = mainSourceRoot()

        // The controlled exception: WebView lives in the video
        // page and nowhere else (v2.2.21's zero-WebView finding
        // has exactly this one deliberate hole in it).
        val webViewFiles = mainKotlinFiles().filter { file ->
            stripCommentsAndStrings(file.readText()).contains("WebView")
        }.map { it.name }
        assertTrue(
            "Only the video page may touch a WebView (§59.24), found: $webViewFiles",
            webViewFiles == listOf("VideosScreen.kt")
        )

        val videosScreen = File(root, "ui/videos/VideosScreen.kt").readText()
        assertTrue(
            "The player refuses arbitrary navigation (§59.24; " +
                "the embed is loaded directly since §73 F4, with " +
                "the qualified Referer since §74.11)",
            videosScreen.contains("shouldOverrideUrlLoading") &&
                videosScreen.contains("VideoLinkLogic.embedUrl(videoId)") &&
                videosScreen.contains("VideoLinkLogic.embedHeaders()")
        )
        assertTrue(
            "The gate has all three landings (§59.24)",
            videosScreen.contains("GateState.UNREACHABLE") &&
                videosScreen.contains("GateState.ERROR") &&
                videosScreen.contains("GateState.FEED")
        )

        val videosRepo = File(root, "data/VideosRepository.kt").readText()
        assertTrue(
            "The probe is a real generate_204 request (§59.24)",
            videosRepo.contains("generate_204") &&
                videosRepo.contains("YoutubeProbeLogic.classify")
        )
        assertTrue(
            "The feed reads the v15 link table (§59.24)",
            videosRepo.contains("shared_videos") &&
                File(root, "data/Models.kt").readText()
                    .contains("data class SharedVideo")
        )
        assertTrue(
            "The app wires the videos repository (§59.24)",
            File(root, "TuxunChatApp.kt").readText()
                .contains("videos = com.tuxunchat.android.data.VideosRepository()")
        )

        val mainActivity = File(root, "MainActivity.kt").readText()
        assertTrue(
            "Route + share-intake wiring (§59.24)",
            mainActivity.contains("composable(\"videos\")") &&
                mainActivity.contains("Intent.ACTION_SEND") &&
                mainActivity.contains("SharedVideoBus")
        )
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "Discover entry + bus navigation (§59.24)",
            mainScreen.contains("onOpenVideos") &&
                mainScreen.contains("videos_entry_sub")
        )
        val manifest = File(root, "../../../../AndroidManifest.xml")
            .canonicalFile.readText()
        assertTrue(
            "Manifest carries the SEND share target (§59.24)",
            manifest.contains("android.intent.action.SEND") &&
                manifest.contains("text/plain")
        )

        // The blocked-page copy speaks facts only: the zh strings
        // must never claim to know where the user is.
        val resDir = File(root, "../../../../res").canonicalFile
        val zhVideos = File(resDir, "values/strings_v231.xml").readText()
        val enVideos = File(resDir, "values-en/strings_v231.xml").readText()
        assertTrue(
            "Blocked copy never guesses the user's location (§59.24)",
            !zhVideos.contains("你位于") && !zhVideos.contains("你在大陆") &&
                !enVideos.contains("you are in China") &&
                zhVideos.contains("name=\"videos_blocked_title\"") &&
                enVideos.contains("name=\"videos_blocked_title\"")
        )
    }

    /**
     * v2.3.2 wiring guards (§59.25): channel subscriptions stay a
     * purely local feature — the puller never writes the shared
     * table, never touches a WebView, the store is per-account and
     * registered for account removal, and the feed page carries
     * the entry points and the source tag.
     */
    @Test
    fun v232SubscriptionWiringStaysInPlace() {
        val root = mainSourceRoot()

        val subsRepo = File(root, "data/SubscriptionsRepository.kt").readText()
        assertTrue(
            "Subscriptions pull the official RSS feeds (§59.25)",
            subsRepo.contains("feeds/videos.xml") ||
                File(root, "util/ChannelSubLogic.kt").readText()
                    .contains("feeds/videos.xml")
        )
        assertTrue(
            "Subscriptions never write the shared table (§59.25)",
            !subsRepo.contains("shared_videos")
        )
        assertTrue(
            "The WebView exception does not grow (§59.25)",
            !subsRepo.contains("WebView") &&
                !File(root, "ui/videos/SubscriptionsScreen.kt").readText()
                    .contains("WebView")
        )

        assertTrue(
            "The subscription store is per-account and removable (§59.25)",
            File(root, "data/VideoSubscriptionsStore.kt").readText()
                .contains("video_subs_") &&
                File(root, "data/AccountScope.kt").readText()
                    .contains("video_subs_\$uid.json") &&
                File(root, "TuxunChatApp.kt").readText()
                    .contains("videoSubs.bindAccount(uid)")
        )

        val videosScreen = File(root, "ui/videos/VideosScreen.kt").readText()
        assertTrue(
            "Feed page: subscription entry, refresh and source tag (§59.25)",
            videosScreen.contains("onOpenSubscriptions") &&
                videosScreen.contains("subs_source_tag") &&
                videosScreen.contains("ChannelSubLogic.mergeOrder") &&
                videosScreen.contains("app.subscriptions.refresh")
        )
        assertTrue(
            "The gate still stands in front of any pulling (§59.25)",
            videosScreen.contains("GateState.FEED -> VideoFeed")
        )

        val mainActivity = File(root, "MainActivity.kt").readText()
        assertTrue(
            "Subscription management route is wired (§59.25)",
            mainActivity.contains("composable(\"video_subs\")") &&
                mainActivity.contains("SubscriptionsScreen")
        )
    }

    @Test
    fun v233_patrolFixesStayWired() {
        val root = mainSourceRoot()
        // F1: group burn counts from when I read, never from creation.
        assertTrue(
            "Group burn anchor + read stamp (§60 F1)",
            File(root, "data/GroupLogic.kt").readText()
                .contains("fun burnAnchorMs") &&
                File(root, "data/GroupStore.kt").readText()
                    .contains("burnSeenMs = atMs") &&
                File(root, "data/GroupRepository.kt").readText()
                    .contains("GroupLogic.burnExpired")
        )
        // F3: FLAG_SECURE has exactly one writer.
        assertTrue(
            "FLAG_SECURE single ownership (§60 F3)",
            File(root, "util/SecureWindowFlag.kt").exists() &&
                File(root, "MainActivity.kt").readText()
                    .contains("SecureWindowFlag.held") &&
                !File(root, "ui/chats/TempChatScreen.kt").readText()
                    .contains("FLAG_SECURE")
        )
        // F4/F5: temp rows stay out of ordinary surfaces and expire.
        assertTrue(
            "Temp rows contained and swept (§60 F4/F5)",
            File(root, "data/ChatLogic.kt").readText()
                .contains("it.tempId == null") &&
                File(root, "data/LocalChatStore.kt").readText()
                    .contains("sweepExpiredTempMessages") &&
                File(root, "ui/chats/SearchScreen.kt").readText()
                    .contains("message.tempId != null")
        )
        // F6: the temp room's menu is delete-only.
        assertTrue(
            "Temp room menu gating (§60 F6)",
            File(root, "ui/chats/ChatBubbles.kt").readText()
                .contains("tempRoom: Boolean") &&
                File(root, "ui/chats/TempChatScreen.kt").readText()
                    .contains("tempRoom = true")
        )
        // F9: the quota stamp is durable.
        assertTrue(
            "Quota auto-clean stamp persisted (§60 F9)",
            File(root, "data/MediaPolicyRepository.kt").readText()
                .contains("seedAutoCleanedStamp") &&
                File(root, "settings/SettingsStore.kt").readText()
                    .contains("media_autoclean_stamp_")
        )
        // F10: the media gate is shared by moments and broadcast.
        assertTrue(
            "Media gate shared (§60 F10)",
            File(root, "ui/discover/MomentsComposeScreen.kt").readText()
                .contains("mediaSendAllowed") &&
                File(root, "ui/contacts/BroadcastScreen.kt").readText()
                    .contains("mediaSendAllowed")
        )
        // F14: interaction notifications verify the parent is mine.
        assertTrue(
            "Interaction watcher checks parent authorship (§60 F14)",
            File(root, "data/InteractionWatcher.kt").readText()
                .contains("parentIsMine")
        )
        // F2: a wipe clears the pair's draft.
        assertTrue(
            "Wipe clears draft hook (§60 F2)",
            File(root, "data/ChatRepository.kt").readText()
                .contains("onConversationWiped") &&
                File(root, "TuxunChatApp.kt").readText()
                    .contains("chat.onConversationWiped")
        )
    }

    @Test
    fun v234_matrixFixesStayWired() {
        val root = mainSourceRoot()
        val viewer = File(root, "ui/chats/ImageViewer.kt").readText()
        // F1/F7: the viewer state has ONE write door and the
        // viewer itself holds FLAG_SECURE for secure images.
        assertTrue(
            "Image viewer single open() door + secure hold (§61 F1/F7)",
            viewer.contains("fun open(") &&
                viewer.contains("var secure: Boolean") &&
                viewer.contains("SecureWindowFlag.acquire(\"image-viewer\")") &&
                File(root, "ui/chats/ChatBubbles.kt").readText()
                    .contains("imageSecure = tempRoom")
        )
        val directWrite = Regex(
            "ImageViewerState\\.(bitmap|bytes|saveAllowed|title|secure)\\s*="
        )
        val offenders = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.name != "ImageViewer.kt" }
            .filter { directWrite.containsMatchIn(it.readText()) }
            .map { it.name }
            .toList()
        assertTrue(
            "No direct ImageViewerState field writes outside the viewer (§61 F7): $offenders",
            offenders.isEmpty()
        )
        // F2: the six truncation points ellipsize instead of clipping.
        assertTrue(
            "Ellipsis at the §61 F2 truncation points",
            File(root, "ui/chats/TempChatScreen.kt").readText()
                .contains("TextOverflow.Ellipsis") &&
                File(root, "ui/me/StatusScreens.kt").readText()
                    .contains("TextOverflow.Ellipsis") &&
                File(root, "ui/videos/VideosScreen.kt").readText()
                    .contains("TextOverflow.Ellipsis") &&
                File(root, "ui/chats/ChatHistoryScreen.kt").readText()
                    .contains("TextOverflow.Ellipsis") &&
                File(root, "ui/groups/GroupManageScreens.kt").readText()
                    .contains("TextOverflow.Ellipsis") &&
                File(root, "ui/groups/GroupChatScreen.kt").readText()
                    .contains("TextOverflow.Ellipsis")
        )
        // F3: the status duration chips wrap.
        assertTrue(
            "Status duration chips flow (§61 F3)",
            File(root, "ui/me/StatusScreens.kt").readText()
                .contains("FlowRow(")
        )
        // F4: the video explanation page scrolls.
        assertTrue(
            "Video blocked page scrolls (§61 F4)",
            File(root, "ui/videos/VideosScreen.kt").readText()
                .contains("verticalScroll(")
        )
        // F5: the multi-select bar divides its width evenly.
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        val barRegion = bubbles.substringAfter("fun MultiSelectBar")
            .substringBefore("fun VoiceBubbleContent")
        assertTrue(
            "Multi-select bar equal-share column buttons (§61 F5)",
            barRegion.contains("weight(1f)") &&
                !barRegion.contains("Arrangement.SpaceEvenly")
        )
        // F6: the call layout counts the share button.
        assertTrue(
            "Call button count includes screen share (§61 F6)",
            File(root, "util/CallButtonLayout.kt").readText()
                .contains("if (video) 5 else 3")
        )
        // §60 leftover: the plural dead read is gone, the
        // singular live one stays.
        val statusRepo = File(root, "data/StatusRepository.kt").readText()
        assertTrue(
            "statusesOf dead code removed, statusOf stays (§61)",
            !statusRepo.contains("fun statusesOf") &&
                statusRepo.contains("fun statusOf")
        )
    }

    @Test
    fun v235_syncIntegrityFixesStayWired() {
        val root = mainSourceRoot()
        val chatRepo = File(root, "data/ChatRepository.kt").readText()
        val groupRepo = File(root, "data/GroupRepository.kt").readText()
        // F1: temp rows stay out of the badge, the ordinary
        // markRead and the notification path; the room stamps
        // its own rows through its own door.
        val badgeRegion = File(root, "data/ChatLogic.kt").readText()
            .substringAfter("fun totalUnreadBadge")
            .substringBefore("fun unreadFor")
        assertTrue(
            "Badge leaves temp rows out (§62 F1)",
            badgeRegion.contains("tempId")
        )
        assertTrue(
            "Temp rows: own read door, no ordinary leaks (§62 F1)",
            chatRepo.contains("fun markTempRoomRead") &&
                chatRepo.contains("it.tempId == null") &&
                chatRepo.contains("if (row.tempId != null) return") &&
                File(root, "ui/chats/TempChatScreen.kt").readText()
                    .contains("markTempRoomRead(roomId, pid)")
        )
        // F2: the wipe barrier is the server's stamp, read back.
        assertTrue(
            "Wipe barrier read back from the server (§62 F2)",
            chatRepo.contains("readWipeStampMs(client, me, peerId)") &&
                chatRepo.contains("fun readWipeStampMs")
        )
        // F3: refreshes never publish across an account switch.
        val refreshRegion = groupRepo.substringAfter("suspend fun refreshMyGroups")
            .substringBefore("fun groupById")
        assertTrue(
            "Group/temp refresh ownership gates (§62 F3)",
            refreshRegion.contains("SyncOwnership.isCurrent") &&
                File(root, "data/TempRepository.kt").readText()
                    .contains("SyncOwnership.isCurrent(me, AccountScope.currentUid)")
        )
        // F4: the interaction watcher re-checks its binding at
        // the last moment before notifying.
        assertTrue(
            "Interaction watcher still-watching check (§62 F4)",
            File(root, "data/InteractionWatcher.kt").readText()
                .contains("stillWatching(me)")
        )
        // F5: a 1:1 retry reads back before it inserts.
        val retryRegion = chatRepo.substringAfter("suspend fun retrySend")
            .substringBefore("private fun attachmentPaths")
        assertTrue(
            "Retry reads back before inserting (§62 F5)",
            retryRegion.contains("findLandedRow(client, local)") &&
                retryRegion.indexOf("findLandedRow(client, local)") <
                retryRegion.indexOf("insertAndSwap(client")
        )
        // F6: the forward picker remembers landed pairs.
        assertTrue(
            "Forward picker completed pairs (§62 F6)",
            File(root, "ui/chats/ForwardPickerScreen.kt").readText()
                .contains("completedPairs")
        )
        // F7: both outbox flushes may skip a permanently
        // rejected row; the group side classifies its failures
        // with the shared classifier.
        assertTrue(
            "Outbox permanent-failure skip, both stores (§62 F7)",
            File(root, "data/OutboxLogic.kt").readText()
                .contains("fun maySkipFailedRow") &&
                chatRepo.contains("OutboxLogic.maySkipFailedRow(lastSendFailure)") &&
                groupRepo.contains("OutboxLogic.maySkipFailedRow(lastSendFailureKind)") &&
                groupRepo.contains("SendFailureLogic.classify")
        )
    }

    @Test
    fun v236_backupAndStoreIntegrityFixesStayWired() {
        val root = mainSourceRoot()
        // F1: the reminders store follows the same storage spec
        // as every other store — atomic writes, corrupt evidence
        // preserved, recovery announced under its own label.
        val reminders = File(root, "data/Reminders.kt").readText()
        assertTrue(
            "Reminders store: atomic write + corrupt recovery (§63 F1)",
            reminders.contains("AtomicFiles.writeTextAtomic(") &&
                reminders.contains("AtomicFiles.preserveCorrupt(file)") &&
                reminders.contains("StoreRecovery.REMINDERS") &&
                File(root, "util/StoreRecovery.kt").readText()
                    .contains("const val REMINDERS = \"reminders\"") &&
                File(root, "MainActivity.kt").readText()
                    .contains("StoreRecovery.REMINDERS to R.string.recovery_item_reminders")
        )
        // F2: temp-room rows stay out of both exports.
        assertTrue(
            "Temp rows out of both exports (§63 F2)",
            File(root, "data/DataDestroy.kt").readText()
                .contains("message.tempId == null") &&
                File(root, "data/ChatExporter.kt").readText()
                    .contains("filter { it.tempId == null }")
        )
        // F3: status local copies live per account and are
        // removed with the account.
        assertTrue(
            "Status local copies per account (§63 F3)",
            File(root, "data/StatusRepository.kt").readText()
                .contains("\"status_local_\$uid\"") &&
                File(root, "data/AccountScope.kt").readText()
                    .contains("\"status_local_\$uid\"")
        )
        // F4: account removal takes the corrupt/temp siblings
        // and the cloud-backup bookkeeping with it.
        val scope = File(root, "data/AccountScope.kt").readText()
        assertTrue(
            "Removal clears siblings + cloud-backup prefs (§63 F4)",
            scope.contains("\"\$name.corrupt\"") &&
                scope.contains("\"\$name.tmp\"") &&
                File(root, "ui/me/DataTransfer.kt").readText()
                    .contains("fun clearCloudBackupPrefs") &&
                File(root, "ui/me/MeScreens.kt").readText()
                    .contains("clearCloudBackupPrefs(app, target.uid)") &&
                File(root, "MainActivity.kt").readText()
                    .contains("clearCloudBackupPrefs(")
        )
        // F5: the storage row counts favorites and stickers.
        val sizesRegion = File(root, "ui/me/MeScreens.kt").readText()
            .substringAfter("private fun storageSizes")
            .substringBefore("private fun clearCache")
        assertTrue(
            "Storage sizes include favorites + stickers (§63 F5)",
            sizesRegion.contains("favorites_\$uid") &&
                sizesRegion.contains("stickers_\$uid")
        )
    }

    @Test
    fun v237_performanceFixesStayWired() {
        val root = mainSourceRoot()
        // F1: video covers/avatars decode through the shared
        // bounded ruler and sit in a byte-bounded cache — no raw
        // stream decode anywhere in the videos surface.
        val videos = File(root, "ui/videos/VideosScreen.kt").readText()
        assertTrue(
            "Video covers: bounded decode + byte cache (§64 F1)",
            videos.contains(".decodeBounded(it, 1024)") &&
                videos.contains("readCapped(stream, MAX_COVER_BYTES)") &&
                videos.contains(
                    "override fun sizeOf(key: String, value: ImageBitmap): Int"
                ) &&
                !videos.contains("BitmapFactory.decodeStream")
        )
        // F2: the spoiler shimmer is frame-driven (no wall-clock
        // delay loop) and the per-character rect walk happens
        // once per layout, inside the memoized call.
        val spoiler = File(root, "util/Spoiler.kt").readText()
        assertTrue(
            "Spoiler: frame clock + memoized rects (§64 F2)",
            spoiler.contains("withFrameMillis") &&
                spoiler.contains("remember(result, safeRanges)") &&
                !spoiler.contains("System.currentTimeMillis()") &&
                spoiler.split("segmentRects(result, safeRanges)").size - 1 == 1
        )
        // F3: both stores expose the one-persist batch delete
        // and both burn sweeps use it inside a Default hop.
        assertTrue(
            "Stores: batch delete exists (§64 F3)",
            File(root, "data/LocalChatStore.kt").readText()
                .contains("suspend fun deleteLocalMany(ids: Set<String>)") &&
                File(root, "data/GroupStore.kt").readText()
                    .contains("suspend fun deleteLocalMany(ids: Set<String>)")
        )
        val chatSweep = File(root, "data/ChatRepository.kt").readText()
            .substringAfter("suspend fun sweepBurns()").take(2600)
        assertTrue(
            "1:1 burn sweep: batched + off main (§64 F3)",
            chatSweep.contains("store.deleteLocalMany(") &&
                chatSweep.contains("withContext(Dispatchers.Default)")
        )
        val groupSweep = File(root, "data/GroupRepository.kt").readText()
            .substringAfter("suspend fun sweepGroupBurns()").take(2200)
        assertTrue(
            "Group burn sweep: batched + off main (§64 F3)",
            groupSweep.contains("store.deleteLocalMany(") &&
                groupSweep.contains("withContext(Dispatchers.Default)")
        )
        // F4: the files/history thumbnails use the bounded
        // decode, not the fixed-sample decode.
        assertTrue(
            "Files/history thumbs: bounded decode (§64 F4)",
            File(root, "ui/chats/ChatFilesScreen.kt").readText()
                .contains("decodeBounded(it, 512)") &&
                !File(root, "ui/chats/ChatFilesScreen.kt").readText()
                    .contains("inSampleSize = 4") &&
                File(root, "ui/chats/ChatHistoryScreen.kt").readText()
                    .contains("decodeBounded(it, 512)") &&
                !File(root, "ui/chats/ChatHistoryScreen.kt").readText()
                    .contains("inSampleSize = 4")
        )
    }

    /**
     * §65 (v2.3.8, security & privacy patrol II): the temp-room
     * media stay out of the chat-files list, the video player's
     * web store cannot accumulate tracking residue, and the
     * screen-share auto-pause table covers the banks the design
     * card promised — all wired, none regressable.
     */
    @Test
    fun v238_securityPatrolTwoFixesStayWired() {
        val root = mainSourceRoot()
        // F1: the 1:1 chat-files list filters temp rows at the
        // data entry, like the history screen always did — a
        // room image must never reach this list's save-friendly
        // viewer.
        assertTrue(
            "Chat files: temp rows filtered (§65 F1)",
            File(root, "ui/chats/ChatFilesScreen.kt").readText()
                .contains("it.tempId == null")
        )
        // F2: the embed is the privacy-enhanced host, mixed
        // content is refused explicitly, and the residue cleaner
        // is real and called from the player, the sign-in gate
        // and the saved-account removal. §73 F4 revised the
        // cookie mechanism: first-party cookies are allowed for
        // the session (the total refusal could stall the player
        // silently), third-party cookies stay refused, and the
        // destroy-time wipe is what keeps the privacy promise.
        val videoLinkLogic = File(root, "util/VideoLinkLogic.kt").readText()
        assertTrue(
            "Embed URL: nocookie host only (§65 F2)",
            videoLinkLogic.contains(
                "\"https://www.youtube-nocookie.com/embed/\$videoId\""
            ) &&
                !videoLinkLogic.contains(
                    "\"https://www.youtube.com/embed/\$videoId\""
                )
        )
        val videos = File(root, "ui/videos/VideosScreen.kt").readText()
        assertTrue(
            "Player: session cookies only + mixed content refused (§65 F2, §73 F4)",
            videos.contains("setAcceptCookie(true)") &&
                videos.contains("setAcceptThirdPartyCookies(this, false)") &&
                videos.contains("MIXED_CONTENT_NEVER_ALLOW") &&
                videos.contains("PlayerDataCleaner.clear(context)")
        )
        val cleaner = File(root, "util/PlayerDataCleaner.kt").readText()
        assertTrue(
            "Player residue cleaner: cookies + DOM storage (§65 F2)",
            cleaner.contains("removeAllCookies") &&
                cleaner.contains("deleteAllData")
        )
        assertTrue(
            "Residue swept at the gate and at account removal (§65 F2)",
            File(root, "MainActivity.kt").readText()
                .contains("PlayerDataCleaner.clear(context)") &&
                File(root, "ui/me/MeScreens.kt").readText()
                    .contains("PlayerDataCleaner.clear(app)")
        )
        // F3: the share service delegates foreground matching
        // to the tested logic table (exact names + bank
        // namespaces); the old four-entry set is gone.
        val shareService = File(root, "data/ScreenShareService.kt").readText()
        assertTrue(
            "Screen share: payment matching delegated (§65 F3)",
            shareService.contains("PaymentForegroundLogic") &&
                shareService.contains(".isPaymentApp(foreground)") &&
                !shareService.contains("PAYMENT_PACKAGES")
        )
        val paymentLogic =
            File(root, "util/PaymentForegroundLogic.kt").readText()
        assertTrue(
            "Payment table: originals + bank namespaces (§65 F3)",
            paymentLogic.contains("com.eg.android.AlipayGphone") &&
                paymentLogic.contains("com.tencent.mm") &&
                paymentLogic.contains("\"cmb.pb\"") &&
                paymentLogic.contains("\"com.bankcomm.\"") &&
                paymentLogic.contains("\"com.chinamworld.\"")
        )
    }

    /**
     * §66 (v2.3.9, notification patrol II): a two-way wipe
     * retires the conversation's notification on both the
     * initiator and the sync side, reminder alarms follow the
     * account (cancel/reschedule at binding, owner-stamped
     * rows and intents), and interaction notifications can be
     * retired where their content is seen — all wired, none
     * regressable.
     */
    @Test
    fun v239_notificationPatrolTwoFixesStayWired() {
        val root = mainSourceRoot()
        // F1: both wipe paths cancel the peer's notification —
        // the initiator's own call and the isNew branch of the
        // sync applier (four cancelFor call sites in total:
        // open, mark-read, and the two wipe paths).
        val chatRepo = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "Wipe: initiator cancels the notification (§66 F1)",
            chatRepo.contains("notifier?.cancelFor(peerId)") &&
                chatRepo.contains("notifier?.cancelFor(peer)") &&
                chatRepo.split("cancelFor(").size - 1 >= 4
        )
        // F2: the scheduler can cancel and re-arm, rows and
        // intents carry the owner, and account binding moves
        // the alarms with the account.
        val reminders = File(root, "data/Reminders.kt").readText()
        assertTrue(
            "Reminders: owner field + cancel/reschedule (§66 F2)",
            reminders.contains("val ownerId: String? = null") &&
                reminders.contains(
                    "fun cancel(context: Context, reminder: MessageReminder)"
                ) &&
                reminders.contains(
                    "fun cancelAll(context: Context, reminders: List<MessageReminder>)"
                ) &&
                reminders.contains(
                    "fun rescheduleAll(context: Context, reminders: List<MessageReminder>)"
                )
        )
        assertTrue(
            "Reminder receiver: owner-stamped (§66 F2)",
            File(root, "data/ReminderReceiver.kt").readText()
                .contains("EXTRA_OWNER")
        )
        val appFile = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "Reminder alarms follow account binding (§66 F2)",
            appFile.contains(
                "ReminderScheduler.cancelAll(this, reminders.all())"
            ) &&
                appFile.contains(
                    "ReminderScheduler.rescheduleAll(this, reminders.all())"
                )
        )
        // F3: the interaction notifier can cancel, and the
        // four seen-points retire their kinds.
        assertTrue(
            "Interaction notifier: cancel exists (§66 F3)",
            File(root, "util/InteractionNotifier.kt").readText()
                .contains("fun cancel(kind: Kind, actorId: String)")
        )
        val newFriends =
            File(root, "ui/contacts/NewFriendsScreen.kt").readText()
        val friendProfile =
            File(root, "ui/contacts/FriendProfileScreen.kt").readText()
        assertTrue(
            "Friend requests: retired where seen/handled (§66 F3)",
            newFriends.contains("interactionNotifier.cancel(") &&
                newFriends.contains("Kind.FRIEND_REQUEST") &&
                friendProfile.contains("interactionNotifier.cancel(") &&
                friendProfile.contains("Kind.FRIEND_REQUEST")
        )
        val momentsInbox =
            File(root, "ui/discover/MomentsInteractionsScreen.kt").readText()
        assertTrue(
            "Moment interactions: retired with the watermark (§66 F3)",
            momentsInbox.contains("interactionNotifier.cancel(") &&
                momentsInbox.contains("Kind.MOMENT_LIKE") &&
                momentsInbox.contains("Kind.MOMENT_COMMENT")
        )
        assertTrue(
            "Status interactions: retired when viewed (§66 F3)",
            File(root, "ui/me/StatusScreens.kt").readText()
                .contains("interactionNotifier.cancel(") &&
                File(root, "ui/me/StatusScreens.kt").readText()
                    .contains("Kind.STATUS_LIKE") &&
                File(root, "ui/me/StatusScreens.kt").readText()
                    .contains("Kind.STATUS_COMMENT")
        )
    }

    /**
     * §67 (v2.3.10, owner-reported deep-dive): the 42501
     * classification reaches the status/profile/video writers,
     * spoiler bodies are masked on every outside surface, the
     * shimmer math is continuous, the video probe demands a
     * real 204, the tab survives disposal, undecryptable is
     * only claimed after a completed fetch, the pop pair
     * springs and scales, and the TChatID prints once.
     */
    @Test
    fun v2310_ownerReportFixesStayWired() {
        val root = mainSourceRoot()
        // F1/F2/F5: permission-denied is classified by code on
        // all three writers the grants gap hit.
        assertTrue(
            "Status publish: 42501 classified (§67 F1)",
            File(root, "data/StatusRepository.kt").readText()
                .contains("MomentsLogic.isPermissionDenied(rest?.error, text)") &&
                File(root, "data/StatusRepository.kt").readText()
                    .contains("R.string.status_publish_permission")
        )
        assertTrue(
            "Profile saves: 42501 classified (§67 F2)",
            File(root, "data/ProfileRepository.kt").readText()
                .contains("MomentsLogic.isPermissionDenied(rest?.error, text)") &&
                File(root, "data/ProfileRepository.kt").readText()
                    .contains("R.string.profile_save_permission")
        )
        val videosRepo = File(root, "data/VideosRepository.kt").readText()
        assertTrue(
            "Video feed: 42501 is server-not-ready (§67 F5)",
            videosRepo.contains("MomentsLogic.isPermissionDenied(rest?.error, text)")
        )
        assertTrue(
            "Video probe: only a real 204 passes (§67 F5)",
            File(root, "util/VideoLinkLogic.kt").readText()
                .contains("httpCode == 204")
        )
        assertTrue(
            "Video top bar: actions only over a loaded feed (§67 F5)",
            File(root, "ui/videos/VideosScreen.kt").readText()
                .contains("gate == GateState.FEED && feedLoaded")
        )
        // F3: the mask on every outside surface.
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "List preview: spoiler branch (§67 F3)",
            mainScreen.contains("decoded?.hasSpoiler == true") &&
                mainScreen.contains("R.string.chat_spoiler_preview")
        )
        val envelope = File(root, "data/TextEnvelope.kt").readText()
        assertTrue(
            "Envelope: masked summary + range codec (§67 F3)",
            envelope.contains("fun previewSummary(mask: String)") &&
                envelope.contains("fun encodeRangeList(") &&
                envelope.contains("fun parseRangeList(")
        )
        assertTrue(
            "Quotes: spoiler snapshots masked (§67 F3)",
            File(root, "ui/chats/ChatBubbles.kt").readText()
                .contains("hasSpoiler = decoded?.hasSpoiler == true") &&
                File(root, "ui/groups/GroupChatScreen.kt").readText()
                    .contains("hasSpoiler = decoded?.hasSpoiler == true")
        )
        assertTrue(
            "Search: hits carry the masked summary (§67 F3)",
            File(root, "ui/chats/SearchScreen.kt").readText()
                .contains("previewSummary(spoilerMask)")
        )
        assertTrue(
            "Forwarding: ranges ride along (§67 F3)",
            File(root, "data/Forwarder.kt").readText()
                .contains("decoded.spoilerRanges")
        )
        assertTrue(
            "Favorites: ranges stored + covered render (§67 F3)",
            File(root, "data/Favorites.kt").readText()
                .contains("val spoiler: String = \"\"") &&
                File(root, "ui/me/FavoritesScreen.kt").readText()
                    .contains("parseRangeList(entry.spoiler)")
        )
        // F4: continuous shimmer math, no stepped clock.
        // §74.5 re-pin: the single global phase is GONE — each
        // particle now runs its own seed-derived period through
        // alphaAt/driftXAt/driftYAt, the field step widened, and
        // the reveal cross-fades through the smoothstep curves.
        // The guard pins the new mechanism, not the old call.
        val spoiler = File(root, "util/Spoiler.kt").readText()
        assertTrue(
            "Spoiler motion: per-particle continuous phases (§67 F4, §74.5)",
            spoiler.contains("object SpoilerMath") &&
                spoiler.contains("SpoilerMath.alphaAt(tick, particle.seedB)") &&
                spoiler.contains("SpoilerMath.driftXAt(tick, particle.seedC)") &&
                spoiler.contains("const val FIELD_STEP_DP = 3.9f") &&
                spoiler.contains("SpoilerMath.revealTextAlpha(p)") &&
                !spoiler.contains("SpoilerMath.phase(tick)") &&
                !spoiler.contains("tick / 90") &&
                !spoiler.contains("frameMs / 66")
        )
        // F6: the tab survives the destination being disposed.
        assertTrue(
            "Main tabs: saveable state (§67 F6)",
            mainScreen.contains(
                "var tab by androidx.compose.runtime.saveable.rememberSaveable"
            )
        )
        // F7: attempted-fetch bookkeeping + honest pending.
        assertTrue(
            "Conversation rows: pending until attempted (§67 F7)",
            mainScreen.contains("attemptedProfileIds") &&
                mainScreen.contains("(peerKey != null || !peerAttempted)")
        )
        // F8: the shared pop pair springs and scales. §73 F5
        // enlarged the shrink (0.93 → 0.90) and softened the
        // spring (damping 0.86 → 0.90).
        val mainActivity = File(root, "MainActivity.kt").readText()
        assertTrue(
            "Nav motion: spring pop + scale + scrim (§67 F8, §73 F5)",
            mainActivity.contains("scaleOut(") &&
                mainActivity.contains("StiffnessMediumLow") &&
                mainActivity.contains("targetScale = 0.90f") &&
                mainActivity.contains("targetAlpha = 0.88f")
        )
        // F9: one TChatID line; cards snapshot the TChatID.
        assertTrue(
            "Friend profile: single TChatID line (§67 F9)",
            !File(root, "ui/contacts/FriendProfileScreen.kt").readText()
                .contains("me_username_line")
        )
        assertTrue(
            "Contact cards: TChatID snapshot (§67 F9)",
            File(root, "ui/chats/ChatScreen.kt").readText()
                .contains("username = target.shownTChatId") &&
                File(root, "ui/groups/GroupChatScreen.kt").readText()
                    .contains("username = friend.shownTChatId")
        )
    }

    /**
     * §68 (v2.3.11, backend write-surface patrol): every write
     * surface classifies failures with the one shared ruler, a
     * 42501 is never again a "not upgraded" page state on the
     * moments/groups writers, the quota stamp reports its result
     * and keeps a persisted local mirror, and the status sheet
     * answers failed likes/comments/clears instead of swallowing
     * them.
     */
    @Test
    fun v2311_writeSurfacePatrolStaysWired() {
        val root = mainSourceRoot()
        val momentsRepo = File(root, "data/MomentsRepository.kt").readText()
        val groupRepo = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "Moments writes: shared ruler, 42501 is its own line (§68 F1)",
            momentsRepo.contains("WriteErrorKind.PERMISSION_DENIED") &&
                momentsRepo.contains("R.string.write_permission_denied") &&
                !momentsRepo.contains("MomentsLogic.isPermissionDenied")
        )
        assertTrue(
            "Group writes: shared ruler, 42501 is its own line (§68 F1)",
            groupRepo.contains("WriteErrorKind.PERMISSION_DENIED") &&
                groupRepo.contains("R.string.write_permission_denied") &&
                !groupRepo.contains("MomentsLogic.isPermissionDenied")
        )
        assertTrue(
            "Group admin calls: shared network ruler (§68 F1)",
            groupRepo.contains("NetErrorLogic.isNetworkError(e)")
        )
        assertTrue(
            "Moment publish: post fallback, not the comment one (§68 F1)",
            momentsRepo.contains("R.string.moments_post_failed")
        )
        val profileRepo = File(root, "data/ProfileRepository.kt").readText()
        assertTrue(
            "Profile writes: shared network ruler (§68 F1)",
            profileRepo.contains("NetErrorLogic.isNetworkError(e)")
        )
        assertTrue(
            "Status publish: shared network ruler (§68 F1)",
            File(root, "data/StatusRepository.kt").readText()
                .contains("NetErrorLogic.isNetworkError(e)")
        )
        assertTrue(
            "Friends errors: 42501 judged by code too (§68 F1)",
            File(root, "data/FriendsRepository.kt").readText()
                .contains(
                    "MomentsLogic.isPermissionDenied((e as? RestException)?.error, raw)"
                )
        )
        // F2: the quota stamp reports and mirrors.
        assertTrue(
            "Quota stamp: reports its result (§68 F2)",
            profileRepo.contains(
                "suspend fun setMediaOverSince(iso: String?): Boolean"
            )
        )
        assertTrue(
            "Quota stamp: persisted local mirror (§68 F2)",
            File(root, "settings/SettingsStore.kt").readText()
                .contains("media_oversince_stamp_") &&
                File(root, "data/MediaPolicyRepository.kt").readText()
                    .contains("onOverSinceStamp") &&
                File(root, "data/MediaPolicyRepository.kt").readText()
                    .contains("seedOverSinceStamp")
        )
        // F3: the status sheet answers failures.
        val statusScreens = File(root, "ui/me/StatusScreens.kt").readText()
        assertTrue(
            "Status sheet: failed like/comment/clear speak up (§68 F3)",
            statusScreens.contains("R.string.status_interaction_failed") &&
                statusScreens.contains("R.string.status_clear_failed")
        )
    }

    /**
     * §69 (v2.3.12, short-video patrol): the gate reuses a fresh
     * REACHABLE verdict instead of re-probing on every entry,
     * the refresh button reloads the shared feed too, a refused
     * delete and a player page that never arrived both say so,
     * the player unmounts when the app leaves the foreground,
     * subscription pulls validate what they fetched before it
     * may replace a cache, a total-failure round does not stamp
     * the throttle, unsubscribed channels cannot resurrect via
     * an in-flight refresh, sharing is idempotent per video,
     * and a system share with nothing recognised still answers.
     */
    @Test
    fun v2312_videoPatrolStaysWired() {
        val root = mainSourceRoot()
        val videosScreen = File(root, "ui/videos/VideosScreen.kt").readText()
        assertTrue(
            "Gate: fresh REACHABLE verdict reused (§69 F1)",
            videosScreen.contains("VideoGateCache") &&
                videosScreen.contains("freshReachable") &&
                File(root, "util/VideoLinkLogic.kt").readText()
                    .contains("object VideoGateCache")
        )
        assertTrue(
            "Refresh button: shared feed reloads too (§69 F2)",
            videosScreen.contains("load()\n            doRefresh(manual = true)")
        )
        assertTrue(
            "Delete: a refused delete speaks up (§69 F3)",
            videosScreen.contains("R.string.videos_delete_failed")
        )
        assertTrue(
            "Player: backgrounding unmounts it (§69 F8)",
            videosScreen.contains("Lifecycle.Event.ON_PAUSE")
        )
        assertTrue(
            "Player: a page that never arrived says so (§69 F9)",
            videosScreen.contains("R.string.videos_play_failed") &&
                videosScreen.contains("onReceivedError")
        )
        val subsRepo = File(root, "data/SubscriptionsRepository.kt").readText()
        assertTrue(
            "Subscriptions: unusable documents count as failed pulls (§69 F4)",
            subsRepo.contains("ChannelSubLogic.isUsableFeed") &&
                File(root, "util/ChannelSubLogic.kt").readText()
                    .contains("fun isUsableFeed")
        )
        assertTrue(
            "Subscriptions: bounded body reads (§69 F7)",
            subsRepo.contains("MAX_FEED_BYTES")
        )
        val subsStore = File(root, "data/VideoSubscriptionsStore.kt").readText()
        assertTrue(
            "Subscriptions: throttle stamp is caller-decided (§69 F5)",
            subsStore.contains("stampMs")
        )
        assertTrue(
            "Subscriptions: in-flight refresh cannot resurrect an unsubscribed channel (§69 F6)",
            subsStore.contains("freshLive")
        )
        assertTrue(
            "Sharing: idempotent per (author, video) (§69 F11)",
            File(root, "data/VideosRepository.kt").readText()
                .contains("alreadyMine")
        )
        assertTrue(
            "Intake: an unrecognised system share still answers (§69 F10)",
            File(root, "MainActivity.kt").readText()
                .contains("R.string.videos_unsupported_platform") &&
                File(root, "MainActivity.kt").readText()
                    .contains("R.string.videos_invalid_link")
        )
    }

    /**
     * §70 (v2.3.13, moments patrol II): the range mirror uses the
     * server's own calendar arithmetic, a spoiler post stays
     * covered in the interaction inbox, a reminder is summarised
     * as a reminder, the Discover dot counts other people's
     * newest, profile thumbnails get the client range layer too,
     * the remind picker lists accepted friends only, a failed
     * range save rolls back, and the compose page discloses the
     * 7-day media stay.
     */
    @Test
    fun v2313_momentsPatrolStaysWired() {
        val root = mainSourceRoot()
        val rangeLogic = File(root, "data/MomentsRangeLogic.kt").readText()
        assertTrue(
            "Range: calendar-month cutoff, strict like the server (§70 F1)",
            rangeLogic.contains("minusMonthsUtc") &&
                rangeLogic.contains("createdMs > cutoff")
        )
        val momentsLogic = File(root, "data/MomentsLogic.kt").readText()
        assertTrue(
            "Inbox: spoiler flag carried from the moment rows (§70 F2)",
            momentsLogic.contains("spoilers[like.momentId] == true") &&
                momentsLogic.contains("spoilers[comment.momentId] == true") &&
                momentsLogic.contains("momentSpoiler = moment.spoiler")
        )
        assertTrue(
            "Inbox: spoiler bodies masked (§70 F2)",
            File(root, "ui/discover/MomentsInteractionsScreen.kt").readText()
                .contains("R.string.moments_spoiler_preview")
        )
        assertTrue(
            "Feed summary: a reminder is a reminder (§70 F3)",
            File(root, "ui/discover/MomentsScreen.kt").readText()
                .contains("R.string.moments_summary_reminded")
        )
        val momentsRepo = File(root, "data/MomentsRepository.kt").readText()
        assertTrue(
            "Dot: latest means someone else's latest (§70 F4)",
            momentsRepo.contains("neq(\"author_id\"")
        )
        assertTrue(
            "Thumbnails: client range layer too (§70 F5)",
            momentsRepo.substringAfter("fun authorThumbPaths")
                .contains("MomentsRangeLogic.visible")
        )
        assertTrue(
            "Remind picker: accepted friends only (§70 F6)",
            File(root, "ui/discover/MomentsComposeScreen.kt").readText()
                .contains("Friendship.STATUS_ACCEPTED")
        )
        assertTrue(
            "Range setting: a failed save rolls back (§70 F8)",
            File(root, "ui/me/MeScreens.kt").readText()
                .contains("myRange = previousRange")
        )
        val resDir = File(root, "../../../../res").canonicalFile
        val zhCore = File(resDir, "values/strings_core.xml").readText()
        val enCore = File(resDir, "values-en/strings_core.xml").readText()
        assertTrue(
            "Compose note: the 7-day media stay is disclosed (§70 F7)",
            zhCore.contains("只留 7 天") && enCore.contains("for 7 days")
        )
    }

    /**
     * §71 guard: the call patrol round two stays wired — the
     * controller→UI outcome channel (§57's 留帳④, closed here),
     * the audio-call screen-share surface, the in-call notification
     * gate, the screen-capture resource teardown, the share
     * service's non-sticky life, the listen-setup race guard and
     * the call's audio focus.
     */
    @Test
    fun v2314_callPatrolTwoFixesStayWired() {
        val root = mainSourceRoot()

        val callLogic = stripCommentsAndStrings(
            File(root, "data/CallLogic.kt").readText()
        )
        assertTrue(
            "CallSdpLogic decides share liveness from the SDP (§71 F2)",
            callLogic.contains("object CallSdpLogic") &&
                callLogic.contains("fun hasActiveVideoSection(sdp: String): Boolean")
        )

        val controller = stripCommentsAndStrings(
            File(root, "data/CallController.kt").readText()
        )
        assertTrue(
            "The outcome channel exists (§71 F1)",
            controller.contains("val notices: SharedFlow<EndReason> = _notices") &&
                controller.contains("FAILED, DROPPED")
        )
        assertTrue(
            "Every notice landing is wired (§71 F1)",
            controller.contains("_notices.tryEmit(EndReason.REJECTED)") &&
                controller.contains("_notices.tryEmit(EndReason.BUSY)") &&
                controller.contains("_notices.tryEmit(EndReason.MISSED)") &&
                controller.contains("_notices.tryEmit(EndReason.FAILED)") &&
                controller.contains("_notices.tryEmit(EndReason.DROPPED)")
        )
        assertTrue(
            "Remote sharing has a controller truth (§71 F2)",
            controller.contains("val remoteSharing: StateFlow<Boolean> = _remoteSharing") &&
                controller.contains("CallSdpLogic.hasActiveVideoSection(sdp)")
        )
        assertTrue(
            "Screen capture resources all die with the share (§71 F4/F5)",
            controller.contains("private var screenTextureHelper: SurfaceTextureHelper? = null") &&
                controller.contains("fun stopScreenShare(teardown: Boolean = false)") &&
                controller.contains("stopScreenShare(teardown = true)")
        )
        assertTrue(
            "The share service doors close with the share (§71 F6)",
            controller.contains("ScreenShareService.onReady = null") &&
                controller.contains("ScreenShareService.onStopRequested = null") &&
                controller.contains("ScreenShareService.onPaymentForeground = null")
        )
        assertTrue(
            "The listen setup can be cancelled and re-checks its account (§71 F7)",
            controller.contains("private var listenSetupJob: Job? = null") &&
                controller.contains("listenSetupJob?.cancel()") &&
                controller.contains("if (listeningFor != me)")
        )
        assertTrue(
            "The call holds audio focus (§71 F8)",
            controller.contains("private var callFocusRequest: AudioFocusRequest? = null") &&
                controller.contains("AudioFocusRequest.Builder(") &&
                controller.contains("manager.abandonAudioFocusRequest(it)")
        )

        val service = stripCommentsAndStrings(
            File(root, "data/ScreenShareService.kt").readText()
        )
        assertTrue(
            "The share service never resurrects as a zombie (§71 F6)",
            !service.contains("START_STICKY")
        )

        val notifyRules = stripCommentsAndStrings(
            File(root, "util/ProfileLogic.kt").readText()
        )
        assertTrue(
            "Both notify rules carry the call gate (§71 F3)",
            notifyRules.contains("inCall: Boolean = false") &&
                notifyRules.contains("if (inCall) return false")
        )

        val chatRepo = stripCommentsAndStrings(
            File(root, "data/ChatRepository.kt").readText()
        )
        val groupRepo = stripCommentsAndStrings(
            File(root, "data/GroupRepository.kt").readText()
        )
        assertTrue(
            "Both repositories ask the call gate before popping (§71 F3)",
            chatRepo.contains("private val callActiveProvider: () -> Boolean = { false }") &&
                chatRepo.contains("inCall = callActiveProvider()") &&
                groupRepo.contains("private val callActiveProvider: () -> Boolean = { false }") &&
                groupRepo.contains("inCall = callActiveProvider()")
        )

        val app = stripCommentsAndStrings(
            File(root, "TuxunChatApp.kt").readText()
        )
        assertTrue(
            "The app wires the call gate into both repositories (§71 F3)",
            app.contains("callActiveProvider = {")
        )

        val callScreens = stripCommentsAndStrings(
            File(root, "ui/call/CallScreens.kt").readText()
        )
        assertTrue(
            "The call host speaks the outcomes (§71 F1)",
            callScreens.contains("app.callController.notices.collect")
        )
        assertTrue(
            "The in-call page shows a remote share in voice calls (§71 F2)",
            callScreens.contains("controller.remoteSharing.collectAsState()") &&
                callScreens.contains("val showRemote = state.video || remoteSharing")
        )
    }

    /**
     * §72 guard: the group patrol stays wired — the group
     * spoiler snapshot order (F1), the mention-all roster rule
     * and its cold-cache / catch-up paths (F2/F4), the stale
     * group reconciliation (F3), the split management gates and
     * open transfer (F5/F6), the mute duration menu (F7) and the
     * burn sheet's own failure line (F8).
     */
    @Test
    fun v2315_groupPatrolFixesStayWired() {
        val root = mainSourceRoot()

        // F1: in BOTH chat pages, sendText snapshots the spoiler
        // ranges before it clears the input box. After clearing,
        // the snapshot computes against an empty string and the
        // ranges are gone.
        for (path in listOf("ui/chats/ChatScreen.kt", "ui/groups/GroupChatScreen.kt")) {
            val src = stripCommentsAndStrings(File(root, path).readText())
            val sendStart = src.indexOf("fun sendText()")
            assertTrue("sendText exists in $path (§72 F1)", sendStart >= 0)
            val segment = src.substring(sendStart).take(6000)
            val snapshotAt = segment.indexOf(
                "shiftForTrimmedText(input.text, currentSpoilerRanges())"
            )
            val clearAt = segment.indexOf("input = TextFieldValue(")
            assertTrue(
                "Spoiler snapshot precedes the input clear in $path (§72 F1)",
                snapshotAt >= 0 && clearAt >= 0 && snapshotAt < clearAt
            )
        }

        val groupLogic = stripCommentsAndStrings(
            File(root, "data/GroupLogic.kt").readText()
        )
        assertTrue(
            "The mention-all rule and the stale-set rule are pure logic (§72 F2/F3)",
            groupLogic.contains("fun senderMayMentionAll(") &&
                groupLogic.contains("fun staleLocalGroups(")
        )

        val groupRepo = stripCommentsAndStrings(
            File(root, "data/GroupRepository.kt").readText()
        )
        assertTrue(
            "Mention detection judges by the shared rule (§72 F2)",
            groupRepo.contains("GroupLogic.senderMayMentionAll(members, row.senderId)")
        )
        assertTrue(
            "Catch-up merges run the mention scan (§72 F4)",
            groupRepo.contains("private suspend fun detectMentionsInCatchUp(") &&
                groupRepo.contains("detectMentionsInCatchUp(groupId, rows)")
        )
        assertTrue(
            "Refresh reconciles stale local groups (§72 F3)",
            groupRepo.contains("GroupLogic.staleLocalGroups(knownLocally, ids.toSet())") &&
                groupRepo.contains("clearLocalGroup(staleGroupId)")
        )

        val manage = stripCommentsAndStrings(
            File(root, "ui/groups/GroupManageScreens.kt").readText()
        )
        assertTrue(
            "The bundled management gate is gone (§72 F5)",
            !manage.contains("canManage")
        )
        assertTrue(
            "Role and mute gates are separate (§72 F5)",
            manage.contains("canSetRole: Boolean = false") &&
                manage.contains("canMuteMember: Boolean = false") &&
                manage.contains("canSetRole = iAmOwner &&") &&
                // §97.5: the mute gate moved into GroupLogic.canMute
                // (same matrix, now unit-tested next to canKick).
                manage.contains("GroupLogic.canMute(")
        )
        assertTrue(
            "Transfer is open to any member (§72 F6)",
            manage.contains("canTransfer = iAmOwner &&") &&
                manage.contains("cell.first.userId != myId")
        )
        assertTrue(
            "The mute menu carries durations and an unmute (§72 F7)",
            manage.contains("onToggleMuteMember(cell.first, until)") &&
                manage.contains("onToggleMuteMember(null)") &&
                // §97.1: the three finite durations moved into
                // GroupMuteLogic.DURATIONS_MS (single source, pinned
                // by GroupMuteLogicTest and the §97 guard); the menu
                // loops the table instead of hardcoding them.
                manage.contains("DURATIONS_MS") &&
                manage.contains("onToggleMuteMember: (GroupMemberRow, Long?) -> Unit")
        )

        val groupChat = stripCommentsAndStrings(
            File(root, "ui/groups/GroupChatScreen.kt").readText()
        )
        assertTrue(
            "The burn sheet reports its own failure (§72 F8)",
            groupChat.contains("R.string.group_burn_set_failed") &&
                groupChat.contains("snackbar.showSnackbar(burnSetFailedText)")
        )

        // The new keys exist in both languages.
        val resDir = File(root, "../../../../res").canonicalFile
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2315.xml").readText()
            for (key in listOf(
                "group_burn_set_failed", "gmanage_mute_10m",
                "gmanage_mute_1d", "about_log_2315"
            )) {
                assertTrue(
                    "strings_v2315 carries $key in $dirName (§72)",
                    text.contains("name=\"$key\"")
                )
            }
        }
    }

    @Test
    fun `v2316 queue-jump fixes stay wired`() {
        val root = mainSourceRoot()
        val mainActivity = File(root, "MainActivity.kt").readText()
        val uiPrefs = File(root, "util/UiPrefs.kt").readText()

        // §73 F1: the dark-mode choice is observed live, not only
        // re-read on resume. UiPrefs builds a key-filtered change
        // listener, and MainActivity registers it while holding a
        // strong field reference (SharedPreferences keeps only a
        // weak one — an unheld listener would silently die).
        assertTrue(
            "UiPrefs builds a dark-mode change listener (§73 F1)",
            uiPrefs.contains("fun darkModeListener(") &&
                uiPrefs.contains("key == KEY_DARK_MODE") &&
                uiPrefs.contains("registerOnSharedPreferenceChangeListener")
        )
        assertTrue(
            "MainActivity holds and registers the listener (§73 F1)",
            mainActivity.contains("private var darkModeListener:") &&
                mainActivity.contains("UiPrefs.registerDarkModeListener(this, listener)") &&
                mainActivity.contains("darkMode = mode")
        )

        // §73 F2: the secure-window decision is computed in the
        // composition body (a read inside a SideEffect lambda
        // subscribes nothing, which is how the temp room's
        // screenshot protection stayed off for a whole visit).
        assertTrue(
            "FLAG_SECURE is driven by a body-computed value (§73 F2)",
            mainActivity.contains("val secureNow = hideInRecents || secureHeld") &&
                mainActivity.contains("if (secureNow) {")
        )
        assertTrue(
            "the in-SideEffect read shape does not return (§73 F2)",
            !mainActivity.contains("if (hideInRecents || secureHeld) {")
        )

        // §73 F5: the pop settle carries the enlarged shrink and
        // the softened spring; the old 0.93 target does not return.
        assertTrue(
            "pop settle is the enlarged spring shape (§73 F5)",
            mainActivity.contains("targetScale = 0.90f") &&
                mainActivity.contains("dampingRatio = 0.90f") &&
                mainActivity.contains("initialScale = 0.96f")
        )
        assertTrue(
            "the old pop shrink does not return (§73 F5)",
            !mainActivity.contains("targetScale = 0.93f")
        )

        // §73 F3: the status publish inserts without asking for
        // the representation and confirms through the read path;
        // the generic failure branch carries the server code.
        val statusRepo = File(root, "data/StatusRepository.kt").readText()
        val publishBody = statusRepo
            .substringAfter("suspend fun publish(")
            .substringBefore("suspend fun clearMine(")
        assertTrue(
            "status publish inserts plainly and reads back (§73 F3)",
            !publishBody.contains("select()") &&
                !publishBody.contains("decodeList") &&
                publishBody.contains("statusOf(me)") &&
                publishBody.contains("status_publish_failed_code")
        )

        // §73 F3 family: the temp-room open had the same
        // representation trap and is fixed the same way.
        val tempRepo = File(root, "data/TempRepository.kt").readText()
        val openBody = tempRepo
            .substringAfter("suspend fun openRoom(")
            .substringBefore("suspend fun setMyAllowSave(")
        assertTrue(
            "temp room open inserts plainly and reads back (§73 F3)",
            !openBody.contains("select()") &&
                openBody.contains("refresh()") &&
                openBody.contains("roomWith(peerId)")
        )

        // §73 F4: the player loads the embed page directly (no
        // local-HTML wrapper), probes readiness, and the
        // watchdog deadline literal is in place.
        val videos = File(root, "ui/videos/VideosScreen.kt").readText()
        assertTrue(
            "player loads the embed directly behind a watchdog (§73 F4)",
            videos.contains("VideoLinkLogic.embedUrl(videoId)") &&
                videos.contains("VideoLinkLogic.embedHeaders()") &&
                !videos.contains("loadDataWithBaseURL") &&
                videos.contains("PLAYER_READY_TIMEOUT_MS = 6_000L") &&
                videos.contains("evaluateJavascript") &&
                videos.contains("setAcceptThirdPartyCookies(this, false)")
        )

        // §73.7's twin edition was retired by §78.3 (the owner's
        // order, from v2.3.20) and revived by §162 (the owner's
        // order, 2026-12-04): the twin flavor is back — same app
        // under com.tuxunchat.android2. The edition dimension and
        // the standard flavor stay so variant names do not move.
        val resDir = File(root, "../../../../res").canonicalFile
        val gradle = File(resDir, "../../../build.gradle.kts").readText()
        assertTrue(
            "the twin edition is back with its own applicationId (§162)",
            gradle.contains("flavorDimensions += \"edition\"") &&
                gradle.contains("create(\"standard\")") &&
                gradle.contains("create(\"twin\")") &&
                gradle.contains("com.tuxunchat.android2")
        )
        assertTrue(
            "the twin build skips the google-services tasks (§162)",
            gradle.contains("processTwin") &&
                gradle.contains("GoogleServices") &&
                gradle.contains("enabled = false")
        )

        // The new key exists in both languages.
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2316.xml").readText()
            assertTrue(
                "strings_v2316 carries status_publish_failed_code in $dirName (§73)",
                text.contains("name=\"status_publish_failed_code\"")
            )
        }
    }

    @Test
    fun `v2317 audit fixes and named features stay wired`() {
        val root = mainSourceRoot()
        val resDir = File(root, "../../../../res").canonicalFile

        // §74.9: a fresh install of an account that already has
        // a key routes to recovery — generation is reserved for
        // keyless accounts, and a failed publish fails the login
        // instead of being swallowed.
        val keyRecovery = File(root, "crypto/KeyRecovery.kt").readText()
        val authRepo = File(root, "data/AuthRepository.kt").readText()
        val keyVault = File(root, "crypto/KeyVault.kt").readText()
        assertTrue(
            "identity decision has the server-has-key branch (§74.9)",
            keyRecovery.contains("NO_LOCAL_BUT_SERVER_HAS_KEY")
        )
        assertTrue(
            "ensureLocalIdentity reports publish failure (§74.9)",
            authRepo.contains("EnsureResult.PUBLISH_FAILED") &&
                authRepo.contains("markKeyBornNow()")
        )
        assertTrue(
            "the vault keeps a per-account key birth stamp (§74.9)",
            keyVault.contains("identity_born_") &&
                keyVault.contains("fun keyBornMs()")
        )
        val undecryptable = File(root, "data/UndecryptableLogic.kt").readText()
        assertTrue(
            "undecryptable copy is classified, not blanket-blamed (§74.9)",
            undecryptable.contains("MY_KEY_CHANGED") &&
                undecryptable.contains("PEER_KEY_CHANGED")
        )

        // §74.13: the peer-key cache revalidates on a freshness
        // window, rotations are stamped, and the probe re-arms
        // per newest failing row instead of firing once.
        assertTrue(
            "peer-key freshness logic exists (§74.13)",
            File(root, "data/PeerKeyLogic.kt").readText()
                .contains("const val FRESH_MS") &&
                File(root, "data/PeerKeyLogic.kt").readText()
                    .contains("fun isRotation(")
        )
        val chatRepo = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "peerPublicKey revalidates and stamps rotations (§74.13)",
            chatRepo.contains("PeerKeyLogic.shouldRevalidate(") &&
                chatRepo.contains("keyRotationMs = now")
        )
        val chatLogic = File(root, "data/ChatLogic.kt").readText()
        assertTrue(
            "the rotation system line exists (§74.13)",
            chatLogic.contains("KEY_ROTATION_ID_PREFIX") &&
                chatLogic.contains("val keyRotationMs: Long = 0L")
        )
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "the decrypt probe re-arms per top row (§74.13)",
            chatScreen.contains("lastProbedTopId") &&
                !chatScreen.contains("keyRefreshed")
        )

        // §74.1 F1: the 1:1 burn sheet consumes setConvBurn's
        // Boolean (the group shape), never assigns optimistically.
        assertTrue(
            "1:1 burn applies only on success (§74.1 F1)",
            chatScreen.contains("val ok = app.chat.setConvBurn(") &&
                chatScreen.contains("burnSetFailedText")
        )

        // §74.2 P1: history locate pops by route pattern + arg.
        val mainActivity = File(root, "MainActivity.kt").readText()
        assertTrue(
            "history locate pops to the stacked conversation (§74.2 P1)",
            mainActivity.contains("popToConversation(") &&
                mainActivity.contains("\"chat/{userId}\"") &&
                !mainActivity.contains("popBackStack(\"chat/\$userId\"")
        )
        // §74.2 P3: the dormant open-profile chain is gone.
        assertTrue(
            "no dormant open-profile chain (§74.2 P3)",
            !mainActivity.contains("EXTRA_OPEN_PROFILE") &&
                !File(root, "util/InteractionNotifier.kt").readText()
                    .contains("OpenProfileBus")
        )

        // §74.7: own-bubble colour — setting, paint, bubble use.
        assertTrue(
            "own-bubble colour is wired end to end (§74.7)",
            File(root, "settings/SettingsStore.kt").readText()
                .contains("stringPreferencesKey(\"own_bubble_color\")") &&
                File(root, "util/BubbleColors.kt").readText()
                    .contains("fun rememberOwnBubblePaint(") &&
                File(root, "ui/chats/ChatBubbles.kt").readText()
                    .contains("ownBubblePaint")
        )

        // §74.8: the temp room runs on the shared input bar with
        // room sends and an in-room quote gate.
        val tempScreen = File(root, "ui/chats/TempChatScreen.kt").readText()
        assertTrue(
            "temp room uses the shared composer (§74.8)",
            tempScreen.contains("ChatInputBar(") &&
                tempScreen.contains("roomRestricted = true") &&
                tempScreen.contains("burnOverride = roomBurnSecs") &&
                !tempScreen.contains("onRetry = {}")
        )
        assertTrue(
            "room quote is gated in, forward/copy stay out (§74.8)",
            File(root, "ui/chats/ChatBubbles.kt").readText()
                .contains("canQuoteInRoom")
        )
        assertTrue(
            "media sends carry room id + burn override (§74.8)",
            chatRepo.contains("roomTempId: String? = null") &&
                chatRepo.contains("burnOverride: Int? = null")
        )

        // §74.11: the embed load carries a qualified Referer and
        // the configuration error is detected for truthful copy.
        assertTrue(
            "embed loads carry the Referer (§74.11)",
            File(root, "util/VideoLinkLogic.kt").readText()
                .contains("\"Referer\" to \"https://www.youtube.com/\"") &&
                File(root, "ui/videos/VideosScreen.kt").readText()
                    .contains("embedErrorProbeJs()")
        )

        // §74.6: the shared long-press copy helper exists.
        assertTrue(
            "long-press copy helper exists (§74.6)",
            File(root, "ui/common/Common.kt").readText()
                .contains("fun Modifier.longPressCopy(")
        )

        // This version's strings exist in both languages.
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2317.xml").readText()
            assertTrue(
                "strings_v2317 carries the §74 keys in $dirName",
                text.contains("name=\"chat_peer_key_changed\"") &&
                    text.contains("name=\"videos_play_config_error\"") &&
                    text.contains("name=\"chat_undecryptable_my_key\"") &&
                    text.contains("name=\"me_backup_sub\"")
            )
        }
    }
    @Test
    fun v2318_accountKeyOverhaulStaysWired() {
        val root = mainSourceRoot()
        val resDir = File(root, "../../../../res").canonicalFile

        // §75.1: the code logic exists with the 32-digit shape and
        // the TCKL1 list magic.
        val accountCode = File(root, "crypto/AccountCode.kt").readText()
        assertTrue(
            "account code is 32 digits (§75.1)",
            accountCode.contains("const val LENGTH = 32")
        )
        assertTrue(
            "backup list magic (§75.1)",
            File(root, "crypto/KeyBackupList.kt").readText()
                .contains("TCKL1:")
        )

        // §75.2/§75.5: the three QR prefixes are distinct literals.
        val qrShapes = File(root, "util/AccountQrContent.kt").readText()
        assertTrue(
            "key/login QR prefixes (§75.2/§75.5)",
            qrShapes.contains("tuxunchat://key/") &&
                qrShapes.contains("tuxunchat://login/")
        )

        // §75.3/§75.6: ConvState carries the gate fields and the
        // repository calls the reshare RPC by its exact name.
        val chatLogic = File(root, "data/ChatLogic.kt").readText()
        assertTrue(
            "gate state fields (§75.6)",
            chatLogic.contains("keyGateCardMs") &&
                chatLogic.contains("recoveryPromptMs")
        )
        val chatRepo = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "reshare RPC + authorize entry (§75.6/§75.7)",
            chatRepo.contains("reshare_message") &&
                chatRepo.contains("fun authorizePeerKey(")
        )

        // §75.9: the hub route exists, the retired backup route
        // and step are gone.
        val main = File(root, "MainActivity.kt").readText()
        assertTrue(
            "account_security route (§75.9)",
            main.contains("composable(\"account_security\")")
        )
        assertFalse(
            "backup_key route retired (§75.9)",
            main.contains("composable(\"backup_key\")")
        )
        val allKotlin = mainKotlinFiles().joinToString("\n") { it.readText() }
        assertFalse(
            "BackupStep retired (§75.9)",
            allKotlin.contains("fun BackupStep(")
        )
        assertTrue(
            "CodeRevealStep replaced it (§75.9)",
            allKotlin.contains("fun CodeRevealStep(")
        )

        // §75.13: the activation page re-reads the server flag
        // and decides through the pure verdict.
        val activation = File(root, "ui/auth/ActivationScreen.kt").readText()
        assertTrue(
            "activation verdict wiring (§75.13)",
            activation.contains("redeemInviteCodeOutcome") &&
                activation.contains("RedeemLogic.verdict")
        )

        // This version's strings exist in both languages.
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2318.xml").readText()
            assertTrue(
                "strings_v2318 carries the §75 keys in $dirName",
                text.contains("name=\"sec_title\"") &&
                    text.contains("name=\"gate_card_title\"") &&
                    text.contains("name=\"auth_activation_retry\"") &&
                    text.contains("name=\"about_log_2318\"")
            )
        }
    }

    /**
     * §76 guards (v2.3.19): the six stationmaster-picked features
     * stay wired — the strong-reminder channel and its decision
     * branch, the call mini window state, the poll/chain envelope
     * kinds, the pat verb, the osmdroid map pages and routes, and
     * schema-v17 shipping next to the code that needs it.
     */
    @Test
    fun v2319_featureSetStaysWired() {
        val root = mainSourceRoot()
        val resDir = File(root, "../../../../res").canonicalFile
        val allKotlin = mainKotlinFiles().joinToString("\n") { it.readText() }

        // §76.1: the strong channel + the decision branch + the
        // per-conversation switch.
        val notifier = File(root, "util/MessageNotifier.kt").readText()
        assertTrue(
            "strong channel id (§76.1)",
            notifier.contains("strong_reminders") &&
                notifier.contains("notifyStrongIncoming")
        )
        assertTrue(
            "shouldNotify takes the strong flag (§76.1)",
            File(root, "util/ProfileLogic.kt").readText()
                .contains("strongReminder: Boolean = false")
        )
        assertTrue(
            "chat info carries the strong switch (§76.1)",
            File(root, "ui/chats/ChatInfoScreen.kt").readText()
                .contains("chat_info_strong")
        )

        // §76.2: mini-window truth in the controller, rendered by
        // the host.
        val controller = File(root, "data/CallController.kt").readText()
        assertTrue(
            "minimized state in CallController (§76.2)",
            controller.contains("fun setMinimized(") &&
                controller.contains("val minimized: StateFlow<Boolean>")
        )
        assertTrue(
            "CallHost renders the mini window (§76.2)",
            File(root, "ui/call/CallScreens.kt").readText()
                .contains("CallMiniWindow(")
        )

        // §76.3/§76.4: envelope kinds + the pure tally + repository
        // send paths.
        val envelope = File(root, "data/TextEnvelope.kt").readText()
        assertTrue(
            "poll/chain kinds (§76.3/§76.4)",
            envelope.contains("KIND_POLL = \"poll\"") &&
                envelope.contains("KIND_POLL_VOTE = \"pollvote\"") &&
                envelope.contains("KIND_POLL_CLOSE = \"pollclose\"") &&
                envelope.contains("KIND_CHAIN = \"chain\"") &&
                envelope.contains("KIND_CHAIN_JOIN = \"chainjoin\"")
        )
        assertTrue(
            "tally logic exists (§76.3)",
            File(root, "data/GroupFunLogic.kt").readText()
                .contains("fun tallyPoll(")
        )
        val groups = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "group fun send paths (§76.3/§76.4)",
            groups.contains("fun sendPoll(") &&
                groups.contains("fun sendPollVote(") &&
                groups.contains("fun sendChain(") &&
                groups.contains("fun sendChainJoin(")
        )

        // §76.5: the verb templates + the envelope field.
        assertTrue(
            "five verb templates (§76.5)",
            File(root, "util/PatVerbLogic.kt").readText()
                .contains("listOf(\"pat\", \"hug\", \"poke\", \"pinch\", \"look\")")
        )
        assertTrue(
            "pat verb envelope key (§76.5)",
            envelope.contains("@SerialName(\"pv\")")
        )

        // §76.6: osmdroid dependency + the two map routes.
        val gradle = File(resDir, "../../../build.gradle.kts").readText()
        assertTrue(
            "osmdroid dependency (§76.6)",
            gradle.contains("org.osmdroid:osmdroid-android")
        )
        val mainActivity = File(root, "MainActivity.kt").readText()
        assertTrue(
            "map routes registered (§76.6)",
            mainActivity.contains("composable(\"location_picker\")") &&
                mainActivity.contains("composable(\"location_view\")")
        )

        // §76.5's schema ships at the repo root with its grant.
        var dir: File? = root
        var schema: File? = null
        repeat(9) {
            val current = dir ?: return@repeat
            val candidate = File(current, "schema-v17.sql")
            if (schema == null && candidate.isFile) schema = candidate
            dir = current.parentFile
        }
        assertTrue("schema-v17.sql must exist at the repo root", schema != null)
        val sql = schema!!.readText()
        assertTrue(
            "schema-v17 adds pat_verb with its column grant",
            sql.contains("pat_verb") &&
                sql.contains("grant update (pat_verb)")
        )

        // This version's strings exist in both languages.
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2319.xml").readText()
            assertTrue(
                "strings_v2319 carries the §76 keys in $dirName",
                text.contains("name=\"chat_info_strong\"") &&
                    text.contains("name=\"poll_card_title\"") &&
                    text.contains("name=\"chain_card_title\"") &&
                    text.contains("name=\"loc_pick_title\"") &&
                    text.contains("name=\"pat_verb_hug\"")
            )
        }
        assertTrue(
            "the settings entry is the double-tap page now (§76.5)",
            allKotlin.contains("PatSettingsScreen(")
        )
    }

    /**
     * §77 guards (v2.3.20): the post-feature patrol's fixes stay
     * wired — poll/chain data rows stay out of search and history,
     * the pat editor saves its two halves independently, the map
     * pages pin their tile cache and surface tile failures, and
     * the call surfaces detach by identity.
     */
    @Test
    fun v2320_patrolFixesStayWired() {
        val root = mainSourceRoot()
        val resDir = File(root, "../../../../res").canonicalFile

        // F1/F2: data rows are not records, anywhere records list.
        assertTrue(
            "group search skips data rows (§77 F1)",
            File(root, "ui/chats/SearchScreen.kt").readText()
                .contains("if (decoded.isGroupDataRow) continue")
        )
        assertTrue(
            "group history skips data rows (§77 F2)",
            File(root, "ui/chats/ChatHistoryScreen.kt").readText()
                .contains("if (decoded.isGroupDataRow) return null")
        )

        // F3: chain slots break first-join ties on the first row.
        // §111.1 re-pinned: the pair's second element IS the first
        // row id now (a leave restarts the stint, so the tie-break
        // restarts with it) — the sort keys on it directly
        // (`.thenBy { it.second }`) instead of on the old
        // `it.second.messageId` shape.
        val funLogic = File(root, "data/GroupFunLogic.kt").readText()
        assertTrue(
            "chain tie-break uses the first row (§77 F3)",
            funLogic.contains("firstRowId = row.messageId") &&
                funLogic.contains(".thenBy { it.second }")
        )

        // F4: suffix and verb save as two independent outcomes.
        val patSettings = File(root, "ui/me/PatSettingsScreen.kt").readText()
        assertTrue(
            "pat editor saves suffix and verb independently (§77 F4)",
            patSettings.contains("val suffixOutcome") &&
                patSettings.contains("val verbOutcome")
        )

        // F5/F6: the map pages pin the tile cache and watch tiles.
        val location = File(root, "ui/chats/LocationScreens.kt").readText()
        assertTrue(
            "tile cache pinned to the app cache dir (§77 F5)",
            location.contains("setOsmdroidTileCache(")
        )
        assertTrue(
            "tile failure watch is wired (§77 F6)",
            location.contains("MAPTILE_FAIL_ID") &&
                location.contains("tileRequestCompleteHandlers.add") &&
                location.contains("loc_tiles_failed")
        )

        // F7: renderer detach is identity-checked.
        assertTrue(
            "identity detach exists (§77 F7)",
            File(root, "data/CallController.kt").readText().contains(
                "fun detachSurfaces(local: SurfaceViewRenderer, remote: SurfaceViewRenderer)"
            )
        )
        assertTrue(
            "call surfaces detach with their own renderers (§77 F7)",
            File(root, "ui/call/CallScreens.kt").readText()
                .contains("detachSurfaces(localRenderer, remoteRenderer)")
        )

        // This version's strings exist in both languages.
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2320.xml").readText()
            assertTrue(
                "strings_v2320 carries the §77 keys in $dirName",
                text.contains("name=\"loc_tiles_failed\"")
            )
        }
    }

    /**
     * §78 guards (v2.3.20): the in-call bottom bar is a paged
     * strip with labelled buttons, the share button is composed
     * on page one (before the switch-camera page in source
     * order); §162 revived the twin edition (the owner's order,
     * 2026-12-04), so the CI workflow must carry the twin
     * certificate gate.
     */
    @Test
    fun v2320_callStripAndTwinRevivalStayWired() {
        val root = mainSourceRoot()
        val callScreens = File(root, "ui/call/CallScreens.kt").readText()
        assertTrue(
            "the in-call strip is a pager (§78.2)",
            callScreens.contains("HorizontalPager(") &&
                callScreens.contains("rememberPagerState(") &&
                callScreens.contains("CallFunctionButton(")
        )
        val pagerRegion = callScreens.substringAfter("HorizontalPager(")
        assertTrue(
            "share is composed before the switch-camera page (§78.2)",
            pagerRegion.indexOf("R.string.share_start") >= 0 &&
                pagerRegion.indexOf("R.string.share_start") <
                pagerRegion.indexOf("R.string.call_switch_camera")
        )

        // The workflow's certificate gate expects a twin APK
        // again (§162 revived the twin edition).
        var dir: File? = root
        var workflow: File? = null
        repeat(9) {
            val current = dir ?: return@repeat
            val candidate = File(current, ".github/workflows/build-release.yaml")
            if (workflow == null && candidate.isFile) workflow = candidate
            dir = current.parentFile
        }
        assertTrue("the CI workflow must be findable", workflow != null)
        assertTrue(
            "the workflow carries the twin certificate gate (§162)",
            workflow!!.readText().contains("TWIN_APK") &&
                workflow.readText().contains("apk/twin/")
        )
    }

    /**
     * §79/§81 guards (v2.3.20): the chat screen-share request
     * flow (envelope family, "+" entry, paged panel, risk gate,
     * share session in the call controller, interaction notice)
     * and the friend-moments reference layout (cover header +
     * date column) stay wired.
     */
    @Test
    fun v2320_shareFlowAndMomentsLayoutStayWired() {
        val root = mainSourceRoot()
        val resDir = File(root, "../../../../res").canonicalFile

        val envelope = File(root, "data/TextEnvelope.kt").readText()
        assertTrue(
            "the share envelope family exists (§79)",
            envelope.contains("KIND_SHARE_REQ = \"sharereq\"") &&
                envelope.contains("fun encodeShareBegin") &&
                envelope.contains("fun encodeShareEnd") &&
                envelope.contains("val isShareRow")
        )
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "the + panel has the share entry and is paged (§79/§81.2)",
            bubbles.contains("onShareScreen") &&
                bubbles.contains("chat_attach_share") &&
                bubbles.contains("attachItems.chunked(8)") &&
                bubbles.contains("ShareRequestCard(")
        )
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "the chat screen sends requests and excludes share rows (§79)",
            chatScreen.contains("sendShareReq(peerId)") &&
                chatScreen.contains("decoded.isShareRow") &&
                chatScreen.contains("ShareLogic.stateOf")
        )
        val controller = File(root, "data/CallController.kt").readText()
        assertTrue(
            "share sessions ride the call controller (§79.5)",
            controller.contains("fun startShareSession(") &&
                controller.contains("put(\"kind\", \"share\")") &&
                controller.contains("shareSessionEvents") &&
                controller.contains("emitShareEvent(\"started\")")
        )
        val risk = File(root, "ui/chats/ShareRiskScreen.kt").readText()
        assertTrue(
            "the risk gate carries all five lines (§79.4)",
            risk.contains("R.string.share_risk_1") &&
                risk.contains("R.string.share_risk_3") &&
                risk.contains("R.string.share_risk_5") &&
                risk.contains("startShareSession(")
        )
        assertTrue(
            "share requests raise the interaction notice (§79.3)",
            File(root, "util/InteractionNotifier.kt").readText()
                .contains("SHARE_REQUEST") &&
                File(root, "data/ChatRepository.kt").readText()
                    .contains("Kind.SHARE_REQUEST")
        )
        val friendMoments = File(
            root, "ui/contacts/FriendProfileExtras.kt"
        ).readText()
        assertTrue(
            "friend moments use the reference layout (§81.1)",
            friendMoments.contains("FriendMomentsCoverHeader(") &&
                friendMoments.contains("FriendMomentDateColumn(") &&
                friendMoments.contains("R.array.friend_moments_months") &&
                !friendMoments.contains("grouped.forEach")
        )
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2320.xml").readText()
            assertTrue(
                "strings_v2320 carries the §79/§81 keys in $dirName",
                text.contains("name=\"share_risk_title\"") &&
                    text.contains("name=\"friend_moments_months\"")
            )
        }
    }

    /**
     * §82 guards (v2.3.21): the scan engine is built in-house
     * (no published AAR, vendored wrapper, QR-only formats,
     * fault guard + cross-frame confirmation wired into both
     * analyzers, album stills through the engine) and the
     * share capture parameters live in ShareCaptureSpec.
     */
    @Test
    fun v2321_inHouseEnginesStayWired() {
        val root = mainSourceRoot()
        val resDir = File(root, "../../../../res").canonicalFile

        val gradle = File(resDir, "../../../build.gradle.kts").readText()
        assertTrue(
            "the published zxing-cpp AAR is gone (§82.1)",
            !gradle.contains("io.github.zxing-cpp")
        )
        val wrapper = File(root, "../../../zxingcpp/BarcodeReader.kt")
            .canonicalFile
        assertTrue(
            "the vendored wrapper is in the tree (§82.1)",
            wrapper.isFile &&
                wrapper.readText().contains("class BarcodeReader") &&
                wrapper.readText().contains("loadLibrary")
        )
        val engine = File(root, "data/qr/QrEngine.kt").readText()
        assertTrue(
            "the engine asks for QR codes only (§82.1/§82.2)",
            engine.contains("setOf(BarcodeReader.Format.QR_CODE)") &&
                !engine.contains("BarcodeReader.Format.DATA_MATRIX") &&
                !engine.contains("BarcodeReader.Format.EAN_13")
        )
        assertTrue(
            "the engine runs on the fault guard and serves album URIs (§82.2)",
            engine.contains("NativeReadGuard()") &&
                engine.contains("fun decodeUri(")
        )
        val scanScreen = File(root, "ui/contacts/ScanScreen.kt").readText()
        assertTrue(
            "the friend scanner confirms across frames (§82.2)",
            scanScreen.contains("ScanConfirmTracker()") &&
                scanScreen.contains("confirmer.feed(")
        )
        val codeScanner = File(root, "ui/common/CodeScanner.kt").readText()
        assertTrue(
            "the lightweight scanner confirms and its album path uses the engine (§82.2)",
            codeScanner.contains("ScanConfirmTracker()") &&
                codeScanner.contains("confirmer.feed(") &&
                codeScanner.contains(".decodeUri(context, uri)") &&
                !codeScanner.contains("QrStillDecode.decodeUri")
        )
        val controller = File(root, "data/CallController.kt").readText()
        val spec = File(root, "data/share/ShareCaptureSpec.kt")
        assertTrue(
            "the share capture shape comes from ShareCaptureSpec (§82.4)",
            spec.isFile &&
                spec.readText().contains("const val WIDTH = 720") &&
                controller.contains("ShareCaptureSpec.WIDTH") &&
                controller.contains("ShareCaptureSpec.TRACK_ID")
        )

        // The CI workflow builds the native library in-house
        // and asserts its packaging (§82.1); the build script
        // pins the tarball hash and the slimming switches.
        var dir: File? = root
        var workflow: File? = null
        var script: File? = null
        repeat(9) {
            val current = dir ?: return@repeat
            val wf = File(current, ".github/workflows/build-release.yaml")
            if (workflow == null && wf.isFile) workflow = wf
            val sc = File(current, "tools/build-zxing-native.sh")
            if (script == null && sc.isFile) script = sc
            dir = current.parentFile
        }
        assertTrue("the CI workflow must be findable", workflow != null)
        val workflowText = workflow!!.readText()
        assertTrue(
            "the workflow builds and verifies the in-house .so (§82.1)",
            workflowText.contains("build-zxing-native.sh prep") &&
                workflowText.contains(
                    "build-zxing-native.sh build-arm64-v8a"
                ) &&
                workflowText.contains(
                    "build-zxing-native.sh build-armeabi-v7a"
                ) &&
                workflowText.contains("libzxingcpp_android.so")
        )
        assertTrue("the native build script must be findable", script != null)
        val scriptText = script!!.readText()
        assertTrue(
            "the script pins the tarball and compiles QR only (§82.1)",
            scriptText.contains(
                "b063dacf384c7bb93ab2c3eea247cc06b4525330f0efa631907aa3029f7e2144"
            ) &&
                scriptText.contains("ZXING_ENABLE_PDF417=OFF") &&
                scriptText.contains("ZXING_ENABLE_1D=OFF")
        )
    }

    /**
     * §83 guards: a failed group creation must explain itself
     * (step tracking + per-kind wording in createGroup, never
     * the bare fallback), and the group write paths insert
     * dedicated insert bodies instead of full row DTOs whose
     * server-assigned fields ride along as nulls/defaults.
     * §119 re-pin: createGroup now goes through the
     * create_group_with_members RPC (schema-v25), so the step
     * is CREATE_RPC, not MEMBER_ROWS.
     */
    @Test
    fun v83_groupCreateExplainsItself() {
        val root = mainSourceRoot()
        val repo = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "create tracks its step and classifies with it (§83.1, §119)",
            repo.contains("GroupCreateLogic.Step.CREATE_RPC") &&
                repo.contains("classifyCreateFailure(e, step)") &&
                repo.contains("R.string.group_create_refused") &&
                repo.contains("R.string.group_create_unknown") &&
                repo.contains("create_group_with_members") &&
                !repo.contains("client.from(\"groups\").insert(")
        )
        assertTrue(
            "group writes use insert bodies, not row DTOs (§83.2)",
            repo.contains("GroupMemberInsert(") &&
                repo.contains("GroupKeyInsert(") &&
                !repo.contains("client.from(\"group_members\").insert(memberRows)") &&
                !repo.contains("GroupKeyRow(")
        )
        val models = File(root, "data/Models.kt").readText()
        assertTrue(
            "the insert bodies exist (§83.2)",
            models.contains("data class GroupMemberInsert(") &&
                models.contains("data class GroupKeyInsert(")
        )
        val resDir = File(root, "../../../../res").canonicalFile
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_core.xml").readText()
            assertTrue(
                "strings_core carries the §83 keys in $dirName (§119: step is the RPC)",
                text.contains("name=\"group_create_refused\"") &&
                    text.contains("name=\"group_create_unknown\"") &&
                    text.contains("name=\"group_create_step_rpc\"")
            )
        }
    }

    /**
     * §84 guards (v2.3.22): the WeChat-reference alignment must
     * stay a layout change — the pages below keep their wiring,
     * and the group-write failure unification (§84.6) stays in
     * place. A refactor that quietly drops a page or moves delete
     * back onto the profile fails here, not on his phone.
     */
    @Test
    fun v2322_referenceAlignmentStaysWired() {
        val root = mainSourceRoot()
        val main = File(root, "ui/main/MainScreen.kt").readText()
        // The Me tab: no top bar of its own, status capsules under
        // the identity block (one for mine, one for friends').
        val meTab = main.substringAfter("private fun MeTab(")
        assertTrue(
            "MeTab has no TopAppBar (§84.1)",
            !meTab.contains("TopAppBar(")
        )
        assertTrue(
            "MeTab carries both status capsules (§84.1)",
            meTab.contains("status_capsule_set") &&
                meTab.contains("me_status_friends_live") &&
                meTab.contains("onOpenStatusFeed")
        )

        // The friend profile: empty title + "···" into settings;
        // delete and mute are gone from this page (settings owns
        // them now), and the settings page itself exists with all
        // three groups.
        val profileFile = File(root, "ui/contacts/FriendProfileScreen.kt").readText()
        val profileBody = profileFile.substringAfter("fun FriendProfileScreen(")
            .substringBefore("fun FriendSettingsScreen(")
        assertTrue(
            "the profile opens friend settings from the top bar (§84.2)",
            profileBody.contains("MoreHoriz") &&
                profileBody.contains("onOpenFriendSettings")
        )
        assertTrue(
            "delete and mute are off the profile page (§84.2b)",
            !profileBody.contains("profile_delete_friend") &&
                !profileBody.contains("profile_mute")
        )
        val settingsBody = profileFile.substringAfter("fun FriendSettingsScreen(")
        assertTrue(
            "the settings page has profile, mute and delete groups (§84.2b)",
            settingsBody.contains("friend_settings_profile_group") &&
                settingsBody.contains("friend_settings_mute_group") &&
                settingsBody.contains("profile_delete_friend") &&
                settingsBody.contains("profile_mute")
        )

        // The status feed and the reworked editor.
        val status = File(root, "ui/me/StatusScreens.kt").readText()
        assertTrue(
            "the status feed exists (§84.3)",
            status.contains("fun StatusFeedScreen(") &&
                status.contains("status_feed_group_text") &&
                status.contains("status_feed_empty_title")
        )
        assertTrue(
            "the editor has a preview card, recent row and sections (§84.3)",
            status.contains("status_editor_preview_empty") &&
                status.contains("status_editor_recent") &&
                status.contains("STATUS_EMOJI_SECTIONS")
        )

        // The switch-account page: self-built top, dashed add card.
        val meScreens = File(root, "ui/me/MeScreens.kt").readText()
        val switchBody = meScreens.substringAfter("fun SwitchAccountScreen(")
        assertTrue(
            "the switch page has its hint header and dashed add card (§84.4)",
            switchBody.contains("account_switch_hint") &&
                switchBody.contains("dashPathEffect") &&
                switchBody.contains("account_add_card") &&
                switchBody.contains("account_current_use")
        )

        // §107: the recording overlay's two zones (cancel /
        // send) — the slide-to-text zone is gone with
        // transcription, and its strings with it.
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "the recording panel tracks two zones and labels them (§84.5)",
            bubbles.contains("armedZone(") &&
                bubbles.contains("chat_rec_zone_cancel") &&
                bubbles.contains("chat_rec_zone_send") &&
                !bubbles.contains("chat_rec_zone_text") &&
                !bubbles.contains("Zone.TRANSCRIBE")
        )

        // The group-write failure unification (§84.6).
        val repo = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "invite, kick and heal classify through the shared failure (§84.6)",
            repo.contains("classifyGroupWriteFailure") &&
                repo.contains("classifyInviteFailure") &&
                repo.contains("classifyKickFailure") &&
                repo.contains("classifyHealFailure")
        )
        assertTrue(
            "heal reports its failure instead of swallowing it (§84.6)",
            repo.contains("fun healWraps(groupId: String): GroupsOutcome<Unit>")
        )
    }

    @Test
    fun v2323_tcpayStaysWired() {
        val root = mainSourceRoot()

        // The repository: RPC-only access, a card-status cache and
        // a session reset the app calls on account switch.
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "TCPay writes go through the schema-v19 RPCs only — no direct table writes (§85.5)",
            repo.contains("tcpay_open_wallet") &&
                repo.contains("tcpay_transfer") &&
                repo.contains("tcpay_claim_transfer") &&
                repo.contains("tcpay_transfer_status") &&
                !repo.contains(".insert(") &&
                !repo.contains(".update(") &&
                !repo.contains(".delete(") &&
                !repo.contains(".upsert(")
        )
        assertTrue(
            "the card cache and the session reset exist (§85.3/§85.5)",
            repo.contains("statusCache") &&
                repo.contains("fun resetSessionState()")
        )

        // The app owns one TCPay repository and resets it when the
        // account changes, before the scope switch (§32.4 order).
        val app = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "TuxunChatApp wires tcpay (§85.5)",
            app.contains("lateinit var tcpay: TcpayRepository") &&
                app.contains("tcpay = TcpayRepository()")
        )
        val bindBody = app.substringAfter("fun bindAccount(")
        assertTrue(
            "bindAccount resets tcpay state (§85.5)",
            bindBody.contains("tcpay.resetSessionState()")
        )

        // The routes exist and the chat + wallet hand off to them.
        val main = File(root, "MainActivity.kt").readText()
        assertTrue(
            "the three TCPay routes exist (§85.1/§85.2/§85.4)",
            // §121: the wallet route carries the optional
            // ?filter= query now (the appreciation records entry
            // lands pre-filtered) — the plain composable form
            // retired with it.
            main.contains("tcpay_wallet?filter={filter}") &&
                main.contains("tcpay_transfer/{peerId}") &&
                main.contains("composable(\"tcpay_receive_code\")")
        )
        assertTrue(
            "the chat opens the wallet and the transfer page (§85.2/§85.3)",
            main.contains("onStartTransfer = {") &&
                main.contains("onOpenWallet = {")
        )
        assertTrue(
            "the tcpay deep link is parsed at the intent gate (§85.4)",
            main.contains("TcpayQrContent.parseIdentifier") &&
                main.contains("OpenTcpayCodeBus.pending")
        )

        // The Me tab carries the service group with one wallet row.
        val meTab = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the Me tab has the service group and the wallet entry (§85.1)",
            meTab.contains("tcpay_wallet_title") &&
                meTab.contains("onOpenWallet")
        )
        assertTrue(
            "transfer previews as its kind label (§85.3)",
            meTab.contains("main_summary_transfer")
        )
        assertTrue(
            "receive codes land on the transfer page (§85.4)",
            meTab.contains("OpenTcpayCodeBus") &&
                meTab.contains("onOpenTransferTo")
        )

        // The chat: the transfer tile, the card branch and the
        // long-press exclusions (no copy / forward / favorite /
        // translate / recall on a claim credential).
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "the attach panel has the transfer tile (§85.2)",
            bubbles.contains("onStartTransfer") &&
                bubbles.contains("chat_attach_transfer")
        )
        assertTrue(
            "the transfer card branch exists (§85.3)",
            bubbles.contains("decoded?.isTransfer == true") &&
                bubbles.contains("TransferCard(")
        )
        assertTrue(
            "transfer rows are excluded from copy/forward/favorite/recall — translate is gated by isPlainText (§85.3, §109)",
            // §109: was >= 5 — the fifth exclusion was the
            // translate gate's per-kind list, retired when
            // translate moved to the isPlainText gate (pinned by
            // v2346_bugSweep); the four that remain are
            // copy/forward/favorite/recall.
            bubbles.split("decoded?.isTransfer != true").size - 1 >= 4
        )

        // The chat screen collects card states, claims and retries.
        val chat = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "the chat screen reads the TCPay cache and claims (§85.3)",
            chat.contains("app.tcpay.statusCache") &&
                chat.contains("claimTransfer(") &&
                chat.contains("refreshPendingStatuses")
        )
        assertTrue(
            "multi-select forward filters transfer rows (§85.3)",
            chat.contains("ForwardBus.skippedTransferCount")
        )

        // The scanner routes receive codes before friend codes.
        val scan = File(root, "ui/contacts/ScanScreen.kt").readText()
        assertTrue(
            "the scanner checks the tcpay parser first (§85.4)",
            scan.contains("TcpayQrContent.parseIdentifier") &&
                scan.contains("onOpenTransferTo")
        )

        // The screens exist with their fail-soft states.
        val screens = File(root, "ui/tcpay/TcpayScreens.kt").readText()
        assertTrue(
            "wallet, transfer and receive-code screens exist (§85.1/§85.2/§85.4)",
            screens.contains("fun TcpayWalletScreen(") &&
                screens.contains("fun TcpayTransferScreen(") &&
                screens.contains("fun TcpayReceiveCodeScreen(")
        )
        assertTrue(
            "the wallet has the server-pending fail-soft card (§85.1)",
            screens.contains("TcpayServerPendingCard") &&
                screens.contains("tcpay_server_pending_title")
        )
        assertTrue(
            "a failed card send offers a card-only retry (§85.2)",
            screens.contains("tcpay_card_send_failed") &&
                screens.contains("tcpay_retry_card")
        )

        // The new keys exist in both languages.
        val resDir = File(root, "../../../../res").canonicalFile
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2323.xml").readText()
            for (key in listOf(
                "tcpay_wallet_title", "tcpay_server_pending_title",
                "tcpay_open_title", "tcpay_transfer_title",
                "tcpay_receive_code_title", "tcpay_card_claim",
                "tcpay_card_refunded", "tcpay_forward_skipped_all",
                "main_summary_transfer", "chat_attach_transfer",
                "tcpay_ledger_transfer_refund", "tcpay_error_insufficient"
            )) {
                assertTrue(
                    "strings_v2323 carries $key in $dirName (§85)",
                    text.contains("name=\"$key\"")
                )
            }
        }
    }

    @Test
    fun v2324_tcpayPacketStaysWired() {
        val root = mainSourceRoot()

        // The repository: packet RPCs only, a packet-state cache
        // and a session reset that clears it with the transfer one.
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "packet writes go through the schema-v19 RPCs only — no direct table writes (§86.5)",
            repo.contains("tcpay_send_packet") &&
                repo.contains("tcpay_claim_packet") &&
                repo.contains("tcpay_packet_detail") &&
                repo.contains("packetCache") &&
                !repo.contains(".insert(") &&
                !repo.contains(".update(") &&
                !repo.contains(".delete(") &&
                !repo.contains(".upsert(")
        )
        // The RPC parameter builders live in TcpayRpc, never as
        // inline put("p_…") calls in the repository (§85.5's rule,
        // extended to packets).
        assertTrue(
            "the repository never assembles RPC parameters inline (§86.5)",
            !repo.contains("put(\"p_")
        )
        val rpc = File(root, "data/TcpayRpc.kt").readText()
        assertTrue(
            "the three packet builders exist with the schema-v19 names (§86.5)",
            rpc.contains("fun sendPacket(") &&
                rpc.contains("\"p_scope\"") &&
                rpc.contains("\"p_peer_or_group\"") &&
                rpc.contains("\"p_kind\"") &&
                rpc.contains("\"p_total\"") &&
                rpc.contains("\"p_count\"") &&
                rpc.contains("\"p_blessing\"") &&
                rpc.contains("\"p_skin\"") &&
                rpc.contains("\"p_client_token\"") &&
                rpc.contains("fun claimPacket(") &&
                rpc.contains("fun packetDetail(") &&
                rpc.contains("\"p_packet_id\"")
        )

        // The envelope carries the packet kind and its snapshots.
        val envelope = File(root, "data/TextEnvelope.kt").readText()
        assertTrue(
            "the packet envelope kind and fields exist (§86.1)",
            envelope.contains("KIND_PACKET") &&
                envelope.contains("\"pk\"") &&
                envelope.contains("\"pa\"") &&
                envelope.contains("\"pc\"") &&
                envelope.contains("\"pkd\"") &&
                envelope.contains("\"psk\"") &&
                envelope.contains("\"pb\"") &&
                envelope.contains("fun encodePacket(") &&
                envelope.contains("PACKET_SUMMARY") &&
                envelope.contains("GIFT_SUMMARY")
        )

        // The routes exist: DM packet, group packet, gift, detail.
        val main = File(root, "MainActivity.kt").readText()
        assertTrue(
            "the four packet routes exist (§86.2/§86.3/§86.4)",
            main.contains("tcpay_packet_dm/{peerId}") &&
                main.contains("tcpay_packet_group/{groupId}/{memberCount}") &&
                main.contains("tcpay_gift/{peerId}") &&
                main.contains("tcpay_packet_detail/{packetId}")
        )

        // The attach panel has the packet and gift tiles.
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "the attach panel has the packet and gift tiles (§86.2/§86.3)",
            bubbles.contains("onStartPacket") &&
                bubbles.contains("chat_attach_packet") &&
                bubbles.contains("onStartGift") &&
                bubbles.contains("chat_attach_gift")
        )
        assertTrue(
            "the packet card branch exists (§86.4)",
            bubbles.contains("decoded?.isPacket == true") &&
                bubbles.contains("PacketCard(")
        )
        assertTrue(
            "packet rows are excluded from copy/forward/favorite/recall — translate is gated by isPlainText (§86.1, §109)",
            // §109: was >= 5 — the fifth exclusion was the
            // translate gate's per-kind list, retired when
            // translate moved to the isPlainText gate (pinned by
            // v2346_bugSweep); the four that remain are
            // copy/forward/favorite/recall.
            bubbles.split("decoded?.isPacket != true").size - 1 >= 4
        )

        // Both chat screens collect packet states and host the sheet.
        val chat = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "the 1:1 screen reads the packet cache and opens the sheet (§86.4)",
            chat.contains("app.tcpay.packetCache") &&
                chat.contains("refreshPendingPackets") &&
                chat.contains("PacketSheet(")
        )
        assertTrue(
            "multi-select forward filters packet rows (§86.1)",
            chat.contains("ForwardBus.skippedPacketCount")
        )
        val group = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the group screen reads the packet cache and opens the sheet (§86.4)",
            group.contains("app.tcpay.packetCache") &&
                group.contains("refreshPendingPackets") &&
                group.contains("PacketSheet(") &&
                group.contains("onStartPacket")
        )

        // The packet screens exist with their fail-soft states.
        val screens = File(root, "ui/tcpay/PacketScreens.kt").readText()
        assertTrue(
            "send, sheet and detail screens exist (§86.2/§86.3/§86.4)",
            screens.contains("fun TcpayPacketSendScreen(") &&
                screens.contains("fun PacketSheet(") &&
                screens.contains("fun TcpayPacketDetailScreen(")
        )
        assertTrue(
            "a failed card send offers a card-only retry (§86.2)",
            screens.contains("tcpay_packet_card_send_failed") &&
                screens.contains("tcpay_retry_card")
        )
        assertTrue(
            "the detail page marks best luck only once drained (§86.4)",
            screens.contains("tcpay_packet_best_luck") &&
                screens.contains("PacketStatus.DRAINED")
        )

        // The new keys exist in both languages.
        val resDir = File(root, "../../../../res").canonicalFile
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2324.xml").readText()
            for (key in listOf(
                "tcpay_packet_title", "tcpay_gift_title",
                "tcpay_packet_kind_normal", "tcpay_packet_kind_lucky",
                "tcpay_packet_send_button", "tcpay_gift_send_button",
                "tcpay_packet_sheet_open", "tcpay_packet_detail_title",
                "tcpay_packet_best_luck", "tcpay_packet_forward_skipped_all",
                "main_summary_packet", "main_summary_gift",
                "chat_attach_packet", "chat_attach_gift",
                "tcpay_error_not_member", "tcpay_gift_skin_rocket"
            )) {
                assertTrue(
                    "strings_v2324 carries $key in $dirName (§86)",
                    text.contains("name=\"$key\"")
                )
            }
        }
    }

    @Test
    fun v2325_homepageMusicStaysWired() {
        val root = mainSourceRoot()

        // The model carries the four schema-v20 columns (§87.1).
        val models = File(root, "data/Models.kt").readText()
        assertTrue(
            "Profile carries the four music columns (§87.1)",
            models.contains("\"music_title\"") &&
                models.contains("\"music_path\"") &&
                models.contains("\"music_cover_path\"") &&
                models.contains("\"music_duration_s\"") &&
                models.contains("val hasMusic") &&
                models.contains("val shownMusicTitle")
        )

        // The pure logic holds the three tentative constants (§87.0).
        val logic = File(root, "data/MusicLogic.kt").readText()
        assertTrue(
            "MusicLogic holds the tentative caps and gates (§87.0)",
            logic.contains("MAX_BYTES") &&
                logic.contains("WARN_BYTES") &&
                logic.contains("TITLE_MAX_CHARS") &&
                logic.contains("PAUSED_AUTO_STOP_MS") &&
                logic.contains("LOAD_TIMEOUT_MS") &&
                logic.contains("fun validatePickedFile(") &&
                logic.contains("fun formatDuration(")
        )

        // The repository: avatars bucket, replace-before-delete order (§87.2).
        val repo = File(root, "data/MusicRepository.kt").readText()
        assertTrue(
            "MusicRepository uses the avatars bucket and the new-first replace order (§87.2)",
            repo.contains("const val BUCKET = \"avatars\"") &&
                repo.contains("fun saveSong(") &&
                repo.contains("fun deleteSong(") &&
                repo.contains("fun downloadMusicBytes(") &&
                repo.contains("updateMusicFields") &&
                repo.contains("deleteQuietly(previousMusicPath)")
        )

        // The player: MediaPlayer (not Media3), focus pause without
        // resume, headset pause, ten-minute paused stop (§87.5).
        val player = File(root, "util/MusicPlayer.kt").readText()
        assertTrue(
            "the player is system MediaPlayer with focus/noisy/pause-timeout handling (§87.5)",
            player.contains("MediaPlayer()") &&
                !player.contains("ExoPlayer") &&
                !player.contains("Media3") &&
                player.contains("ACTION_AUDIO_BECOMING_NOISY") &&
                player.contains("PAUSED_AUTO_STOP_MS") &&
                player.contains("fun toggle(") &&
                player.contains("fun seekTo(") &&
                player.contains("fun setLoop(")
        )

        // The foreground service mirrors player state into a
        // notification with play/pause and close (§87.5).
        val service = File(root, "data/MusicPlaybackService.kt").readText()
        assertTrue(
            "the playback service is a foreground shell with toggle/close actions (§87.5)",
            service.contains("ACTION_TOGGLE") &&
                service.contains("ACTION_CLOSE") &&
                service.contains("startForeground(NOTIFICATION_ID") &&
                service.contains("music_notif_pause") &&
                service.contains("music_notif_close")
        )

        // The manifest declares the new permission and the service type (§87.5).
        val manifest = File(root, "../../../../AndroidManifest.xml").readText()
        assertTrue(
            "the manifest declares FOREGROUND_SERVICE_MEDIA_PLAYBACK and the mediaPlayback service (§87.5)",
            manifest.contains("FOREGROUND_SERVICE_MEDIA_PLAYBACK") &&
                manifest.contains("MusicPlaybackService") &&
                manifest.contains("foregroundServiceType=\"mediaPlayback\"")
        )

        // The capsule and the fullscreen player exist (§87.4).
        val capsule = File(root, "ui/music/MusicCapsule.kt").readText()
        assertTrue(
            "the capsule renders with play toggle, duration badge and error retry (§87.4)",
            capsule.contains("fun ProfileMusicCapsule(") &&
                capsule.contains("music_capsule_error") &&
                capsule.contains("music_capsule_retry")
        )
        val playerScreen = File(root, "ui/music/MusicPlayerScreen.kt").readText()
        assertTrue(
            "the fullscreen player has the 72dp main button, slider and loop switch (§87.4)",
            playerScreen.contains("fun MusicPlayerScreen(") &&
                playerScreen.contains(".size(72.dp)") &&
                playerScreen.contains("Slider(") &&
                playerScreen.contains("music_player_loop")
        )

        // The settings group exists with add/replace/delete (§87.3).
        val settings = File(root, "ui/music/MusicSettingsCard.kt").readText()
        assertTrue(
            "the settings card has the add/replace/delete flow and the service note (§87.3)",
            settings.contains("fun MusicSettingsCard(") &&
                settings.contains("music_settings_add") &&
                settings.contains("music_settings_replace") &&
                settings.contains("music_settings_delete_title") &&
                settings.contains("music_settings_service_note")
        )

        // Wiring: the capsule is on both profile pages and the
        // settings card is in edit-profile; the player route and
        // the notification bus exist (§87.4/§87.6).
        val friendProfile = File(root, "ui/contacts/FriendProfileScreen.kt").readText()
        assertTrue(
            "the friend profile page shows the capsule (§87.4)",
            friendProfile.contains("ProfileMusicCapsule(") &&
                friendProfile.contains("onOpenMusicPlayer")
        )
        val meTab = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the Me tab shows the capsule with a manage line (§87.4)",
            meTab.contains("ProfileMusicCapsule(") &&
                meTab.contains("music_capsule_manage")
        )
        val meScreens = File(root, "ui/me/MeScreens.kt").readText()
        assertTrue(
            "edit-profile hosts the music settings card (§87.3)",
            meScreens.contains("MusicSettingsCard(")
        )
        val main = File(root, "MainActivity.kt").readText()
        assertTrue(
            "the music player route and notification bus exist (§87.4/§87.6)",
            main.contains("music_player/{ownerId}") &&
                main.contains("EXTRA_OPEN_MUSIC_OWNER") &&
                main.contains("OpenMusicBus")
        )
        val app = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "the app owns the music repository and player (§87.6)",
            app.contains("lateinit var music: ") &&
                app.contains("lateinit var musicPlayer: ") &&
                app.contains("musicPlayer.onPlaybackStarted")
        )

        // schema-v20 exists with the four columns, the grant, the
        // bucket and its verification queries (§87.1).
        val schema = File(root, "../../../../../../../schema-v20.sql").readText()
        assertTrue(
            "schema-v20 adds the columns, the grant and the avatars bucket (§87.1)",
            schema.contains("music_title") &&
                schema.contains("music_path") &&
                schema.contains("music_cover_path") &&
                schema.contains("music_duration_s") &&
                schema.contains("grant update (music_title, music_path, music_cover_path, music_duration_s)") &&
                schema.contains("insert into storage.buckets") &&
                schema.contains("'avatars'") &&
                schema.contains("has_column_privilege")
        )

        // The new keys exist in both languages.
        val resDir = File(root, "../../../../res").canonicalFile
        val keys = listOf(
            "music_player_title", "music_capsule_error", "music_capsule_retry",
            "music_capsule_manage", "music_player_source_visitor",
            "music_player_source_mine", "music_player_loop",
            "music_notif_channel", "music_notif_play", "music_notif_pause",
            "music_notif_close", "music_settings_title", "music_settings_add",
            "music_settings_replace", "music_settings_delete",
            "music_settings_delete_title", "music_settings_save",
            "music_settings_saved", "music_settings_deleted",
            "music_settings_title_label", "music_settings_cover",
            "music_settings_pick_cover", "music_settings_preview",
            "music_settings_not_mp3", "music_settings_too_large",
            "music_settings_large_note", "music_settings_no_duration",
            "music_settings_service_note", "music_settings_needs_upgrade",
            "music_save_failed"
        )
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2325.xml").readText()
            for (key in keys) {
                assertTrue(
                    "strings_v2325 carries $key in $dirName (§87)",
                    text.contains("name=\"$key\"")
                )
            }
        }
    }

    @Test
    fun v2326_wiringPatrolStaysWired() {
        val root = mainSourceRoot()

        // §88 F-T1: a missing tcpay table reads as "the server
        // still needs one step" — the pure detector plus the
        // repository's use of it.
        val tcpayLogic = File(root, "data/TcpayLogic.kt").readText()
        assertTrue(
            "TcpayLogic detects a missing schema by code and text (§88 F-T1)",
            tcpayLogic.contains("fun isSchemaMissing(") &&
                tcpayLogic.contains("PGRST205") &&
                tcpayLogic.contains("42P01") &&
                tcpayLogic.contains("schema cache")
        )
        // §117.7: classify's body moved from the repository to
        // TcpayLogic (pure, testable through TcpayFailureFacts);
        // the repository only delegates now. The mapping is
        // unchanged — the code is read from
        // PostgrestRestException.code, not RestException.error.
        assertTrue(
            "TcpayLogic.classifyTcpayFailureFacts maps a missing schema to RPC_MISSING (§88 F-T1, §117.7)",
            tcpayLogic.contains("isSchemaMissing(code, raw)") &&
                tcpayLogic.contains("TcpayRepository.Failure.RPC_MISSING")
        )
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "TcpayRepository.classify still delegates to TcpayLogic (§88 F-T1, §117.7)",
            repo.contains("TcpayLogic.classifyTcpayFailure(e)")
        )

        // §88 F-T2/F-T3: the wallet's pull-to-refresh awaits the
        // load, and an open that succeeds still fails honestly
        // when the ledger read fails.
        val screens = File(root, "ui/tcpay/TcpayScreens.kt").readText()
        assertTrue(
            "the wallet load is a suspend function the refresh awaits (§88 F-T2)",
            screens.contains("suspend fun loadSuspend()") &&
                screens.contains("loadSuspend()") &&
                screens.contains("refreshing = true")
        )
        // §117.7: the Failed branches gained the copyable `detail`
        // second argument, so the literal now carries it too —
        // still exactly the two ledger-failure sites (first load
        // and the ledger read after opening).
        assertTrue(
            "an open with a failed ledger read lands on Failed, not an empty ledger (§88 F-T3, §117.7)",
            screens.replace(Regex("\\s+"), "")
                .split("TcpayWalletUi.Failed(ledger.failure,ledger.detail)").size - 1 == 2
        )
        assertTrue(
            "the transfer page retries by reloading and re-sends the debited amount (§88 F-T4/F-T5)",
            screens.contains("reloadTick") &&
                screens.contains("LaunchedEffect(peerId, reloadTick)") &&
                screens.contains("cardFailedAmount") &&
                screens.contains("cardFailedAmount = amount!!")
        )
        assertTrue(
            "the ledger maps gift_out to its own label (§88 F-T6)",
            screens.contains("\"gift_out\" -> R.string.tcpay_ledger_gift_out")
        )

        // §88 F-T4/F-T5/F-T6: the packet page retries by reloading,
        // re-sends the debited snapshot, and gifts get their own
        // claim button.
        val packets = File(root, "ui/tcpay/PacketScreens.kt").readText()
        assertTrue(
            "the packet page retries by reloading and re-sends the debited snapshot (§88 F-T4/F-T5)",
            packets.contains("reloadTick") &&
                packets.contains("LaunchedEffect(peerOrGroupId, reloadTick)") &&
                packets.contains("cardFailedSnapshot") &&
                packets.contains("PacketCardSnapshot(") &&
                packets.contains("snap.total") &&
                packets.contains("snap.blessing")
        )
        assertTrue(
            "a gift's claim button says accept, a packet's says open (§88 F-T6)",
            packets.contains("tcpay_gift_sheet_open") &&
                packets.contains("tcpay_packet_sheet_open")
        )

        // §88 F-M1/F-M2/F-M5/F-M6: the player releases an errored
        // player, only stops voice once music really starts, keeps
        // the position across the ten-minute auto-stop, and can
        // start a song at a dragged position.
        val player = File(root, "util/MusicPlayer.kt").readText()
        assertTrue(
            "an errored player is released and never resumed (§88 F-M1)",
            player.contains("setOnErrorListener") &&
                player.substringAfter("setOnErrorListener").contains("releasePlayer()") &&
                player.contains("if (_state.value.error) return")
        )
        assertTrue(
            "voice stops only after the music player really starts (§88 F-M2)",
            player.indexOf("onPlaybackStarted?.invoke()") >
                player.indexOf("p.start()")
        )
        assertTrue(
            "the ten-minute auto-stop keeps the song and its position (§88 F-M5)",
            player.contains("fun autoStop()") &&
                player.contains("autoStop()") &&
                player.contains("resumeAt")
        )
        assertTrue(
            "toggle/play accept a start position (§88 F-M6)",
            player.contains("startPositionMs")
        )
        val playerScreen = File(root, "ui/music/MusicPlayerScreen.kt").readText()
        assertTrue(
            "the fullscreen slider starts an unplayed song at the dragged position (§88 F-M6; §132.2 F6 re-pinned: the slider now goes through seekOrPlayFrom, which carries the dragged position into toggle — the bare startPositionMs call left the screen)",
            playerScreen.contains("app.musicPlayer.seekOrPlayFrom(") &&
                playerScreen.contains("shownPositionMs")
        )

        // §88 F-M3: deleting a song clears the row before the
        // files go, so a failed clear never strands a dangling row.
        val musicRepo = File(root, "data/MusicRepository.kt").readText()
        val deleteBody = musicRepo.substringAfter("suspend fun deleteSong(")
        assertTrue(
            "deleteSong clears the row before deleting the files (§88 F-M3)",
            deleteBody.indexOf("clearMusicFields()") <
                deleteBody.indexOf("deleteQuietly(previousMusicPath)")
        )

        // §88 F-M4: a new pick and a cancelled editor both stop a
        // running local preview.
        val settings = File(root, "ui/music/MusicSettingsCard.kt").readText()
        assertTrue(
            "a new pick and a cancelled editor stop the local preview (§88 F-M4)",
            settings.contains("song?.isLocalPreview == true") &&
                settings.contains("app.musicPlayer.stop()")
        )

        // §88 F-T6: schema-v21 exists (gift_out, both daily-cap
        // predicates), v19/v20 are untouched, and the new strings
        // exist in both languages. The repo root is seven levels
        // above the android source root.
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val v21 = File(projectRoot, "schema-v21.sql").readText()
        assertTrue(
            "schema-v21 re-labels gift sends and counts them in both daily caps (§88 F-T6)",
            v21.contains("case when p_kind = 'gift' then 'gift_out'") &&
                v21.split("kind in ('transfer_out', 'packet_out', 'gift_out')").size - 1 == 2
        )
        val v19 = File(projectRoot, "schema-v19.sql").readText()
        val v20 = File(projectRoot, "schema-v20.sql").readText()
        assertTrue(
            "schema-v19 and schema-v20 carry no gift_out (§88 F-T6)",
            !v19.contains("gift_out") && !v20.contains("gift_out")
        )
        val resDir = File(root, "../../../../res").canonicalFile
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2326.xml").readText()
            for (key in listOf("tcpay_ledger_gift_out", "tcpay_gift_sheet_open")) {
                assertTrue(
                    "strings_v2326 carries $key in $dirName (§88)",
                    text.contains("name=\"$key\"")
                )
            }
        }
    }

    @Test
    fun v2327_patchGapsStaysWired() {
        val root = mainSourceRoot()

        // §89.1: a wallet that was never opened is its own failure
        // class, and both send pages guide the user to open it.
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "TcpayRepository.Failure carries NOT_OPENED (§89.1)",
            repo.contains("NOT_OPENED")
        )
        val screens = File(root, "ui/tcpay/TcpayScreens.kt").readText()
        assertTrue(
            "tcpayFailureText maps NOT_OPENED and the transfer page shows the open guide (§89.1)",
            screens.contains("Failure.NOT_OPENED -> R.string.tcpay_error_not_opened") &&
                screens.contains("TcpayNeedOpenCard") &&
                screens.contains("onOpenWallet: () -> Unit") &&
                screens.contains("loadFailure == TcpayRepository.Failure.NOT_OPENED")
        )
        val packets = File(root, "ui/tcpay/PacketScreens.kt").readText()
        assertTrue(
            "the packet page shows the open guide before the target check (§89.1)",
            packets.contains("TcpayNeedOpenCard") &&
                packets.contains("onOpenWallet: () -> Unit") &&
                packets.contains("loadFailure == TcpayRepository.Failure.NOT_OPENED")
        )
        val main = File(root, "MainActivity.kt").readText()
        assertTrue(
            "all four TCPay send routes pass onOpenWallet (§89.1)",
            main.split("§89.1").size - 1 == 4 &&
                main.split("onOpenWallet = { navController.navigate(\"tcpay_wallet\") }").size - 1 >= 4
        )

        // §89.2: system back in the music editor stops the preview
        // and keeps the draft; leaving the page stops it too.
        val musicCard = File(root, "ui/music/MusicSettingsCard.kt").readText()
        assertTrue(
            "the music editor intercepts system back and keeps the draft (§89.2)",
            musicCard.contains("BackHandler(enabled = editorOpen)") &&
                musicCard.contains("onEditorBack(") &&
                musicCard.contains("music_editor_draft_resume") &&
                musicCard.contains("music_editor_draft_discard") &&
                musicCard.contains("DisposableEffect(Unit)") &&
                musicCard.contains("remember(profile.id) { mutableStateOf<ByteArray?>")
        )
        val musicLogic = File(root, "data/MusicLogic.kt").readText()
        assertTrue(
            "MusicLogic decides the editor-back behaviour (§89.2)",
            musicLogic.contains("fun onEditorBack(") &&
                musicLogic.contains("EditorBackDecision")
        )

        // §89.3: a claimed gift reads as accepted on the card, the
        // sheet and the detail page — never the packet wording.
        val packetCard = File(root, "ui/chats/PacketCard.kt").readText()
        assertTrue(
            "the packet card distinguishes a claimed gift (§89.3)",
            packetCard.contains("isGift") &&
                packetCard.contains("tcpay_packet_card_gift_claimed") &&
                packetCard.contains("tcpay_packet_card_gift_claimed_mine")
        )
        assertTrue(
            "the packet sheet and detail page distinguish a claimed gift (§89.3)",
            packets.contains("tcpay_packet_sheet_gift_claimed") &&
                packets.contains("tcpay_packet_detail_gift_claimed")
        )

        // §89.4: the new strings exist in both languages, and the
        // three schema files are untouched by this client-only patch.
        val resDir = File(root, "../../../../res").canonicalFile
        val keys89 = listOf(
            "tcpay_error_not_opened", "tcpay_need_open_title",
            "tcpay_need_open_body", "tcpay_need_open_button",
            "tcpay_need_open_retry", "tcpay_packet_card_gift_claimed",
            "tcpay_packet_card_gift_claimed_mine",
            "tcpay_packet_sheet_gift_claimed",
            "tcpay_packet_detail_gift_claimed",
            "music_editor_draft_title", "music_editor_draft_resume",
            "music_editor_draft_discard"
        )
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2327.xml").readText()
            for (key in keys89) {
                assertTrue(
                    "strings_v2327 carries $key in $dirName (§89)",
                    text.contains("name=\"$key\"")
                )
            }
        }
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        assertTrue(
            "schema-v19/v20/v21 are untouched by this client-only patch (§89)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'")
        )
    }

    @Test
    fun v2328_tcpayAdminCheckinStaysWired() {
        val root = mainSourceRoot()

        // §90.4: the tentative constants, the grant verdict and the
        // check-in ledger kind live in TcpayLogic.
        val logic = File(root, "data/TcpayLogic.kt").readText()
        assertTrue(
            "TcpayLogic pins the tentative check-in amount and grant cap (§90.0)",
            logic.contains("CHECKIN_AMOUNT: Long = 10L") &&
                logic.contains("ADMIN_GRANT_MAX: Long = 10000L") &&
                logic.contains("fun checkGrantAmount(") &&
                logic.contains("GrantCheck")
        )
        assertTrue(
            "check-in is an inbound ledger kind (§90.4)",
            logic.contains("\"checkin\"")
        )

        // §90.4: the admin RPCs are typed failures and real calls.
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "TcpayRepository.Failure carries NOT_ADMIN (§90.4)",
            repo.contains("NOT_ADMIN")
        )
        // §117.7: the classify body (including the "not admin"
        // guard message) moved to TcpayLogic; the Failure enum
        // still lives in the repository.
        assertTrue(
            "the admin refusal classifies from the server message (§90.4, §117.7)",
            logic.contains("raw.contains(\"tcpay: not admin\")") &&
                logic.contains("TcpayRepository.Failure.NOT_ADMIN") &&
                repo.contains("Failure.NOT_ADMIN")
        )
        assertTrue(
            "the check-in and admin calls exist (§90.4)",
            repo.contains("fun checkinStatus(") &&
                repo.contains("fun claimCheckin(") &&
                repo.contains("fun adminOverview(") &&
                repo.contains("fun adminGrant(") &&
                repo.contains("fun adminLedger(") &&
                repo.contains("tcpay_checkin_status") &&
                repo.contains("tcpay_checkin") &&
                repo.contains("admin_tcpay_grant") &&
                repo.contains("admin_tcpay_overview") &&
                repo.contains("admin_tcpay_ledger")
        )
        val rpc = File(root, "data/TcpayRpc.kt").readText()
        assertTrue(
            "TcpayRpc builds the admin grant and ledger arguments (§90.4)",
            rpc.contains("fun adminGrant(") &&
                rpc.contains("fun adminLedger(") &&
                rpc.contains("\"p_user\"") &&
                rpc.contains("\"p_amount\"") &&
                rpc.contains("\"p_note\"") &&
                rpc.contains("\"p_limit\"")
        )

        // §90.2: the wallet carries its own check-in card with its
        // own failure channel, and the ledger knows the new kind.
        val screens = File(root, "ui/tcpay/TcpayScreens.kt").readText()
        assertTrue(
            "the wallet shows a check-in card under the balance (§90.2)",
            screens.contains("TcpayCheckinCard") &&
                screens.contains("TcpayCheckinUi") &&
                screens.contains("checkinUi") &&
                screens.contains("tcpay_checkin_button") &&
                screens.contains("tcpay_checkin_claimed") &&
                screens.contains("\"checkin\" -> R.string.tcpay_ledger_checkin")
        )
        assertTrue(
            "tcpayFailureText maps NOT_ADMIN (§90.4)",
            screens.contains("Failure.NOT_ADMIN -> R.string.tcpay_error_not_admin")
        )
        assertTrue(
            "the ledger row and detail dialog are reusable by the admin page (§90.4)",
            screens.contains("internal fun TcpayLedgerRowView(") &&
                screens.contains("internal fun TcpayLedgerDetailDialog(")
        )

        // §90.3: the admin page has all three sections, the menu
        // links it, and the route exists.
        val adminScreens = File(root, "ui/tcpay/TcpayAdminScreens.kt").readText()
        assertTrue(
            "the admin page has totals, grants and ledgers (§90.3)",
            adminScreens.contains("fun TcpayAdminScreen(") &&
                adminScreens.contains("tcpay_admin_overview_title") &&
                adminScreens.contains("tcpay_admin_grant_title") &&
                adminScreens.contains("tcpay_admin_ledger_title") &&
                adminScreens.contains("tcpay_admin_not_admin_title") &&
                adminScreens.contains("TcpayLedgerRowView(") &&
                adminScreens.contains("TcpayLedgerDetailDialog(")
        )
        val menu = File(root, "ui/me/AdminScreens.kt").readText()
        assertTrue(
            "the admin menu links the coin-management page (§90.3)",
            menu.contains("onOpenTcpayAdmin") &&
                menu.contains("tcpay_admin_menu_title")
        )
        val main = File(root, "MainActivity.kt").readText()
        assertTrue(
            "the tcpay_admin route exists and the menu navigates to it (§90.3)",
            main.contains("composable(\"tcpay_admin\")") &&
                main.contains("navController.navigate(\"tcpay_admin\")")
        )

        // §90.1/§90.5: the new strings exist in both languages, the
        // new schema file holds the check-in table and functions,
        // and v19/v20/v21 are untouched.
        val resDir = File(root, "../../../../res").canonicalFile
        val keys90 = listOf(
            "tcpay_ledger_checkin", "tcpay_checkin_title",
            "tcpay_checkin_body", "tcpay_checkin_button",
            "tcpay_checkin_claimed", "tcpay_error_not_admin",
            "tcpay_admin_title", "tcpay_admin_menu_title",
            "tcpay_admin_menu_sub", "tcpay_admin_overview_title",
            "tcpay_admin_overview_balance", "tcpay_admin_overview_welcome",
            "tcpay_admin_overview_granted", "tcpay_admin_overview_checkin",
            "tcpay_admin_overview_escrow", "tcpay_admin_grant_title",
            "tcpay_admin_grant_search_hint", "tcpay_admin_grant_no_match",
            "tcpay_admin_grant_selected", "tcpay_admin_grant_amount_label",
            "tcpay_admin_grant_note_label", "tcpay_admin_grant_over_max",
            "tcpay_admin_grant_too_small", "tcpay_admin_grant_no_user",
            "tcpay_admin_grant_button", "tcpay_admin_grant_confirm_title",
            "tcpay_admin_grant_confirm_body", "tcpay_admin_grant_success",
            "tcpay_admin_ledger_title", "tcpay_admin_ledger_hint",
            "tcpay_admin_ledger_button", "tcpay_admin_ledger_empty",
            "tcpay_admin_not_admin_title", "tcpay_admin_not_admin_body",
            "tcpay_admin_load_failed"
        )
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2328.xml").readText()
            for (key in keys90) {
                assertTrue(
                    "strings_v2328 carries $key in $dirName (§90)",
                    text.contains("name=\"$key\"")
                )
            }
        }
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val schema22 = File(projectRoot, "schema-v22.sql").readText()
        assertTrue(
            "schema-v22 holds the check-in table, both RPCs and the overview top-up (§90.1)",
            schema22.contains("tcpay_checkins") &&
                schema22.contains("primary key (user_id, checkin_date)") &&
                schema22.contains("tcpay_checkin()") &&
                schema22.contains("tcpay_checkin_status()") &&
                schema22.contains("'total_checkin'") &&
                schema22.contains("'checkin'") &&
                schema22.contains("grant select on public.tcpay_checkins") &&
                schema22.contains("revoke insert, update, delete on public.tcpay_checkins") &&
                schema22.contains("where kind in ('welcome', 'admin_grant', 'checkin')")
        )
        assertTrue(
            "schema-v19/v20/v21 are untouched by this version (§90.5)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                !File(projectRoot, "schema-v19.sql").readText().contains("tcpay_checkin") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                !File(projectRoot, "schema-v20.sql").readText().contains("tcpay_checkin") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                !File(projectRoot, "schema-v21.sql").readText().contains("tcpay_checkin")
        )
    }

    @Test
    fun v2329_patrolPolishStaysWired() {
        val root = mainSourceRoot()

        // F-91.1: the transfer page answers a missing schema with
        // the dedicated pending card, like the packet page — and
        // the not-opened guide still sits after it.
        val screensRaw = File(root, "ui/tcpay/TcpayScreens.kt").readText()
        val screens = stripCommentsAndStrings(screensRaw)
        val transferStart = screens.indexOf("fun TcpayTransferScreen(")
        assertTrue("TcpayTransferScreen must exist (§91.2 F-91.1)", transferStart >= 0)
        val transferBody = functionBody(screens, transferStart)
        assertTrue(
            "the transfer page shows the server-pending card on RPC_MISSING (§91.2 F-91.1)",
            transferBody.contains("Failure.RPC_MISSING") &&
                transferBody.contains("TcpayServerPendingCard")
        )
        assertTrue(
            "the transfer page keeps the not-opened guide after the pending branch (§89.1)",
            transferBody.indexOf(
                "if (loadFailure == TcpayRepository.Failure.RPC_MISSING)"
            ) <
                transferBody.indexOf(
                    "if (loadFailure == TcpayRepository.Failure.NOT_OPENED)"
                )
        )

        // F-91.4: the wallet reads the ledger and the check-in
        // state together — one helper, used at both load sites.
        val walletStart = screens.indexOf("fun TcpayWalletScreen(")
        assertTrue("TcpayWalletScreen must exist (§91.2 F-91.4)", walletStart >= 0)
        val walletBody = functionBody(screens, walletStart)
        assertTrue(
            "the wallet has the parallel ledger+check-in helper (§91.2 F-91.4)",
            walletBody.contains("fun loadLedgerAndCheckin(") &&
                walletBody.contains("async {") &&
                walletBody.contains("launch { loadCheckin() }")
        )
        assertTrue(
            "both wallet load sites use the parallel helper (§91.2 F-91.4)",
            // §95.3: the helper takes the loaded-window limit now —
            // both sites still go through it.
            screensRaw.split("when (val ledger = loadLedgerAndCheckin(ledgerLimit))").size - 1 == 2 &&
                !screensRaw.contains("when (val ledger = app.tcpay.loadLedger())")
        )

        // F-91.2/F-91.3: the admin page only lists users once the
        // overview proves admin, and a grant refreshes an open ledger.
        val admin = stripCommentsAndStrings(
            File(root, "ui/tcpay/TcpayAdminScreens.kt").readText()
        )
        val loadStart = admin.indexOf("fun load()")
        assertTrue("TcpayAdminScreen.load must exist (§91.2 F-91.2)", loadStart >= 0)
        val loadBody = functionBody(admin, loadStart)
        assertTrue(
            "the admin page lists users only after a Ready overview (§91.2 F-91.2)",
            loadBody.contains("loadOverview()") &&
                loadBody.contains("TcpayAdminOverviewUi.Ready") &&
                loadBody.contains("loadUsers()") &&
                loadBody.indexOf("loadOverview()") <
                    loadBody.indexOf("TcpayAdminOverviewUi.Ready")
        )
        val grantStart = admin.indexOf("suspend fun doGrant(")
        assertTrue("TcpayAdminScreen.doGrant must exist (§91.2 F-91.3)", grantStart >= 0)
        val grantBody = functionBody(admin, grantStart)
        assertTrue(
            "a successful grant refreshes the open ledger (§91.2 F-91.3)",
            grantBody.contains("loadOverview()") &&
                grantBody.contains("TcpayAdminLedgerUi.Ready") &&
                grantBody.contains("loadLedger(userId)")
        )

        // §91.1: the "站长发发放" typo exists nowhere in code or
        // strings — the admin-grant ledger line reads "管理员发放".
        for (file in mainKotlinFiles()) {
            assertFalse(
                "${file.name} must not contain 站长发发放 (§91.1)",
                file.readText().contains("站长发发放")
            )
        }
        val resDir = File(root, "../../../../res").canonicalFile
        for (dirName in listOf("values", "values-en")) {
            val dir = File(resDir, dirName)
            for (file in dir.listFiles()
                ?.filter { it.name.startsWith("strings_") } ?: emptyList()) {
                assertFalse(
                    "${file.name} must not contain 站长发发放 (§91.1)",
                    file.readText().contains("站长发发放")
                )
            }
        }
        assertTrue(
            "the admin-grant ledger line still reads 管理员发放 (§91.1)",
            File(resDir, "values/strings_v2323.xml").readText()
                .contains("name=\"tcpay_ledger_admin_grant\">管理员发放<")
        )

        // §91.3: version bump, no new schema, v19–v22 untouched.
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        // §91.3, retired in §92: the version pin lives only in the
        // newest guard test — v2.3.30 / versionCode 82 is pinned
        // by v2330_groupInviteLinkStaysWired below, and this
        // §91 test no longer gets to claim the tree is 2.3.29.
        // (Same for the "no schema-v23" claim that used to sit
        // here: §92 legitimately introduces schema-v23, and the
        // §92 test owns its assertions now.)
        assertTrue(
            "schema-v19/v20/v21/v22 are untouched by this version (§91.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                !File(projectRoot, "schema-v19.sql").readText().contains("tcpay_checkin") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins")
        )
    }

    @Test
    fun v2330_groupInviteLinkStaysWired() {
        val root = mainSourceRoot()

        // §92.1: the invite parser — its own path, its own token
        // shape, mutually exclusive with the other four parsers.
        val qr = File(root, "util/GroupInviteQrContent.kt").readText()
        assertTrue(
            "the group parser owns the group/ path (§92.1)",
            qr.contains("tuxunchat://group/") &&
                qr.contains("fun parseToken(") &&
                qr.contains("TOKEN_LENGTH = 32")
        )
        val logic = File(root, "data/GroupLogic.kt").readText()
        assertTrue(
            "only the owner or an admin reviews applications (§92.1)",
            logic.contains("fun canReviewJoinRequests(") &&
                logic.contains("ROLE_ADMIN")
        )
        val rpc = File(root, "data/GroupRpc.kt").readText()
        assertTrue(
            "the four invite RPC builders exist (§92.2)",
            rpc.contains("object GroupInviteRpcParams") &&
                rpc.contains("fun inviteLink(") &&
                rpc.contains("fun invitePreview(") &&
                rpc.contains("fun joinApply(") &&
                rpc.contains("fun joinDecide(")
        )
        val models = File(root, "data/Models.kt").readText()
        assertTrue(
            "the invite models exist (§92.3)",
            models.contains("data class GroupInviteLink(") &&
                models.contains("data class GroupInvitePreview(") &&
                models.contains("data class GroupJoinRequest(")
        )

        // §92.4: the repository — four RPC calls plus the key wrap
        // after approval, through the existing self-heal.
        val repoRaw = File(root, "data/GroupRepository.kt").readText()
        val repo = stripCommentsAndStrings(repoRaw)
        for (name in listOf(
            "fun loadInviteLink(", "fun previewInvite(",
            "fun applyToJoin(", "fun loadJoinRequests(",
            "fun decideJoinRequest("
        )) {
            assertTrue("GroupRepository must have $name (§92.4)", repo.contains(name))
        }
        val decideStart = repo.indexOf("fun decideJoinRequest(")
        assertTrue("decideJoinRequest must exist (§92.4)", decideStart >= 0)
        val decideBody = functionBody(repo, decideStart)
        assertTrue(
            "approval wraps keys through the existing self-heal (§92.4)",
            decideBody.contains("healWraps(groupId)")
        )
        assertTrue(
            "the repository calls the invite RPCs by name (§92.4)",
            repoRaw.contains("\"group_invite_link\"") &&
                repoRaw.contains("\"group_invite_preview\"") &&
                repoRaw.contains("\"group_join_apply\"") &&
                repoRaw.contains("\"group_join_decide\"")
        )

        // §92.5: the two pages, the manage entry with its badge,
        // the scan branch and the deep-link bus — and scanning
        // never joins directly.
        val pages = stripCommentsAndStrings(
            File(root, "ui/groups/GroupInviteLinkScreens.kt").readText()
        )
        assertTrue(
            "both invite pages exist (§92.5)",
            pages.contains("fun GroupInviteLinkScreen(") &&
                pages.contains("fun GroupJoinScreen(")
        )
        assertTrue(
            "the honest line is on both pages (§92.5)",
            pages.contains("R.string.group_invite_honest")
        )
        assertTrue(
            "the QR code reuses the existing encoder (§92.5)",
            pages.contains("QrBitmap.encode(")
        )
        assertFalse(
            "scanning or opening a link never joins directly (§92.0)",
            pages.contains("inviteMembers(")
        )
        val manage = stripCommentsAndStrings(
            File(root, "ui/groups/GroupManageScreens.kt").readText()
        )
        assertTrue(
            "the manage page has the invite entry with its badge (§92.5)",
            manage.contains("R.string.group_manage_invite") &&
                manage.contains("pendingJoinCount") &&
                manage.contains("onOpenInviteLink")
        )
        val scan = stripCommentsAndStrings(
            File(root, "ui/contacts/ScanScreen.kt").readText()
        )
        assertTrue(
            "the scanner routes group codes to the application page (§92.5)",
            scan.contains("GroupInviteQrContent.parseToken") &&
                scan.contains("onOpenGroupJoin")
        )
        val bus = File(root, "util/InteractionNotifier.kt").readText()
        assertTrue(
            "the group-invite deep-link bus exists (§92.5)",
            bus.contains("object OpenGroupInviteBus")
        )
        val main = stripCommentsAndStrings(
            File(root, "ui/main/MainScreen.kt").readText()
        )
        assertTrue(
            "the main screen consumes the group-invite bus (§92.5)",
            main.contains("OpenGroupInviteBus") &&
                main.contains("onOpenGroupJoin")
        )
        val activityFile = File(
            root,
            "../../../../java/com/tuxunchat/android/MainActivity.kt"
        )
        val activityRaw = activityFile.readText()
        val activity = stripCommentsAndStrings(activityRaw)
        assertTrue(
            "the activity wires both invite routes and the deep link (§92.5)",
            activityRaw.contains("group_invite_link/{groupId}") &&
                activityRaw.contains("group_join/{token}") &&
                activity.contains("GroupInviteLinkScreen(") &&
                activity.contains("GroupJoinScreen(") &&
                activity.contains("GroupInviteQrContent.parseToken")
        )

        // §92.2/§92.7: schema-v23 — two tables, four functions, the
        // admin helper, zero direct writes, and no function body
        // touches group_keys (the server never sees a group key).
        // SQL comments are `--` lines, which the Kotlin comment
        // stripper does not know — blank them first.
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val schemaFile = File(projectRoot, "schema-v23.sql")
        assertTrue("schema-v23.sql must exist (§92.2)", schemaFile.exists())
        val schemaRaw = schemaFile.readText()
        val schemaCode = schemaRaw.replace(Regex("--[^\\n]*"), " ")
        for (needle in listOf(
            "group_invite_links", "group_join_requests",
            "is_group_admin", "group_invite_link",
            "group_invite_preview", "group_join_apply",
            "group_join_decide"
        )) {
            assertTrue("schema-v23 must define $needle (§92.2)", schemaCode.contains(needle))
        }
        assertFalse(
            "no schema-v23 code touches group_keys (§92.0)",
            schemaCode.contains("group_keys")
        )
        assertTrue(
            "both invite tables deny direct writes (§92.2)",
            schemaCode.contains("revoke insert, update, delete on public.group_invite_links") &&
                schemaCode.contains("revoke insert, update, delete on public.group_join_requests")
        )
        assertTrue(
            "schema-v19/v20/v21/v22 are untouched by this version (§92.7)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins")
        )

        // §92.7, retired in §93: the version pin lives only in the
        // newest guard test — v2.3.31 / versionCode 83 is pinned
        // by v2331_groupManageCompletionStaysWired below, and this
        // §92 test no longer gets to claim the tree is 2.3.30.
        // (The strings_v2330 bilingual check stays: the file is
        // still there and still has to match across locales.)
        val resDir = File(root, "../../../../res").canonicalFile
        val zhKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2330.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val enKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2330.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2330 must exist in both locales with the same keys (§92.7)",
            zhKeys.isNotEmpty() && zhKeys == enKeys
        )
    }

    @Test
    fun v2331_groupManageCompletionStaysWired() {
        val root = mainSourceRoot()

        // §93.2: the kick matrix — owner any member, admin plain
        // members only.
        val logic = File(root, "data/GroupLogic.kt").readText()
        assertTrue(
            "canKick must know the admin rule (§93.2)",
            logic.contains("fun canKick(") &&
                logic.contains("ROLE_ADMIN") &&
                logic.contains("target.role == GroupMemberRow.ROLE_MEMBER")
        )
        assertTrue(
            "the join-request poll interval is a named constant (§93.2)",
            logic.contains("JOIN_REQUESTS_POLL_MS = 20_000L")
        )

        // §93.2/§93.3: the repository — transfer cache demotes the
        // old owner to a plain member, kick refuses honestly, and
        // the join-request tick flows from realtime + decisions.
        // (String literals live in repoRaw: the stripper blanks
        // them out of repo, so literal checks go to repoRaw.)
        val repoRaw = File(root, "data/GroupRepository.kt").readText()
        val repo = stripCommentsAndStrings(repoRaw)
        val transferStart = repo.indexOf("fun transferOwnership(")
        assertTrue("transferOwnership must exist (§93.2)", transferStart >= 0)
        val transferBody = functionBody(repo, transferStart)
        assertTrue(
            "the old owner becomes a plain member after transfer (§93.2)",
            transferBody.contains("ROLE_MEMBER") &&
                !transferBody.contains("ROLE_ADMIN")
        )
        assertTrue(
            "kick refuses with the two new wordings (§93.2)",
            repoRaw.contains("group_kick_admin_member_only") &&
                repoRaw.contains("group_kick_no_permission") &&
                !repoRaw.contains("group_kick_owner_only")
        )
        assertTrue(
            "the join-request tick exists and is bumped (§93.3)",
            repoRaw.contains("val joinRequestsChanged: StateFlow<Long>") &&
                repoRaw.contains("fun bumpJoinRequestsChanged()") &&
                repoRaw.contains("bumpJoinRequestsChanged()")
        )
        val joinFlows = Regex("table = \"group_join_requests\"")
            .findAll(repoRaw).count()
        assertTrue(
            "the realtime channel watches join requests, insert + update (§93.3)",
            joinFlows == 2
        )
        val decideStart = repo.indexOf("fun decideJoinRequest(")
        assertTrue("decideJoinRequest must exist (§93.3)", decideStart >= 0)
        assertTrue(
            "a decision bumps the tick for the manage badge (§93.3)",
            functionBody(repo, decideStart).contains("bumpJoinRequestsChanged()")
        )

        // §93.4: both pages follow the tick; the invite page also
        // polls while it is open.
        val invite = File(root, "ui/groups/GroupInviteLinkScreens.kt").readText()
        assertTrue(
            "the invite page follows the tick and polls (§93.4)",
            invite.contains("joinRequestsChanged") &&
                invite.contains("JOIN_REQUESTS_POLL_MS") &&
                invite.contains("delay(GroupLogic.JOIN_REQUESTS_POLL_MS)")
        )
        val manage = File(root, "ui/groups/GroupManageScreens.kt").readText()
        assertTrue(
            "the manage page re-counts the badge on the tick (§93.4)",
            manage.contains("joinRequestsChanged") &&
                manage.contains("fun refreshPendingCount()") &&
                manage.contains("refreshPendingCount()")
        )

        // §93.4: the transfer confirmation promises only what is
        // true under both server generations (no "admin", no
        // "ordinary member" in the promise itself).
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val coreZh = File(projectRoot, "app/src/main/res/values/strings_core.xml").readText()
        val coreEn = File(projectRoot, "app/src/main/res/values-en/strings_core.xml").readText()
        assertTrue(
            "the transfer confirmation names the new owner's powers (§93.4)",
            coreZh.contains("name=\"gmanage_transfer_body\"") &&
                coreZh.contains("转让后你不再是群主") &&
                !coreZh.contains("转让后你会变成管理员") &&
                coreEn.contains("You will no longer be the owner")
        )
        assertTrue(
            "the old kick refusal is gone (§93.2)",
            !coreZh.contains("group_kick_owner_only") &&
                !coreEn.contains("group_kick_owner_only")
        )

        // §93.1/§93.6: schema-v24 — transfer demotion, admin kick
        // policies, realtime publication guard; no group_keys writes.
        // SQL comments are `--` lines, which the Kotlin comment
        // stripper does not know — blank them first.
        val schemaFile = File(projectRoot, "schema-v24.sql")
        assertTrue("schema-v24.sql must exist (§93.1)", schemaFile.exists())
        val schemaRaw = schemaFile.readText()
        val schemaCode = schemaRaw.replace(Regex("--[^\\n]*"), " ")
        for (needle in listOf(
            "group_transfer_ownership", "group_members_delete",
            "group_keys_delete", "supabase_realtime",
            "group_join_requests", "pg_tables"
        )) {
            assertTrue("schema-v24 must define $needle (§93.1)", schemaCode.contains(needle))
        }
        assertTrue(
            "the transfer demotes the old owner to member (§93.1)",
            schemaCode.contains("set role = 'member'")
        )
        assertTrue(
            "the delete policies let admins act on plain members (§93.1)",
            schemaCode.contains("role = 'admin'")
        )
        assertFalse(
            "no schema-v24 statement writes group_keys (§93.1)",
            schemaCode.contains("insert into public.group_keys") ||
                schemaCode.contains("update public.group_keys") ||
                schemaCode.contains("delete from public.group_keys")
        )
        assertTrue(
            "schema-v19/v20/v21/v22/v23 are untouched by this version (§93.6)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests")
        )

        // §93.6, retired in §94: the version pin lives only in the
        // newest guard test — v2.3.32 / versionCode 84 is pinned
        // by v2332_voicePolishStaysWired below, and this §93 test
        // no longer gets to claim the tree is 2.3.31.
        // (The strings_v2331 bilingual check stays: the file is
        // still there and still has to match across locales.)
        val resDir = File(root, "../../../../res").canonicalFile
        val zhKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2331.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val enKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2331.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2331 must exist in both locales with the same keys (§93.6)",
            zhKeys.isNotEmpty() && zhKeys == enKeys &&
                zhKeys.contains("group_kick_no_permission") &&
                zhKeys.contains("group_kick_admin_member_only")
        )
    }

    @Test
    fun v2332_voicePolishStaysWired() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile

        // §94.2, retired in §107: the speed ladder is gone by
        // station order (v2.3.44) — VoiceLogic holds no ladder,
        // the player remembers nothing per conversation, the
        // pill is gone from both bubbles, and no page passes a
        // conversation key any more. These assertions pin the
        // removal, not the feature.
        val logic = File(root, "util/VoiceLogic.kt").readText()
        assertTrue(
            "VoiceLogic must hold no speed ladder (§94.2, retired §107)",
            !logic.contains("SPEED_STEPS") &&
                !logic.contains("fun nextSpeed(") &&
                !logic.contains("fun formatSpeed(")
        )
        val playerRaw = File(root, "util/VoicePlayer.kt").readText()
        assertTrue(
            "VoicePlayer must remember no speeds per conversation (§94.2, retired §107)",
            !playerRaw.contains("speeds") &&
                !playerRaw.contains("fun speedFor(") &&
                !playerRaw.contains("fun cycleSpeed(") &&
                !playerRaw.contains("conversationKey") &&
                !playerRaw.contains("PlaybackParams") &&
                !playerRaw.contains("applySpeed")
        )
        assertTrue(
            "VoicePlayback must carry no speed and no conversation (§94.2, retired §107)",
            !playerRaw.contains("val speed: Float") &&
                !playerRaw.contains("val conversationKey: String")
        )

        // §94.3: completion is the only thing that marks a clip
        // listened — the player fires the callback, the app wires
        // it to both stores, and neither bubble marks on tap.
        assertTrue(
            "VoicePlayer must fire onPlaybackCompleted at the end (§94.3)",
            playerRaw.contains("var onPlaybackCompleted: ((String) -> Unit)?") &&
                playerRaw.contains("onPlaybackCompleted?.invoke(messageId)")
        )
        val appRaw = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "the app must mark completion in both voice stores (§94.3)",
            appRaw.contains("voicePlayer.onPlaybackCompleted") &&
                appRaw.contains("chatStore.markVoicePlayed(id)") &&
                appRaw.contains("groupStore.markVoicePlayed(id)")
        )
        val bubblesRaw = File(root, "ui/chats/ChatBubbles.kt").readText()
        val groupRaw = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "no bubble may mark a clip listened on tap (§94.3)",
            !bubblesRaw.contains("markVoicePlayed") &&
                !groupRaw.contains("markVoicePlayed")
        )

        // §94.2, retired in §107: neither bubble shows a speed
        // pill any more, and no page keys anything by
        // conversation.
        assertTrue(
            "neither voice bubble may show a speed pill (§94.2, retired §107)",
            !bubblesRaw.contains("cycleSpeed(") &&
                !bubblesRaw.contains("formatSpeed(") &&
                !bubblesRaw.contains("speeds.collectAsState()") &&
                !groupRaw.contains("cycleSpeed(") &&
                !groupRaw.contains("formatSpeed(") &&
                !groupRaw.contains("speeds.collectAsState()")
        )
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "no page may pass a conversation key for speeds (§94.2, retired §107)",
            !chatScreen.contains("conversationKey") &&
                !groupRaw.contains("conversationKey")
        )

        // §94.4, retired in §107: transcription is gone by
        // station order — no transcript state, no transcript
        // copy, no VoiceTranscriber file at all.
        assertTrue(
            "neither bubble may hold transcription state (§94.4, retired §107)",
            !bubblesRaw.contains("transcriptCopyable") &&
                !bubblesRaw.contains("chat_transcript_copied") &&
                !bubblesRaw.contains("VoiceTranscriber") &&
                !groupRaw.contains("transcriptCopyable") &&
                !groupRaw.contains("chat_transcript_copied") &&
                !groupRaw.contains("VoiceTranscriber") &&
                !File(root, "util/VoiceTranscriber.kt").exists()
        )

        // §94.5, retired in §95: the version pin lives only in the
        // newest guard test — v2.3.33 / versionCode 85 is pinned
        // by v2333_monthlyStatementStaysWired below, and this
        // §94 test no longer gets to claim the tree is 2.3.32.
        // (The strings_v2332 bilingual check stays: the file is
        // still there and still has to match across locales.)
        val resDir = File(root, "../../../../res").canonicalFile
        val zhKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2332.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val enKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2332.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2332 must exist in both locales with the same keys (§94.5)",
            zhKeys.isNotEmpty() && zhKeys == enKeys &&
                zhKeys.contains("about_log_2332") &&
                !zhKeys.contains("chat_transcript_copied")
        )
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§94.5)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    @Test
    fun v2333_monthlyStatementStaysWired() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile

        // §95.2: the monthly totals live in pure logic (TcpayLogic)
        // — grouping, in/out/net, locale month labels.
        val logic = File(root, "data/TcpayLogic.kt").readText()
        assertTrue(
            "TcpayLogic must group the ledger into month summaries (§95.2)",
            logic.contains("data class MonthSummary(") &&
                logic.contains("fun monthlySummaries(") &&
                logic.contains("fun monthLabel(")
        )
        assertTrue(
            "TcpayLogic must build the export text from pure functions (§95.4)",
            logic.contains("fun formatExportDate(") &&
                logic.contains("fun exportLedgerLine(") &&
                logic.contains("fun buildLedgerExport(")
        )

        // §95.2/95.3/95.4: the wallet page groups the ledger by
        // month (current month open by default), grows the loaded
        // window on demand, and exports only the loaded rows.
        val walletRaw =
            File(root, "ui/tcpay/TcpayScreens.kt").readText()
        assertTrue(
            "the wallet must group the ledger by month and open the current month (§95.2)",
            // §121: the summary is derived from the filtered
            // rows now, so the month groups follow the active
            // bill filter instead of always showing everything.
            walletRaw.contains("TcpayLogic.monthlySummaries(filtered)") &&
                walletRaw.contains("TcpayMonthHeader(") &&
                walletRaw.contains("expandedMonths")
        )
        assertTrue(
            "the wallet must load more rows on demand and re-derive the summary (§95.3)",
            walletRaw.contains("var ledgerLimit by remember { mutableStateOf(100) }") &&
                walletRaw.contains("loadLedgerAndCheckin(ledgerLimit)") &&
                walletRaw.contains("ledgerLimit + 100") &&
                walletRaw.contains("tcpay_ledger_load_more")
        )
        assertTrue(
            "the wallet must export only the loaded rows and say so (§95.4)",
            walletRaw.contains("tcpay_export_button") &&
                walletRaw.contains("tcpay_export_scope") &&
                walletRaw.contains("tcpay_export_header") &&
                walletRaw.contains("Intent.ACTION_SEND") &&
                walletRaw.contains("resolveCounterpartyNames(")
        )

        // §95.1: the server-pending branch shows only the pending
        // card — the summary and the export never leak into the
        // fail-soft state.
        val pendingBranch = walletRaw.substringAfter(
            "TcpayWalletUi.ServerPending ->"
        ).substringBefore("TcpayWalletUi.NeedOpen ->")
        assertTrue(
            "the server-pending branch must not mention the summary or the export (§95.1)",
            !pendingBranch.contains("MonthSummary") &&
                !pendingBranch.contains("monthlySummaries") &&
                !pendingBranch.contains("exportLedger") &&
                pendingBranch.contains("TcpayServerPendingCard")
        )

        // §95.6, retired in §96: the version pin lives only in the
        // newest guard test — v2.3.34 / versionCode 86 is pinned
        // by v2334_momentsDraftStaysWired below, and this §95
        // test no longer gets to claim the tree is 2.3.33.
        // (The strings_v2333 bilingual check stays: the file is
        // still there and still has to match across locales.)
        val resDir = File(root, "../../../../res").canonicalFile
        val zhKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2333.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val enKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2333.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2333 must exist in both locales with the same keys (§95.5)",
            zhKeys.isNotEmpty() && zhKeys == enKeys &&
                zhKeys.contains("tcpay_month_income") &&
                zhKeys.contains("tcpay_month_expense") &&
                zhKeys.contains("tcpay_month_balance") &&
                zhKeys.contains("tcpay_month_unknown") &&
                zhKeys.contains("tcpay_ledger_load_more") &&
                zhKeys.contains("tcpay_ledger_loaded_count") &&
                zhKeys.contains("tcpay_export_button") &&
                zhKeys.contains("tcpay_export_scope") &&
                zhKeys.contains("tcpay_export_header") &&
                zhKeys.contains("tcpay_export_note_label")
        )
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§95.6)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    @Test
    fun v2334_momentsDraftStaysWired() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile

        // §96.2: the moments-draft store exists and follows the
        // DraftsStore shape — per-account files, atomic writes,
        // media next to the JSON, no server anywhere.
        val storeRaw = File(
            root, "data/MomentsDraftStore.kt"
        ).readText()
        assertTrue(
            "MomentsDraftStore must bind per account and persist the draft (§96.2)",
            storeRaw.contains("fun bindAccount(uid: String?)") &&
                storeRaw.contains("fun saveDraft(") &&
                storeRaw.contains("fun clearDraft()") &&
                storeRaw.contains("fun readMedia(") &&
                storeRaw.contains("fun loadDraftMedia(") &&
                storeRaw.contains("moments_draft_") &&
                storeRaw.contains("scopedFile") &&
                storeRaw.contains("scopedDir") &&
                storeRaw.contains("AtomicFiles.writeTextAtomic") &&
                storeRaw.contains("AtomicFiles.writeBytesAtomic")
        )
        assertTrue(
            "MomentsDraftLogic must define the empty rule and the canonical form (§96.2)",
            storeRaw.contains("fun isEmpty(") &&
                storeRaw.contains("fun normalizeVisibility(") &&
                storeRaw.contains("fun normalizeRemindIds(") &&
                storeRaw.contains("fun hasVideo(") &&
                storeRaw.contains("fun toDraft(") &&
                storeRaw.contains("MAX_REMIND_IDS = 10")
        )

        // §96.2: the compose page asks about the unfinished post,
        // saves while editing, saves again on exit, and clears the
        // draft once the post is published.
        val composeRaw = File(
            root, "ui/discover/MomentsComposeScreen.kt"
        ).readText()
        assertTrue(
            "the compose page must offer to resume an unfinished post (§96.2)",
            composeRaw.contains("moments_draft_resume_title") &&
                composeRaw.contains("moments_draft_resume_body") &&
                composeRaw.contains("moments_draft_resume_continue") &&
                composeRaw.contains("moments_draft_resume_discard") &&
                composeRaw.contains("loadDraftMedia(")
        )
        assertTrue(
            "the compose page must debounce-save, save on exit, and clear on publish (§96.2)",
            composeRaw.contains("fun saveCurrentDraft()") &&
                composeRaw.contains("delay(500)") &&
                composeRaw.contains("DisposableEffect(Unit)") &&
                composeRaw.contains("momentsDrafts.clearDraft()") &&
                composeRaw.contains("momentsDrafts.saveDraft(")
        )

        // §96.3: the temp room keeps its draft like every other chat.
        val tempRaw = File(
            root, "ui/chats/TempChatScreen.kt"
        ).readText()
        assertTrue(
            "the temp room must restore, debounce-save and clear its draft on send (§96.3)",
            tempRaw.contains("DraftLogic.tempKey(roomId)") &&
                tempRaw.contains("draftRestored") &&
                tempRaw.contains("delay(500)") &&
                tempRaw.contains("app.drafts.setDraft(draftKey, \"\")")
        )

        // §96.2: the store is wired into the app, bound per
        // account, cleaned up on account removal, and reported
        // by the recovery notice when its file is damaged.
        val appRaw = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "TuxunChatApp must own and bind the moments-draft store (§96.2)",
            appRaw.contains("momentsDrafts") &&
                appRaw.contains("MomentsDraftStore(this)") &&
                appRaw.contains("momentsDrafts.bindAccount(uid)")
        )
        val scopeRaw = File(root, "data/AccountScope.kt").readText()
        assertTrue(
            "account removal must delete the moments-draft file and media dir (§96.2)",
            scopeRaw.contains("moments_draft_\$uid.json") &&
                scopeRaw.contains("\"moments_draft_\$uid\"")
        )
        val recoveryRaw = File(root, "util/StoreRecovery.kt").readText()
        assertTrue(
            "StoreRecovery must know the moments-draft label (§96.2)",
            recoveryRaw.contains("MOMENTS_DRAFT = \"moments_draft\"")
        )
        val activityRaw = File(root, "MainActivity.kt").readText()
        assertTrue(
            "the recovery notice must map the moments-draft label to words (§96.2)",
            activityRaw.contains("MOMENTS_DRAFT to R.string.recovery_item_moments_draft")
        )

        // §96.5/96.6, retired in §97: the version pin lives only
        // in the newest guard test — v2.3.35 / versionCode 87 is
        // pinned by v2335_groupMuteStaysWired below, and this §96
        // test no longer gets to claim the tree is 2.3.34.
        // (The strings_v2334 bilingual check stays: the file is
        // still there and still has to match across locales.)
        val resDir = File(root, "../../../../res").canonicalFile
        val zhKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2334.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val enKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2334.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2334 must exist in both locales with the same keys (§96.5)",
            zhKeys.isNotEmpty() && zhKeys == enKeys &&
                zhKeys.contains("moments_draft_resume_title") &&
                zhKeys.contains("moments_draft_resume_body") &&
                zhKeys.contains("moments_draft_resume_continue") &&
                zhKeys.contains("moments_draft_resume_discard") &&
                zhKeys.contains("recovery_item_moments_draft")
        )
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§96.6)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    @Test
    fun v2335_groupMuteStaysWired() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile

        // §97.1/97.3: the mute helpers exist — the indefinite
        // sentinel, the four menu durations, the muted-until
        // label and its parser.
        val muteRaw = File(root, "data/GroupMuteLogic.kt").readText()
        assertTrue(
            "GroupMuteLogic must define the indefinite sentinel, the durations and the label (§97.1/97.3)",
            muteRaw.contains("INDEFINITE_UNTIL_MS = 253402300799999L") &&
                muteRaw.contains("fun isIndefinite(") &&
                muteRaw.contains("DURATIONS_MS") &&
                muteRaw.contains("600_000L") &&
                muteRaw.contains("3_600_000L") &&
                muteRaw.contains("86_400_000L") &&
                muteRaw.contains("fun formatMutedUntil(") &&
                muteRaw.contains("fun parseMutedUntilMs(") &&
                muteRaw.contains("sealed interface MutedUntilLabel")
        )

        // §97.5: the mute permission matrix lives in GroupLogic
        // next to the kick matrix.
        val logicRaw = File(root, "data/GroupLogic.kt").readText()
        assertTrue(
            "GroupLogic must define canMute (§97.5)",
            logicRaw.contains("fun canMute(") &&
                logicRaw.contains("ROLE_OWNER") &&
                logicRaw.contains("ROLE_ADMIN")
        )

        // §97.2: the mute / unmute envelope kinds, encoders and
        // the notice flag.
        val envelopeRaw = File(root, "data/TextEnvelope.kt").readText()
        assertTrue(
            "TextEnvelope must carry the mute kinds and encoders (§97.2)",
            envelopeRaw.contains("KIND_MUTESET = \"muteset\"") &&
                envelopeRaw.contains("KIND_MUTELIFT = \"mutelift\"") &&
                envelopeRaw.contains("fun encodeMuteSet(") &&
                envelopeRaw.contains("fun encodeMuteLift(") &&
                envelopeRaw.contains("isMuteNotice") &&
                envelopeRaw.contains("muteTarget")
        )

        // §97.2/97.4: the repository posts the notice line and
        // bumps a tick when my own member row changes.
        val repoRaw = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "GroupRepository must post the mute notice and watch my member row (§97.2/97.4)",
            repoRaw.contains("fun postMuteNotice(") &&
                repoRaw.contains("myMembershipChanged") &&
                repoRaw.contains("bumpMyMembershipChanged()") &&
                repoRaw.contains("memberUpdates") &&
                repoRaw.contains("PostgresAction.Update") &&
                repoRaw.contains("table = \"group_members\"")
        )

        // §97.2/97.3/97.4: the chat page renders the line, keeps
        // it out of selection and the long-press menu, words the
        // muted input bar with the deadline, and re-reads members
        // on the tick and at expiry.
        val chatRaw = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the group chat page must render the mute line and guard it like a system row (§97.2)",
            chatRaw.contains("group_mute_set_notice") &&
                chatRaw.contains("group_mute_lift_notice") &&
                chatRaw.contains("decoded.isMuteNotice") &&
                // §109: was `isMuteNotice != true` — that was the
                // translate gate's per-kind list, retired when
                // translate moved to the isPlainText gate (pinned
                // by v2346_bugSweep). The mute line is still a
                // system row: the system-row filter below keeps it
                // out of selection, and it renders as a SystemLine,
                // never a bubble, so it never gets a menu.
                chatRaw.contains("decoded.isBurnSet || decoded.isMuteNotice")
        )
        assertTrue(
            "the muted input bar must say until when (§97.3)",
            chatRaw.contains("group_muted_until") &&
                chatRaw.contains("group_muted_indefinite") &&
                chatRaw.contains("formatMutedUntil(")
        )
        assertTrue(
            "the chat page must re-read members on the tick and at mute expiry (§97.4)",
            chatRaw.contains("myMembershipChanged") &&
                chatRaw.contains("fun refreshMembers()") &&
                chatRaw.contains("myMutedUntilMs") &&
                chatRaw.contains("delay(waitMs)")
        )

        // §97.1/97.3/97.5: the manage screen offers the fourth
        // duration, shows the deadline under a muted name, gates
        // the menu with canMute, and posts the line after the RPC.
        val manageRaw = File(root, "ui/groups/GroupManageScreens.kt").readText()
        assertTrue(
            "the manage screen must offer until-lifted, show the deadline and post the line (§97.1/97.2/97.3/97.5)",
            manageRaw.contains("gmanage_mute_forever") &&
                manageRaw.contains("INDEFINITE_UNTIL_MS") &&
                manageRaw.contains("mutedUntilText") &&
                manageRaw.contains("GroupLogic.canMute(") &&
                manageRaw.contains("postMuteNotice(")
        )

        // §97.2: the conversation list previews a mute line as
        // its own wording, never as an empty body.
        val mainRaw = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the conversation list must preview a mute line (§97.2)",
            mainRaw.contains("isMuteNotice") &&
                mainRaw.contains("group_mute_set_notice")
        )

        // §97.6/97.7, retired in §98: the version pin lives only
        // in the newest guard test — v2.3.36 / versionCode 88 is
        // pinned by v2336_groupMemberListStaysWired below, and this
        // §97 test no longer gets to claim the tree is 2.3.35.
        // (The strings_v2335 bilingual check stays: the file is
        // still there and still has to match across locales, and
        // the schema-untouched check stays too.)
        val resDir = File(root, "../../../../res").canonicalFile
        val zhKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2335.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val enKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2335.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2335 must exist in both locales with the same keys (§97.6)",
            zhKeys.isNotEmpty() && zhKeys == enKeys &&
                zhKeys.contains("gmanage_mute_forever") &&
                zhKeys.contains("group_mute_set_notice") &&
                zhKeys.contains("group_mute_lift_notice") &&
                zhKeys.contains("group_muted_until") &&
                zhKeys.contains("group_muted_indefinite") &&
                zhKeys.contains("gmanage_muted_until") &&
                zhKeys.contains("gmanage_muted_indefinite")
        )
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§97.7)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    @Test
    fun v2336_groupMemberListStaysWired() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile

        // §98.1: the grouping and search live in pure logic.
        val listRaw = File(root, "data/GroupMemberListLogic.kt").readText()
        assertTrue(
            "GroupMemberListLogic must group by role and search by name/handle (§98.1)",
            listRaw.contains("fun groupSections(") &&
                listRaw.contains("fun filterMembers(") &&
                listRaw.contains("data class MemberSection") &&
                listRaw.contains("ROLE_OWNER") &&
                listRaw.contains("ROLE_ADMIN") &&
                listRaw.contains("ROLE_MEMBER") &&
                listRaw.contains("shownTChatId")
        )

        // §98.3: one badge component for all three surfaces.
        val badgeRaw = File(root, "ui/groups/GroupMemberBadges.kt").readText()
        assertTrue(
            "GroupRoleBadge must render the owner and admin chips (§98.3)",
            badgeRaw.contains("fun GroupRoleBadge(") &&
                badgeRaw.contains("gmanage_owner_badge") &&
                badgeRaw.contains("gmanage_admin_badge") &&
                badgeRaw.contains("RoundedCornerShape(6.dp)") &&
                badgeRaw.contains("primaryContainer") &&
                badgeRaw.contains("onPrimaryContainer")
        )

        // §98.1/98.2/98.3: the manage page searches, sections,
        // marks me, and renders the shared badge — the avatar
        // corner chip is gone.
        val manageRaw = File(root, "ui/groups/GroupManageScreens.kt").readText()
        assertTrue(
            "the manage page must search and section the member list (§98.1/98.2)",
            manageRaw.contains("gmanage_member_search_hint") &&
                manageRaw.contains("memberQuery") &&
                manageRaw.contains("filteredCells") &&
                manageRaw.contains("memberSections") &&
                manageRaw.contains("MemberGridRow(") &&
                manageRaw.contains("gmanage_members_section_admin") &&
                manageRaw.contains("gmanage_members_section_member") &&
                manageRaw.contains("gmanage_member_search_empty") &&
                manageRaw.contains("gmanage_member_name_me")
        )
        assertTrue(
            "the member tile must use the shared badge, not the avatar-corner chip (§98.3)",
            manageRaw.contains("GroupRoleBadge(member.role)") &&
                !manageRaw.contains("BottomEnd")
        )

        // §98.3: the join-preview page shows the owner with the
        // same chip, and the old "Owner:" prefix string is gone.
        val inviteRaw = File(root, "ui/groups/GroupInviteLinkScreens.kt").readText()
        assertTrue(
            "the join preview must badge the owner with the shared chip (§98.3)",
            inviteRaw.contains("GroupRoleBadge(GroupMemberRow.ROLE_OWNER)") &&
                !inviteRaw.contains("group_join_owner")
        )

        // §98.3: the chat bubble name row carries the sender's
        // role chip and current mute line.
        val chatRaw = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the chat bubble must render the sender's role and mute badges (§98.3)",
            chatRaw.contains("senderMember") &&
                chatRaw.contains("GroupRoleBadge(senderMember.role)") &&
                chatRaw.contains("gmanage_muted_until") &&
                chatRaw.contains("gmanage_muted_indefinite") &&
                chatRaw.contains("members: List<com.tuxunchat.android.data.GroupMemberRow>") &&
                chatRaw.contains("members = members,")
        )

        // §98.5/98.6, retired in §99: the version pin lives only
        // in the newest guard test — v2.3.37 / versionCode 89 is
        // pinned by v2337_convQuickActionsStayWired below, and this
        // §98 test no longer gets to claim the tree is 2.3.36.
        // (The strings_v2336 bilingual check stays: the file is
        // still there and still has to match across locales, and
        // the schema-untouched check stays too.)
        val resDir = File(root, "../../../../res").canonicalFile
        val zhKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2336.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val enKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2336.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2336 must exist in both locales with the same keys (§98.5)",
            zhKeys.isNotEmpty() && zhKeys == enKeys &&
                zhKeys.contains("gmanage_member_search_hint") &&
                zhKeys.contains("gmanage_member_search_empty") &&
                zhKeys.contains("gmanage_members_section_admin") &&
                zhKeys.contains("gmanage_members_section_member") &&
                zhKeys.contains("gmanage_member_name_me")
        )
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§98.6)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    @Test
    fun v2337_convQuickActionsStayWired() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile

        // §99.1: the flag lives on the shared ConvState, and both
        // conversation builders and both nav badges honour it.
        val logicRaw = File(root, "data/ChatLogic.kt").readText()
        assertTrue(
            "ConvState must carry markedUnread (§99.1)",
            logicRaw.contains("val markedUnread: Boolean = false")
        )
        assertTrue(
            "buildConversations must badge a marked-unread row 1 (§99.1)",
            logicRaw.contains("maxOf(") &&
                logicRaw.contains("if (state.markedUnread) 1 else 0")
        )
        assertTrue(
            "totalUnreadBadge must count marked-unread rows once (§99.1)",
            logicRaw.substringAfter("fun totalUnreadBadge")
                .substringBefore("fun unreadFor")
                .contains("markedUnread")
        )
        val groupLogicRaw = File(root, "data/GroupLogic.kt").readText()
        assertTrue(
            "buildGroupConversations and the group badge must honour markedUnread (§99.1)",
            groupLogicRaw.contains("if (state.markedUnread) 1 else 0") &&
                groupLogicRaw.substringAfter("fun totalGroupUnreadBadge")
                    .substringBefore("// ---- chat timeline")
                    .contains("markedUnread")
        )

        // §99.1: every mark-read path clears the flag — the group
        // store clears it inside its own lock, never by calling
        // updateConvState (same mutex, would deadlock).
        val chatRepo = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "ChatRepository.markRead must clear markedUnread first (§99.1)",
            chatRepo.substringAfter("suspend fun markRead(peerId: String)")
                .substringBefore("val client = Backend.client")
                .contains("markedUnread = false")
        )
        val groupStore = File(root, "data/GroupStore.kt").readText()
        val groupMarkRead = groupStore.substringAfter("suspend fun markRead(groupId: String")
            .substringBefore("suspend fun updateConvState")
        assertTrue(
            "GroupStore.markRead must clear markedUnread inline (§99.1)",
            groupMarkRead.contains("markedUnread = false") &&
                !groupMarkRead.contains("updateConvState(")
        )

        // §99.1: opening a 1:1 chat clears a marked-unread flag
        // even with no genuinely unread rows.
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "ChatScreen must mark read when the flag is set (§99.1)",
            chatScreen.contains("convStates[peerId]?.markedUnread == true")
        )

        // §99.2/99.3: the list asks before deleting, the menu
        // toggles mark-read / mark-unread, and the swipe only marks
        // read when there is unread.
        val mainRaw = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the list must hold a pending-delete and confirm it in a dialog (§99.2)",
            mainRaw.contains("var pendingDelete by remember") &&
                mainRaw.contains("main_delete_conv_title") &&
                mainRaw.contains("main_delete_conv_body") &&
                mainRaw.contains("main_delete_confirm") &&
                mainRaw.contains("fun deleteConversation(conv: MergedConv)")
        )
        assertTrue(
            "both rows must ask the list before deleting (§99.2)",
            mainRaw.contains("onRequestDelete: () -> Unit") &&
                mainRaw.contains("pendingDelete = MergedConv.Peer(row.summary)") &&
                mainRaw.contains("pendingDelete = MergedConv.Group(row.summary)")
        )
        assertTrue(
            "the menu must toggle mark-read / mark-unread by unread (§99.1)",
            mainRaw.contains("main_mark_unread") &&
                mainRaw.contains("markedUnread = true")
        )
        assertTrue(
            "the swipe must only mark read when there is unread (§99.3)",
            mainRaw.contains("main_already_read") &&
                mainRaw.contains("if (summary.unread > 0) {")
        )

        // §99.5/99.6: the bilingual string file, and the untouched
        // schemas (this version adds no schema file). The version
        // nail (2.3.37 / vc89) retired to §100 — the version is
        // pinned by the newest guard only.
        val resDir = File(root, "../../../../res").canonicalFile
        val zhKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2337.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val enKeys = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2337.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2337 must exist in both locales with the same keys (§99.5)",
            zhKeys.isNotEmpty() && zhKeys == enKeys &&
                zhKeys.contains("main_mark_unread") &&
                zhKeys.contains("main_already_read") &&
                zhKeys.contains("main_delete_conv_title") &&
                zhKeys.contains("main_delete_conv_body") &&
                zhKeys.contains("main_delete_confirm")
        )
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§99.6)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    @Test
    fun v2338_voiceSpeedPillStaysLive() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile

        // §100.1, retired in §107: the live-speed rule died
        // with the speed feature (v2.3.44) — the ticker and the
        // completion listener write a plain VoicePlayback now,
        // and speedFor / cycleSpeed / applySpeed are gone.
        val player = File(root, "util/VoicePlayer.kt").readText()
        assertTrue(
            "VoicePlayer must hold no live-speed wiring (§100.1, retired §107)",
            !player.contains("speedFor(") &&
                !player.contains("cycleSpeed") &&
                !player.contains("applySpeed") &&
                !player.contains("speed = ")
        )

        // §100.2: the version nail (2.3.38 / vc90) retired to
        // §101 — the version is pinned by the newest guard only.
        // The "no strings_v2338 file" nail is retired too: §101
        // creates strings_v2338.xml on purpose, for about_log_2338.
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§100.2)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    /**
     * §101 guards (v2.3.39): the About-page changelog catches up —
     * the entries list tops at v2.3.39 and runs down to v1.0.0 in
     * strict version order, the 20 new about_log strings exist in
     * both languages in their versioned files, and the six
     * release-notes files that were missing from the repo are back.
     */
    @Test
    fun v2339_aboutLogCatchesUp() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §101.1: the entries list — top is v2.3.39 marked current,
        // then v2.3.38 down to v2.3.20, then the frozen history;
        // strictly descending, no duplicates, and each new entry
        // points at its own about_log string.
        val me = File(root, "ui/me/MeScreens.kt").readText()
        val block = me.substringAfter("val entries = listOf(")
            .substringBefore("\n    )\n")
        val triples = Regex("Triple\\(\"([^\"]+)\", (true|false), R\\.string\\.(\\w+)\\)")
            .findAll(block).map { Triple(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }.toList()
        assertTrue("entries list is not empty (§101.1)", triples.isNotEmpty())
        // §101.1 (retired to §105): the entries-list top is pinned
        // by the newest guard only — v2.3.43 tops the list now.
        assertTrue(
            "v2.3.39 is no longer marked current (§101.1)",
            triples.first { it.first == "v2.3.39" }.second == "false"
        )
        assertTrue(
            "v2.3.19 is no longer marked current (§101.1)",
            triples.first { it.first == "v2.3.19" }.second == "false"
        )
        assertTrue(
            "no duplicate versions in the entries list (§101.1)",
            triples.map { it.first }.toSet().size == triples.size
        )
        fun vkey(v: String) = v.removePrefix("v").split(".").map { it.toInt() }
        fun cmpVersion(a: String, b: String): Int {
            val ka = vkey(a); val kb = vkey(b)
            for (i in ka.indices) {
                if (ka[i] != kb[i]) return ka[i] - kb[i]
            }
            return 0
        }
        assertTrue(
            "entries run in strictly descending version order (§101.1)",
            triples.zipWithNext().all { (a, b) -> cmpVersion(a.first, b.first) > 0 }
        )
        assertTrue(
            "each new entry points at its own about_log string (§101.1, §164)",
            triples.take(20).all { (version, _, res) ->
                // §164: the string files are numbered by a sequential
                // counter (2300 + the patch number), not by the
                // version digits glued together — the old formula
                // gave "about_log_23100" for v2.3.100 while the
                // real string is about_log_2400.
                val minor = version.removePrefix("v").split(".")[2].toInt()
                res == "about_log_" + (2300 + minor)
            }
        )

        // §101.1: the 20 new about_log strings exist in both
        // languages, each in its own versioned string file.
        for (ver in 2320..2339) {
            for (dirName in listOf("values", "values-en")) {
                val text = File(resDir, "$dirName/strings_v$ver.xml").readText()
                assertTrue(
                    "strings_v$ver carries about_log_$ver in $dirName (§101.1)",
                    text.contains("name=\"about_log_$ver\"")
                )
            }
        }

        // §101.0: the six release-notes files that were missing
        // from the repo are back, plus this version's own notes.
        for (ver in listOf("2.3.20", "2.3.21", "2.3.22", "2.3.30", "2.3.31", "2.3.32", "2.3.39")) {
            val notes = File(projectRoot, "release-notes/release-notes-$ver.md")
            assertTrue(
                "release-notes-$ver.md exists in the repo (§101.0)",
                notes.exists() && notes.readText().contains("TuxunChat v$ver")
            )
        }

        // §101.2: the version nail (2.3.39 / vc91) retired to
        // §102 — the version is pinned by the newest guard only.
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§101.2)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    /**
     * §102 guards (v2.3.40): search by type — seven filter chips
     * in order, section headers carry counts and jump to their
     * filter, per-type empty copy, temp rows stay out of every
     * type, links derive from text rows, and the new strings exist
     * in both languages.
     */
    @Test
    fun v2340_searchByTypeStaysWired() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §102.1: the filter enum — seven types in order, labels wired.
        val logic = File(root, "data/SearchLogic.kt").readText()
        assertTrue(
            "SearchFilter lists all seven types in order (§102.1)",
            logic.contains("enum class SearchFilter") &&
                logic.indexOf("ALL(") < logic.indexOf("CONTACTS(") &&
                logic.indexOf("CONTACTS(") < logic.indexOf("MESSAGES(") &&
                logic.indexOf("MESSAGES(") < logic.indexOf("IMAGES(") &&
                logic.indexOf("IMAGES(") < logic.indexOf("FILES(") &&
                logic.indexOf("FILES(") < logic.indexOf("LINKS(") &&
                logic.indexOf("LINKS(") < logic.indexOf("FAVORITES(")
        )
        assertTrue(
            "URL detection and attachment classification live in SearchLogic (§102.1/§102.4)",
            logic.contains("fun containsUrl(text: String): Boolean") &&
                logic.contains("fun extractUrls(text: String): List<String>") &&
                logic.contains("fun attachmentKind(") &&
                logic.contains("enum class AttachmentKind")
        )

        // §102.2/§102.3: headers carry counts and jump to their filter;
        // the per-type empty copy is used off ALL.
        val screen = File(root, "ui/chats/SearchScreen.kt").readText()
        assertTrue(
            "section headers carry counts and jump to their filter (§102.2)",
            screen.contains("private fun SectionHeader(") &&
                screen.contains("text = \"\$text（\$count）\"") &&
                screen.contains("onClick = { filter = SearchLogic.SearchFilter.MESSAGES }") &&
                screen.contains("onClick = { filter = SearchLogic.SearchFilter.IMAGES }") &&
                screen.contains("onClick = { filter = SearchLogic.SearchFilter.FILES }") &&
                screen.contains("onClick = { filter = SearchLogic.SearchFilter.LINKS }")
        )
        assertTrue(
            "per-type empty copy names the type (§102.3)",
            screen.contains("search_none_typed_title") &&
                screen.contains("stringResource(filter.labelRes)")
        )
        // §102.4: media rows ride the same scan pass; temp rows stay
        // out of every type; links derive from text rows.
        assertTrue(
            "media hits come from the same scan pass (§102.4)",
            screen.contains("data class ScanResult(") &&
                screen.contains("mediaHits = scan.media")
        )
        assertTrue(
            "temp rows never surface in search, any type (§60 F5)",
            screen.contains("message.tempId != null")
        )
        // §159 F2: the LINKS filter used to judge the masked
        // summary (containsUrl on plain); it now reads the
        // scan-time hasLink, judged on the real body.
        assertTrue(
            "link rows derive from text rows (§102.1)",
            screen.contains("visibleRecordHits.filter { it.hasLink }")
        )

        // §102.5: the six new strings exist in both languages.
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2340.xml").readText()
            for (key in listOf(
                "search_filter_messages", "search_filter_images",
                "search_filter_files", "search_filter_links",
                "search_none_typed_title", "search_media_voice"
            )) {
                assertTrue(
                    "strings_v2340 carries $key in $dirName (§102.5)",
                    text.contains("name=\"$key\"")
                )
            }
        }

        // §102.6: the version nail (2.3.40 / vc92) retired to
        // §103 — the version is pinned by the newest guard only.
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§102.6)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    /**
     * §103 guards (v2.3.41): pinned conversations fold behind one
     * header row — the split, the header, the unread total, the
     * per-account fold store, and the new strings in both languages.
     */
    @Test
    fun v2341_pinnedFoldStaysWired() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §103.1/103.5: the list splits pinned from the rest; the
        // header only appears when there is something pinned; the
        // row rendering is one shared lambda, never duplicated.
        val main = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the list splits pinned from the rest (§103.1)",
            main.contains("merged.partition { it.pinned }") &&
                main.contains("val (pinnedRows, restRows)")
        )
        assertTrue(
            "the fold header only appears with pinned rows (§103.1)",
            main.contains("if (pinnedRows.isNotEmpty()) {") &&
                main.contains("item(key = \"pinned-fold\")")
        )
        assertTrue(
            "one shared row renderer for both sections (§103.5)",
            main.contains("val renderRow: @Composable (MergedConv) -> Unit") &&
                main.contains("items(pinnedRows, key = { it.key }) { row -> renderRow(row) }") &&
                main.contains("items(restRows, key = { it.key }) { row -> renderRow(row) }") &&
                !main.contains("items(merged, key = { it.key })")
        )
        assertTrue(
            "the header carries count, unread and the toggle (§103.2)",
            main.contains("private fun PinnedFoldHeader(") &&
                main.contains("main_pinned_fold_title") &&
                main.contains("main_pinned_fold_expand") &&
                main.contains("main_pinned_fold_collapse") &&
                main.contains("onToggle = {")
        )

        // §103.3/103.4: the unread total and the per-account store.
        assertTrue(
            "the header total sums the folded rows (§103.3)",
            main.contains("PinnedFoldLogic.pinnedUnread(pinnedRows.map") &&
                main.contains("PinnedFoldLogic.PinnedRow(unread = row.unread, muted = muted)")
        )
        val app = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "the fold store is wired per account (§103.4)",
            app.contains("pinnedFold = com.tuxunchat.android.data.PinnedFoldStore(this)") &&
                app.contains("pinnedFold.bindAccount(uid)")
        )
        val store = File(root, "data/PinnedFoldStore.kt").readText()
        assertTrue(
            "the fold store keeps one boolean per account, expanded by default (§103.4)",
            store.contains("AccountScope.scopedFile(filesDir, \"pinned_fold.json\", \"pinned_fold_") &&
                store.contains("val expanded = MutableStateFlow(true)") &&
                store.contains("fun setExpanded(value: Boolean)")
        )
        assertTrue(
            "the list reads the stored fold state (§103.4)",
            main.contains("app.pinnedFold.expanded.collectAsState()") &&
                main.contains("app.pinnedFold.setExpanded(!pinnedExpanded)")
        )

        // §103.6: the three new strings exist in both languages.
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2341.xml").readText()
            for (key in listOf(
                "main_pinned_fold_title", "main_pinned_fold_expand",
                "main_pinned_fold_collapse"
            )) {
                assertTrue(
                    "strings_v2341 carries $key in $dirName (§103.6)",
                    text.contains("name=\"$key\"")
                )
            }
        }

        // §103.7: the version nail (2.3.41 / vc93) retired to
        // §104 — the version is pinned by the newest guard only.
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§103.7)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    /**
     * §104 guards (v2.3.42): the moments interaction inbox jumps
     * land, live, and refresh — the bus carries the author, the
     * feed falls back to the author's moments page, the realtime
     * tick wakes the badge and the inbox, and the inbox pulls to
     * refresh.
     */
    @Test
    fun v2342_momentsInboxStaysWired() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile

        // §104.1: the jump bus carries the moment AND its author.
        val intents = File(root, "data/ChatIntents.kt").readText()
        assertTrue(
            "the jump bus carries momentId and authorId (§104.1)",
            intents.contains("data class Target(val momentId: String, val authorId: String?)") &&
                intents.contains("val pending = MutableStateFlow<Target?>(null)")
        )
        // §104.1: the inbox hands the author over with the moment —
        // me for likes/comments on my moments, the reminder for
        // reminders.
        val inbox = File(root, "ui/discover/MomentsInteractionsScreen.kt").readText()
        assertTrue(
            "the inbox passes the author with the moment (§104.1)",
            inbox.contains("onOpenMoment: (momentId: String, authorId: String) -> Unit") &&
                inbox.contains("onOpenMoment(item.momentId, authorId)") &&
                inbox.contains("if (item.kind == MomentsLogic.Interaction.Kind.REMIND) {")
        )
        // §104.1: the feed falls back to the author's moments page
        // when the moment is not in the loaded feed.
        val feed = File(root, "ui/discover/MomentsScreen.kt").readText()
        assertTrue(
            "a missed jump falls back to the author's page (§104.1)",
            feed.contains("onOpenAuthorMoments: (authorId: String, momentId: String) -> Unit") &&
                feed.contains("onOpenAuthorMoments(target.authorId, target.momentId)") &&
                feed.contains("feedItems.indexOfFirst { it.moment.id == target.momentId }")
        )
        // §104.1: the author page takes a highlight and scrolls to it.
        val author = File(root, "ui/contacts/FriendProfileExtras.kt").readText()
        assertTrue(
            "the author page scrolls to the highlighted moment (§104.1)",
            author.contains("highlightMomentId: String? = null") &&
                author.contains("LazyColumn(state = listState, modifier = Modifier.fillMaxSize())") &&
                author.contains("highlighted = item.moment.id == highlightId") &&
                author.contains("listState.animateScrollToItem(1 + index)")
        )
        val activity = File(root, "MainActivity.kt").readText()
        assertTrue(
            "the routes carry the author and the highlight (§104.1)",
            activity.contains("MomentJumpBus.Target(momentId, authorId)") &&
                activity.contains("friend_moments/{userId}?highlight={highlight}") &&
                activity.contains("navController.navigate(\"friend_moments/${'$'}authorId?highlight=${'$'}momentId\")")
        )

        // §104.2: the realtime tick — likes/comments inserts on the
        // moments watch, gated on the parent being mine, plus the
        // remind-me tick on new moments.
        val repo = File(root, "data/MomentsRepository.kt").readText()
        assertTrue(
            "the interaction tick exists and is a trigger only (§104.2)",
            repo.contains("val incomingInteractions: SharedFlow<Unit> = _incomingInteractions") &&
                repo.contains("table = \"moment_likes\"") &&
                repo.contains("table = \"moment_comments\"") &&
                repo.contains("if (isMyMoment(row.momentId, me)) {") &&
                repo.contains("me in moment.remindUserIds")
        )
        // §104.3: the feed re-runs just the summary on a tick; the
        // inbox reloads on a tick and pulls to refresh.
        assertTrue(
            "the feed badge rises on the tick, not on a full reload (§104.3)",
            feed.contains("suspend fun loadInteractionsSummary()") &&
                feed.contains("app.moments.incomingInteractions.collect {") &&
                feed.contains("loadInteractionsSummary()")
        )
        assertTrue(
            "the inbox reloads on the tick and pulls to refresh (§104.3)",
            inbox.contains("app.moments.incomingInteractions.collect {") &&
                inbox.contains("if (ui == InteractionsUi.Ready) load()") &&
                inbox.contains("PullToRefreshBox(")
        )

        // §104.5: the version nail (2.3.42 / vc94) retired to
        // §105 — the version is pinned by the newest guard only.
        // No new permissions, no new schema.
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§104.5)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    /**
     * §105 guards (v2.3.43): storage by conversation — the pure
     * attribution logic reads both stores and counts each cached
     * file once, the screen scans imgcache on IO and clears only
     * the row's files out of imgcache behind a confirm dialog,
     * the ten new strings exist in both languages, the About log
     * tops at v2.3.43 with v2.3.40–v2.3.42 caught up, and the
     * version nail is 2.3.43 / vc95.
     */
    @Test
    fun v2343_storageByConversation() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §105.1: attribution reads both stores; a shared file
        // counts once, for the earliest reference; clearFiles
        // deletes only the named files inside the directory.
        val logic = File(root, "data/ChatStorageLogic.kt").readText()
        assertTrue(
            "attribute reads DM and group messages (§105.1)",
            logic.contains("dmMessages: List<LocalMessage>") &&
                logic.contains("groupMessages: List<LocalGroupMessage>")
        )
        assertTrue(
            "a shared file counts once, for the earliest reference (§105.1)",
            logic.contains("createdMs < prev.createdMs")
        )
        assertTrue(
            "clearFiles deletes only the named files in the directory (§105.1)",
            logic.contains("fun clearFiles(cacheDir: File, files: Set<String>): Long") &&
                logic.contains("name.contains('/')") &&
                logic.contains("file.isFile")
        )
        val me = File(root, "ui/me/MeScreens.kt").readText()
        val dataScreen = me.substringAfter("fun SettingsDataScreen(")
            .substringBefore("fun SettingsPrivacyScreen(")
        assertTrue(
            "the scan runs on IO over both stores (§105.1)",
            dataScreen.contains("Dispatchers.IO") &&
                dataScreen.contains("app.chatStore.messages.value") &&
                dataScreen.contains("app.groupStore.messages.value") &&
                dataScreen.contains("ChatStorageLogic.attribute(")
        )

        // §105.2: the clear flow — the confirm copy says the
        // history stays and the message re-downloads; the dialog
        // clears only the row's files from imgcache; the top
        // storage numbers are recomputed right after.
        val zh2343 = File(resDir, "values/strings_v2343.xml").readText()
        assertTrue(
            "the confirm copy says the history stays and the message re-downloads (§105.2)",
            zh2343.contains("聊天记录还在") && zh2343.contains("重新下载")
        )
        val dialog = dataScreen.substringAfter("pendingClear?.let { row ->")
        assertTrue(
            "the rows reuse the shared kind labels (§105.2)",
            dataScreen.contains("R.string.cleanup_kind_image") &&
                dataScreen.contains("R.string.cleanup_kind_video") &&
                dataScreen.contains("R.string.cleanup_kind_voice") &&
                dataScreen.contains("R.string.cleanup_kind_sticker")
        )
        assertTrue(
            "the dialog clears only the row's files from imgcache (§105.2)",
            dialog.contains("ChatStorageLogic.clearFiles(imgCacheDir, row.files)")
        )
        assertTrue(
            "the top storage numbers are recomputed after a clear (§105.2)",
            dialog.contains("sizes = storageSizes(context)")
        )

        // §105.3: ten new strings in both languages.
        val wantKeys = listOf(
            "storage_per_conv_title", "storage_per_conv_desc",
            "storage_scanning", "storage_per_conv_empty",
            "storage_clear_conv", "storage_clear_conv_title",
            "storage_clear_conv_body", "storage_clear_confirm",
            "storage_cleared_toast", "about_log_2343"
        )
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2343.xml").readText()
            for (key in wantKeys) {
                assertTrue(
                    "strings_v2343 carries $key in $dirName (§105.3)",
                    text.contains("name=\"$key\"")
                )
            }
        }
        for (ver in 2340..2342) {
            for (dirName in listOf("values", "values-en")) {
                val text = File(resDir, "$dirName/strings_v$ver.xml").readText()
                assertTrue(
                    "strings_v$ver carries about_log_$ver in $dirName (§105.3)",
                    text.contains("name=\"about_log_$ver\"")
                )
            }
        }
        // §105.3, retired in §107: the About-entries top nail
        // (top v2.3.43 current, then down to v2.3.20) lives only
        // in the newest guard test — v2344_voiceAndMeStaysWired
        // pins the top at v2.3.44 with v2.3.43 as history.
        // (The strings_v2343 / v2340–v2342 key nails above stay.)

        // §105.4, retired in §107: the version pin lives only
        // in the newest guard test — 2.3.44 / versionCode 96 is
        // pinned by v2344_voiceAndMeStaysWired below, and this
        // §105 test no longer gets to claim the tree is 2.3.43.
        // (The schema-untouched nail stays.)
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§105.4)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )

        // §105.5: the unit tests for the new logic exist and cover
        // the four kinds, the shared-file rule and the clear.
        val test = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/data/ChatStorageLogicTest.kt"
        )
        assertTrue("ChatStorageLogicTest exists (§105.5)", test.exists())
        val testText = test.readText()
        assertTrue(
            "the storage tests cover attribution, sharing and clearing (§105.5)",
            testText.contains("fun image_countsTowardsDmPeer()") &&
                testText.contains("fun video_countsBothPaths()") &&
                testText.contains("fun sharedFile_countsOnceForEarliest()") &&
                testText.contains("fun clearFiles_onlyDeletesListedNames()")
        )
    }

    /**
     * §106 guards (v2.3.43 crash hotfix): the payment pages'
     * first-frame crash — EmptyState is itself a vertically
     * scrollable component, and it was sitting inside ScrollPage
     * (another vertical scroll) on six payment failure branches,
     * so it was measured with an infinite height and threw
     * IllegalStateException the moment a load failed. The six
     * branches now sit in a bounded Box instead, and no ScrollPage
     * or lazy item anywhere in the app holds a scrollable child.
     */
    @Test
    fun v2343_crashHotfix_noNestedScroll() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile

        fun blocks(text: String, pattern: Regex): List<Pair<Int, String>> {
            val out = mutableListOf<Pair<Int, String>>()
            for (m in pattern.findAll(text)) {
                val open = text.indexOf('{', m.range.last + 1)
                if (open < 0) continue
                var depth = 0
                var j = open
                while (j < text.length) {
                    if (text[j] == '{') depth++
                    else if (text[j] == '}') {
                        depth--
                        if (depth == 0) break
                    }
                    j++
                }
                out.add(
                    text.substring(0, m.range.first).count { it == '\n' } + 1
                        to text.substring(open, j)
                )
            }
            return out
        }

        // §106.1: no ScrollPage block anywhere in the app holds a
        // scrollable child (Common.kt's own ScrollPage definition
        // is the container itself, not a nesting), and no lazy
        // item holds one either.
        val uiDir = File(root, "ui")
        val files = uiDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") }.toList()
        for (file in files) {
            if (file.name == "Common.kt") continue
            val text = file.readText()
            for ((line, block) in blocks(text, Regex("ScrollPage\\("))) {
                assertTrue(
                    "no scrollable inside a ScrollPage — ${file.name}:$line (§106.1)",
                    !block.contains("EmptyState(") &&
                        !block.contains("LazyColumn(") &&
                        !block.contains("LazyRow(") &&
                        !block.contains("LazyVerticalGrid(") &&
                        !block.contains("PullToRefreshBox(")
                )
            }
            for ((line, block) in blocks(
                text, Regex("LazyColumn\\(|LazyVerticalGrid\\(")
            )) {
                assertTrue(
                    "no scrollable inside a lazy item — ${file.name}:$line (§106.1)",
                    !block.contains("EmptyState(") &&
                        !block.contains("verticalScroll(") &&
                        !block.contains("ScrollPage(") &&
                        !block.contains("PullToRefreshBox(")
                )
            }
        }

        // §106.2: the six payment failure branches are a bounded
        // Box holding the untouched EmptyState — the Box opener
        // sits between the branch's last ScrollPage and the
        // EmptyState call, and it fills the available size.
        val tcpay = File(root, "ui/tcpay")
        val sites = listOf(
            "PacketScreens.kt" to "tcpay_packet_load_failed",
            "PacketScreens.kt" to "tcpay_packet_detail_failed",
            "TcpayScreens.kt" to "tcpay_wallet_load_failed",
            "TcpayScreens.kt" to "tcpay_pick_friend_empty",
            "TcpayScreens.kt" to "tcpay_transfer_load_failed",
            "TcpayAdminScreens.kt" to "tcpay_admin_load_failed"
        )
        for ((name, marker) in sites) {
            val text = File(tcpay, name).readText()
            val at = text.indexOf(marker)
            assertTrue("$name carries $marker (§106.2)", at >= 0)
            val head = text.substring(0, at)
            val boxAt = head.lastIndexOf("Box(")
            val scrollAt = head.lastIndexOf("ScrollPage(")
            assertTrue(
                "$marker sits in a bounded Box, not a ScrollPage (§106.2)",
                boxAt > scrollAt &&
                    head.substring(boxAt).contains("fillMaxSize()")
            )
        }

        // §106.3, retired in §107: the version pin lives only
        // in the newest guard test — 2.3.44 / versionCode 96 is
        // pinned by v2344_voiceAndMeStaysWired below.
        // (The schema-untouched nail stays, and the §106.1 /
        // §106.2 no-nested-scroll nails stay in force.)
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§106.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    /**
     * §107 guards (v2.3.44): voice speed + transcription removed
     * by station order, bubble width by duration, the unheard dot
     * to the bottom-left, the Me tab height + top safe distance,
     * and the wallet failure copy wired to "server still needs
     * one step" (§107.7).
     */
    @Test
    fun v2344_voiceAndMeStaysWired() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §107.3, retired in §108: the version pin lives only
        // in the newest guard test — 2.3.45 / versionCode 97 is
        // pinned by v2345_textSelection below, and this §107
        // test no longer gets to claim the tree is 2.3.44.
        // (The no-new-permissions / no-new-schema nail stays
        // implicit: no schema file is added in this version.)

        // Speed is gone from pure logic and from the player;
        // toggle takes only a message id and a bytes provider.
        val logic = File(root, "util/VoiceLogic.kt").readText()
        assertTrue(
            "VoiceLogic must hold no speed ladder and no TRANSCRIBE zone (§107.3)",
            !logic.contains("SPEED_STEPS") &&
                !logic.contains("nextSpeed") &&
                !logic.contains("formatSpeed") &&
                !logic.contains("TRANSCRIBE") &&
                logic.contains("min(122 + sec * 6, 240)")
        )
        val playerRaw = File(root, "util/VoicePlayer.kt").readText()
        assertTrue(
            "VoicePlayer must hold no speed or conversation state (§107.3)",
            !playerRaw.contains("speeds") &&
                !playerRaw.contains("cycleSpeed") &&
                !playerRaw.contains("applySpeed") &&
                !playerRaw.contains("PlaybackParams") &&
                !playerRaw.contains("conversationKey") &&
                playerRaw.contains("fun toggle(messageId: String, bytesProvider: () -> ByteArray?)")
        )
        assertTrue(
            "VoiceTranscriber.kt must not exist (§107.3)",
            !File(root, "util/VoiceTranscriber.kt").exists()
        )

        // Both bubbles: no speed pill, no transcript, the dot
        // at the bottom-left, weight-distributed bars.
        val bubblesRaw = File(root, "ui/chats/ChatBubbles.kt").readText()
        val groupRaw = File(root, "ui/groups/GroupChatScreen.kt").readText()
        val bubbleScope = bubblesRaw.substringAfter("fun VoiceBubbleContent(")
            .substringBefore("// ---- input bar ----")
        val groupBubbleScope = groupRaw.substringAfter("private fun GroupVoiceBubbleContent(")
            .substringBefore("private fun GroupImageBubbleContent(")
        assertTrue(
            "neither voice bubble may reference speed or transcription (§107.3)",
            !bubblesRaw.contains("cycleSpeed") &&
                !bubblesRaw.contains("formatSpeed") &&
                !bubblesRaw.contains("transcriptCopyable") &&
                !bubblesRaw.contains("VoiceTranscriber") &&
                !bubblesRaw.contains("chat_transcribe") &&
                !groupRaw.contains("cycleSpeed") &&
                !groupRaw.contains("formatSpeed") &&
                !groupRaw.contains("transcriptCopyable") &&
                !groupRaw.contains("VoiceTranscriber") &&
                !groupRaw.contains("chat_transcribe")
        )
        assertTrue(
            "the unheard dot sits at the bottom-left in both bubbles (§107.3)",
            bubbleScope.contains("Alignment.BottomStart") &&
                !bubbleScope.contains("Alignment.TopEnd") &&
                groupBubbleScope.contains("Alignment.BottomStart") &&
                !groupBubbleScope.contains("Alignment.TopEnd")
        )
        assertTrue(
            "waveform bars are weight-distributed, never fixed-width (§107.3)",
            bubbleScope.contains(".weight(1f)") &&
                !bubbleScope.contains("width(3.dp)") &&
                groupBubbleScope.contains(".weight(1f)") &&
                !groupBubbleScope.contains("width(3.dp)")
        )

        // The recording panel has two zones only.
        assertTrue(
            "the recording panel must hold no transcribe zone or strings (§107.3)",
            !bubblesRaw.contains("chat_rec_zone_text") &&
                !bubblesRaw.contains("chat_rec_release_text") &&
                !bubblesRaw.contains("Zone.TRANSCRIBE")
        )

        // The transcribe strings are gone from both locales of
        // all three files; the versioned about-log is bilingual.
        val goneKeys = listOf(
            "chat_transcribe", "chat_transcribing",
            "chat_transcribe_unavailable", "chat_transcript_copied",
            "chat_rec_zone_text", "chat_rec_release_text",
            "chat_rec_text_ready"
        )
        for ((dir, file) in listOf(
            "values" to "strings_core.xml",
            "values" to "strings_v2332.xml",
            "values" to "strings_v2322.xml",
            "values-en" to "strings_core.xml",
            "values-en" to "strings_v2332.xml",
            "values-en" to "strings_v2322.xml"
        )) {
            val text = File(resDir, "$dir/$file").readText()
            for (key in goneKeys) {
                assertTrue("$key must be gone from $dir/$file (§107.3)", !text.contains(key))
            }
        }

        // The Me tab: status-bar inset on the outer column, the
        // tightened identity padding, the 8dp capsule gap, three
        // 58dp rows.
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        val meTab = mainScreen.substringAfter("private fun MeTab(")
            .substringBefore("private fun MeStatusCapsule(")
        assertTrue(
            "the Me tab must take the status-bar inset and the tightened heights (§107.6)",
            meTab.contains("statusBarsPadding()") &&
                meTab.contains("top = 20.dp, bottom = 16.dp") &&
                meTab.contains("start = 88.dp, top = 8.dp") &&
                meTab.split("height(58.dp)").size - 1 == 3
        )

        // §107.3, retired in §108: the About-entries top nail
        // lives only in the newest guard test — v2345_textSelection
        // pins the top at v2.3.45 with v2.3.44 as history.
        // (The strings_v2344 bilingual key nail below stays.)
        val zh44 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2344.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en44 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2344.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2344 must exist in both locales with the same keys (§107.3)",
            zh44.isNotEmpty() && zh44 == en44 &&
                zh44.contains("about_log_2344")
        )

        // §107.7: a decode failure naming a tcpay type is a
        // missing schema, and both wallet ledger branches map
        // RPC_MISSING to the ServerPending card.
        // §117.7: classify's body moved to TcpayLogic; the decode
        // branch now reads the Facts flag, not the exception type.
        val tcpayLogic = File(root, "data/TcpayLogic.kt").readText()
        assertTrue(
            "classify must map a tcpay decode failure to RPC_MISSING (§107.7, §117.7)",
            tcpayLogic.contains("f.isSerialization") &&
                tcpayLogic.contains("raw.contains(\"tcpay\")")
        )
        val tcpayScreens = File(root, "ui/tcpay/TcpayScreens.kt").readText()
        assertTrue(
            "both wallet ledger branches must map RPC_MISSING to ServerPending (§107.7)",
            tcpayScreens.split("ledger.failure == TcpayRepository.Failure.RPC_MISSING").size - 1 == 2
        )

        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§107.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
    }

    /**
     * §108 guards (v2.3.45): message text selection, WeChat-style.
     * Long-press the bubble padding opens the old menu; long-press
     * the text enters selection (a read-only BasicTextField with a
     * controlled TextFieldValue); a long-press on a link selects
     * the whole link via the pure normalizeSelection; a tap on
     * empty space, another bubble, or the Back key dismisses.
     * Only plain decoded text selects — spoiler text (§74.6),
     * temp rooms and multi-select never do. Version nail is
     * 2.3.45 / vc97; no new schema, no new permissions.
     */
    @Test
    fun v2345_textSelection() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §108.3, retired in §109: the version pin lives only
        // in the newest guard test — 2.3.46 / versionCode 98 is
        // pinned by v2346_bugSweep below, and this §108 test no
        // longer gets to claim the tree is 2.3.45.
        // (The no-new-permissions / no-new-schema nail stays
        // implicit: no schema file is added in this version.)
        // §110: the "no schema-v25" nail below was flipped in
        // place — schema-v25.sql shipped with v2.3.47 (written by
        // the main session: create_group_with_members), so the
        // non-existence claim is false now; the md5 nail lives
        // in v2347_messagePin.
        assertTrue(
            "schema-v25.sql is in place with create_group_with_members (§110)",
            File(projectRoot, "schema-v25.sql").readText()
                .contains("create_group_with_members")
        )
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§108.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )

        // §108.3, retired in §109: the About-top pin lives only
        // in the newest guard test — the log now tops at v2.3.46
        // (pinned by v2346_bugSweep below), v2.3.45 is history.
        val zh45 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2345.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en45 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2345.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2345 must exist in both locales with the same keys (§108.3)",
            zh45.isNotEmpty() && zh45 == en45 &&
                zh45.contains("about_log_2345")
        )

        // §108.0: the pure link logic lives in its own file and
        // reuses the search regex, never a second copy of it.
        val logic = File(root, "util/TextSelectionLogic.kt").readText()
        assertTrue(
            "TextSelectionLogic holds urlRanges and normalizeSelection on the search regex, and no wordRangeAt (§108.0)",
            logic.contains("fun urlRanges(") &&
                logic.contains("fun normalizeSelection(") &&
                logic.contains("SearchLogic.URL_REGEX") &&
                !logic.contains("wordRangeAt")
        )

        // §108.1: the selectable body is a read-only BasicTextField
        // with a controlled TextFieldValue; the selection state is
        // one MessageTextSelection per list, keyed by message id.
        val selection = File(root, "ui/chats/TextSelection.kt").readText()
        assertTrue(
            "SelectableMessageText is a read-only BasicTextField with a controlled value, link normalization and focus-loss clearing (§108.1)",
            selection.contains("data class MessageTextSelection(") &&
                selection.contains("fun SelectableMessageText(") &&
                selection.contains("BasicTextField(") &&
                selection.contains("readOnly = true") &&
                selection.contains("TextFieldValue(") &&
                selection.contains("normalizeSelection") &&
                selection.contains("onFocusChanged")
        )

        // §108.1: both bubbles take the five selection params, and
        // the surface tap/long-press dismisses while a selection
        // is open instead of opening the menu.
        val bubblesRaw = File(root, "ui/chats/ChatBubbles.kt").readText()
        val groupRaw = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "mentionAnnotatedString is extracted next to MentionText (§108.1)",
            bubblesRaw.contains("fun mentionAnnotatedString(")
        )
        for ((name, text) in listOf(
            "MessageBubble" to bubblesRaw,
            "GroupMessageBubble" to groupRaw
        )) {
            assertTrue(
                "$name takes the five selection params (§108.1)",
                text.contains("textSelection: androidx.compose.ui.text.TextRange? = null") &&
                    text.contains("selectionActive: Boolean = false") &&
                    text.contains("multiSelect: Boolean = false") &&
                    text.contains("onTextSelectionChange:") &&
                    text.contains("onDismissTextSelection:")
            )
            assertTrue(
                "$name dismisses on tap/long-press while a selection is open (§108.1)",
                text.contains("onClick = { if (selectionActive) onDismissTextSelection() }") &&
                    text.contains("if (selectionActive) onDismissTextSelection()")
            )
        }

        // §108.1: the 1:1 text branch selects only plain text —
        // never spoiler text, never a temp room, never in
        // multi-select; the spoiler branch holds no selectable.
        assertTrue(
            "the 1:1 text branch selects only plain, non-temp, non-multi-select text (§108.1)",
            bubblesRaw.contains("else if (plain != null && !tempRoom && !multiSelect)")
        )
        val spoilerScope = bubblesRaw
            .substringAfter("if (plain != null && decoded?.hasSpoiler == true) {")
            .substringBefore("else if (plain != null && !tempRoom && !multiSelect)")
        assertTrue(
            "the spoiler branch must hold no SelectableMessageText (§108.1)",
            !spoilerScope.contains("SelectableMessageText")
        )
        // The group side has no temp-room concept, so its gate is
        // multi-select only — but it must still have the gate.
        assertTrue(
            "the group text branch selects only outside multi-select (§108.1)",
            groupRaw.contains("else if (!multiSelect)")
        )

        // §108.1: both lists hold one selection, lock the scroll
        // while selecting, dismiss on empty-area tap and on Back.
        for ((name, text) in listOf(
            "MessageList" to File(root, "ui/chats/ChatScreen.kt").readText(),
            "GroupMessageList" to groupRaw
        )) {
            assertTrue(
                "$name holds one selection and locks the scroll while selecting (§108.1)",
                text.contains("var textSelection by remember") &&
                    text.contains("userScrollEnabled = textSelection == null")
            )
            assertTrue(
                "$name dismisses on empty-area tap and on Back (§108.1)",
                text.contains("enabled = textSelection != null,") &&
                    text.contains("BackHandler(enabled = textSelection != null)")
            )
            assertTrue(
                "$name wires the four selection params into its bubble (§108.1)",
                text.contains("textSelection = textSelection?.takeIf {") &&
                    text.contains("selectionActive = textSelection != null") &&
                    text.contains("multiSelect = multiSelect") &&
                    text.contains("onTextSelectionChange = { range ->") &&
                    text.contains("onDismissTextSelection = { dismissTextSelection() }")
            )
        }

        // §108.1: a voice bubble tap only dismisses in selection
        // mode, never plays — on both sides.
        assertTrue(
            "both voice bubbles dismiss instead of playing while selecting (§108.1)",
            bubblesRaw.contains("if (selectionActive) onDismissTextSelection() else onTap()") &&
                groupRaw.contains("if (selectionActive) onDismissTextSelection() else onTap()")
        )

        // §108.3: the unit tests for the link rules exist and
        // cover the nine cases.
        val unit = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/util/TextSelectionLogicTest.kt"
        )
        assertTrue("TextSelectionLogicTest exists (§108.3)", unit.exists())
        val unitText = unit.readText()
        assertTrue(
            "the link tests cover both links, the period, disjoint, covered, drag, edge, plain and collapsed cases (§108.3)",
            unitText.contains("fun `long-press inside the first link selects the whole first link`()") &&
                unitText.contains("fun `long-press inside the second link selects the whole second link`()") &&
                unitText.contains("fun `trailing period stays inside the link by the search regex`()") &&
                unitText.contains("fun `a disjoint previous selection still expands a fresh link press`()") &&
                unitText.contains("fun `a long-press on an already selected link keeps the whole link`()") &&
                unitText.contains("fun `a handle drag overlapping the previous range is left alone`()") &&
                unitText.contains("fun `a selection crossing a link edge is left alone`()") &&
                unitText.contains("fun `a selection nowhere near a link is left alone`()") &&
                unitText.contains("fun `a collapsed selection is returned as-is`()")
        )

        // §108.3: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§108.3)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    /**
     * §109 guards (v2.3.46): whole-app bug sweep. Screen-share
     * waiting pages get an opaque background (they are CallHost
     * overlays over the chat route — transparent roots let the
     * hangup button land on the share card's Refuse button);
     * expired share requests gain a resend button and an agreed
     * card stops offering Agree/Refuse; share rows carry a
     * fallback body for old builds; Translate is plain-text only;
     * switch-account rows are compact and show the TChatID;
     * status cards are full-width with the right verb; the
     * notification settings state the killed-process limit.
     * Version nail was 2.3.46 / vc98 (retired in §110 — the pin
     * lives only in the newest guard test); no new schema, no new
     * permissions. Wallet / payment / group-create are
     * deliberately untouched (verified in place, §109.0).
     */
    @Test
    fun v2346_bugSweep() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §109.3, retired in §110: the version pin lives only
        // in the newest guard test — 2.3.47 / versionCode 99 is
        // pinned by v2347_messagePin below, and this §109 test no
        // longer gets to claim the tree is 2.3.46.
        // §110: the "no schema-v25" nail was flipped in place —
        // schema-v25.sql shipped with v2.3.47 (written by the main
        // session: create_group_with_members); the md5 nail lives
        // in v2347_messagePin.
        assertTrue(
            "schema-v25.sql is in place with create_group_with_members (§110)",
            File(projectRoot, "schema-v25.sql").readText()
                .contains("create_group_with_members")
        )
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§109.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )

        // §109.3, retired in §110: the About-top pin lives only
        // in the newest guard test — the log now tops at v2.3.47
        // (pinned by v2347_messagePin below), v2.3.46 is history.
        val meScreens = File(root, "ui/me/MeScreens.kt").readText()
        val zh46 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2346.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en46 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2346.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2346 must exist in both locales with the same keys (§109.3)",
            zh46.isNotEmpty() && zh46 == en46 &&
                zh46.contains("about_log_2346") &&
                zh46.contains("share_connecting_waiting") &&
                zh46.contains("share_resend") &&
                zh46.contains("share_agreed_waiting") &&
                zh46.contains("status_verb_at") &&
                zh46.contains("status_verb_feel") &&
                zh46.contains("settings_notif_alive")
        )

        // §109.1: the two share waiting pages have opaque roots,
        // and the sharer waits with its own wording while the
        // viewer keeps waiting for frames.
        val callScreens = File(root, "ui/call/CallScreens.kt").readText()
        val connectingScope = callScreens
            .substringAfter("private fun ShareConnectingPage(")
            .substringBefore("private fun ShareHostPage(")
        assertTrue(
            "ShareConnectingPage has an opaque background and its own waiting copy (§109.1)",
            connectingScope.contains(".background(MaterialTheme.colorScheme.background)") &&
                connectingScope.contains("R.string.share_connecting_waiting")
        )
        val hostScope = callScreens.substringAfter("private fun ShareHostPage(")
        assertTrue(
            "ShareHostPage has an opaque background (§109.1)",
            hostScope.contains(".background(MaterialTheme.colorScheme.background)")
        )
        assertTrue(
            "ShareViewPage still waits for frames (§109.1)",
            callScreens.contains("R.string.share_view_waiting")
        )

        // §109.1: the share card resends when expired and stops
        // offering Agree/Refuse once this device agreed.
        val bubblesRaw = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "ShareRequestCard takes agreedByMe and onResend, shows a resend button when expired and a waiting line once agreed (§109.1)",
            bubblesRaw.contains("agreedByMe: Boolean = false") &&
                bubblesRaw.contains("onResend: () -> Unit = {}") &&
                bubblesRaw.contains("R.string.share_resend") &&
                bubblesRaw.contains("R.string.share_agreed_waiting")
        )
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "ChatScreen tracks agreed share ids and wires the resend (§109.1)",
            chatScreen.contains("var agreedShareIds by remember") &&
                chatScreen.contains("agreedShareIds = agreedShareIds + requestId") &&
                chatScreen.contains("onResendShare = {") &&
                chatScreen.contains("sendShareReq(peerId)")
        )

        // §109.1: Translate is plain-text only on both menus —
        // the old per-kind exclusion lists are gone.
        val groupRaw = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "both long-press menus gate Translate on isPlainText (§109.1)",
            bubblesRaw.contains("decoded?.isPlainText == true") &&
                groupRaw.contains("decoded?.isPlainText == true")
        )
        assertTrue(
            "the old per-kind Translate exclusion lists are gone (§109.1)",
            !bubblesRaw.contains("decoded?.isCallLog != true") &&
                !groupRaw.contains("decoded?.isMuteNotice != true")
        )

        // §109.1: switch-account rows are compact, show the live
        // TChatID, and the faint watermark icon is gone.
        assertTrue(
            "the switch-account page has no faint ChatBubble watermark icon (§109.1)",
            !meScreens.contains("Icons.Filled.ChatBubble")
        )
        val switchScope = meScreens.substringAfter("fun SwitchAccountScreen(")
        assertTrue(
            "switch-account rows are 76dp single rows showing the live TChatID (§109.1)",
            switchScope.contains(".height(76.dp)") &&
                switchScope.contains("live?.shownTChatId ?: account.username") &&
                switchScope.contains("live?.shownName ?: account.displayName") &&
                switchScope.contains("var liveProfiles by remember")
        )

        // §109.1: status cards are full-width, the group verb
        // comes from StatusFeedLogic.groupVerb, the settings page
        // states the killed-process limit.
        val statusRaw = File(root, "ui/me/StatusScreens.kt").readText()
        assertTrue(
            "the status circle row and group Surfaces are full-width (§109.1)",
            statusRaw.contains(
                "Surface(\n" +
                    "                        color = MaterialTheme.colorScheme.surface,\n" +
                    "                        modifier = Modifier.fillMaxWidth()\n" +
                    "                    ) {"
            ) &&
                statusRaw.contains(
                    "modifier = Modifier\n" +
                        "                                .fillMaxWidth()\n" +
                        "                                .padding(top = 10.dp)"
                )
        )
        assertTrue(
            "the status group header uses the verb from groupVerb (§109.1)",
            statusRaw.contains("StatusFeedLogic.groupVerb(group.body)") &&
                statusRaw.contains("R.string.status_verb_feel") &&
                statusRaw.contains("R.string.status_verb_at")
        )
        val feedLogic = File(root, "data/StatusFeedLogic.kt").readText()
        assertTrue(
            "StatusFeedLogic holds groupVerb over FEELING_WORDS (§109.1)",
            feedLogic.contains("fun groupVerb(body: String): Boolean") &&
                feedLogic.contains("val FEELING_WORDS: Set<String>")
        )
        assertTrue(
            "the notification settings state the killed-process limit (§109.1)",
            meScreens.contains("R.string.settings_notif_alive")
        )

        // §109.3: the new unit tests exist.
        assertTrue(
            "ShareFallbackTest exists (§109.3)",
            File(
                projectRoot,
                "app/src/test/java/com/tuxunchat/android/data/ShareFallbackTest.kt"
            ).exists()
        )
        val statusUnit = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/data/StatusFeedLogicTest.kt"
        ).readText()
        assertTrue(
            "StatusFeedLogicTest covers groupVerb (§109.3)",
            statusUnit.contains("fun groupVerb_feelingWordsTakeFeeling()") &&
                statusUnit.contains("fun groupVerb_activityWordsTakeAt()")
        )

        // §109.3: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§109.3)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    /**
     * §110 guards (v2.3.47): message pinning. Long-press a message
     * to pin it to the top of the conversation; the pinned bar
     * shows the preview, jumps to the message and pulses it; more
     * than one pin opens a list sheet with per-row jump and unpin.
     * Pins are per conversation and per account, local-only, and a
     * recalled message unpins itself. The 1:1 bar lives inside
     * MessageList; the group bar lives in the GroupChatScreen host
     * (the announcement banner floats over the list top and would
     * cover a bar drawn inside it), and group jumps go through the
     * existing jumpMessageId channel with a jumpSettled reset so a
     * repeat tap on the same pin still jumps. Version nail is
     * 2.3.47 / vc99; no new schema, no new permissions.
     * schema-v25.sql ships with this version (written by the main
     * session: create_group_with_members); the client does not call
     * it until the schema has run.
     */
    @Test
    fun v2347_messagePin() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §110.3, retired in §111, re-pinned in §112: the version
        // pin lives only in the newest guard test — 2.3.49 /
        // versionCode 101 is pinned by v2349_mergeForward below,
        // and this §110 test no longer gets to claim the tree
        // is 2.3.47.
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§110.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
        val v25 = File(projectRoot, "schema-v25.sql")
        assertTrue(
            "schema-v25.sql is in place with create_group_with_members and the pinned md5 (§110.3)",
            v25.exists() &&
                v25.readText().contains("create_group_with_members") &&
                md5Hex(v25) == "15077a456f851c47f2fc4e5ef038f4b9"
        )

        // §110.3, retired in §111, re-pinned in §112: the
        // About-top pin lives only in the newest guard test — the
        // log now tops at v2.3.49 (pinned by v2349_mergeForward
        // below), v2.3.48 is history.
        val zh47 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2347.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en47 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2347.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2347 must exist in both locales with the same 5 keys (§110.3)",
            zh47.isNotEmpty() && zh47 == en47 &&
                zh47.contains("chat_pin") &&
                zh47.contains("chat_unpin") &&
                zh47.contains("chat_pinned_title") &&
                zh47.contains("chat_pinned_count") &&
                zh47.contains("about_log_2347")
        )

        // §110.0/110.1: the pure pin logic and its per-account store.
        val logic = File(root, "data/PinnedMessages.kt").readText()
        assertTrue(
            "PinnedMessagesLogic holds pin, unpin, pruneRecalled and isPinnable (§110.1)",
            logic.contains("fun pin(") &&
                logic.contains("fun unpin(") &&
                logic.contains("fun pruneRecalled(") &&
                logic.contains("fun isPinnable(")
        )
        assertTrue(
            "PinnedMessagesStore keeps pins_<uid>.json per account and binds on account switch (§110.1)",
            logic.contains("pins_") &&
                logic.contains("fun bindAccount(")
        )
        val app = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "TuxunChatApp owns pinnedMessages and binds it in the account chain (§110.1)",
            app.contains("pinnedMessages") &&
                app.contains("pinnedMessages.bindAccount(")
        )
        val scope = File(root, "data/AccountScope.kt").readText()
        assertTrue(
            "AccountScope deletes the pins file when an account is removed (§110.1)",
            scope.contains("pins_")
        )

        // §110.1: the 1:1 list carries the bar, the sheet and the
        // prune effect; the group host carries the same three (the
        // group bar cannot live in the list — the announcement
        // banner floats over the list top).
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "the 1:1 list shows the pinned bar, the pinned sheet and the recalled-prune effect (§110.1)",
            chatScreen.contains("PinnedBar(") &&
                chatScreen.contains("PinnedListSheet(") &&
                chatScreen.contains("onPruneRecalled(recalled)")
        )
        val groupScreen = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the group host shows the pinned bar, the pinned sheet and the recalled-prune effect (§110.1)",
            groupScreen.contains("PinnedBar(") &&
                groupScreen.contains("PinnedListSheet(") &&
                groupScreen.contains("app.pinnedMessages.prune(pinConvKey, recalled)")
        )
        assertTrue(
            "the group jump channel resets jumpSettled so a repeat tap on the same pin still jumps (§110.1)",
            groupScreen.contains("if (jumpMessageId == null) jumpSettled = null")
        )

        // §110.1: both long-press menus offer pin/unpin, gated on
        // burn messages (they vanish on their own).
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "both long-press menus offer pin/unpin and never pin burn messages (§110.1)",
            bubbles.contains("R.string.chat_pin") &&
                bubbles.contains("R.string.chat_unpin") &&
                bubbles.contains("message.burnSeconds == null") &&
                groupScreen.contains("R.string.chat_pin") &&
                groupScreen.contains("R.string.chat_unpin") &&
                groupScreen.contains("message.burnSeconds == null")
        )

        // §110.3: the new unit tests exist.
        assertTrue(
            "PinnedMessagesLogicTest exists (§110.3)",
            File(
                projectRoot,
                "app/src/test/java/com/tuxunchat/android/data/PinnedMessagesLogicTest.kt"
            ).exists()
        )

        // §110.3: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§110.3)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    /**
     * v2.3.48 (§111): group chain polish — one tap to join, another
     * to leave; the roster shows avatars, names and join times; the
     * initiator can end a chain and freeze the roster; the create
     * dialog takes an optional description; long rosters collapse
     * to a count plus the first few avatars. No new schema, no new
     * permissions, no create_group_with_members call (the function
     * is still unrunned server-side — see §110.3). Version nail is
     * 2.3.48 / vc100. Payment surfaces are verified in place (§111.6).
     */
    @Test
    fun v2348_chainRelay() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §111.6, retired in §112: the version pin lives only
        // in the newest guard test — 2.3.49 / versionCode 101 is
        // pinned by v2349_mergeForward below, and this §111 test
        // no longer gets to claim the tree is 2.3.48.
        // v19–v24 untouched; schema-v25 in place with the pinned md5.
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§111.6)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
        val v25 = File(projectRoot, "schema-v25.sql")
        assertTrue(
            "schema-v25.sql is in place with create_group_with_members and the pinned md5 (§111.6)",
            v25.exists() &&
                v25.readText().contains("create_group_with_members") &&
                md5Hex(v25) == "15077a456f851c47f2fc4e5ef038f4b9"
        )

        // §111.6, retired in §112: the About-top pin lives only
        // in the newest guard test — the log now tops at v2.3.49
        // (pinned by v2349_mergeForward below), v2.3.48 is history.
        // The strings check below still pins the §111 keys.

        // §111.6: the new strings exist in both locales, same keys.
        val zh48 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2348.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en48 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2348.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2348 must exist in both locales with the same keys (§111.6)",
            zh48.isNotEmpty() && zh48 == en48
        )
        assertTrue(
            "strings_v2348 must carry the chain polish keys (§111.6)",
            zh48.containsAll(
                listOf(
                    "chain_desc_label", "chain_desc_hint",
                    "chain_joined_count", "chain_view_all",
                    "chain_collapse", "chain_leave", "chain_close",
                    "chain_close_title", "chain_close_confirm",
                    "chain_closed", "about_log_2348"
                )
            )
        )

        // §111.1: the envelope carries the two new kinds and the
        // optional description; both new rows are group data rows
        // (so search/history/timeline/multi-select all skip them).
        val envelope = File(root, "data/TextEnvelope.kt").readText()
        assertTrue(
            "the envelope registers chainleave/chainclose and the description field (§111.1)",
            envelope.contains("KIND_CHAIN_LEAVE = \"chainleave\"") &&
                envelope.contains("KIND_CHAIN_CLOSE = \"chainclose\"") &&
                envelope.contains("val chainDesc: String? = null") &&
                envelope.contains("isChainClose") &&
                envelope.contains("isChainLeave") &&
                envelope.contains("encodeChainLeave") &&
                envelope.contains("encodeChainClose") &&
                envelope.contains(
                    "fun encodeChain(\n        topic: String,\n        chainId: String,\n        format: String?,\n        description: String? = null"
                )
        )
        assertTrue(
            "leave/close rows are group data rows (§111.1)",
            envelope.contains("isChainClose || isChainLeave")
        )

        // §111.1: the aggregation folds leave rows and freezes the
        // roster on the initiator's close row.
        val funLogic = File(root, "data/GroupFunLogic.kt").readText()
        assertTrue(
            "ChainState carries the closed flag and close ms (§111.1)",
            funLogic.contains("data class ChainState(") &&
                funLogic.contains("val closed: Boolean") &&
                funLogic.contains("val closedMs: Long")
        )
        assertTrue(
            "chainState folds leave rows and the initiator's close (§111.1)",
            funLogic.contains("fun chainState(") &&
                funLogic.contains("isChainLeave") &&
                funLogic.contains("isChainClose") &&
                funLogic.contains("initiatorId")
        )

        // §111.1: the repository sends leave/close rows, and the
        // group create function is still NOT called (§110.3).
        val repo = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "the repository sends chain leave/close rows (§111.1)",
            repo.contains("fun sendChainLeave(") &&
                repo.contains("fun sendChainClose(") &&
                repo.contains("encodeChainLeave") &&
                repo.contains("encodeChainClose")
        )
        assertTrue(
            "the client calls create_group_with_members (§119: v2.3.56 switched group creation to the RPC)",
            repo.contains("create_group_with_members")
        )

        // §111.1/§111.4: the card shows avatars + names + join
        // times, collapses long rosters, and the initiator can end
        // the chain; the create dialog takes a description.
        val groupScreen = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the chain card shows avatars, join times and collapses (§111.1)",
            groupScreen.contains("chainStates: Map<String,") &&
                groupScreen.contains("GroupFunLogic.ChainState") &&
                groupScreen.contains("AvatarBlock(") &&
                groupScreen.contains("ChatLogic.separatorLabel(") &&
                groupScreen.contains("R.string.chain_view_all") &&
                groupScreen.contains("R.string.chain_collapse")
        )
        assertTrue(
            "the card wires leave/close and freezes joins after close (§111.1)",
            groupScreen.contains("fun leaveChain(") &&
                groupScreen.contains("fun closeChain(") &&
                groupScreen.contains("onLeaveChain") &&
                groupScreen.contains("onCloseChain") &&
                groupScreen.contains("R.string.chain_leave") &&
                groupScreen.contains("R.string.chain_close_title") &&
                groupScreen.contains("enabled = !state.closed")
        )
        assertTrue(
            "the create dialog takes an optional description (§111.1)",
            groupScreen.contains("R.string.chain_desc_label") &&
                groupScreen.contains("R.string.chain_desc_hint")
        )

        // §111.3: the conversation-list preview maps leave/close
        // rows to [接龙] (their bodies are empty).
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "leave/close rows preview as [接龙] (§111.3)",
            mainScreen.contains("decoded?.isChainClose == true") &&
                mainScreen.contains("decoded?.isChainLeave == true")
        )

        // §111.4: chains stay group-only — 1:1 never passes the
        // entry point, and temp rooms ban it at the attach panel.
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "1:1 chat never passes onStartChain (§111.4)",
            !chatScreen.contains("onStartChain")
        )
        val tempScreen = File(root, "ui/chats/TempChatScreen.kt").readText()
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "temp rooms ban chains at the attach panel (§111.4)",
            tempScreen.contains("roomRestricted = true") &&
                bubbles.contains("!roomRestricted && onStartChain != null")
        )

        // §111.6: the new unit tests exist.
        assertTrue(
            "GroupFunLogicTest carries the §111 leave/close tests (§111.6)",
            File(
                projectRoot,
                "app/src/test/java/com/tuxunchat/android/data/GroupFunLogicTest.kt"
            ).readText().contains("chain_leaveThenRejoin_takesNewSlot")
        )
        assertTrue(
            "TextEnvelopeTest carries the §111 description/leave/close tests (§111.6)",
            File(
                projectRoot,
                "app/src/test/java/com/tuxunchat/android/data/TextEnvelopeTest.kt"
            ).readText().contains("chainLeaveAndClose_areDataRows")
        )

        // §111.6: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§111.6)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    /**
     * v2.3.49 (§112): merged forwarding — pick several messages,
     * tap Merge forward, and the other side gets one chat-history
     * card; tap it to read each message, open pictures, listen to
     * voice clips and play videos. Transfer / packet cards, burn
     * rows, temp-room rows, spoilers, other special kinds and
     * custom stickers never enter a record; a failed item fails
     * the whole send. No new schema, no new permissions, no
     * create_group_with_members call (the function is still
     * unrunned server-side — see §110.3). Version nail is
     * 2.3.49 / vc101. Payment surfaces are verified in place (§112.6).
     */
    @Test
    fun v2349_mergeForward() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §112.3, retired in §113: the version pin lives only in
        // the newest guard test — 2.3.50 / versionCode 102 is
        // pinned by v2350_messageEdit below, and this §112 test
        // no longer gets to claim the tree is 2.3.49.
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§112.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
        val v25 = File(projectRoot, "schema-v25.sql")
        assertTrue(
            "schema-v25.sql is in place with create_group_with_members and the pinned md5 (§112.3)",
            v25.exists() &&
                v25.readText().contains("create_group_with_members") &&
                md5Hex(v25) == "15077a456f851c47f2fc4e5ef038f4b9"
        )

        // §112.3, retired in §113: the About-top pin lives only
        // in the newest guard test — the log now tops at v2.3.50
        // (pinned by v2350_messageEdit below), v2.3.49 is history.

        // §112.3: the new strings exist in both locales, same keys.
        val zh49 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2349.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en49 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2349.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2349 must exist in both locales with the same keys (§112.3)",
            zh49.isNotEmpty() && zh49 == en49
        )
        assertTrue(
            "strings_v2349 must carry the merged-forward keys (§112.3)",
            zh49.containsAll(
                listOf(
                    "chat_merge_forward", "merge_forward_title",
                    "merge_forward_skipped_some",
                    "merge_forward_all_blocked",
                    "main_summary_mergefwd", "merge_record_title",
                    "merge_record_subtitle",
                    "merge_record_subtitle_no_source",
                    "merge_record_media_failed", "about_log_2349"
                )
            )
        )

        // §112.1: the envelope carries the mergefwd kind, the
        // record item shape, the source-name field and the encoder;
        // an empty item list never counts as a record.
        val envelope = File(root, "data/TextEnvelope.kt").readText()
        assertTrue(
            "the envelope registers mergefwd and its item shape (§112.1)",
            envelope.contains("KIND_MERGE_FORWARD = \"mergefwd\"") &&
                envelope.contains("MERGE_SUMMARY = \"[聊天记录]\"") &&
                envelope.contains("data class MergeItem(") &&
                envelope.contains("fun encodeMergeForward(") &&
                envelope.contains("val mergeItems: List<MergeItem> = emptyList()") &&
                envelope.contains("val mergeSourceName: String? = null") &&
                envelope.contains("val isMergeForward: Boolean")
        )

        // §112.1: the pure classifier carries all seven block
        // reasons, the classify entry and the item-kind mapping.
        val mergeLogic = File(root, "data/MergeForwardLogic.kt").readText()
        assertTrue(
            "MergeForwardLogic carries the seven block reasons and classify (§112.1)",
            mergeLogic.contains("enum class BlockReason") &&
                mergeLogic.contains("TRANSFER") &&
                mergeLogic.contains("PACKET") &&
                mergeLogic.contains("BURN") &&
                mergeLogic.contains("TEMP_ROOM") &&
                mergeLogic.contains("SPOILER") &&
                mergeLogic.contains("OTHER_KIND") &&
                mergeLogic.contains("UNDECRYPTABLE") &&
                mergeLogic.contains("fun classify(") &&
                mergeLogic.contains("fun itemKind(")
        )
        assertTrue(
            "the record data and the media loader live with the classifier (§112.1)",
            mergeLogic.contains("data class MergedRecord(") &&
                mergeLogic.contains("interface MergedMediaLoader")
        )

        // §112.1: the bus carries the merged draft and the skip
        // count, next to the transfer/packet counts.
        val intents = File(root, "data/ChatIntents.kt").readText()
        assertTrue(
            "ForwardBus carries mergedDraft and skippedMergeCount (§112.1)",
            intents.contains("var mergedDraft: MergedDraft? = null") &&
                intents.contains("var skippedMergeCount: Int = 0") &&
                intents.contains("data class MergedDraft(") &&
                intents.contains("data class MergedDraftItem(")
        )

        // §112.1: the forwarder sends a merged record per target
        // and fails the whole send on any failed item.
        val forwarder = File(root, "data/Forwarder.kt").readText()
        assertTrue(
            "Forwarder carries forwardMerged (§112.1)",
            forwarder.contains("fun forwardMerged(") &&
                forwarder.contains("encodeMergeForward") &&
                forwarder.contains("sendMergeRecord")
        )

        // §112.1: both repositories send merge records, upload
        // pointers for the target conversation and load pointers
        // back for the detail screen.
        val chatRepo = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "ChatRepository carries the 1:1 merge-forward surface (§112.1)",
            chatRepo.contains("fun sendMergeRecord(") &&
                chatRepo.contains("fun uploadImagePointer(") &&
                chatRepo.contains("fun uploadVoicePointer(") &&
                chatRepo.contains("fun uploadVideoPointer(") &&
                chatRepo.contains("fun imageBytesFromPointer(") &&
                chatRepo.contains("fun voiceBytesFromPointer(") &&
                chatRepo.contains("fun videoBytesFromPointer(") &&
                chatRepo.contains("fun videoThumbBytesFromPointer(")
        )
        val groupRepo = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "GroupRepository carries the group merge-forward surface (§112.1)",
            groupRepo.contains("fun sendMergeRecord(") &&
                groupRepo.contains("fun uploadGroupImagePointer(") &&
                groupRepo.contains("fun uploadGroupVoicePointer(") &&
                groupRepo.contains("fun uploadGroupVideoPointer(") &&
                groupRepo.contains("fun groupImageBytesFromPointer(") &&
                groupRepo.contains("fun groupVoiceBytesFromPointer(") &&
                groupRepo.contains("fun groupVideoBytesFromPointer(") &&
                groupRepo.contains("fun groupVideoThumbBytesFromPointer(")
        )
        assertTrue(
            "the client calls create_group_with_members (§119: v2.3.56 switched group creation to the RPC)",
            groupRepo.contains("create_group_with_members")
        )

        // §112.1: the multi-select bar gains the merged entry, and
        // both screens build a merged draft from the selection.
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "MultiSelectBar carries the merged-forward slot (§112.1)",
            bubbles.contains("onMergeForward") &&
                bubbles.contains("R.string.chat_merge_forward") &&
                bubbles.contains("fun MergeForwardCard(")
        )
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "ChatScreen builds merged drafts and opens records (§112.1)",
            chatScreen.contains("fun multiMergeForward()") &&
                chatScreen.contains("onMergeForward = { multiMergeForward() }") &&
                chatScreen.contains("fun openMergedRecord(") &&
                chatScreen.contains("MergedRecordState.open(")
        )
        val groupScreen = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "GroupChatScreen builds merged drafts and opens records (§112.1)",
            groupScreen.contains("fun multiMergeForward()") &&
                groupScreen.contains("onMergeForward = { multiMergeForward() }") &&
                groupScreen.contains("fun openMergedRecord(") &&
                groupScreen.contains("MergedRecordState.open(")
        )

        // §112.1: a merged record is excluded from the long-press
        // forward / favorite gates on both screens.
        assertTrue(
            "the 1:1 bubble gates exclude merged records (§112.1)",
            bubbles.contains("decoded?.isMergeForward != true")
        )
        assertTrue(
            "the group bubble gates exclude merged records (§112.1)",
            groupScreen.contains("decoded?.isMergeForward != true")
        )

        // §112.1: the picker runs merged mode from the draft, sends
        // one record per target and shows the skip line.
        val picker = File(root, "ui/chats/ForwardPickerScreen.kt").readText()
        assertTrue(
            "ForwardPickerScreen carries merged mode (§112.1)",
            picker.contains("ForwardBus.mergedDraft") &&
                picker.contains("forwardMerged(") &&
                picker.contains("R.string.merge_forward_title") &&
                picker.contains("R.string.merge_forward_skipped_some")
        )

        // §112.1: the detail screen renders the record from the
        // state bus in a LazyColumn — rows hold fixed content only,
        // no nested scrolling.
        val recordScreen = File(root, "ui/chats/MergedRecordScreen.kt").readText()
        assertTrue(
            "MergedRecordScreen renders the record in a LazyColumn (§112.1)",
            recordScreen.contains("object MergedRecordState") &&
                recordScreen.contains("fun MergedRecordScreen(") &&
                recordScreen.contains("LazyColumn(") &&
                recordScreen.contains("R.string.merge_record_media_failed")
        )
        assertTrue(
            "the detail screen holds no nested scrolling (§106)",
            !recordScreen.contains("verticalScroll")
        )

        // §112.1: the route exists, and both screens navigate to it.
        val mainActivity = File(root, "MainActivity.kt").readText()
        assertTrue(
            "MainActivity carries the merged_record route (§112.1)",
            mainActivity.contains("composable(\"merged_record\")") &&
                mainActivity.contains("MergedRecordScreen(")
        )

        // §112.1: the conversation list previews a record as
        // [聊天记录].
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "a merged record previews as [聊天记录] (§112.1)",
            mainScreen.contains("decoded?.isMergeForward == true") &&
                mainScreen.contains("R.string.main_summary_mergefwd")
        )

        // §112.3: the new unit tests exist.
        assertTrue(
            "MergeForwardLogicTest carries the §112 classify matrix (§112.3)",
            File(
                projectRoot,
                "app/src/test/java/com/tuxunchat/android/data/MergeForwardLogicTest.kt"
            ).readText().contains("mergedRecordItself_isOtherKind")
        )
        assertTrue(
            "TextEnvelopeTest carries the §112 mergefwd tests (§112.3)",
            File(
                projectRoot,
                "app/src/test/java/com/tuxunchat/android/data/TextEnvelopeTest.kt"
            ).readText().contains("mergeForward_roundtrip")
        )

        // §112.3: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§112.3)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    /**
     * v2.3.50 (§113): message editing — long-press an own plain
     * text message inside 5 minutes, tap Edit, change the words
     * in the input bar and send; the message updates in place on
     * both sides with a small "Edited" mark. The edit rides the
     * existing end-to-end channel as a msgedit row (target id in
     * "ei", new text as the body); receivers fold the latest valid
     * edit onto the target locally, old builds render the edit
     * row as plain text showing the new text. Pictures, voice,
     * cards, burn rows, temp-room rows, spoilers and recalled rows
     * never edit. No new schema, no new permissions, no
     * create_group_with_members call (the function is still
     * unrunned server-side — see §110.3). Version nail is
     * 2.3.50 / vc102. Payment surfaces are verified in place (§113.6).
     */
    @Test
    fun v2350_messageEdit() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §113.3, retired in §114: the version pin lives only in
        // the newest guard test — 2.3.51 / versionCode 103 is
        // pinned by v2351_historyDateCalendar below, and this §113
        // test no longer gets to claim the tree is 2.3.50.
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§113.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
        val v25 = File(projectRoot, "schema-v25.sql")
        assertTrue(
            "schema-v25.sql is in place with create_group_with_members and the pinned md5 (§113.3)",
            v25.exists() &&
                v25.readText().contains("create_group_with_members") &&
                md5Hex(v25) == "15077a456f851c47f2fc4e5ef038f4b9"
        )

        // §113.3, retired in §114: the About-top pin lives only
        // in the newest guard test — the log now tops at v2.3.51
        // (pinned by v2351_historyDateCalendar below), v2.3.50
        // is history.

        // §113.3: the new strings exist in both locales, same keys.
        val zh50 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2350.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en50 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2350.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2350 must exist in both locales with the same keys (§113.3)",
            zh50.isNotEmpty() && zh50 == en50
        )
        assertTrue(
            "strings_v2350 must carry the message-edit keys (§113.3)",
            zh50.containsAll(
                listOf(
                    "chat_edit", "chat_edited_label", "chat_editing",
                    "chat_edit_expired", "about_log_2350"
                )
            )
        )

        // §113.1: the envelope carries the msgedit kind, the
        // target-id field under "ei" and the encoder; an empty
        // target id is not an edit; group data rows count it.
        val envelope = File(root, "data/TextEnvelope.kt").readText()
        assertTrue(
            "the envelope registers msgedit and its target field (§113.1)",
            envelope.contains("KIND_MSG_EDIT = \"msgedit\"") &&
                envelope.contains("val editTargetId: String? = null") &&
                envelope.contains("fun encodeMsgEdit(") &&
                envelope.contains("val isMsgEdit: Boolean") &&
                envelope.contains("isMsgEdit")
        )
        assertTrue(
            "isGroupDataRow counts msgedit rows (§113.1)",
            envelope.contains("|| isMsgEdit")
        )

        // §113.1: the pure fold carries the 5-minute window, the
        // clock-skew tolerance, the gate and the fold itself.
        val editLogic = File(root, "data/MessageEditLogic.kt").readText()
        assertTrue(
            "MessageEditLogic carries the window, the gate and the fold (§113.1)",
            editLogic.contains("EDIT_WINDOW_MS = 5 * 60 * 1000L") &&
                editLogic.contains("SKEW_TOLERANCE_MS = 60_000L") &&
                editLogic.contains("fun canEdit(") &&
                editLogic.contains("fun editsFor(") &&
                editLogic.contains("data class EditedBody(") &&
                editLogic.contains("data class Target(") &&
                editLogic.contains("data class EditRow(")
        )

        // §113.1: both repositories send edit rows, and the client
        // calls create_group_with_members (§119: v2.3.56 switched
        // group creation to the RPC — the §110.3 "still does not
        // call" pin is retired).
        val chatRepo = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "ChatRepository carries sendMsgEdit (§113.1)",
            chatRepo.contains("fun sendMsgEdit(") &&
                chatRepo.contains("encodeMsgEdit")
        )
        val groupRepo = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "GroupRepository carries sendGroupMsgEdit (§113.1)",
            groupRepo.contains("fun sendGroupMsgEdit(") &&
                groupRepo.contains("encodeMsgEdit")
        )
        assertTrue(
            "the client calls create_group_with_members (§119: v2.3.56 switched group creation to the RPC)",
            groupRepo.contains("create_group_with_members")
        )

        // §113.1: forwarding takes the edited text on both sides.
        val intents = File(root, "data/ChatIntents.kt").readText()
        assertTrue(
            "ForwardSource carries editedBody (§113.1)",
            intents.contains("editedBody: String? = null")
        )
        val forwarder = File(root, "data/Forwarder.kt").readText()
        assertTrue(
            "Forwarder prefers the edited body (§113.1)",
            forwarder.contains("editedBody ?: decoded.body") ||
                forwarder.contains("source.editedBody ?: decoded.body")
        )

        // §113.1: both bubbles show the folded text, the "Edited"
        // mark and the menu Edit item; the input bar carries the
        // editing strip.
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "MessageBubble carries editedBody, onEdit and the Edited mark (§113.1)",
            bubbles.contains("editedBody: String? = null") &&
                bubbles.contains("onEdit: (LocalMessage) -> Unit") &&
                bubbles.contains("R.string.chat_edited_label") &&
                bubbles.contains("R.string.chat_edit") &&
                bubbles.contains("editLabel: String? = null") &&
                bubbles.contains("onClearEdit: () -> Unit") &&
                bubbles.contains("R.string.chat_editing")
        )
        val groupScreen = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "GroupMessageBubble carries editedBody, onEdit and the Edited mark (§113.1)",
            groupScreen.contains("editedBody: String? = null") &&
                groupScreen.contains("onEdit: (LocalGroupMessage) -> Unit") &&
                groupScreen.contains("R.string.chat_edited_label") &&
                groupScreen.contains("R.string.chat_edit")
        )

        // §113.1: both screens fold edits in one decrypt pass,
        // keep edit rows out of the timeline and selection, and
        // run the edit-mode state machine (start / confirm /
        // cancel, with the window re-checked at send time).
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "ChatScreen folds edits and runs edit mode (§113.1)",
            chatScreen.contains("var editMap by remember") &&
                chatScreen.contains("var editRowIds by remember") &&
                chatScreen.contains("fun startEdit(") &&
                chatScreen.contains("fun confirmEdit(") &&
                chatScreen.contains("fun cancelEdit(") &&
                chatScreen.contains("editLabel = editingLabel") &&
                chatScreen.contains("editedPreviews = editMap.mapValues")
        )
        assertTrue(
            "GroupChatScreen folds edits and runs edit mode (§113.1)",
            groupScreen.contains("var editMap by remember") &&
                groupScreen.contains("var editRowIds by remember") &&
                groupScreen.contains("fun startEdit(") &&
                groupScreen.contains("fun confirmEdit(") &&
                groupScreen.contains("fun cancelEdit(") &&
                groupScreen.contains("editLabel = editingLabel") &&
                groupScreen.contains("editedPreviews = editMap.mapValues")
        )

        // §113.1: the pinned bar and sheet show the edited
        // preview; history and search follow the edited text.
        val pinnedBar = File(root, "ui/chats/PinnedBar.kt").readText()
        assertTrue(
            "PinnedBar and PinnedListSheet take editedPreviews (§113.1)",
            pinnedBar.contains("editedPreviews: Map<String, String> = emptyMap()") &&
                pinnedBar.contains("editedPreviews[latest.messageId] ?: latest.preview") &&
                pinnedBar.contains("editedPreviews[pin.messageId] ?: pin.preview")
        )
        val history = File(root, "ui/chats/ChatHistoryScreen.kt").readText()
        assertTrue(
            "history items take the folded edit map (§113.1)",
            history.contains("edits: Map<String, com.tuxunchat.android.data.MessageEditLogic.EditedBody> = emptyMap()") &&
                history.contains("edits[message.id]?.body ?: decoded.body")
        )
        // §159 F1: the edit-row skip used to be a bare
        // `if (decoded.isMsgEdit) continue` in the 1:1 loop; both
        // loops now share SearchLogic.isSearchableRow (pat /
        // call-log / share / edit rows all refused by one gate).
        val search = File(root, "ui/chats/SearchScreen.kt").readText()
        assertTrue(
            "search matches and previews on the edited text (§113.1)",
            search.contains("peerEditMap") &&
                search.contains("groupEditMap") &&
                search.contains("if (!SearchLogic.isSearchableRow(decoded)) continue")
        )

        // §113.3: the new unit tests exist.
        assertTrue(
            "MessageEditLogicTest carries the fold matrix (§113.3)",
            File(
                projectRoot,
                "app/src/test/java/com/tuxunchat/android/data/MessageEditLogicTest.kt"
            ).readText().contains("repeatedEdit_keepsEditingWithinWindow")
        )
        assertTrue(
            "TextEnvelopeTest carries the §113 msgedit tests (§113.3)",
            File(
                projectRoot,
                "app/src/test/java/com/tuxunchat/android/data/TextEnvelopeTest.kt"
            ).readText().contains("msgEdit_roundtrip")
        )

        // §113.3: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§113.3)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    /**
     * §114 v2.3.51: browse chat history by date — the Date
     * category opens a calendar (a dot under every day with
     * messages), tapping a day lists that day's rows oldest
     * first, and tapping a row jumps back to the message in the
     * chat. Burn rows never enter the date view; recalled rows
     * show only a short recall note, never the original content.
     * No new schema, no new permissions, no
     * create_group_with_members call (the function is still
     * unrunned server-side — see §110.3). Version nail is
     * 2.3.51 / vc103. Payment surfaces are verified in place (§114.6).
     */
    @Test
    fun v2351_historyDateCalendar() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §114.3, retired in §115: the version pin lives only
        // in the newest guard test — 2.3.52 / versionCode 104 is
        // pinned by v2352_bugSweep below, and this §114 test no
        // longer gets to claim the tree is 2.3.51.
        // (The schema-untouched nail stays, and the schema-v25
        // md5 nail stays.)
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§114.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
        val v25 = File(projectRoot, "schema-v25.sql")
        assertTrue(
            "schema-v25.sql is in place with create_group_with_members and the pinned md5 (§114.3)",
            v25.exists() &&
                v25.readText().contains("create_group_with_members") &&
                md5Hex(v25) == "15077a456f851c47f2fc4e5ef038f4b9"
        )

        // §114.3, retired in §115: the About-top pin lives only
        // in the newest guard test — the log now tops at v2.3.52
        // (pinned by v2352_bugSweep below), v2.3.51 is history.

        // §114.3: the new strings exist in both locales, same keys.
        val zh51 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2351.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en51 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2351.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2351 must exist in both locales with the same keys (§114.3)",
            zh51.isNotEmpty() && zh51 == en51
        )
        assertTrue(
            "strings_v2351 must carry the date-calendar keys (§114.3)",
            zh51.containsAll(
                listOf(
                    "history_calendar_today", "history_weekdays",
                    "history_month_title", "history_day_title",
                    "about_log_2351"
                )
            )
        )

        // §114.1: the pure date logic — calendar grid, day list,
        // visible month range, burn / recall flags.
        val logic = File(root, "data/HistoryLogic.kt").readText()
        assertTrue(
            "HistoryLogic carries the §114 date helpers (§114.1)",
            logic.contains("fun monthGrid(month: YearMonth): List<LocalDate?>") &&
                logic.contains("fun entriesOnDay(") &&
                logic.contains("fun visibleMonthRange(") &&
                logic.contains("val isBurn: Boolean = false") &&
                logic.contains("val isRecalled: Boolean = false")
        )
        assertTrue(
            "the date view takes every row except burn rows (§114.1)",
            logic.contains("Category.DATE -> !entry.isBurn")
        )
        assertTrue(
            "recalled rows never match keyword search (§114.1)",
            logic.contains("!entry.isRecalled && entry.body != null")
        )
        assertTrue(
            "day buckets form from non-burn rows only (§114.1)",
            logic.contains("entries.filter { !it.isBurn }")
        )

        // §114.1: the history page renders the calendar and the
        // day list, and its item builders carry the recall
        // placeholder, the burn flag and the avatar path.
        val history = File(root, "ui/chats/ChatHistoryScreen.kt").readText()
        assertTrue(
            "DateResults renders a calendar with a back-to-today button (§114.1)",
            history.contains("HistoryLogic.monthGrid(month)") &&
                history.contains("var selectedDay by remember") &&
                history.contains("R.string.history_calendar_today") &&
                history.contains("R.string.history_weekdays")
        )
        assertTrue(
            "the old month-grouped day list is retired (§114.1)",
            !history.contains("buckets.groupBy { monthLabel")
        )
        assertTrue(
            "the day list shows avatar rows and jumps back (§114.1)",
            history.contains("fun DayResults(") &&
                history.contains("HistoryLogic.entriesOnDay(entries, day, zone)") &&
                history.contains("AvatarBlock(") &&
                history.contains("R.string.history_day_title")
        )
        assertTrue(
            "recalled rows stay as a recall-note placeholder (§114.1)",
            history.contains("R.string.main_summary_recalled") &&
                history.contains("isRecalled = true")
        )
        assertTrue(
            "burn rows are flagged and avatar paths are wired (§114.1)",
            history.contains("isBurn = message.burnSeconds != null") &&
                history.contains("avatarPath: String? = null") &&
                history.contains("avatars: Map<String, String?> = emptyMap()") &&
                history.contains("peerAvatarPath")
        )
        assertTrue(
            "the client calls create_group_with_members (§119: v2.3.56 switched group creation to the RPC)",
            File(root, "data/GroupRepository.kt").readText()
                .contains("create_group_with_members")
        )

        // §114.3: the new pure tests are in place.
        val historyTest = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/data/HistoryLogicTest.kt"
        ).readText()
        assertTrue(
            "HistoryLogicTest carries the §114 date tests (§114.3)",
            historyTest.contains("fun monthGrid_december2026_sundayFirst()") &&
                historyTest.contains("fun monthGrid_february2027_28DaysMondayFirst()") &&
                historyTest.contains("fun entriesOnDay_oldestFirstAcrossDays()") &&
                historyTest.contains("fun entriesOnDay_excludesBurnIncludesRecalled()") &&
                historyTest.contains("fun visibleMonthRange_minEarliestMaxCurrent()") &&
                historyTest.contains("fun dayBuckets_excludesBurnRows()")
        )

        // §114.3: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§114.3)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    /**
     * §115 guards (v2.3.52): full-app bug sweep, no new feature.
     * The one real fix is the 1:1 jumpSettled reset — the group
     * list got it in §110, the 1:1 list was missed, so a reminder
     * fired while already in the chat could not re-jump to the
     * same message. Everything else in this version is verified
     * in place, not changed: screen sharing (§109), the seven
     * payment surfaces, the pin/chain/merge-forward/edit/history
     * wiring, notification badges, scrolling and empty states.
     * Version nail is 2.3.52 / vc104; no new schema, no new
     * permissions. schema-v25.sql ships with the repo (written by
     * the main session: create_group_with_members); the client
     * does not call it until the schema has run.
     */
    @Test
    fun v2352_bugSweep() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §115.3, retired in §116: the version pin lives only
        // in the newest guard test — 2.3.53 / versionCode 105 is
        // pinned by v2353_reedit below, and this §115 test no
        // longer gets to claim the tree is 2.3.52.
        // (The schema-untouched nail stays, and the schema-v25
        // md5 nail stays.)
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§115.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
        val v25 = File(projectRoot, "schema-v25.sql")
        assertTrue(
            "schema-v25.sql is in place with create_group_with_members and the pinned md5 (§115.3)",
            v25.exists() &&
                v25.readText().contains("create_group_with_members") &&
                md5Hex(v25) == "15077a456f851c47f2fc4e5ef038f4b9"
        )

        // §115.3, retired in §116: the About-top pin lives only
        // in the newest guard test — the log now tops at v2.3.53
        // (pinned by v2353_reedit below), v2.3.52 is history.

        // §115.3: the new strings exist in both locales, same keys.
        val zh52 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2352.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en52 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2352.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2352 must exist in both locales with the same keys (§115.3)",
            zh52.isNotEmpty() && zh52 == en52 &&
                zh52.contains("about_log_2352")
        )

        // §115.1: both lists reset jumpSettled once no target is
        // pending, so a repeat jump to the same message still
        // jumps — the 1:1 list was missing the reset the group
        // list got in §110.
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        val groupScreen = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the 1:1 jump channel resets jumpSettled so a repeat reminder jump to the same message still jumps (§115.1)",
            chatScreen.contains("if (jumpMessageId == null) jumpSettled = null")
        )
        assertTrue(
            "the group jump channel still resets jumpSettled (§110.1)",
            groupScreen.contains("if (jumpMessageId == null) jumpSettled = null")
        )

        // §115.3: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§115.3)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    /**
     * §116: re-editing after a recall — my own recalled text
     * message leaves an "Edit again" button under its recall
     * line; tapping it puts the snapshot back into the input
     * box. Version nail is 2.3.53 / vc105; no new schema, no new
     * permissions. schema-v25.sql ships with the repo (written by
     * the main session: create_group_with_members); the client
     * does not call it until the schema has run.
     */
    @Test
    fun v2353_reedit() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §116.3, retired in §117: the version pin lives only
        // in the newest guard test — 2.3.54 / versionCode 106 is
        // pinned by v2354_remark below, and this §116 test no
        // longer gets to claim the tree is 2.3.53.
        // (The schema-untouched nail stays, and the schema-v25
        // md5 nail stays.)
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§116.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
        val v25 = File(projectRoot, "schema-v25.sql")
        assertTrue(
            "schema-v25.sql is in place with create_group_with_members and the pinned md5 (§116.3)",
            v25.exists() &&
                v25.readText().contains("create_group_with_members") &&
                md5Hex(v25) == "15077a456f851c47f2fc4e5ef038f4b9"
        )

        // §116.3, retired in §117: the About-top pin lives only
        // in the newest guard test — the log now tops at v2.3.54
        // (pinned by v2354_remark below), v2.3.53 is history.

        // §116.3: the new strings exist in both locales, same keys.
        val zh53 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2353.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en53 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2353.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2353 must exist in both locales with the same keys (§116.3)",
            zh53.isNotEmpty() && zh53 == en53 &&
                zh53.containsAll(listOf("about_log_2353", "chat_reedit"))
        )

        // §116.1: the store is wired into the app and bound per account.
        val app = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "the recalled-texts store is wired into the app and bound per account (§116.1)",
            app.contains("lateinit var recalledTexts") &&
                app.contains("recalledTexts = com.tuxunchat.android.data.RecalledTextsStore(this)") &&
                app.contains("recalledTexts.bindAccount(uid)")
        )

        // §116.1: both bubbles take the snapshot + the fill action,
        // and both recall branches carry the §116 button.
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "the 1:1 bubble takes reeditText + onReedit and its recall branch carries the §116 button (§116.1)",
            bubbles.contains("reeditText: String? = null") &&
                bubbles.contains("onReedit: () -> Unit = {}") &&
                bubbles.contains("§116: the recall line and its \"Edit again\" button share")
        )
        val groupScreen = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the group bubble takes reeditText + onReedit and its recall branch carries the §116 button (§116.1)",
            groupScreen.contains("reeditText: String? = null") &&
                groupScreen.contains("onReedit: () -> Unit = {}") &&
                groupScreen.contains("§116: the recall line and its \"Edit again\" button")
        )

        // §116.1: both recall-success branches snapshot the text,
        // and both delete paths drop the snapshot.
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "the 1:1 recall-success branch snapshots the recalled text (§116.1)",
            chatScreen.contains("app.recalledTexts.save(message.id, body)")
        )
        assertTrue(
            "the 1:1 delete path drops the snapshot (§116.1)",
            chatScreen.contains("app.recalledTexts.remove(message.id)")
        )
        assertTrue(
            "the group recall-success branch snapshots the recalled text (§116.1)",
            groupScreen.contains("app.recalledTexts.save(message.id, body)")
        )
        assertTrue(
            "the group delete path drops the snapshot (§116.1)",
            groupScreen.contains("app.recalledTexts.remove(message.id)")
        )

        // §116.3: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§116.3)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    /**
     * §117: remark names, finished — the seven gaps. The remark
     * (DisplayNames, §13.2) wins over the nickname on every
     * listing surface, while management dialogs keep the server
     * name. Version nail is 2.3.54 / vc106; no new schema, no new
     * permissions; v19–v25 untouched (running them is the main
     * session's job, not this version's).
     */
    @Test
    fun v2354_remark() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §117.3, retired in §118: the version pin lives only
        // in the newest guard test — 2.3.57 / versionCode 109 is
        // pinned by v2357_session below, and this §117 test no
        // longer gets to claim the tree is 2.3.54.
        // (The schema-untouched nail stays, and the schema-v25
        // md5 nail stays.)
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§117.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
        val v25 = File(projectRoot, "schema-v25.sql")
        assertTrue(
            "schema-v25.sql is in place with create_group_with_members and the pinned md5 (§117.3)",
            v25.exists() &&
                v25.readText().contains("create_group_with_members") &&
                md5Hex(v25) == "15077a456f851c47f2fc4e5ef038f4b9"
        )

        // §117.3, retired in §118: the About-top pin lives only
        // in the newest guard test — the log now tops at v2.3.57
        // (pinned by v2357_session below), v2.3.56 is history.

        // §117.3: the new strings exist in both locales, same keys.
        val zh54 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2354.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en54 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2354.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2354 must exist in both locales with the same keys (§117.3)",
            zh54.isNotEmpty() && zh54 == en54 &&
                zh54.containsAll(
                    listOf(
                        "about_log_2354",
                        "profile_remark_clear",
                        "tcpay_error_session_expired",
                        "tcpay_copy_error_detail"
                    )
                )
        )

        // §117.1 gap ①: the member grid reads the resolved name,
        // except my own tile, which keeps my nickname.
        val manage = File(root, "ui/groups/GroupManageScreens.kt").readText()
        assertTrue(
            "the member grid reads the resolved name, my own tile keeps my nickname (§117.1)",
            manage.contains("val displayName = if (isMe) profile.shownName else app.displayName(profile)")
        )

        // §117.1 gap ⑥: the transfer dialog uses the server name,
        // never my local remark.
        assertTrue(
            "the transfer dialog reads the raw nickname, never displayProfile (§117.1)",
            manage.contains("transfer.second.shownName") &&
                !manage.contains("displayProfile(transfer.second)")
        )

        // §117.1 gaps ②③: pickers resolve remarks at load, then
        // sort by the resolved name.
        val pickers = File(root, "ui/groups/GroupPickers.kt").readText()
        assertTrue(
            "the create-group/invite picker resolves remarks at load and sorts by the resolved name (§117.1)",
            pickers.contains("profiles.value.values.map { app.displayProfile(it) }") &&
                pickers.contains(".sortedBy { it.shownName }")
        )
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "the 1:1 contact-card picker resolves remarks at load and sorts by the resolved name (§117.1)",
            chatScreen.contains("cardFriends = loaded.value.values.map { app.displayProfile(it) }") &&
                chatScreen.contains(".sortedBy { it.shownName }")
        )
        val groupScreen = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the group contact-card picker resolves remarks at load and sorts by the resolved name (§117.1)",
            groupScreen.contains("cardFriends = profiles.value.values.map { app.displayProfile(it) }") &&
                groupScreen.contains(".sortedBy { it.shownName }")
        )

        // §117.1 gap ④: the temp-room list row avatar matches the
        // resolved headline name.
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the temp-room list row avatar reads the resolved name (§117.1)",
            mainScreen.contains("app.displayProfile(it).shownName")
        )

        // §117.1 gap ⑤: screen-share titles read the resolved name.
        val callScreens = File(root, "ui/call/CallScreens.kt").readText()
        assertTrue(
            "both screen-share titles read the resolved name (§117.1)",
            callScreens.contains("peer?.let { app.displayName(it) }")
        )

        // §117.1 gap ⑦: the remark dialog has a visible clear entry.
        val friendProfile = File(root, "ui/contacts/FriendProfileScreen.kt").readText()
        assertTrue(
            "the remark dialog has a visible clear-remark entry (§117.1)",
            friendProfile.contains("stringResource(R.string.profile_remark_clear)") &&
                friendProfile.contains("app.remarks.setRemark(userId, \"\")")
        )

        // §117.3: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§117.3)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    /**
     * §117: the wallet failure tells the truth — the PostgREST
     * code is read from PostgrestRestException.code (not
     * RestException.error, which is the human message), the
     * matched text is the description AND the message, and the
     * failure card carries a one-tap copy of the error detail.
     * SESSION_EXPIRED is a first-class failure: a dead login
     * (myId null, or PGRST301 / JWT expired) says so in words.
     */
    @Test
    fun v2354_wallet_copy() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile

        // §117.1: the classifier and the copyable detail live in
        // TcpayLogic as pure functions, with the testable Facts
        // core (a real RestException needs a live HttpResponse).
        val logic = File(root, "data/TcpayLogic.kt").readText()
        assertTrue(
            "TcpayLogic holds the classifier, the Facts core and the copyable detail (§117.1)",
            logic.contains("fun classifyTcpayFailure(e: Exception)") &&
                logic.contains("fun classifyTcpayFailureFacts(f: TcpayFailureFacts)") &&
                logic.contains("data class TcpayFailureFacts(") &&
                logic.contains("fun shortErrorDetail(e: Exception)") &&
                logic.contains("fun shortErrorDetailFacts(f: TcpayFailureFacts)")
        )
        assertTrue(
            "the PostgREST code is read from PostgrestRestException.code, never from RestException.error (§117.7)",
            logic.contains("PostgrestRestException") &&
                logic.contains("postgrest?.code") &&
                !logic.contains("rest?.error?.uppercase() == \"PGRST301\"")
        )
        assertTrue(
            "the matched text is the description AND the message (§117.7)",
            logic.contains("(rest?.description ?: \"\") + \" \" + (e.message ?: \"\")")
        )

        // §117.1: no myId-null site may still answer UNKNOWN —
        // both wallet-chain sites answer SESSION_EXPIRED.
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "no myId-null site answers UNKNOWN any more (§117.1)",
            !repo.contains("myId() ?: return Outcome.Failed(Failure.UNKNOWN)") &&
                repo.contains("myId() ?: return Outcome.Failed(Failure.SESSION_EXPIRED)")
        )

        // §117.1: the wallet Failed branch carries the copy
        // button, and only when there is a detail to copy.
        val screens = File(root, "ui/tcpay/TcpayScreens.kt").readText()
        assertTrue(
            "the wallet failure card has the copy-details button, only when detail != null (§117.1)",
            screens.contains("if (detail != null)") &&
                screens.contains("stringResource(R.string.tcpay_copy_error_detail)")
        )
        assertTrue(
            "SESSION_EXPIRED has its own words in tcpayFailureText (§117.1)",
            screens.contains("SESSION_EXPIRED -> R.string.tcpay_error_session_expired")
        )

        // §117.3: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§117.3)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    /**
     * §117.8: a wallet row created by a transfer claim before the
     * wallet was ever opened (welcomed=false) still gets its 200
     * welcome coins — every balance read goes through
     * loadWalletEnsuringWelcome(), which opens the wallet once;
     * an open failure falls back to the row already read, never
     * hiding the balance the user has.
     */
    @Test
    fun v2354_welcome_grant() {
        val root = mainSourceRoot()

        // §117.8: the decision is a pure function in TcpayLogic.
        val logic = File(root, "data/TcpayLogic.kt").readText()
        assertTrue(
            "TcpayLogic holds the welcome-open decision (§117.8)",
            logic.contains("fun needsWelcomeOpen(wallet: TcpayRepository.WalletState?)") &&
                logic.contains("wallet != null && !wallet.welcomed")
        )

        // §117.8: the repository opens once when the welcome is
        // owed, and falls back to the read row when the open fails.
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "the repository opens the wallet once when the welcome is owed (§117.8)",
            repo.contains("suspend fun loadWalletEnsuringWelcome()") &&
                repo.contains("TcpayLogic.needsWelcomeOpen(row)") &&
                repo.contains("is Outcome.Ok -> Outcome.Ok(opened.value)")
        )
        assertTrue(
            "an open failure falls back to the row already read (§117.8)",
            repo.contains("is Outcome.Failed -> Outcome.Ok(row)")
        )

        // §117.8: all three balance reads go through the ensuring
        // variant — wallet page, transfer screen, packet/gift
        // screen — and no bare loadWallet() call is left in the
        // payment screens.
        val screens = File(root, "ui/tcpay/TcpayScreens.kt").readText()
        assertTrue(
            "the wallet page and the transfer screen read through loadWalletEnsuringWelcome (§117.8)",
            screens.contains("app.tcpay.loadWalletEnsuringWelcome()") &&
                !screens.contains("app.tcpay.loadWallet()")
        )
        val packets = File(root, "ui/tcpay/PacketScreens.kt").readText()
        assertTrue(
            "the packet/gift screen reads through loadWalletEnsuringWelcome (§117.8)",
            packets.contains("app.tcpay.loadWalletEnsuringWelcome()") &&
                !packets.contains("app.tcpay.loadWallet()")
        )
    }

    /**
     * §119: FCM system push + group creation via RPC, finished —
     * the client calls create_group_with_members (schema-v25) and
     * uploads its push token to push_tokens (schema-v26). Version
     * nail was 2.3.58 / vc110 (§121), moved to v2359_session in
     * §122; new schemas v27/v28/v29; v19–v26 untouched.
     */
    @Test
    fun v2357_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §120.3: version bump; v19–v25 untouched.
        // §122: the version nail moved to v2359_session — the pin
        // lives only in the newest guard test, so this guard no
        // longer pins a version.
        assertTrue(
            "schema-v19/v20/v21/v22/v23/v24 are untouched by this version (§120.3)",
            File(projectRoot, "schema-v19.sql").readText().contains("tcpay_wallets") &&
                File(projectRoot, "schema-v20.sql").readText().contains("music_title") &&
                File(projectRoot, "schema-v21.sql").readText()
                    .contains("case when p_kind = 'gift' then 'gift_out'") &&
                File(projectRoot, "schema-v22.sql").readText().contains("tcpay_checkins") &&
                File(projectRoot, "schema-v23.sql").readText().contains("group_join_requests") &&
                File(projectRoot, "schema-v24.sql").readText()
                    .contains("group_transfer_ownership")
        )
        val v25 = File(projectRoot, "schema-v25.sql")
        assertTrue(
            "schema-v25.sql is in place with create_group_with_members and the pinned md5 (§120.3)",
            v25.exists() &&
                v25.readText().contains("create_group_with_members") &&
                md5Hex(v25) == "15077a456f851c47f2fc4e5ef038f4b9"
        )

        // §122: the About top moved to v2359_session with the
        // version pin — v2.3.59 tops there, v2.3.58 is history.

        // §120.3: the new strings exist in both locales, same keys.
        val zh57 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2357.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en57 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2357.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2357 must exist in both locales with the same keys (§120.3)",
            zh57.isNotEmpty() && zh57 == en57 &&
                zh57.containsAll(
                    listOf(
                        "about_log_2357"
                    )
                )
        )

        // §118.7: the snapshot sync writes by the session's own
        // uid — the AccountScope binding never gates it.
        val auth = File(root, "data/AuthRepository.kt").readText()
        assertTrue(
            "the snapshot sync writes by the session's own uid, never gated on the binding (§118.7)",
            auth.contains("SessionHealthLogic.snapshotUid(") &&
                auth.contains("session.user?.id, AccountScope.currentUid")
        )
        // §118.7: both imports write the snapshot at once — the
        // cold-start gate and switchToAccount.
        assertTrue(
            "both imports persist the fresh live session at once (§118.7)",
            auth.contains("updateSessionSnapshot(entry.uid, live)") &&
                auth.contains("updateSessionSnapshot(uid, live)")
        )

        // §118.3: the §106 no-nested-scroll guard is retained.
        val guardSelf = File(
            projectRoot,
            "app/src/test/java/com/tuxunchat/android/ui/StructureGuardTest.kt"
        ).readText()
        assertTrue(
            "the §106 no-nested-scroll guard is retained (§118.3)",
            guardSelf.contains("fun v2343_crashHotfix_noNestedScroll()")
        )
    }

    @Test
    fun v2357_cache_wired() {
        val root = mainSourceRoot()
        val app = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "the app builds one ProfileCache and binds it per account (§120.1)",
            app.contains("profileCache = com.tuxunchat.android.data.ProfileCache(this)") &&
                app.contains("profileCache.bindAccount(uid)")
        )
        assertTrue(
            "all four readers share the one cache (§120.1)",
            app.contains("friends.profileCache = profileCache") &&
                app.contains("auth.profileCache = profileCache") &&
                app.contains("moments.profileCache = profileCache") &&
                app.contains("profileRepo.profileCache = profileCache")
        )
        val scope = File(root, "data/AccountScope.kt").readText()
        assertTrue(
            "removing an account deletes its cached profiles (§120.1)",
            scope.contains("ProfileCacheLogic.fileNameFor(uid)")
        )
    }

    @Test
    fun v2357_loadProfiles_cached() {
        val root = mainSourceRoot()
        val friends = File(root, "data/FriendsRepository.kt").readText()
        assertTrue(
            "loadProfiles and profileById read through the cache resolve (§120.1)",
            friends.contains("cache.resolve(wanted)") &&
                friends.contains("cache.resolve(listOf(id))") &&
                friends.contains("private suspend fun loadProfilesDirect")
        )
        val moments = File(root, "data/MomentsRepository.kt").readText()
        assertTrue(
            "all four moments profile reads go through actorProfiles (§120.1)",
            moments.contains("val profiles = actorProfiles(actorIds.toList())") &&
                moments.contains("actorProfiles(listOf(authorId))") &&
                moments.contains("val profiles = actorProfiles(actorIds)") &&
                moments.contains("cache.resolve(wanted)")
        )
    }

    @Test
    fun v2357_auth_forces_fresh() {
        val root = mainSourceRoot()
        val auth = File(root, "data/AuthRepository.kt").readText()
        // Every internal profile read is live: register, redeem
        // re-read, login, backup reads, key rotation, email login
        // and account switch (5 outcome reads + 3 uid reads + 5
        // profile-id reads), plus the cold-start gate's own read.
        // §125.1 added the fourth profile-id read: the key-backup
        // reconcile in ensureAccountCode confirms a stale profile
        // against a fresh one before re-uploading.
        // §164 added the fifth profile-id read: the adopt tail in
        // adoptNewIdentity re-reads the profile before upserting
        // the new key's backup (same shape as the §125.1 read).
        assertTrue(
            "every internal AuthRepository profile read forces fresh (§120.1)",
            Regex("fetchProfileOutcome\\(uid, forceRefresh = true\\)")
                .findAll(auth).count() == 5 &&
                Regex("fetchProfile\\(uid, forceRefresh = true\\)")
                    .findAll(auth).count() == 3 &&
                Regex("fetchProfile\\(profile\\.id, forceRefresh = true\\)")
                    .findAll(auth).count() == 5 &&
                !auth.contains("fetchProfileOutcome(uid)\n") &&
                !auth.contains("fetchProfile(uid)\n") &&
                !auth.contains("fetchProfile(profile.id)\n")
        )
        val activation = File(root, "ui/auth/ActivationScreen.kt").readText()
        assertTrue(
            "the activation page always reads the live activated flag (§120.1)",
            Regex("currentProfile\\(forceRefresh = true\\)")
                .findAll(activation).count() == 3 &&
                !activation.contains("app.auth.currentProfile()")
        )
    }

    @Test
    fun v2357_own_edit_invalidates() {
        val root = mainSourceRoot()
        val repo = File(root, "data/ProfileRepository.kt").readText()
        assertTrue(
            "every successful own-profile write clears my cached row (§120.1)",
            repo.contains("private fun noteOwnChanged(me: String)") &&
                repo.contains("profileCache?.invalidateAsync(me)") &&
                Regex("noteOwnChanged\\(me\\)").findAll(repo).count() == 11
        )
    }

    @Test
    fun v2357_no_key_in_cache() {
        val root = mainSourceRoot()
        val cache = File(root, "data/ProfileCache.kt").readText()
        assertTrue(
            "the cache strips the key backup from my own row before storing it (§120.1)",
            cache.contains("profile.copy(keyBackup = null)") &&
                cache.contains("stripKeyMaterial(profile)")
        )
    }

    @Test
    fun v2355_scan() {
        val root = mainSourceRoot()
        val scanner = File(root, "ui/common/CodeScanner.kt").readText()
        assertTrue(
            "the scan page has a centred viewfinder frame with guide copy and a settings entry (§118.1)",
            scanner.contains("val frameSize = minOf(264.dp, maxWidth - 64.dp)") &&
                scanner.contains("corner brackets and the travelling scan line") &&
                scanner.contains("stringResource(R.string.scan_hint)") &&
                scanner.contains("stringResource(R.string.scan_hint_sub)") &&
                scanner.contains("stringResource(R.string.scan_open_settings)")
        )
        assertTrue(
            "StrokeCap comes from androidx.compose.ui.graphics, not drawscope (§118.1)",
            scanner.contains("import androidx.compose.ui.graphics.StrokeCap") &&
                !scanner.contains("drawscope.StrokeCap")
        )
        assertTrue(
            "the settings entry goes through SafeLaunch, never a raw startActivity (§22)",
            scanner.contains("SafeLaunch.startActivity(context, intent)") &&
                !scanner.contains("context.startActivity(intent)")
        )
    }

    @Test
    fun v2355_temp_menu() {
        val root = mainSourceRoot()
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the temp row has a long-press menu with destroy + pin and a destroy confirm (§118.1)",
            mainScreen.contains("var tempMenuRoom by remember") &&
                mainScreen.contains("var pendingTempDestroy by remember") &&
                mainScreen.contains("stringResource(R.string.temp_destroy)") &&
                mainScreen.contains("stringResource(R.string.temp_destroy_confirm)") &&
                mainScreen.contains("stringResource(R.string.temp_pin)")
        )
        val store = File(root, "data/LocalChatStore.kt").readText()
        assertTrue(
            "destroying a temp room drops its local messages (§118.1)",
            store.contains("fun deleteTempRoomMessages(roomId: String)")
        )
    }

    @Test
    fun v2355_badge() {
        val root = mainSourceRoot()
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the draggable badge pops with haptic feedback past the clear distance (§118.1)",
            mainScreen.contains("private fun DraggableUnreadBadge(") &&
                mainScreen.contains("DragBadgeLogic.shouldClear(distDp)") &&
                mainScreen.contains("HapticFeedbackType.LongPress")
        )
        val app = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "the launcher badge follows the total unread (§118.1)",
            app.contains("com.tuxunchat.android.util.LauncherBadge.apply(")
        )
    }

    @Test
    fun v2355_transfer() {
        val root = mainSourceRoot()
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the list row reads the pending-transfer store and the server states (§118.1)",
            mainScreen.contains("val pendingTransfersMap by app.pendingTransfers.transfers.collectAsState()") &&
                mainScreen.contains("transferStates = transferStates")
        )
        val chatScreen = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "the chat carries a ^ jump button to the pending transfer (§118.1)",
            chatScreen.contains("val pendingTransferMessageId = remember(") &&
                chatScreen.contains("com.tuxunchat.android.R.string.jump_transfer") &&
                chatScreen.contains("Icons.Filled.KeyboardArrowUp")
        )
        val repo = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "a transfer is noted only through the pending-transfer provider (§118.1)",
            repo.contains("pendingTransfersProvider()?.noteTransfer(")
        )
    }

    @Test
    fun v2355_longpress() {
        val root = mainSourceRoot()
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "the 1:1 bubble arbitrates the menu open with a delay + live selection check (§118.8)",
            bubbles.contains("fun openMenuArbitrated()") &&
                bubbles.contains("LongPressArbitration.MENU_OPEN_ARBITRATION_DELAY_MS") &&
                bubbles.contains("isTextSelectionActive()") &&
                bubbles.contains("else openMenuArbitrated()")
        )
        val groupScreen = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the group bubble arbitrates the menu open the same way (§118.8)",
            groupScreen.contains("fun openMenuArbitrated()") &&
                groupScreen.contains("LongPressArbitration.MENU_OPEN_ARBITRATION_DELAY_MS") &&
                groupScreen.contains("isTextSelectionActive()") &&
                groupScreen.contains("else openMenuArbitrated()")
        )
    }

    /**
     * §119 guards: the input bar is WeChat-compact (40dp buttons,
     * 8dp gaps, 40dp field) and the + never leaves the row — Send
     * appears to its left instead of replacing it.
     */
    @Test
    fun v2356_inputBar() {
        val root = mainSourceRoot()
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "the input row is 40dp buttons with 8dp gaps (§119)",
            bubbles.contains("LocalMinimumInteractiveComponentSize") &&
                bubbles.contains("Arrangement.spacedBy(8.dp)") &&
                bubbles.contains("vertical = 6.dp")
        )
        assertTrue(
            "the field is a 40dp BasicTextField, not the 56dp M3 TextField (§119)",
            bubbles.contains("BasicTextField") &&
                bubbles.contains("heightIn(min = 40.dp)") &&
                !bubbles.contains("material3.TextField")
        )
        assertTrue(
            "the hold-to-talk box is 40dp too (§119)",
            bubbles.contains(".height(40.dp)")
        )
        assertTrue(
            "the + sits after the Send pill, unconditionally (§119)",
            bubbles.contains("onToggleAttach") &&
                bubbles.contains("the + is always here")
        )
    }

    /**
     * §119 guards: the recall line renders the fact exactly once —
     * both render sites lead with a bare name through renderLine,
     * and the old chat_recall_you string is gone from the resources.
     */
    @Test
    fun v2356_recallLine() {
        val root = mainSourceRoot()
        val logic = File(root, "data/RecallLogic.kt").readText()
        assertTrue(
            "RecallNoteLogic has renderLine (§119)",
            logic.contains("fun renderLine(")
        )
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        val groupScreen = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "both recall render sites use renderLine with the bare you-name (§119)",
            bubbles.contains("RecallNoteLogic.renderLine(") &&
                bubbles.contains("R.string.chat_recall_you_name") &&
                groupScreen.contains("RecallNoteLogic.renderLine(") &&
                groupScreen.contains("R.string.chat_recall_you_name")
        )
        val resDir = File(root, "../../../../res").canonicalFile
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v230.xml").readText()
            assertTrue(
                "chat_recall_you is gone from $dirName (§119)",
                !text.contains("name=\"chat_recall_you\"")
            )
            val v2356 = File(resDir, "$dirName/strings_v2356.xml").readText()
            assertTrue(
                "strings_v2356 carries the you-name in $dirName (§119)",
                v2356.contains("name=\"chat_recall_you_name\"")
            )
        }
    }

    /**
     * §119 guards: group creation goes through the
     * create_group_with_members RPC (schema-v25) — no direct
     * groups / group_members inserts remain in createGroup.
     */
    @Test
    fun v2356_groupCreateRpc() {
        val root = mainSourceRoot()
        val repo = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "createGroup calls the RPC and keeps the key rows (§119)",
            repo.contains("create_group_with_members") &&
                repo.contains("GroupCreateRpcParams.createGroup(") &&
                repo.contains("GroupKeyInsert(") &&
                !repo.contains("client.from(\"groups\").insert(")
        )
        val rpc = File(root, "data/GroupRpc.kt").readText()
        assertTrue(
            "the RPC parameters match the v25 signature (§119)",
            rpc.contains("object GroupCreateRpcParams") &&
                rpc.contains("\"p_name\"") &&
                rpc.contains("\"p_member_ids\"")
        )
    }

    /**
     * §119 guards: FCM is wired end to end on the client — the
     * manifest declares the service and the full-screen-intent
     * permission, the Gradle files pull the SDK, the
     * google-services.json is in place, and the token upload
     * targets push_tokens (schema-v26).
     */
    @Test
    fun v2356_fcmWired() {
        val root = mainSourceRoot()
        val manifest = File(root, "../../../../AndroidManifest.xml").readText()
        assertTrue(
            "the manifest declares the messaging service and full-screen intent (§119)",
            manifest.contains("TuxunMessagingService") &&
                manifest.contains("com.google.firebase.MESSAGING_EVENT") &&
                manifest.contains("USE_FULL_SCREEN_INTENT")
        )
        val resDir = File(root, "../../../../res").canonicalFile
        val appGradle = File(resDir, "../../../build.gradle.kts").readText()
        assertTrue(
            "the app module pulls firebase-messaging via the BoM (§119)",
            appGradle.contains("firebase-bom:35.2.0") &&
                appGradle.contains("firebase-messaging")
        )
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val rootGradle = File(projectRoot, "build.gradle.kts").readText()
        assertTrue(
            "the root module applies the google-services plugin (§119)",
            rootGradle.contains("com.google.gms.google-services")
        )
        assertTrue(
            "google-services.json is in the app module (§119)",
            File(projectRoot, "app/google-services.json").exists()
        )
        val pushRepo = File(root, "data/PushRepository.kt").readText()
        assertTrue(
            "the token upload targets push_tokens (§119)",
            pushRepo.contains("push_tokens") &&
                pushRepo.contains("onConflict = \"user_id\"")
        )
        val v26 = File(projectRoot, "schema-v26.sql").readText()
        assertTrue(
            "schema-v26 creates push_tokens with owner-only RLS (§119)",
            v26.contains("create table if not exists public.push_tokens") &&
                v26.contains("push_tokens_owner_all") &&
                v26.contains("has_table_privilege('authenticated'")
        )
    }

    /**
     * §121 guards: the wallet big version — sends go through the
     * PIN-gated RPCs, the packet confirm is a full page (the
     * AlertDialog confirms are gone), collections route end to end,
     * the new routes exist, and schemas v27/v28/v29 are in place
     * while v19–v26 keep their pinned md5s.
     */
    @Test
    fun v2358_wallet() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile

        // The sends go through the _pin / _pw RPCs (§121.1/§121.10):
        // the old passwordless builders must not be called by the
        // client any more (the server keeps them for old clients;
        // the plain claimPacket builder stays as the no-password
        // fallback, so it is not pinned away here).
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "sends go through the PIN-gated RPCs (§121.1/§121.10)",
            repo.contains("TcpayRpc.transferPin(") &&
                repo.contains("TcpayRpc.sendPacketPin(") &&
                repo.contains("TcpayRpc.sendPacketPw(") &&
                repo.contains("TcpayRpc.claimPacketPw(") &&
                repo.contains("TcpayRpc.recallTransfer(") &&
                repo.contains("TcpayRpc.pendingIncoming(")
        )
        // §123.1: the passwordless send builders are back, but
        // only as the legacy fallback — one call each, inside the
        // sendTransfer / sendPacket fallback branch that only runs
        // when the _pin wrapper is missing and no PIN was entered
        // (a PIN cannot exist before schema-v27 runs). The _pin /
        // _pw calls stay first; the fallback is gated by
        // TcpayLogic.fallbackToLegacySend.
        assertTrue(
            "the passwordless send builders are only the §123.1 fallback, one call each (§123.1)",
            repo.split("TcpayRpc.transfer(").size - 1 == 1 &&
                repo.split("TcpayRpc.sendPacket(").size - 1 == 1 &&
                repo.contains("TcpayLogic.fallbackToLegacySend(failure, payPassword, null)")
        )

        // The packet send page: a password field and the full-page
        // confirm — the AlertDialog confirm is gone (§121.10/§121.17).
        val packets = File(root, "ui/tcpay/PacketScreens.kt").readText()
        assertTrue(
            "the packet send page has the password field and the full-page confirm (§121.10/§121.17)",
            packets.contains("packetPasswordText") &&
                packets.contains("tcpay_packet_password_label") &&
                packets.contains("TcpayConfirmContent(") &&
                !packets.contains("tcpay_packet_confirm_title") &&
                !packets.contains("tcpay_gift_confirm_title")
        )
        assertTrue(
            "the claim sheet asks for the password and shows best luck (§121.10/§121.11)",
            packets.contains("hasPassword") &&
                packets.contains("tcpay_best_luck") &&
                packets.contains("tcpay_best_luck_you")
        )

        // Collections route end to end (§121.9): the card, the
        // envelope, the group send and the attach tile.
        val envelope = File(root, "data/TextEnvelope.kt").readText()
        assertTrue(
            "the collection envelope kind and fields exist (§121.9)",
            envelope.contains("KIND_COLLECT") &&
                envelope.contains("fun encodeCollection(") &&
                envelope.contains("isCollection")
        )
        val groupRepo = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "the group repository sends collections (§121.9)",
            groupRepo.contains("fun sendCollection(")
        )
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "the attach panel has the collection tile (§121.9)",
            bubbles.contains("onStartCollection") &&
                bubbles.contains("tcpay_collect_title")
        )
        val group = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the group screen renders collection cards and excludes them from favorites (§121.9)",
            group.contains("CollectionCard(") &&
                group.contains("collectionStates") &&
                group.contains("decoded.isCollection")
        )

        // The new routes exist (§121).
        val main = File(root, "MainActivity.kt").readText()
        assertTrue(
            "the §121 routes exist",
            main.contains("tcpay_pin/{mode}") &&
                main.contains("tcpay_stats") &&
                main.contains("tcpay_cosmetics") &&
                main.contains("tcpay_appreciate_settings") &&
                main.contains("tcpay_appreciate_qr") &&
                main.contains("tcpay_appreciate_pay/{userId}") &&
                main.contains("tcpay_collect_create/{groupId}/{memberCount}") &&
                main.contains("tcpay_collect_detail/{collectionId}")
        )
        assertTrue(
            "the wallet route carries the filter query and the fixed code parses first (§121.4/§121.8)",
            main.contains("tcpay_wallet?filter={filter}") &&
                main.contains("TcpayQrContent.parseFixed") &&
                main.contains("AppreciateQrContent.parseUserId")
        )

        // The two per-account wallet toggles exist (§121.3/§121.14).
        val settings = File(root, "settings/SettingsStore.kt").readText()
        assertTrue(
            "the balance-hide and check-in-reminder toggles are per-account (§121.3/§121.14)",
            settings.contains("tcpayBalanceHidden") &&
                settings.contains("tcpayCheckinReminder") &&
                settings.contains("tcpay_balance_hidden_") &&
                settings.contains("tcpay_checkin_reminder_")
        )
        assertTrue(
            "bindAccount cancels the check-in alarm on account change (§121.14)",
            File(root, "TuxunChatApp.kt").readText()
                .contains("TcpayCheckinReminder.cancel(this)")
        )

        // The three new schema files are in place (project root);
        // v19–v26 keep their pinned md5s (§121).
        assertTrue(
            "schema-v27 creates the PIN table with its RPCs (§121.1)",
            File(projectRoot, "schema-v27.sql").readText()
                .contains("tcpay_pay_passwords")
        )
        assertTrue(
            "schema-v28 creates collections and password packets (§121.9/§121.10)",
            File(projectRoot, "schema-v28.sql").readText()
                .contains("tcpay_collections")
        )
        assertTrue(
            "schema-v29 creates cosmetics and appreciation settings (§121.16/§121.18)",
            File(projectRoot, "schema-v29.sql").readText()
                .contains("tcpay_cosmetics_owned")
        )
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name is untouched by v2.3.58 (§121)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // The new strings exist in both locales, same keys (§121).
        val resDir = File(root, "../../../../res").canonicalFile
        val zh58 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2358.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en58 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2358.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2358 must exist in both locales with the same keys (§121)",
            zh58.isNotEmpty() && zh58 == en58 &&
                zh58.containsAll(
                    listOf(
                        "about_log_2358", "tcpay_pin_set_title",
                        "tcpay_packet_password_label", "tcpay_collect_title",
                        "tcpay_best_luck", "tcpay_recall_button",
                        "tcpay_appreciate_title"
                    )
                )
        )
    }

    /**
     * §119 guards: the call offer survives a dead callee process —
     * the caller re-sends its invite, the callee asks for a fresh
     * offer when push-woken, and the re-sent offer is adopted only
     * while the ringing call has none.
     */
    @Test
    fun v2356_callResend() {
        val root = mainSourceRoot()
        val controller = File(root, "data/CallController.kt").readText()
        assertTrue(
            "the controller rings push-woken calls and re-sends offers (§119)",
            controller.contains("fun ringFromPush(") &&
                controller.contains("fun requestOfferResend(") &&
                controller.contains("\"offer-please\"") &&
                controller.contains("startInviteResend(") &&
                controller.contains("stopInviteResend()") &&
                controller.contains("CallResendLogic.shouldResend") &&
                controller.contains("CallResendLogic.shouldAdoptOffer")
        )
        val main = File(root, "MainActivity.kt").readText()
        assertTrue(
            "MainActivity routes call pushes through OpenCallBus (§119)",
            main.contains("EXTRA_OPEN_CALL") &&
                main.contains("OpenCallBus.pending") &&
                main.contains("ringFromPush(")
        )
    }

    /**
     * §131: login / keys / account switching / Moments
     * interactions bug sweep — version nail is 2.3.68 / vc120;
     * schemas v19–v29 untouched; the About log tops at v2.3.68.
     */
    @Test
    fun v2368_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §132: the nail moves to 2.3.69 / vc121 — the version
        // pin lives only in the newest guard test (v2369_session).
        // (The version assertion that used to live here moved
        // with it; this guard keeps only the schema pins below.)
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            // §128.11: v27 was rewritten in place by the v27.1
            // server fix (four call sites -> extensions.crypt /
            // extensions.gen_salt, commit 9d7508c5); re-run
            // Success 2026-12-04 02:46, device-confirmed 02:51.
            // The pin follows the live file — the second-push CI
            // (run 47177127404) failed on the stale pre-fix md5.
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§130)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §132: the About log tops at v2.3.69 now — the top-entry
        // assertion moved to v2369_session with the version pin.

        // §131: the new strings exist in both locales, same keys.
        val zh68 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2368.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en68 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2368.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2368 must exist in both locales with the same keys (§131)",
            zh68.isNotEmpty() && zh68 == en68 &&
                zh68.containsAll(
                    listOf(
                        "about_log_2368"
                    )
                )
        )
    }

    @Test
    fun v2369_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §133: the nail moves to 2.3.70 / vc122 — the version
        // pin lives only in the newest guard test (v2371_session).
        // (The version assertion that used to live here moved
        // with it; this guard keeps only the schema pins below.)
        // §133: no new schema this version — the v19–v29 pins
        // carry over unchanged from §132.
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§132)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §133: the About log tops at v2.3.70 now — the top-entry
        // assertion moved to v2371_session with the version pin.

        // §132: the new strings exist in both locales, same keys.
        val zh69 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2369.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en69 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2369.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2369 must exist in both locales with the same keys (§132)",
            zh69.isNotEmpty() && zh69 == en69 &&
                zh69.containsAll(
                    listOf(
                        "tcpay_appreciate_over_limit",
                        "about_log_2369"
                    )
                )
        )
    }

    @Test
    fun v2371_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §135: the nail moves to 2.3.72 / vc124 — the version
        // pin lives only in the newest guard test (v2372_session).
        // (The version assertion that used to live here moved
        // with it; this guard keeps only the schema pins below.)
        // §134: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133.
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §134: the About log tops at v2.3.71 now — the top-entry
        // assertion moved to v2372_session with the version pin.

        // §134: the new strings exist in both locales, same keys.
        val zh71 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2371.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en71 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2371.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2371 must exist in both locales with the same keys (§134)",
            zh71.isNotEmpty() && zh71 == en71 &&
                zh71.containsAll(
                    listOf(
                        "about_log_2371"
                    )
                )
        )
    }

    @Test
    fun v2372_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §138: the nail moves to 2.3.75 / vc127 — the version
        // pin lives only in the newest guard test (v2375_session).
        // (The version assertion that used to live here moved
        // with it; this guard keeps only the schema pins below.)
        // §135: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133.
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §137: the About log tops at v2.3.74 now — the top-entry
        // assertion moved to v2375_session with the version pin.

        // §135: the new strings exist in both locales, same keys.
        val zh72 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2372.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en72 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2372.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2372 must exist in both locales with the same keys (§135)",
            zh72.isNotEmpty() && zh72 == en72 &&
                zh72.containsAll(
                    listOf(
                        "about_log_2372"
                    )
                )
        )
    }

    @Test
    fun v2373_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §138: the nail moves to 2.3.75 / vc127 — the version
        // pin lives only in the newest guard test (v2375_session).
        // (The version and About-top assertions that used to live
        // here moved with it; this guard keeps only the schema
        // pins and the strings check below.)
        // §136: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133.
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §138: the About-top assertion moved to v2375_session
        // with the version pin.

        // §136: the new strings exist in both locales, same keys.
        val zh73 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2373.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en73 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2373.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2373 must exist in both locales with the same keys (§136)",
            zh73.isNotEmpty() && zh73 == en73 &&
                zh73.containsAll(
                    listOf(
                        "about_log_2373"
                    )
                )
        )
    }

    @Test
    fun v2374_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §138: the nail moves to 2.3.75 / vc127 — the version
        // pin lives only in the newest guard test (v2375_session).
        // (The version assertion that used to live here moved
        // with it; this guard keeps only the schema pins below.)
        // §137: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133.
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §138: the About-top assertion moved to v2375_session
        // with the version pin.

        // §137: the new strings exist in both locales, same keys.
        val zh74 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2374.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en74 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2374.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2374 must exist in both locales with the same keys (§137)",
            zh74.isNotEmpty() && zh74 == en74 &&
                zh74.containsAll(
                    listOf(
                        "about_log_2374"
                    )
                )
        )
    }

    @Test
    fun v2375_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §139: the version pin and the About-top pin moved to
        // v2376_session with the version nail — this test keeps
        // only the schema md5 pins and the strings pins.
        // §138: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133.
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §139: the About-top pin moved to v2376_session with
        // the version nail (2.3.75 is history now).

        // §138: the new strings exist in both locales, same keys.
        val zh75 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2375.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en75 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2375.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2375 must exist in both locales with the same keys (§138)",
            zh75.isNotEmpty() && zh75 == en75 &&
                zh75.containsAll(
                    listOf(
                        "about_log_2375"
                    )
                )
        )
    }

    @Test
    fun v2376_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §140: the version pin and the About-top pin moved to
        // v2377_session with the version nail — this test keeps
        // only the schema md5 pins and the strings pins.
        // §139: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133.
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §140: the About-top pin moved to v2377_session with
        // the version nail (2.3.76 is history now).

        // §139: the new strings exist in both locales, same keys.
        val zh76 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2376.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en76 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2376.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2376 must exist in both locales with the same keys (§139)",
            zh76.isNotEmpty() && zh76 == en76 &&
                zh76.containsAll(
                    listOf(
                        "about_log_2376",
                        "call_ongoing_channel",
                        "call_ongoing_title_voice",
                        "call_ongoing_title_video",
                        "call_ongoing_body"
                    )
                )
        )
    }

    @Test
    fun v2377_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §141: the version pin and the About-top pin moved to
        // v2378_session with the version nail — this test keeps
        // only the schema md5 pins and the strings pins.
        // §140: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133.
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §141: the About-top pin moved to v2378_session with
        // the version nail (2.3.77 is history now).

        // §140: the new strings exist in both locales, same keys.
        val zh77 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2377.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en77 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2377.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2377 must exist in both locales with the same keys (§140)",
            zh77.isNotEmpty() && zh77 == en77 &&
                zh77.containsAll(
                    listOf(
                        "about_log_2377"
                    )
                )
        )
    }

    @Test
    fun v2378_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §142: the version pin and the About-top pin moved to
        // v2379_session with the version nail — this test keeps
        // only the schema md5 pins and the strings pins.
        // §141: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133.
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §142: the About-top pin moved to v2379_session with
        // the version nail (2.3.78 is history now).

        // §141: the new strings exist in both locales, same keys.
        val zh78 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2378.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en78 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2378.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2378 must exist in both locales with the same keys (§141)",
            zh78.isNotEmpty() && zh78 == en78 &&
                zh78.containsAll(
                    listOf(
                        "about_log_2378"
                    )
                )
        )
    }

    @Test
    fun v2379_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §143: the version pin and the About-top pin moved to
        // v2380_session with the version nail — this test keeps
        // only the schema md5 pins and the strings pins.
        // §142: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133.
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §142: the About-top pin moved to v2379_session with
        // the version nail (2.3.78 is history now).

        // §142: the new strings exist in both locales, same keys.
        val zh79 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2379.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en79 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2379.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2379 must exist in both locales with the same keys (§142)",
            zh79.isNotEmpty() && zh79 == en79 &&
                zh79.containsAll(
                    listOf(
                        "about_log_2379"
                    )
                )
        )
    }

    @Test
    fun v2380_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §144: the version pin and the About-top pin moved to
        // v2381_session — this guard keeps only the schema md5
        // pins and the strings_v2380 pins.
        // §143: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133.
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §144: the About-top pin moved to v2381_session.
        // §143: the new strings exist in both locales, same keys.
        val zh80 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2380.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en80 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2380.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2380 must exist in both locales with the same keys (§143)",
            zh80.isNotEmpty() && zh80 == en80 &&
                zh80.containsAll(
                    listOf(
                        "about_log_2380"
                    )
                )
        )
    }

    /**
     * §143 F1: tapping "clear cache" on the data page zeroed the
     * three storage totals but left the per-conversation usage
     * rows showing the pre-clear totals — the scan ran once in
     * LaunchedEffect(Unit) and nothing re-ran it after the files
     * it describes were deleted (same for the cache-limit trim).
     * The fix drives the scan with a scanTick state, bumped after
     * both the clear-cache button and the limit trim.
     */
    @Test
    fun v2380_data_conv_refresh() {
        val root = mainSourceRoot()
        val meScreens = File(root, "ui/me/MeScreens.kt").readText()
        assertTrue(
            "the per-conversation scan is driven by scanTick (§143 F1)",
            meScreens.contains("var scanTick by remember { mutableIntStateOf(0) }") &&
                meScreens.contains("LaunchedEffect(scanTick)")
        )
        val bumps = Regex("scanTick\\+\\+").findAll(meScreens).count()
        assertTrue(
            "scanTick is bumped after clear-cache and after the limit trim (§143 F1)",
            bumps == 2
        )
    }

    /**
     * §143 F2: on a narrow phone with a 12-character status and a
     * friend in status, the two Me-tab capsules overflowed the
     * row and the friends pill was pushed off screen — each pill
     * is up to ~194dp wide from an 88dp indent. The fix lets my
     * own capsule yield first (its text already ellipsises) via a
     * weight(1f, fill = false) modifier, so the friends pill
     * always stays visible.
     */
    @Test
    fun v2380_me_capsules_flex() {
        val root = mainSourceRoot()
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "MeStatusCapsule takes a caller modifier (§143 F2)",
            mainScreen.contains("modifier: Modifier = Modifier,") &&
                mainScreen.contains("modifier = modifier\n            .height(30.dp)")
        )
        assertTrue(
            "my status capsule yields with weight(1f, fill = false) (§143 F2)",
            mainScreen.contains("modifier = Modifier.weight(1f, fill = false),")
        )
    }

    /**
     * §143 F3: the media-over-limit dialog's "去清理" button
     * landed on the settings list — the cleanup entry lives in
     * data management (settings_data). The fix gives MainScreen
     * a separate onOpenDataSettings callback for that button,
     * wired in MainActivity to navigate("settings_data"); the Me
     * tab settings row still uses onOpenSettings.
     */
    @Test
    fun v2380_quota_goes_to_data() {
        val root = mainSourceRoot()
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "MainScreen takes onOpenDataSettings (§143 F3)",
            mainScreen.contains("onOpenDataSettings: () -> Unit = {},")
        )
        assertTrue(
            "the over-limit dialog's cleanup button calls onOpenDataSettings (§143 F3)",
            mainScreen.contains("onOpenDataSettings()")
        )
        val mainActivity = File(root, "MainActivity.kt").readText()
        assertTrue(
            "MainActivity wires onOpenDataSettings to settings_data (§143 F3)",
            mainActivity.contains(
                "onOpenDataSettings = { navController.navigate(\"settings_data\") }"
            )
        )
    }

    /**
     * §145: the version pin and the About-top pin moved to
     * v2382_session — this guard keeps only the schema md5
     * pins and the strings_v2381 pins.
     * §144: the files were not touched this version; the md5s
     * must still be exactly these.
     */
    @Test
    fun v2381_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §144: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2380_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §144: the new strings exist in both locales, same keys.
        val zh81 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2381.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en81 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2381.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2381 must exist in both locales with the same keys (§144)",
            zh81.isNotEmpty() && zh81 == en81 &&
                zh81.containsAll(
                    listOf(
                        "about_log_2381"
                    )
                )
        )
    }

    /**
     * §145: 2.3.82 (vc134) — version nail, schema-v19–v29 md5
     * pins (the files were not touched this version; the md5s
     * must still be exactly these), About top entry, and the
     * v2.3.82 strings file in both locales with the same keys.
     * The 2.3.81 version and About-top pins moved here from
     * v2381_session (which now keeps only md5 + strings).
     * This version is a clean group sweep: zero business-code
     * changes, so the session guard is the only new test.
     */
    @Test
    fun v2382_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §146: shrunk per convention — the version pin and the
        // About-top pin moved to v2383_session; only the schema
        // md5 pins and the strings_v2382 bilingual pin stay.
        // §145: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2381_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §145: the new strings exist in both locales, same keys.
        val zh82 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2382.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en82 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2382.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2382 must exist in both locales with the same keys (§145)",
            zh82.isNotEmpty() && zh82 == en82 &&
                zh82.containsAll(
                    listOf(
                        "about_log_2382"
                    )
                )
        )
    }

    /**
     * §146 session pin: the schema-v19–v29 md5 pins and the
     * strings_v2383 bilingual keys. Shrunk per convention — the
     * version pin, the About-top pin and the F1/F2 wiring moved
     * to v2384_session.
     */
    @Test
    fun v2383_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §147: shrunk per convention — the version pin and the
        // About-top pin moved to v2384_session; only the schema
        // md5 pins and the strings_v2383 bilingual pin stay.
        // §146: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2382_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §146: the new strings exist in both locales, same keys.
        val zh83 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2383.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en83 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2383.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2383 must exist in both locales with the same keys (§146)",
            zh83.isNotEmpty() && zh83 == en83 &&
                zh83.containsAll(
                    listOf(
                        "about_log_2383",
                        "merge_record_single_forward_blocked",
                        "forward_skipped_all_generic"
                    )
                )
        )
    }

    /**
     * §147 session pin: version 2.3.84 / vc136, the schema-v19–v29
     * md5 pins (values copied from v2383_session, not from
     * memory), the About log top, and the strings_v2384 bilingual
     * keys. The 2.3.83 version and About-top pins moved here from
     * v2383_session (which now keeps only md5 + strings).
     */
    @Test
    fun v2384_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §148: shrunk per convention — the version pin and the
        // About-top pin moved to v2385_session; only the schema
        // md5 pins and the strings_v2384 bilingual pin stay.
        // §147: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2383_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §148: the About-top pin moved to v2385_session.

        // §147: the new strings exist in both locales, same keys.
        val zh84 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2384.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en84 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2384.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2384 must exist in both locales with the same keys (§147)",
            zh84.isNotEmpty() && zh84 == en84 &&
                zh84.containsAll(
                    listOf(
                        "about_log_2384"
                    )
                )
        )
    }

    /**
     * §147 F2b: data rows (message edits / poll votes / chain
     * rows) must not lift a conversation, count unread, or post a
     * notification. The identity lives only in the ciphertext, so
     * the decrypt layer records the id in the store (persisted
     * with it), and every aggregation / notify gate reads that
     * set. If any link in this chain is dropped, the phantom
     * top-lift + ghost unread + phantom notification all return.
     */
    @Test
    fun v2384_data_rows_excluded() {
        val root = mainSourceRoot()
        val chatStore = File(root, "data/LocalChatStore.kt").readText()
        val groupStore = File(root, "data/GroupStore.kt").readText()
        assertTrue(
            "both stores persist dataRowIds with a deduping markDataRow and publish it (§147 F2b)",
            chatStore.contains("val dataRowIds: Set<String> = emptySet()") &&
                chatStore.contains("suspend fun markDataRow(id: String)") &&
                chatStore.contains("dataRowIds.value = data.dataRowIds") &&
                chatStore.contains("dataRowIds = decoded.dataRowIds.intersect(liveIds)") &&
                groupStore.contains("val dataRowIds: Set<String> = emptySet()") &&
                groupStore.contains("suspend fun markDataRow(id: String)") &&
                groupStore.contains("dataRowIds.value = data.dataRowIds") &&
                groupStore.contains("dataRowIds = decoded.dataRowIds.intersect(liveIds)")
        )
        val chatRepo = File(root, "data/ChatRepository.kt").readText()
        val groupRepo = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "decryptEnvelope records data rows (1:1 msgedit without tempId, group isGroupDataRow) (§147 F2b)",
            chatRepo.contains("decoded?.isMsgEdit == true && message.tempId == null") &&
                chatRepo.contains("scope.launch { store.markDataRow(message.id) }") &&
                groupRepo.contains("decoded?.isGroupDataRow == true") &&
                groupRepo.contains("scope.launch { store.markDataRow(message.id) }")
        )
        val chatLogic = File(root, "data/ChatLogic.kt").readText()
        val groupLogic = File(root, "data/GroupLogic.kt").readText()
        assertTrue(
            "all seven aggregation functions take dataRowIds and skip those rows (§147 F2b)",
            Regex("dataRowIds: Set<String> = emptySet\\(\\)").findAll(chatLogic).count() == 3 &&
                Regex("dataRowIds: Set<String> = emptySet\\(\\)").findAll(groupLogic).count() == 4 &&
                chatLogic.contains("it.id !in dataRowIds") &&
                groupLogic.contains("it.id !in dataRowIds")
        )
        assertTrue(
            "the nav badges re-derive from the data-row set (1:1 combine, group collector) (§147 F2b)",
            chatRepo.contains("ChatLogic.totalUnreadBadge(list, me, states, dataRows)") &&
                groupRepo.contains("store.dataRowIds.collect { recomputeUnread() }") &&
                groupRepo.contains("store.dataRowIds.value")
        )
        val main = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "MainScreen collects both data-row sets and passes them into both list builders (§147 F2b)",
            main.contains("val chatDataRowIds by app.chatStore.dataRowIds.collectAsState()") &&
                main.contains("val groupDataRowIds by app.groupStore.dataRowIds.collectAsState()") &&
                main.contains("ChatLogic.buildConversations(messages, profile.id, convStates, chatDataRowIds)") &&
                main.contains("groupMessages, profile.id, groupLastRead, groupConvStates, groupDataRowIds")
        )
        assertTrue(
            "data rows post no notification (1:1 edit returns before notify, group data row returns) (§147 F2b)",
            chatRepo.contains("if (decoded?.isMsgEdit == true) return") &&
                groupRepo.contains("if (decoded?.isGroupDataRow == true) return")
        )
    }

    /**
     * §152 session pin: the schema-v19–v29 md5 pins (values
     * copied from v2388_session, not from memory) and the
     * strings_v2389 bilingual keys. The 2.3.89 version and
     * About-top pins moved to v2390_session (which now owns
     * the version pin).
     */
    @Test
    fun v2389_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §153: shrunk per the per-version rule — the version and
        // About-top pins moved to v2390_session; this keeps only
        // the schema-v19–v29 md5 pins and the strings_v2389
        // bilingual keys.
        // §152: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2388_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §152: the new strings exist in both locales, same keys.
        val zh89 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2389.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en89 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2389.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2389 must exist in both locales with the same keys (§152)",
            zh89.isNotEmpty() && zh89 == en89 &&
                zh89.containsAll(
                    listOf(
                        "about_log_2389"
                    )
                )
        )
    }

    /**
     * §152 F1/F2: the short-video player's six-second watchdog
     * was a one-way latch — once it fired, a player that came
     * up late stayed buried under the failure overlay, and the
     * generic failure overlay (a full-screen clickable) sat
     * under the opaque player-error surface, so a tap on the
     * error face's blank area silently reloaded the video.
     * The fix clears a stale timeout when the player becomes
     * ready, and the generic overlay only appears while no
     * player error code is known.
     */
    @Test
    fun v2389_player_watchdog() {
        val root = mainSourceRoot()
        val videos = File(root, "ui/videos/VideosScreen.kt").readText()
        assertTrue(
            "the watchdog deadline literal stays at six seconds (§152 F1)",
            videos.contains("PLAYER_READY_TIMEOUT_MS = 6_000L")
        )
        assertTrue(
            "a late-ready player clears the stale timeout (§152 F1)",
            videos.contains("LaunchedEffect(ready)") &&
                videos.contains("if (ready) timedOut = false")
        )
        assertTrue(
            "the generic failure overlay never sits under the player-error surface (§152 F2)",
            videos.contains("if (failed && playerErrorCode == null)")
        )
    }

    /**
     * §152 F3: the fullscreen music player showed a dead-end
     * "load failed" page when a friend's profile could not be
     * fetched — the Failed state carried no button. The fix
     * gives it the shared Retry button and re-runs the load
     * effect on every retry tap.
     */
    @Test
    fun v2389_player_load_retry() {
        val root = mainSourceRoot()
        val screen = File(root, "ui/music/MusicPlayerScreen.kt").readText()
        assertTrue(
            "the player load effect re-runs on a retry tick (§152 F3)",
            screen.contains("var retryTick by remember(ownerId) { mutableIntStateOf(0) }") &&
                screen.contains("LaunchedEffect(ownerId, retryTick)")
        )
        assertTrue(
            "the Failed state offers the shared Retry button (§152 F3)",
            screen.contains("buttonText = stringResource(R.string.common_retry)") &&
                screen.contains("onButton = { retryTick++ }")
        )
    }

    /**
     * §153 session pin: version 2.3.90 / vc142, the schema-v19–v29
     * md5 pins (values copied from v2389_session, not from
     * memory), the About log top, and the strings_v2390 bilingual
     * keys. The 2.3.89 version and About-top pins moved here from
     * v2389_session (which now keeps only md5 + strings).
     */
    @Test
    fun v2390_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §154: shrunk per the per-version rule — the version and
        // About-top pins moved to v2391_session; this keeps only
        // the schema-v19–v29 md5 pins and the strings_v2390
        // bilingual keys.
        // §153: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2389_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §153: the new strings exist in both locales, same keys.
        val zh90 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2390.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en90 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2390.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2390 must exist in both locales with the same keys (§153)",
            zh90.isNotEmpty() && zh90 == en90 &&
                zh90.containsAll(
                    listOf(
                        "about_log_2390"
                    )
                )
        )
    }

    /**
     * §153 F1: the FCM CALL branch posted the full-screen
     * incoming-call notification unconditionally, so a second
     * call's push would yank the user off a live call page. The
     * fix gates the branch on [FcmNotifyLogic.shouldRingCall],
     * which rings only while Idle.
     */
    @Test
    fun v2390_fcm_call_busy() {
        val root = mainSourceRoot()
        val util = File(root, "util/FcmNotifyLogic.kt").readText()
        assertTrue(
            "shouldRingCall only rings while Idle (§153 F1)",
            util.contains("fun shouldRingCall(state: CallState): Boolean = state is CallState.Idle")
        )
        val service = File(root, "service/TuxunMessagingService.kt").readText()
        assertTrue(
            "the FCM CALL branch rings only through the busy gate (§153 F1)",
            service.contains("if (FcmNotifyLogic.shouldRingCall(app.callController.state.value))")
        )
    }

    /**
     * §153 F2: accept() flipped to InCall only inside the async
     * createAnswer callback, so a fast double-tap on the green
     * accept button built two PeerConnections and leaked the
     * first. The fix guards accept() with an in-flight flag that
     * endLocally() — the single teardown funnel — clears.
     */
    @Test
    fun v2390_accept_single_flight() {
        val root = mainSourceRoot()
        val controller = File(root, "data/CallController.kt").readText()
        assertTrue(
            "accept() closes the double-tap window with an in-flight flag (§153 F2)",
            controller.contains("if (acceptInFlight) return") &&
                controller.contains("acceptInFlight = true")
        )
        assertTrue(
            "endLocally clears the accept flag (§153 F2)",
            controller.contains("acceptInFlight = false")
        )
    }

    /**
     * §153 F3: a second share start before the first capture was
     * up ran createScreenTrack twice, overwriting the capturer
     * fields and leaking the first set. The fix makes a second
     * create a no-op while one capture is already sharing.
     */
    @Test
    fun v2390_share_create_once() {
        val root = mainSourceRoot()
        val controller = File(root, "data/CallController.kt").readText()
        // The guard line alone is not enough to pin: startScreenShare
        // already had one (§153 F3 is the second, inside
        // createScreenTrack) — so pin the §153 comment that sits
        // directly above it.
        assertTrue(
            "createScreenTrack carries the §153 F3 second-create guard (§153 F3)",
            controller.contains("// §153 F3: a second start while the first capture is") &&
                controller.contains("if (_screenSharing.value) return")
        )
    }

    /**
     * §154 session pin: version 2.3.91 / vc143, the schema-v19–v29
     * md5 pins (values copied from v2390_session, not from
     * memory), the About log top, and the strings_v2391 bilingual
     * keys. The 2.3.90 version and About-top pins moved here from
     * v2390_session (which now keeps only md5 + strings).
     */
    @Test
    fun v2391_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §155: shrunk per the per-version rule — the version and
        // About-top pins moved to v2392_session; this keeps only
        // the schema-v19–v29 md5 pins and the strings_v2391
        // bilingual keys.
        // §154: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2390_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §154: the new strings exist in both locales, same keys.
        val zh91 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2391.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en91 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2391.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2391 must exist in both locales with the same keys (§154)",
            zh91.isNotEmpty() && zh91 == en91 &&
                zh91.containsAll(
                    listOf(
                        "about_log_2391"
                    )
                )
        )
    }

    /**
     * §156: shrunk per the per-version rule — the version and
     * About-top pins moved to v2393_session; this keeps only
     * the schema-v19–v29 md5 pins and the strings_v2392
     * bilingual keys. (The version pin AND the About-top pin
     * both go: v2.3.92 is now false in the About list, so the
     * old top pin would fail — the §155 shrink missed the
     * About pin once.)
     */
    @Test
    fun v2392_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §156: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2391_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §156: the new strings exist in both locales, same keys.
        val zh92 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2392.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en92 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2392.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2392 must exist in both locales with the same keys (§155)",
            zh92.isNotEmpty() && zh92 == en92 &&
                zh92.containsAll(
                    listOf(
                        "about_log_2392"
                    )
                )
        )
    }

    /**
     * §157: the version and About-top pins moved to
     * v2394_session; this keeps only the schema-v19–v29 md5
     * pins (values copied from v2392_session, not from memory)
     * and the strings_v2393 bilingual keys.
     */
    @Test
    fun v2393_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §156: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2392_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §156: the new strings exist in both locales, same keys.
        val zh93 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2393.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en93 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2393.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2393 must exist in both locales with the same keys (§156)",
            zh93.isNotEmpty() && zh93 == en93 &&
                zh93.containsAll(
                    listOf(
                        "about_log_2393"
                    )
                )
        )
    }

    /**
     * §157.4 F1: the group member-list search matched the display
     * name by plain substring only, so a Chinese name could not
     * be found by pinyin while every other member picker could.
     * The fix routes the display-name key through Pinyin.matches
     * (§59.9); TChatID and username stay plain substring.
     */
    @Test
    fun v2394_member_search_pinyin() {
        val root = mainSourceRoot()
        val listRaw = File(root, "data/GroupMemberListLogic.kt").readText()
        assertTrue(
            "member search must match the display name by pinyin (§157.4)",
            listRaw.contains("import com.tuxunchat.android.util.Pinyin") &&
                listRaw.contains("Pinyin.matches(q, displayName(cell))") &&
                listRaw.contains("shownTChatId")
        )
    }

    /**
     * §157 session pin (shrunk §158): the schema-v19–v29 md5
     * pins (values copied from v2393_session, not from memory)
     * and the strings_v2394 bilingual keys. The 2.3.94 version
     * and About-top pins moved to v2395_session.
     */
    @Test
    fun v2394_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §158: shrunk per the per-version rule — the version
        // and About-top pins moved to v2395_session; this keeps
        // only the schema-v19–v29 md5 pins and the strings_v2394
        // bilingual keys.
        // §157: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2393_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §157: the new strings exist in both locales, same keys.
        val zh94 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2394.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en94 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2394.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2394 must exist in both locales with the same keys (§157)",
            zh94.isNotEmpty() && zh94 == en94 &&
                zh94.containsAll(
                    listOf(
                        "about_log_2394"
                    )
                )
        )
    }

    /**
     * §158 F1: a fast double-tap on the status like button sent
     * two identical like inserts; the second hit the
     * (status_id, user_id) primary key and surfaced as a failure
     * toast even though the like had landed. The fix routes the
     * catch through StatusLikeLogic.duplicateLikeIsSuccess —
     * the MomentsRepository.setLiked precedent, same shape.
     */
    @Test
    fun v2395_status_like_duplicate() {
        val root = mainSourceRoot()
        val repo = File(root, "data/StatusRepository.kt").readText()
        assertTrue(
            "status setLiked must route its catch through the duplicate-like decision (§158 F1)",
            repo.contains("StatusLikeLogic.duplicateLikeIsSuccess(liked, raw)")
        )
        assertTrue(
            "duplicateLikeIsSuccess only counts a like whose error names duplicate/unique (§158 F1)",
            repo.contains("fun duplicateLikeIsSuccess(liked: Boolean, rawLowercase: String): Boolean =") &&
                repo.contains("rawLowercase.contains(\"duplicate\")") &&
                repo.contains("rawLowercase.contains(\"unique\")")
        )
    }

    /**
     * §158 F2: the three comment send buttons (feed, friend
     * moments page, status view sheet) cleared the input only
     * on success, so a fast double-tap posted the same comment
     * twice — comment rows have no dedup. The fix guards each
     * send with a commentSending in-flight flag (90 F2,
     * acceptInFlight) that the launch resets in finally.
     */
    @Test
    fun v2395_comment_single_flight() {
        val root = mainSourceRoot()
        val feed = File(root, "ui/discover/MomentsScreen.kt").readText()
        assertTrue(
            "feed comment send must guard on commentSending (§158 F2)",
            feed.contains("var commentSending by remember { mutableStateOf(false) }") &&
                feed.contains("if (commentSending) return@IconButton") &&
                feed.contains("commentSending = true") &&
                feed.contains("commentSending = false")
        )
        val friendPage = File(root, "ui/contacts/FriendProfileExtras.kt").readText()
        assertTrue(
            "friend moments comment send must guard on commentSending (§158 F2)",
            friendPage.contains("var commentSending by remember { mutableStateOf(false) }") &&
                friendPage.contains("if (commentSending) return@IconButton") &&
                friendPage.contains("commentSending = true") &&
                friendPage.contains("commentSending = false")
        )
        val status = File(root, "ui/me/StatusScreens.kt").readText()
        assertTrue(
            "status comment send must guard on commentSending (§158 F2)",
            status.contains("var commentSending by remember { mutableStateOf(false) }") &&
                status.contains("if (commentSending) return@Button") &&
                status.contains("commentSending = true") &&
                status.contains("commentSending = false")
        )
    }

    /**
     * §158 session pin (shrunk §159): the schema-v19–v29 md5
     * pins (values copied from v2394_session, not from memory)
     * and the strings_v2395 bilingual keys. The 2.3.95 version
     * and About-top pins moved to v2396_session.
     */
    @Test
    fun v2395_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §159: shrunk per the per-version rule — the version
        // and About-top pins moved to v2396_session; this keeps
        // only the schema-v19–v29 md5 pins and the strings_v2395
        // bilingual keys.
        // §158: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2394_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §158: the new strings exist in both locales, same keys.
        val zh95 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2395.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en95 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2395.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2395 must exist in both locales with the same keys (§158)",
            zh95.isNotEmpty() && zh95 == en95 &&
                zh95.containsAll(
                    listOf(
                        "about_log_2395"
                    )
                )
        )
    }

    /**
     * §159 F1: the 1:1 search loop never skipped pats / call logs
     * / share rows, while the group loop and the history page did
     * — a query for "missed" or "屏幕共享" surfaced system rows
     * as text hits. The fix funnels both loops through one pure
     * gate, SearchLogic.isSearchableRow.
     */
    @Test
    fun v2396_search_system_rows() {
        val root = mainSourceRoot()
        val logic = File(root, "data/SearchLogic.kt").readText()
        assertTrue(
            "isSearchableRow must refuse pat / call-log / share / edit rows (§159 F1)",
            logic.contains("fun isSearchableRow(decoded: TextEnvelope.Decoded): Boolean =") &&
                logic.contains("!decoded.isPat && !decoded.isCallLog &&") &&
                logic.contains("!decoded.isShareRow && !decoded.isMsgEdit")
        )
        val search = File(root, "ui/chats/SearchScreen.kt").readText()
        assertTrue(
            "both search loops must gate on the shared isSearchableRow (§159 F1)",
            Regex("if \\(!SearchLogic\\.isSearchableRow\\(decoded\\)\\) continue")
                .findAll(search).count() == 2
        )
    }

    /**
     * §159 F2: the LINKS filter judged the spoiler-masked
     * summary, so a spoiler row carrying a link missed the filter
     * while the records page's LINK category listed it (it judges
     * the real body). The fix judges hasLink on the real body at
     * scan time and filters on it.
     */
    @Test
    fun v2396_search_link_real_body() {
        val root = mainSourceRoot()
        val search = File(root, "ui/chats/SearchScreen.kt").readText()
        assertTrue(
            "both scans must judge hasLink on the real body (§159 F2)",
            Regex("hasLink = SearchLogic\\.containsUrl\\(body\\)")
                .findAll(search).count() == 2
        )
        assertTrue(
            "the LINKS filter must read hasLink, never the masked summary (§159 F2)",
            search.contains("visibleRecordHits.filter { it.hasLink }") &&
                search.contains("override val hasLink: Boolean get() = hit.hasLink")
        )
    }

    /**
     * §160 F1: the peer changing the burn timer while the chat
     * sat open never re-synced it — the 1:1 screen read conv_burn
     * once on entry, the group screen followed a group row no
     * realtime flow ever refreshed. Both screens now collect the
     * burn-set rows their decrypt pass already sees and re-read
     * from the server when a row they never saw arrives.
     */
    @Test
    fun v2397_burn_follows_peer() {
        val root = mainSourceRoot()
        val chat = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "the 1:1 screen must re-read conv_burn on a new burn-set row (§160 F1)",
            chat.contains("seenBurnSetIds") &&
                chat.contains("newBurnSetIds(seenBurnSetIds, computed.third)") &&
                chat.contains("app.chat.refreshConvBurn(peerId)")
        )
        val group = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the group screen must re-read the group rows on a new burn-set row (§160 F1)",
            group.contains("seenBurnSetIds") &&
                group.contains("newBurnSetIds(seenBurnSetIds, computed.second)") &&
                group.contains("app.groups.refreshMyGroups()")
        )
        val logic = File(root, "data/BurnSyncLogic.kt").readText()
        assertTrue(
            "BurnSyncLogic must seed silently and report only unseen ids (§160 F1)",
            logic.contains(
                "fun newBurnSetIds(seen: Set<String>?, current: Set<String>): Set<String>"
            ) &&
                logic.contains("if (seen == null) emptySet() else current - seen")
        )
    }

    /**
     * §163 F1: the group sticker bubble used to draw only the
     * first frame of an animated sticker and nothing at all on
     * failure — no spinner, no broken-image icon, no retry —
     * while the 1:1 sticker bubble and the group image bubble
     * both animate and retry. It now matches them.
     */
    @Test
    fun v2399_group_sticker_bubble() {
        val root = mainSourceRoot()
        val group = File(root, "ui/groups/GroupChatScreen.kt").readText()
            .substringAfter("private fun GroupStickerBubbleContent(")
        assertTrue(
            "the group sticker bubble must animate, show failure and retry (§163 F1)",
            group.contains("§163 F1") &&
                group.contains("AnimDetect.isAnimated") &&
                group.contains("AnimatableImage") &&
                group.contains("retryTick") &&
                group.contains("Icons.Filled.BrokenImage") &&
                group.contains("CircularProgressIndicator")
        )
    }

    /**
     * §163 F2: a failed 1:1 sticker used to be a dead end — the
     * broken-image icon showed but the tap did nothing, while
     * the image and video bubbles next to it retry on tap.
     * The effect now keys on retryTick and the tap re-runs it.
     */
    @Test
    fun v2399_sticker_retry() {
        val root = mainSourceRoot()
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
            .substringAfter("private fun StickerBubbleContent(")
        assertTrue(
            "the 1:1 sticker bubble must retry on tap after failure (§163 F2)",
            bubbles.contains("§163 F2") &&
                bubbles.contains("LaunchedEffect(message.id, peerKey, retryTick)") &&
                bubbles.contains("if (failed) retryTick++")
        )
    }

    /**
     * §163 F3: an unreadable video in a temp room used to
     * report the generic send failure, while the 1:1 and group
     * pages already say the video is unreadable with the same
     * string. The temp-room branch now uses it too.
     */
    @Test
    fun v2399_temp_video_copy() {
        val root = mainSourceRoot()
        val temp = File(root, "ui/chats/TempChatScreen.kt").readText()
            .substringAfter("fun handleVideoUri(")
        assertTrue(
            "the temp-room unreadable-video branch must use the specific copy (§163 F3)",
            temp.contains("§163 F3") &&
                temp.contains("chat_video_unreadable")
        )
    }

    /**
     * §164: shrunk per the per-version rule — the version
     * and About-top pins moved to v2400_session; this keeps
     * only the schema-v19–v29 md5 pins and the strings_v2399
     * bilingual keys.
     * §163: no new schema this version — the v19–v29 pins
     * carry over unchanged from §133 (values copied from
     * v2398_session, not from memory).
     */
    @Test
    fun v2399_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §164: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2398_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §163: the new strings exist in both locales, same keys.
        val zh99 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2399.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en99 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2399.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2399 must exist in both locales with the same keys (§163)",
            zh99.isNotEmpty() && zh99 == en99 &&
                zh99.containsAll(
                    listOf(
                        "about_log_2399"
                    )
                )
        )
    }

    /**
     * §164 F1: adopting a new identity used to leave the new key
     * with no code and no server backup while the vault still
     * showed the old (now dead) code — the 85 F1 heal path could
     * not fix it because its re-upload needs the local blob
     * clearBackups just deleted. The adopted key now gets its
     * code minted on the spot (same shape as refreshIdentity's
     * tail), and the stale login-code payload is marked.
     */
    @Test
    fun v2400_adopt_mints_code() {
        val root = mainSourceRoot()
        val auth = File(root, "data/AuthRepository.kt").readText()
            .substringAfter("suspend fun adoptNewIdentity")
        assertTrue(
            "adoptNewIdentity must mint a code for the adopted key (§164 F1)",
            auth.contains("§164 F1") &&
                auth.contains("AccountCodeLogic.generate()") &&
                auth.contains("vault.saveAccountCode(code)") &&
                auth.contains("vault.saveBackupBlob(serialized)") &&
                auth.contains("uploadKeyBackup(serialized)") &&
                auth.contains("markLoginQrStale()")
        )
    }

    /**
     * §165: shrunk per the per-version rule — the version
     * and About-top pins moved to v2401_session; this keeps
     * only the schema-v19–v29 md5 pins and the strings_v2400
     * bilingual keys.
     * §164 session pin: version 2.3.100 / vc152, the schema-v19–v29
     * md5 pins (values copied from v2399_session, not from
     * memory), the About log top, and the strings_v2400 bilingual
     * keys. The 2.3.99 version and About-top pins moved here from
     * v2399_session (which now keeps only md5 + strings).
     */
    @Test
    fun v2400_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §164: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2399_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §164: the new strings exist in both locales, same keys.
        val zh00 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2400.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en00 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2400.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2400 must exist in both locales with the same keys (§164)",
            zh00.isNotEmpty() && zh00 == en00 &&
                zh00.containsAll(
                    listOf(
                        "about_log_2400"
                    )
                )
        )
    }

    /**
     * §165 F1: a Realtime invite that lands while the app is
     * backgrounded used to ring nowhere — the page's ringtone
     * only runs while composed, and the FCM sender that owns
     * the other ring path is not built yet. The app now posts
     * the full-screen call notification from the call-state
     * collector when the state turns Incoming off-screen.
     */
    @Test
    fun v2401_background_call_rings() {
        val root = mainSourceRoot()
        val logic = File(root, "util/CallForegroundLogic.kt").readText()
        assertTrue(
            "the background-ring decision must exist (§165 F1)",
            logic.contains("§165 F1") &&
                logic.contains("fun shouldRingBackgroundCall") &&
                logic.contains("state is CallState.Incoming") &&
                logic.contains("!state.shareOnly") &&
                logic.contains("!inForeground")
        )
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val app = File(projectRoot, "app/src/main/java/com/tuxunchat/android/TuxunChatApp.kt")
            .readText()
        assertTrue(
            "the call-state collector must ring a backgrounded incoming call (§165 F1)",
            app.contains("§165 F1") &&
                app.contains("shouldRingBackgroundCall(state, inForeground)") &&
                app.contains("IncomingCallNotifier") &&
                app.contains("notifyIncomingCall(incoming.peerId, name, incoming.video)")
        )
    }

    /**
     * §165 F2: a share-only session whose screen capture never
     * started used to sit on a running timer with no picture
     * on either side — the failure branch only stopped the
     * share, never the session. It now takes the same door as
     * a revoked projection: the session hangs up, the viewer
     * drops out on the signal, and the shareend row lands.
     */
    @Test
    fun v2401_share_capture_failure_ends_session() {
        val root = mainSourceRoot()
        val controller = File(root, "data/CallController.kt").readText()
            .substringAfter("private fun createScreenTrack()")
        assertTrue(
            "a failed screen capture must end the session, not just the share (§165 F2)",
            controller.contains("§165 F2") &&
                controller.contains("onCaptureRevoked()")
        )
        assertFalse(
            "the failure branch must not stop the share and leave the session (§165 F2)",
            controller.substringAfter("if (!started) {")
                .substringBefore("}")
                .contains("stopScreenShare()")
        )
    }

    /**
     * §165 session pin, shrunk in §166: keeps only the
     * schema-v19–v29 md5 pins (values copied from
     * v2400_session, not from memory) and the strings_v2401
     * bilingual keys. The 2.3.101 version and About-top pins
     * moved to v2402_session (which now holds the newest
     * version) — the About-top pin is MOVED, not deleted
     * (101 lesson: shrinking must move it, not drop it).
     */
    @Test
    fun v2401_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §165: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2400_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §165: the new strings exist in both locales, same keys.
        val zh01 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2401.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en01 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2401.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2401 must exist in both locales with the same keys (§165)",
            zh01.isNotEmpty() && zh01 == en01 &&
                zh01.containsAll(
                    listOf(
                        "about_log_2401"
                    )
                )
        )
    }

    /**
     * §166 F1: the update check used to collapse every failure
     * into one null and one line — "maybe a network problem" —
     * whether the phone was offline, the server timed out, or
     * GitHub rate-limited the call. The failure is now
     * classified (no network / timeout / rate limit / server /
     * bad response) and the About card shows the true reason.
     */
    @Test
    fun v2402_update_failure_copy() {
        val root = mainSourceRoot()
        val logic = File(root, "util/UpdateCheck.kt").readText()
        assertTrue(
            "classifyFailure must map all five causes (§166 F1)",
            logic.contains("fun classifyFailure(statusCode: Int?, error: Throwable?)") &&
                logic.contains("UpdateFailure.NO_NETWORK") &&
                logic.contains("UpdateFailure.TIMEOUT") &&
                logic.contains("UpdateFailure.RATE_LIMITED") &&
                logic.contains("UpdateFailure.SERVER") &&
                logic.contains("UpdateFailure.BAD_RESPONSE") &&
                logic.contains("UnknownHostException") &&
                logic.contains("SocketTimeoutException") &&
                logic.contains("statusCode == 403 || statusCode == 429")
        )
        val card = File(root, "ui/me/UpdateCheckCard.kt").readText()
        assertTrue(
            "the About card must show the failure reason, not one generic line (§166 F1)",
            card.contains("data class Failed(val reason: UpdateFailure)") &&
                card.contains("updateFailureText(state.reason)") &&
                card.contains("R.string.update_failed_network") &&
                card.contains("R.string.update_failed_rate_limited")
        )
        assertTrue(
            "the old generic failure line must no longer be shown (§166 F1)",
            !card.contains("R.string.update_failed)")
        )
    }

    /**
     * §167: shrunk per the per-version rule — the version
     * and About-top pins moved to v2403_session; this keeps
     * only the schema-v19–v29 md5 pins and the strings_v2402
     * bilingual keys.
     * §166 session pin: version 2.3.102 / vc154, the schema-v19–v29
     * md5 pins (values copied from v2401_session, not from
     * memory), the About log top, and the strings_v2402 bilingual
     * keys. The 2.3.101 version and About-top pins moved here from
     * v2401_session (which now keeps only md5 + strings).
     */
    @Test
    fun v2402_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §166: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2401_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §166: the new strings exist in both locales, same keys.
        val zh02 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2402.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en02 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2402.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2402 must exist in both locales with the same keys (§166)",
            zh02.isNotEmpty() && zh02 == en02 &&
                zh02.containsAll(
                    listOf(
                        "about_log_2402",
                        "update_failed_network",
                        "update_failed_timeout",
                        "update_failed_rate_limited",
                        "update_failed_server",
                        "update_failed_bad_response"
                    )
                )
        )
    }

    /**
     * §167 order-code payment wiring: the four builders, the two
     * payer-side repository methods, the scan-page branch, the
     * deep-link bus, the new route and the wallet entry. A
     * merchant-side builder with no call site in this app
     * (createOrder / orderStatus — TuxunDL calls them) is still
     * pinned here, because a merchant-side name mismatch is just
     * as dead on device as a payer-side one (§127.0).
     */
    @Test
    fun v2403_order_pay_wiring() {
        val root = mainSourceRoot()
        val rpc = File(root, "data/TcpayRpc.kt").readText()
        assertTrue(
            "TcpayRpc must carry the four order builders (§167.2)",
            rpc.contains("fun createOrder(") &&
                rpc.contains("fun orderDetail(") &&
                rpc.contains("fun payOrder(") &&
                rpc.contains("fun orderStatus(") &&
                rpc.contains("put(\"p_merchant_app\"") &&
                rpc.contains("put(\"p_code\"") &&
                rpc.contains("put(\"p_pay_password\"") &&
                rpc.contains("put(\"p_order_id\"")
        )
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "TcpayRepository must call tcpay_order_detail / tcpay_pay_order (§167.2)",
            repo.contains("\"tcpay_order_detail\"") &&
                repo.contains("TcpayRpc.orderDetail(code)") &&
                repo.contains("\"tcpay_pay_order\"") &&
                repo.contains("TcpayRpc.payOrder(code, clientToken, payPassword)") &&
                repo.contains("suspend fun orderDetail(code: String)") &&
                repo.contains("suspend fun payOrder(")
        )
        val scan = File(root, "ui/contacts/ScanScreen.kt").readText()
        assertTrue(
            "ScanScreen must route order codes to the confirm page (§167.4)",
            scan.contains("OrderCodeContent.parseCode(content)") &&
                scan.contains("onOpenOrderPay(code)") &&
                scan.contains("onOpenOrderPay: (String) -> Unit = {}")
        )
        val notifier = File(root, "util/InteractionNotifier.kt").readText()
        assertTrue(
            "the order-pay deep-link bus must exist (§167.5)",
            notifier.contains("object OpenOrderPayBus")
        )
        val main = File(root, "MainActivity.kt").readText()
        assertTrue(
            "MainActivity must dispatch the order deep link and host the route (§167.5)",
            main.contains("OrderCodeContent.parseCode(uri)") &&
                main.contains("OpenOrderPayBus.pending.value = it") &&
                main.contains("route = \"tcpay_order_pay/{code}\"") &&
                main.contains("navController.navigate(\"tcpay_order_pay/\$code\")")
        )
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "MainScreen must consume the order-pay bus once (§167.5)",
            mainScreen.contains("OpenOrderPayBus.pending.collectAsState()") &&
                mainScreen.contains("onOpenOrderPay(code)")
        )
        val wallet = File(root, "ui/tcpay/TcpayScreens.kt").readText()
        assertTrue(
            "the wallet must offer the scan-to-pay entry (§167.4)",
            wallet.contains("onOpenScanPay") &&
                wallet.contains("R.string.tcpay_wallet_scan_pay_entry")
        )
    }

    /**
     * §167 order-confirm page UI: the red confirm button (the one
     * red main button in the app — the recording's red button is
     * the authority), the half-screen password sheet with its
     * FLAG_SECURE token, the sheet's title and payment-method
     * row, and — the locked-amount rule — no amount input of any
     * kind on the page (no text field, no numeric keyboard, no
     * total-amount line).
     */
    @Test
    fun v2403_order_pay_ui() {
        val root = mainSourceRoot()
        val page = File(root, "ui/tcpay/TcpayOrderPayScreens.kt").readText()
        assertTrue(
            "the confirm button must be the red error button (§167.6)",
            page.contains("R.string.tcpay_order_pay_button") &&
                page.contains("containerColor = MaterialTheme.colorScheme.error")
        )
        assertTrue(
            "the password sheet must hold FLAG_SECURE while open (§167.7)",
            page.contains("SecureWindowFlag.acquire(\"tcpay-order-pin\")")
        )
        assertTrue(
            "the sheet must show the password title and the wallet method row (§167.7)",
            page.contains("R.string.tcpay_order_pay_pin_title") &&
                page.contains("R.string.tcpay_order_pay_wallet_method")
        )
        assertTrue(
            "the confirm page must have no amount input — the amount is locked (§167.6)",
            !page.contains("keyboardType") &&
                !page.contains("OutlinedTextField") &&
                !page.contains("总金额")
        )
        val resDir = File(root, "../../../../res").canonicalFile
        val zh03 = File(resDir, "values/strings_v2403.xml").readText()
        assertTrue(
            "the sheet title and wallet method row must carry their copy (§167.7)",
            zh03.contains("name=\"tcpay_order_pay_pin_title\">请输入支付密码<") &&
                zh03.contains("name=\"tcpay_order_pay_wallet_method\">TCPay 钱包余额<") &&
                zh03.contains("name=\"tcpay_order_pay_button\">确认支付 %1\$d 金币<")
        )
    }

    /**
     * §167 schema-v30: the file exists in the repo root, carries
     * the four order RPCs plus the sweep and the settle helper,
     * pins search_path on all seven functions, generates codes
     * with the schema-qualified extension call (v27's 42883
     * lesson), and grants the two merchant-side functions to
     * anon. (The project-root twin is byte-identical by hand —
     * md5 e44fbac7c0… — but it lives outside the repo, so CI
     * cannot see it; only the repo copy is pinned here.)
     */
    @Test
    fun v2403_schema_v30() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val repoFile = File(projectRoot, "schema-v30.sql")
        assertTrue(
            "schema-v30.sql must exist in the repo root (§167.1)",
            repoFile.exists()
        )
        val text = repoFile.readText()
        assertTrue(
            "schema-v30 must carry the four order RPCs (§167.1)",
            text.contains("create or replace function public.tcpay_create_order(") &&
                text.contains("create or replace function public.tcpay_order_detail(") &&
                text.contains("create or replace function public.tcpay_pay_order(") &&
                text.contains("create or replace function public.tcpay_order_status(") &&
                text.contains("create or replace function public.tcpay_sweep_expired_orders()") &&
                text.contains("create or replace function public.tcpay_settle_order(")
        )
        assertTrue(
            "all seven v30 functions must pin search_path = public (§167.1)",
            Regex("set search_path = public").findAll(text).count() == 7
        )
        assertTrue(
            "the order code must come from the schema-qualified extension call (§167.1)",
            text.contains("encode(extensions.gen_random_bytes(16), 'hex')") &&
                Regex("gen_random_bytes").findAll(text).count() ==
                    Regex("extensions\\.gen_random_bytes").findAll(text).count()
        )
        assertTrue(
            "the two merchant-side functions must be granted to anon (§167.1)",
            text.contains(
                "grant execute on function public.tcpay_create_order(text, text, text, text) to anon, authenticated"
            ) &&
                text.contains(
                    "grant execute on function public.tcpay_order_status(uuid) to anon, authenticated"
                )
        )
    }

    /**
     * §168: shrunk per the per-version rule — the version and
     * About-top pins moved to v2404_session; this keeps only
     * the schema-v19–v30 md5 pins and the strings_v2403
     * bilingual keys.
     * §167 session pin: version 2.3.103 / vc155, the schema-v19–v30
     * md5 pins (v30 value computed from the file, not from
     * memory; v19–v29 copied from v2402_session), the About log
     * top, and the strings_v2403 bilingual keys.
     */
    @Test
    fun v2403_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §167: schema-v30 is new — its md5 is computed from the
        // file; v19–v29 carry over unchanged from §133 (values
        // copied from v2402_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924",
            "schema-v30.sql" to "e44fbac7c0b723fbb5ce44f5811fbb8b"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §167: the new strings exist in both locales, same keys.
        val zh03 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2403.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en03 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2403.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2403 must exist in both locales with the same keys (§167)",
            zh03.isNotEmpty() && zh03 == en03 &&
                zh03.containsAll(
                    listOf(
                        "about_log_2403",
                        "tcpay_wallet_scan_pay_entry",
                        "scan_order_code_open",
                        "scan_order_code_title",
                        "scan_order_code_hint",
                        "scan_order_code_invalid",
                        "tcpay_order_pay_title",
                        "tcpay_order_pay_method",
                        "tcpay_order_pay_code_line",
                        "tcpay_order_pay_balance",
                        "tcpay_order_pay_balance_unknown",
                        "tcpay_order_pay_insufficient_hint",
                        "tcpay_order_pay_button",
                        "tcpay_order_pay_note",
                        "tcpay_order_pay_pin_title",
                        "tcpay_order_pay_set_pin_title",
                        "tcpay_order_pay_method_label",
                        "tcpay_order_pay_wallet_method",
                        "tcpay_order_pay_forgot_pin",
                        "tcpay_order_pay_insufficient_sheet",
                        "tcpay_order_pay_expired_sheet",
                        "tcpay_order_pay_paid",
                        "tcpay_order_pay_return_failed",
                        "tcpay_order_pay_back_wallet",
                        "tcpay_order_pay_pin_done",
                        "tcpay_error_order_not_found",
                        "tcpay_error_order_expired",
                        "tcpay_error_order_paid"
                    )
                )
        )
    }

    /**
     * §161 F1: the contacts tab used to reload only on a remark
     * change or on re-entry — a friendship change arriving
     * while the tab sat open left the list stale even though
     * the tab badge already followed the same signal (C11).
     * The tab now collects friendshipChanges and re-reads on
     * every bump, the same shape as the new-friends page
     * (73 F1) and the conversation list's profile reload (C11).
     */
    @Test
    fun v2398_contacts_follow_friendships() {
        val root = mainSourceRoot()
        val main = File(root, "ui/main/MainScreen.kt").readText()
        val contactsTab = main.substringAfter("private fun ContactsTab(")
        assertTrue(
            "the contacts tab must reload on friendship changes (§161 F1)",
            contactsTab.contains("§161 F1") &&
                contactsTab.contains(
                    "val friendshipChanges by app.chat.friendshipChanges.collectAsState()"
                ) &&
                contactsTab.contains("LaunchedEffect(friendshipChanges)") &&
                contactsTab.contains("if (friendshipChanges == 0) return@LaunchedEffect")
        )
    }

    /**
     * §163: shrunk per the per-version rule — the version
     * and About-top pins moved to v2399_session; this keeps
     * only the schema-v19–v29 md5 pins and the strings_v2398
     * bilingual keys.
     * §161: no new schema this version — the v19–v29 pins
     * carry over unchanged from §133 (values copied from
     * v2397_session, not from memory).
     */
    @Test
    fun v2398_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §161: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2397_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §161: the new strings exist in both locales, same keys.
        val zh98 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2398.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en98 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2398.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2398 must exist in both locales with the same keys (§161)",
            zh98.isNotEmpty() && zh98 == en98 &&
                zh98.containsAll(
                    listOf(
                        "about_log_2398"
                    )
                )
        )
    }

    /**
     * §161: shrunk per the per-version rule — the version
     * and About-top pins moved to v2398_session; this keeps
     * only the schema-v19–v29 md5 pins and the strings_v2397
     * bilingual keys.
     * §160: no new schema this version — the v19–v29 pins
     * carry over unchanged from §133 (values copied from
     * v2396_session, not from memory).
     */
    @Test
    fun v2397_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §160: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2396_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §160: the new strings exist in both locales, same keys.
        val zh97 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2397.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en97 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2397.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2397 must exist in both locales with the same keys (§160)",
            zh97.isNotEmpty() && zh97 == en97 &&
                zh97.containsAll(
                    listOf(
                        "about_log_2397"
                    )
                )
        )
    }

    /**
     * §160: shrunk per the per-version rule — the version
     * and About-top pins moved to v2397_session; this keeps
     * only the schema-v19–v29 md5 pins and the strings_v2396
     * bilingual keys.
     * §159: no new schema this version — the v19–v29 pins
     * carry over unchanged from §133 (values copied from
     * v2395_session, not from memory).
     */
    @Test
    fun v2396_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §159: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2395_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §159: the new strings exist in both locales, same keys.
        val zh96 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2396.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en96 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2396.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2396 must exist in both locales with the same keys (§159)",
            zh96.isNotEmpty() && zh96 == en96 &&
                zh96.containsAll(
                    listOf(
                        "about_log_2396"
                    )
                )
        )
    }

    /**
     * §154 F1: deleting a conversation hid its row but the nav
     * badge kept counting its old unread — totalUnreadBadge's
     * real-unread count never read hiddenUntilMs (only the
     * markedUnread branch did), and the group badge's watermark
     * never read it either. The fix floors both counts at the
     * hide moment.
     */
    @Test
    fun v2391_deleted_unread_badge() {
        val root = mainSourceRoot()
        val chatLogic = File(root, "data/ChatLogic.kt").readText()
        assertTrue(
            "totalUnreadBadge floors real unread at hiddenUntilMs (§154 F1)",
            chatLogic.contains(
                "it.createdMs > (convStates[it.peerId(myId)]?.hiddenUntilMs ?: 0L) &&"
            )
        )
        val groupLogic = File(root, "data/GroupLogic.kt").readText()
        assertTrue(
            "totalGroupUnreadBadge raises the watermark to hiddenUntilMs (§154 F1)",
            groupLogic.contains(
                "maxOf(lastReadMs[it] ?: 0L, convStates[it]?.hiddenUntilMs ?: 0L),"
            )
        )
    }

    /**
     * §151 session pin: version 2.3.88 / vc140, the schema-v19–v29
     * md5 pins (values copied from v2387_session, not from
     * memory), the About log top, and the strings_v2388 bilingual
     * keys. The 2.3.87 version and About-top pins moved here from
     * v2387_session (which now keeps only md5 + strings).
     */
    @Test
    fun v2388_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §152: shrunk per the per-version rule — the version and
        // About-top pins moved to v2389_session; this keeps only
        // the schema-v19–v29 md5 pins and the strings_v2388
        // bilingual keys.
        // §151: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2387_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §152: the new strings exist in both locales, same keys.
        val zh88 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2388.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en88 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2388.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2388 must exist in both locales with the same keys (§151)",
            zh88.isNotEmpty() && zh88 == en88 &&
                zh88.containsAll(
                    listOf(
                        "about_log_2388",
                        "tcpay_admin_overview_cosmetic"
                    )
                )
        )
    }

    /**
     * §151 F1: the pending card's tap was dead for every row but
     * incoming group packets — parsePendingItems read only peer_id,
     * which the server never returns. The peer now resolves from
     * sender_id (incoming) / other_id (outgoing transfers); an
     * outgoing packet stays untappable because its other_id is
     * coalesce(peer_id, group_id) and the client cannot tell a DM
     * peer from a group there.
     */
    @Test
    fun v2388_pending_peer() {
        val root = mainSourceRoot()
        val logic = File(root, "data/TcpayLogic.kt").readText()
        assertTrue(
            "pendingPeerId resolves incoming from sender_id and outgoing transfers from other_id (§151 F1)",
            logic.contains("fun pendingPeerId(") &&
                logic.contains("incoming -> peerId ?: senderId") &&
                logic.contains("kind == \"transfer\" -> peerId ?: otherId") &&
                logic.contains("else -> null")
        )
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "parsePendingItems calls pendingPeerId with the server fields (§151 F1)",
            repo.contains("TcpayLogic.pendingPeerId(") &&
                repo.contains("senderId = item.text(\"sender_id\")") &&
                repo.contains("otherId = item.text(\"other_id\")") &&
                repo.contains("incoming = key == \"incoming\"")
        )
        val screens = File(root, "ui/tcpay/TcpayScreens.kt").readText()
        assertTrue(
            "the pending card still jumps group-first, peer second (§151 F1)",
            screens.contains("onOpenGroup(item.groupId)") &&
                screens.contains("onOpenChat(item.peerId)")
        )
    }

    /**
     * §151 F2: the appreciation settings page showed an empty form
     * with a live Save button after a non-RPC_MISSING load failure,
     * and a blank save is legal ("unset") — one tap wiped the
     * stored copy and six tiers server-side. Save is now gated on
     * a successful load.
     */
    @Test
    fun v2388_appreciation_save_gated() {
        val root = mainSourceRoot()
        val screens = File(root, "ui/tcpay/TcpayAppreciateScreens.kt").readText()
        assertTrue(
            "the appreciation settings Save button is disabled while the load failed (§151 F2)",
            screens.contains("enabled = !saving && loadFailure == null")
        )
        assertTrue(
            "a blank amounts field is still legal on a healthy load (§151 F2)",
            File(root, "data/TcpayLogic.kt").readText()
                .contains("if (amounts.isEmpty()) return true")
        )
    }

    /**
     * §151 F3/F4: the admin totals page parsed totalCosmetic but
     * never showed it, so the v29 identity could not reconcile
     * once anyone bought a frame; and all five old total labels
     * carried a literal "%1$d" because format strings were used
     * as plain labels beside a separate value column.
     */
    @Test
    fun v2388_admin_cosmetic_total() {
        val root = mainSourceRoot()
        val admin = File(root, "ui/tcpay/TcpayAdminScreens.kt").readText()
        assertTrue(
            "the admin totals show the cosmetic row between check-in and escrow (§151 F3)",
            admin.indexOf("tcpay_admin_overview_cosmetic") >
                admin.indexOf("tcpay_admin_overview_checkin") &&
                admin.indexOf("tcpay_admin_overview_cosmetic") <
                admin.indexOf("tcpay_admin_overview_escrow") &&
                admin.contains("value = current.overview.totalCosmetic")
        )
        val resDir = File(root, "../../../../res").canonicalFile
        val labelPattern = Regex(
            "name=\"(tcpay_admin_overview_(?:balance|welcome|granted|checkin|escrow))\">([^<]*)<"
        )
        for (dirName in listOf("values", "values-en")) {
            val text = File(resDir, "$dirName/strings_v2328.xml").readText()
            val labels = labelPattern.findAll(text).map { it.groupValues[2] }.toList()
            assertTrue(
                "all five old total labels are plain text in $dirName (§151 F4)",
                labels.size == 5 && labels.none { it.contains("%1\$d") }
            )
        }
    }

    /**
     * §150 session pin: version 2.3.87 / vc139, the schema-v19–v29
     * md5 pins (values copied from v2386_session, not from
     * memory), the About log top, and the strings_v2387 bilingual
     * keys. The 2.3.86 version and About-top pins moved here from
     * v2386_session (which now keeps only md5 + strings).
     */
    @Test
    fun v2387_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §151: shrunk per the per-version rule — the version and
        // About-top pins moved to v2388_session; this keeps only
        // the schema-v19–v29 md5 pins and the strings_v2387
        // bilingual keys.
        // §150: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2386_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §151: the new strings exist in both locales, same keys.
        val zh87 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2387.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en87 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2387.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2387 must exist in both locales with the same keys (§150)",
            zh87.isNotEmpty() && zh87 == en87 &&
                zh87.containsAll(
                    listOf(
                        "about_log_2387",
                        "scan_login_code_title",
                        "scan_login_code_body",
                        "scan_key_code_title",
                        "scan_key_code_body"
                    )
                )
        )
    }

    /**
     * §150 F1/F2: the friend scanner routed login and key codes
     * into the Foreign card, which shows the raw content with a
     * copy button — a login code's sealed blob and a key code's
     * 32-digit recovery secret were displayed as ordinary content.
     * The fix adds LoginCode/KeyCode outcomes checked after the
     * group branch and before the friend parser, each rendering a
     * MessageCard explanation with no raw content and no copy
     * button. F2: the Foreign card's isUrl only knew http(s), so a
     * bare-www. code offered no open button even though §149 made
     * www. a link everywhere else — it now uses the single-source
     * isSingleUrl and prefixes https:// when opening a bare host.
     */
    @Test
    fun v2387_scan_auth_codes() {
        val root = mainSourceRoot()
        val scan = File(root, "ui/contacts/ScanScreen.kt").readText()
        val loginAt = scan.indexOf("LoginQrContent.isOurs(content)")
        val keyAt = scan.indexOf("KeyQrContent.isOurs(content)")
        val groupAt = scan.indexOf("parseToken(content)")
        val friendAt = scan.indexOf("val identifier = QrContent.parseIdentifier(content)")
        assertTrue(
            "login/key codes are checked after the group branch and before the friend parser (§150 F1)",
            loginAt > groupAt && keyAt > groupAt &&
                loginAt < friendAt && keyAt < friendAt
        )
        assertTrue(
            "login/key codes land on MessageCard explanations, not the Foreign card (§150 F1)",
            scan.contains("is ScanOutcome.LoginCode -> MessageCard(") &&
                scan.contains("R.string.scan_login_code_title") &&
                scan.contains("is ScanOutcome.KeyCode -> MessageCard(") &&
                scan.contains("R.string.scan_key_code_title")
        )
        assertTrue(
            "the Foreign card's open button uses the single-source isSingleUrl (§150 F2)",
            scan.contains("val isUrl = com.tuxunchat.android.data.SearchLogic.isSingleUrl(trimmed)") &&
                !scan.contains("val isUrl = trimmed.startsWith")
        )
        assertTrue(
            "a bare www. host opens as https (§150 F2)",
            scan.contains("\"https://\$trimmed\"")
        )
        val search = File(root, "data/SearchLogic.kt").readText()
        assertTrue(
            "isSingleUrl matches the whole content against the single URL regex (§150 F2)",
            search.contains("fun isSingleUrl(text: String): Boolean") &&
                search.contains("URL_REGEX.find(trimmed)?.value == trimmed")
        )
    }

    /**
     * §149 session pin: version 2.3.86 / vc138, the schema-v19–v29
     * md5 pins (values copied from v2385_session, not from
     * memory), the About log top, and the strings_v2386 bilingual
     * keys. The 2.3.85 version and About-top pins moved here from
     * v2385_session (which now keeps only md5 + strings).
     */
    @Test
    fun v2386_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §150: shrunk per the per-version rule — the version and
        // About-top pins moved to v2387_session; this keeps only
        // the schema-v19–v29 md5 pins and the strings_v2386
        // bilingual keys.
        // §149: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2385_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §149: the new strings exist in both locales, same keys.
        val zh86 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2386.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en86 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2386.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2386 must exist in both locales with the same keys (§149)",
            zh86.isNotEmpty() && zh86 == en86 &&
                zh86.containsAll(
                    listOf(
                        "about_log_2386"
                    )
                )
        )
    }

    /**
     * §149 F1: the records page LINK category and search's LINKS
     * filter disagreed on bare www. hosts — HistoryLogic had its own
     * hand-rolled scheme-or-www. check while SearchLogic's URL_REGEX
     * only recognised http(s) URLs. The fix widens the single-source
     * regex with a www. branch (lookbehind keeps a www. inside
     * another word out) and makes containsLink delegate to it.
     */
    @Test
    fun v2386_link_definition() {
        val root = mainSourceRoot()
        val search = File(root, "data/SearchLogic.kt").readText()
        assertTrue(
            "URL_REGEX recognises a bare www. host as well as http(s) URLs (§149 F1)",
            search.contains("(?<![\\\\p{L}\\\\p{N}_.])www\\\\.)") &&
                search.contains("https?://")
        )
        val history = File(root, "data/HistoryLogic.kt").readText()
        assertTrue(
            "containsLink delegates to the single source instead of hand-rolling its check (§149 F1)",
            history.contains("fun containsLink(body: String): Boolean = SearchLogic.containsUrl(body)") &&
                !history.contains("body.contains(\"www.\")")
        )
    }

    /**
     * §148 session pin, shrunk per the per-version rule: the
     * version and About-top pins moved to v2386_session; this keeps
     * only the schema-v19–v29 md5 pins and the strings_v2385
     * bilingual keys.
     */
    @Test
    fun v2385_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        // §148: no new schema this version — the v19–v29 pins
        // carry over unchanged from §133 (values copied from
        // v2384_session, not from memory).
        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        // §148: the new strings exist in both locales, same keys.
        val zh85 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2385.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en85 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2385.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2385 must exist in both locales with the same keys (§148)",
            zh85.isNotEmpty() && zh85 == en85 &&
                zh85.containsAll(
                    listOf(
                        "about_log_2385",
                        "sec_backup_stranded"
                    )
                )
        )
    }

    /**
     * §148 F1: the key page promised (§125.1③, refresh notice)
     * that reopening it heals a stranded backup era, but its
     * LaunchedEffect only called ensureAccountCode when no local
     * code existed — with a code in hand it counted backup entries
     * and never reconciled. The fix calls ensureAccountCode on
     * every open, judges stranded-ness with shouldReupload before
     * and after (confirmed against a fresh server read, never the
     * cached profile), shows the red line while still stranded,
     * and drops the dead auth_backup_upload_failed string whose
     * copy pointed at a "save again" action that never existed.
     */
    @Test
    fun v2385_key_backup_heal() {
        val root = mainSourceRoot()
        val sec = File(root, "ui/me/AccountSecurityScreens.kt").readText()
        assertTrue(
            "the key page reconciles on every open, not only when no local code exists (§148 F1)",
            sec.contains("val ensured = runCatching { app.auth.ensureAccountCode(fresh) }.getOrNull()") &&
                sec.contains("if (ensured != null) code = ensured") &&
                !sec.contains("code = runCatching { app.auth.ensureAccountCode(fresh) }.getOrNull()")
        )
        assertTrue(
            "stranded-ness is judged with shouldReupload before and after the heal (§148 F1)",
            Regex("KeyBackupSyncLogic\\.shouldReupload\\(").findAll(sec).count() == 2
        )
        assertTrue(
            "the heal is confirmed against a fresh server read, not the cached profile (§148 F1)",
            sec.contains("app.friends.profileById(fresh.id, forceRefresh = true)")
        )
        assertTrue(
            "a still-stranded backup shows the red line under the code (§148 F1)",
            sec.contains("var backupStranded by remember { mutableStateOf(false) }") &&
                sec.contains("if (backupStranded) {") &&
                sec.contains("R.string.sec_backup_stranded")
        )
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile
        assertTrue(
            "the dead auth_backup_upload_failed string is gone from both locales (§148 F1)",
            !File(resDir, "values/strings.xml").readText()
                .contains("auth_backup_upload_failed") &&
                !File(resDir, "values-en/strings.xml").readText()
                    .contains("auth_backup_upload_failed")
        )
    }

    /**
     * §144 F1: the comment box on a friend's Moments page sent
     * anything longer than 500 characters straight to the same
     * addComment endpoint the feed caps at 500 (§55.3 F6) — the
     * page checked empty only, with no overLimit check and no
     * tooLongCommentText/commentError wiring. The fix mirrors the
     * feed's shape: before anything is sent, overLimit refuses
     * with the same input_too_long copy (COMMENT_MAX) and L4
     * haptics, and the typed text stays put.
     */
    @Test
    fun v2381_friend_moments_comment_cap() {
        val root = mainSourceRoot()
        val extras = File(root, "ui/contacts/FriendProfileExtras.kt").readText()
        assertTrue(
            "friend moments page defines tooLongCommentText from input_too_long + COMMENT_MAX (§144 F1)",
            extras.contains("val tooLongCommentText = stringResource(") &&
                extras.contains("R.string.input_too_long") &&
                extras.contains("com.tuxunchat.android.util.TextLimits.COMMENT_MAX")
        )
        assertTrue(
            "friend moments comment send checks TextLimits.overLimit (§144 F1)",
            extras.contains(
                "com.tuxunchat.android.util.TextLimits.overLimit("
            )
        )
        assertTrue(
            "over-long comment sets commentError and does not send (§144 F1)",
            extras.contains("commentError = tooLongCommentText") &&
                extras.contains("return@IconButton")
        )
        assertTrue(
            "the send path still goes through addComment (§144 F1)",
            extras.contains("app.moments.addComment(target, body)")
        )
    }

    /**
     * §144 F2: while sitting on the Discover tab, a new visible
     * Moment lit the red dot but the preview avatar still showed
     * the previous poster — DiscoverTab read latestVisibleMoment
     * once in LaunchedEffect(Unit), and the MainScreen realtime
     * collector only updated momentsUnseen. The fix extracts the
     * avatar load into loadLatestAuthor (declared before both
     * effects) and adds an incomingMoments collector that reloads
     * through the same mayShowMoment gate as the dot, so a
     * blocked / hidden / out-of-range author's post changes
     * neither the dot nor the avatar.
     */
    @Test
    fun v2381_discover_avatar_follows_post() {
        val root = mainSourceRoot()
        val mainScreen = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "DiscoverTab extracts the avatar load into loadLatestAuthor (§144 F2)",
            mainScreen.contains("suspend fun loadLatestAuthor()") &&
                mainScreen.contains("val outcome = app.moments.latestVisibleMoment()")
        )
        assertTrue(
            "the entry effect calls loadLatestAuthor (§144 F2)",
            mainScreen.contains("LaunchedEffect(Unit) { loadLatestAuthor() }")
        )
        assertTrue(
            "DiscoverTab collects incomingMoments for the avatar (§144 F2)",
            mainScreen.contains("app.moments.incomingMoments.collect { moment ->")
        )
        assertTrue(
            "the avatar reload passes the same mayShowMoment gate as the dot (§144 F2)",
            mainScreen.contains(
                "if (moment.authorId != profile.id && app.moments.mayShowMoment(moment)) {"
            )
        )
    }

    /**
     * §142 F1: after a two-way wipe the conversation list showed
     * the stale friend-establishment notice ("你们已是好友", old
     * establishment time) — or no row at all when friendNoticeMs
     * was 0 — because buildConversations only knew two row
     * sources (real messages, friend notice) and never built a
     * summary from wipeNoticeMs, even though applyWipe resets
     * hiddenUntilMs to 0 precisely so the wipe line resurfaces.
     * The fix is three-wired: buildConversations emits a wipe
     * summary (wipe beats the friend notice, a delete after the
     * wipe still hides the row), previewNeedsDecrypt skips wipe
     * rows (empty ciphertext must never land on "cannot
     * decrypt"), and the peer row previews the wipe line with
     * the per-side wording (ConversationRow takes myId).
     */
    @Test
    fun v2379_wipe_notice_in_list() {
        val root = mainSourceRoot()
        val chatLogic = File(root, "data/ChatLogic.kt").readText()
        assertTrue(
            "buildConversations must emit a wipe summary when the wipe is past the hide stamp (§142 F1)",
            chatLogic.contains(
                "if (state.wipeNoticeMs > 0L && state.wipeNoticeMs > state.hiddenUntilMs)"
            ) && chatLogic.contains(
                "peerId, myId, state.wipeNoticeMs, state.wipeNoticeByMe"
            )
        )
        val assembler = File(root, "data/PreviewAssembler.kt").readText()
        assertTrue(
            "previewNeedsDecrypt must skip wipe notices (§142 F1)",
            assembler.contains("isWipeNotice: Boolean = false") &&
                assembler.contains("!isFriendNotice && !isWipeNotice")
        )
        val main = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the peer row must preview the wipe line with per-side wording (§142 F1; §146 F2: the notice checks read the resolved source row, since a data row can sit on top of the notice — the request gate above still reads `last`)",
            main.contains("isWipeNotice = last.isWipeNotice()") &&
                main.contains("if (previewRow.isMine(myId)) R.string.chat_wiped_by_me") &&
                main.contains("else R.string.chat_wiped_by_peer")
        )
        assertTrue(
            "ConversationRow must take myId for the wipe preview (§142 F1)",
            main.contains(
                "// §142 F1: the wipe-notice preview needs to know who wiped"
            ) && main.contains(
                "// §142 F1: the wipe-notice preview reads who wiped."
            )
        )
    }

    /**
     * §141.1 F1: enableEdgeToEdge() picks the status-bar /
     * navigation-bar icon style from the SYSTEM night mode
     * (SystemBarStyle.auto reads uiMode), but this app forces
     * dark/light purely in Compose — with the phone in light mode
     * and the app forced dark, the icons were dark on a dark top
     * bar (invisible), and vice versa. MainActivity now resolves
     * the app's own dark state (forced value, else the system)
     * and drives the insets controller from it on every
     * recomposition.
     */
    @Test
    fun v2378_status_bar_follows_app_theme() {
        val root = mainSourceRoot()
        val activity = File(root, "MainActivity.kt").readText()
        assertTrue(
            "the bar contrast must be resolved from the app's darkMode state, not the system alone (§141.1 F1)",
            activity.contains("UiPrefs.DARK_LIGHT -> false") &&
                activity.contains("UiPrefs.DARK_DARK -> true") &&
                activity.contains("else -> isSystemInDarkTheme()")
        )
        assertTrue(
            "MainActivity must drive the insets controller from the resolved dark state (§141.1 F1)",
            activity.contains("WindowCompat.getInsetsController(window, window.decorView)") &&
                activity.contains("controller.isAppearanceLightStatusBars = !darkNow") &&
                activity.contains("controller.isAppearanceLightNavigationBars = !darkNow")
        )
    }

    /**
     * §141.1 F2: the avatar letter fallback read the SYSTEM dark
     * mode, so with the app forced to the opposite of the phone
     * the blocks wore the wrong palette — the same lie Theme.kt
     * §74 warns about. It now reads the theme in force
     * (LocalDarkTheme), and the system-mode call is gone from
     * the shared UI file.
     */
    @Test
    fun v2378_avatar_block_app_theme() {
        val root = mainSourceRoot()
        val common = File(root, "ui/common/Common.kt").readText()
        assertTrue(
            "the avatar letter fallback must read the app theme, not the system (§141.1 F2)",
            common.contains("val dark = LocalDarkTheme.current")
        )
        assertTrue(
            "no isSystemInDarkTheme call may remain in the shared UI file (§141.1 F2)",
            !common.contains("isSystemInDarkTheme")
        )
    }

    /**
     * §141.3 F3: deleting a friend used to leave their tag
     * assignments behind in tags_<uid>.json, and the tag rows
     * counted the raw assignment set — so a deleted friend kept
     * inflating the member count while the member list (which
     * filters by live friends) showed fewer. The delete path
     * now clears the friend's tags, and the row count only
     * counts friends who are still here.
     */
    @Test
    fun v2378_tag_delete_clears_assignments() {
        val root = mainSourceRoot()
        val profile = File(root, "ui/contacts/FriendProfileScreen.kt").readText()
        assertTrue(
            "deleting a friend must clear their tag assignments (§141.3 F3)",
            profile.contains("app.tags.setFriendTags(profile.id, emptySet())")
        )
        val tags = File(root, "ui/contacts/TagScreens.kt").readText()
        assertTrue(
            "the tag row count must only count friends who are still here (§141.3 F3)",
            tags.contains("val count = friends.count { it.id in memberIds }") &&
                !tags.contains("friendsWithTag(tagsData, tag).size")
        )
    }

    /**
     * §141.2 F4 / §141.3 F5: two picker previews decoded their
     * image full-size, synchronously, inside remember — the same
     * shape Audit P10 fixed in ChatBackgroundLayer. Both now
     * decode off the main thread, sampled (background 1440,
     * broadcast cell 512), and no synchronous decode remains in
     * either preview.
     */
    @Test
    fun v2378_previews_decode_off_main() {
        val root = mainSourceRoot()
        val background = File(root, "ui/me/ChatBackgroundScreen.kt").readText()
        assertTrue(
            "the chat-background preview must decode off the main thread, sampled (§141.2 F4)",
            background.contains("LaunchedEffect(currentPath, tick)") &&
                background.contains("ImageShrink.decodeBounded(File(path).readBytes(), 1440)") &&
                !background.contains("BitmapFactory.decodeFile")
        )
        val broadcast = File(root, "ui/contacts/BroadcastScreen.kt").readText()
        assertTrue(
            "the broadcast image preview must decode off the main thread, sampled (§141.3 F5)",
            broadcast.contains("LaunchedEffect(imageBytes)") &&
                broadcast.contains("ImageShrink.decodeBounded(bytes, 512)") &&
                !broadcast.contains("BitmapFactory.decodeByteArray")
        )
    }

    /**
     * §139.3 F1: a call used to live only inside the app process
     * — no foreground service, no microphone/camera service
     * types, so Android 12+ took the mic and the camera away the
     * moment the call went to the background and the process
     * itself could be killed, dropping the call. The call now has
     * its own foreground service (microphone|camera), started
     * and stopped from the call-state collector in the
     * Application, and the service's hang-up action ends the
     * call through the controller.
     */
    @Test
    fun v2376_call_foreground_service() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val manifest = File(
            projectRoot, "app/src/main/AndroidManifest.xml"
        ).readText()
        assertTrue(
            "the manifest must declare the microphone and camera foreground-service types (§139.3 F1)",
            manifest.contains(
                "android.permission.FOREGROUND_SERVICE_MICROPHONE"
            ) && manifest.contains(
                "android.permission.FOREGROUND_SERVICE_CAMERA"
            )
        )
        assertTrue(
            "the call foreground service must be declared with microphone|camera (§139.3 F1)",
            manifest.contains("android:name=\".data.CallForegroundService\"") &&
                manifest.contains("android:foregroundServiceType=\"microphone|camera\"")
        )
        val app = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "the Application must follow the call state to start and stop the service (§139.3 F1)",
            app.contains("callController.state.collect { state ->") &&
                app.contains("CallForegroundLogic.shouldRun(state)") &&
                app.contains("ContextCompat.startForegroundService(") &&
                app.contains("CallForegroundService::class.java") &&
                app.contains("stopService(")
        )
        val service = File(root, "data/CallForegroundService.kt").readText()
        assertTrue(
            "the service must go foreground first and hang up through the controller (§139.3 F1)",
            service.contains("startForeground(NOTIFICATION_ID, buildNotification(state))") &&
                service.contains("callController()?.hangup()") &&
                service.contains("ACTION_END") &&
                service.contains("START_NOT_STICKY")
        )
        val logic = File(root, "util/CallForegroundLogic.kt").readText()
        assertTrue(
            "share-only sessions must never start the call service (§139.3 F1)",
            logic.contains("fun shouldRun(state: CallState): Boolean") &&
                logic.contains("is CallState.Outgoing -> !state.shareOnly") &&
                logic.contains("is CallState.InCall -> !state.shareOnly")
        )
    }

    /**
     * §139.2 F2: the FCM data-message path used to post message
     * notifications straight from the service, skipping every
     * gate the Realtime path honours — so while the app was alive
     * a message popped twice, and even with notifications off,
     * in quiet hours, or while looking at that conversation, the
     * FCM copy still popped. The service now gates both message
     * branches through FcmNotifyLogic (foreground, master
     * switch, quiet hours, per-conversation mute, strong
     * reminder) before notifying; the CALL branch stays ungated
     * — a call rings regardless, same as the Realtime call path
     * — and the badge refresh is not a notification pop.
     */
    @Test
    fun v2376_fcm_gates() {
        val root = mainSourceRoot()
        val service = File(root, "service/TuxunMessagingService.kt").readText()
        assertTrue(
            "the FCM message branches must gate through FcmNotifyLogic before notifying (§139.2 F2)",
            service.contains("app.chat.notifyGatesFor(peerId)") &&
                service.contains("app.groups.notifyGatesFor(groupId)") &&
                service.contains("if (messageGatePassed(app, muted, strong))") &&
                service.contains("FcmNotifyLogic.shouldPostMessage(")
        )
        assertTrue(
            "the CALL branch must stay ungated and the badge refresh untouched (§139.2 F2)",
            service.contains("IncomingCallNotifier(this).notifyIncomingCall(") &&
                service.contains("refreshBadge(routed.unreadTotal)")
        )
        val chat = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "the 1:1 repository must expose the (muted, strongReminder) gates (§139.2 F2)",
            chat.contains("fun notifyGatesFor(peerId: String): Pair<Boolean, Boolean>") &&
                chat.contains("store.convStates.value[peerId]")
        )
        val groups = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "the group repository must expose the (muted, strongReminder) gates (§139.2 F2)",
            groups.contains("fun notifyGatesFor(groupId: String): Pair<Boolean, Boolean>") &&
                groups.contains("store.convStates.value[groupId]")
        )
    }

    /**
     * §140.1 F1: the two share chips on the in-call page used to
     * be two separately positioned blocks at the same anchor
     * (TopStart, start 16dp, top 76dp), so a two-way share in an
     * audio call painted one over the other and the peer's chip
     * vanished. They now live in one Column at that anchor, one
     * chip per live condition, 8dp apart.
     */
    @Test
    fun v2377_call_chips_stack() {
        val root = mainSourceRoot()
        val screens = File(root, "ui/call/CallScreens.kt").readText()
        assertTrue(
            "the two share chips must share one Column guarded by either condition (§140.1 F1)",
            screens.contains("if ((remoteSharing && !state.video) || sharing) {") &&
                screens.contains("verticalArrangement = Arrangement.spacedBy(8.dp)")
        )
        assertTrue(
            "the stacked chips must keep the old anchor (§140.1 F1)",
            Regex("top = 76\\.dp").findAll(screens).count() == 1 &&
                screens.contains(".padding(start = 16.dp, top = 76.dp)")
        )
        assertTrue(
            "both chips must still render their own copy (§140.1 F1)",
            screens.contains("R.string.call_remote_sharing") &&
                screens.contains("R.string.share_active_chip") &&
                screens.contains("R.string.share_paused_chip")
        )
    }

    /**
     * §140.1 F2: the ongoing-call notification used to read
     * "Voice call in progress" from the moment the service
     * started — including while the call was still ringing. The
     * title now follows the call state (incoming / waiting /
     * in progress), decided by the pure
     * CallForegroundLogic.notificationTitleRes, and the service
     * builds its notification from it.
     */
    @Test
    fun v2377_call_notif_title_by_state() {
        val root = mainSourceRoot()
        val logic = File(root, "util/CallForegroundLogic.kt").readText()
        assertTrue(
            "the title must be decided by state, not just the video flag (§140.1 F2)",
            logic.contains("fun notificationTitleRes(state: CallState): Int") &&
                logic.contains("is CallState.Incoming ->") &&
                logic.contains("R.string.call_voice_incoming") &&
                logic.contains("R.string.call_video_incoming") &&
                logic.contains("is CallState.Outgoing -> R.string.call_waiting") &&
                logic.contains("is CallState.InCall ->") &&
                logic.contains("R.string.call_ongoing_title_video") &&
                logic.contains("R.string.call_ongoing_title_voice")
        )
        val service = File(root, "data/CallForegroundService.kt").readText()
        assertTrue(
            "the service must build its notification title from notificationTitleRes (§140.1 F2)",
            service.contains("CallForegroundLogic.notificationTitleRes(state)") &&
                !service.contains("if (CallForegroundLogic.isVideo(state))")
        )
    }

    /**
     * §138.3 F1/F2: the system-share intake used to dedupe by a
     * process-lifetime set of text hash codes and overwrite the
     * pending batch — a repeat share of the same link was silently
     * swallowed, and a second batch shared while the first was
     * still unconsumed clobbered it. Intake now merges through
     * ShareIntakeLogic.mergeBatches (append + dedupe by
     * (platform, videoId)); the hash set is gone.
     */
    @Test
    fun v2375_share_intake_merges() {
        val root = mainSourceRoot()
        val activity = File(root, "MainActivity.kt").readText()
        assertTrue(
            "share intake must merge batches, not overwrite pending (§138.3 F1/F2)",
            activity.contains("ShareIntakeLogic.mergeBatches(") &&
                activity.contains("SharedVideoBus.pending.value,") &&
                !Regex("pending\\.value\\s*=\\s*\\n\\s*batch\\.supported")
                    .containsMatchIn(activity)
        )
        assertTrue(
            "the process-lifetime share dedup set must be gone (§138.3 F1)",
            !activity.contains("handledTextKeys") &&
                !File(root, "util/InteractionNotifier.kt").readText()
                    .contains("handledTextKeys")
        )
        val logic = File(root, "util/ShareIntakeLogic.kt").readText()
        assertTrue(
            "mergeBatches must dedupe by (platform, videoId) (§138.3 F1/F2)",
            logic.contains("fun mergeBatches(") &&
                logic.contains("distinctBy { it.platform to it.videoId }")
        )
    }

    /**
     * §137.1 F1: unplugging the headphones mid-clip used to keep
     * the voice message playing out of the speaker — VoicePlayer
     * never registered an ACTION_AUDIO_BECOMING_NOISY receiver,
     * and unplugging never produces an audio-focus loss, so the
     * focus listener could not catch it either (MusicPlayer has
     * had the receiver all along). The voice player now mirrors
     * music: the receiver pauses on becoming-noisy, and the pause
     * deliberately does not arm pausedByFocusLoss, so plugging
     * back in never auto-resumes — the user taps the bubble.
     */
    @Test
    fun v2374_voice_pauses_on_unplug() {
        val root = mainSourceRoot()
        val player = File(root, "util/VoicePlayer.kt").readText()
        assertTrue(
            "VoicePlayer must register the becoming-noisy receiver (§137.1 F1)",
            player.contains(
                "IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)"
            ) &&
                player.contains("ContextCompat.registerReceiver(") &&
                player.contains("ContextCompat.RECEIVER_NOT_EXPORTED")
        )
        assertTrue(
            "the receiver must pause on becoming-noisy (§137.1 F1)",
            player.contains("if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY)") &&
                player.contains("pauseForNoisy()")
        )
        val pauseStart = player.indexOf("private fun pauseForNoisy()")
        assertTrue(
            "VoicePlayer must have a pauseForNoisy (§137.1 F1)",
            pauseStart >= 0
        )
        val pauseBody = player.substring(pauseStart, player.indexOf("\n    }", pauseStart))
        assertTrue(
            "pauseForNoisy must pause, abandon focus and clear playing (§137.1 F1)",
            pauseBody.contains("runCatching { p.pause() }") &&
                pauseBody.contains("abandonFocus()") &&
                pauseBody.contains("_state.value = _state.value.copy(playing = false)")
        )
        assertTrue(
            "pauseForNoisy must not arm auto-resume (§137.1 F1)",
            !pauseBody.contains("pausedByFocusLoss")
        )
    }

    /**
     * §137.2 F2: a voice recorded to the full 60-second cap used
     * to vanish silently — the recorder stops itself on
     * MEDIA_RECORDER_INFO_MAX_DURATION_REACHED (asynchronously),
     * so finish()'s stop() throws and the old code treated any
     * throwing stop() as a failed take, deleted the file and
     * returned null. finish() now keeps the take when the stop
     * failed at or past the cap (the pure decision lives in
     * VoiceLogic.keepTakeAfterStopFailure), still drops a take
     * whose stop failed before the cap, and never returns an
     * empty file.
     */
    @Test
    fun v2374_recorder_keeps_capped_take() {
        val root = mainSourceRoot()
        val logic = File(root, "util/VoiceLogic.kt").readText()
        assertTrue(
            "VoiceLogic must decide capped-take survival (§137.2 F2)",
            logic.contains("fun keepTakeAfterStopFailure(elapsedMs: Long): Boolean") &&
                logic.contains("elapsedMs >= MAX_DURATION_SEC * 1000L")
        )
        val recorder = File(root, "util/VoiceRecorder.kt").readText()
        assertTrue(
            "finish() must keep a capped take whose stop() threw (§137.2 F2)",
            recorder.contains(
                "if (!stopped && !VoiceLogic.keepTakeAfterStopFailure(elapsed)) {"
            )
        )
        assertTrue(
            "finish() must not return an empty file (§137.2 F2)",
            recorder.contains("bytes?.takeIf { it.isNotEmpty() }?.let { it to elapsed }")
        )
    }

    /**
     * §136.1 F1: the new-friends page used to load its list once
     * on entry (and after a local remove) — a request arriving,
     * answered or withdrawn elsewhere while the page was open
     * only surfaced on re-entry, even though the same realtime
     * counter already refreshed the bottom-nav badge (MainScreen
     * C11). The page now collects friendshipChanges and reloads
     * on every bump (skipping the initial 0), and the reload
     * keeps rows just accepted visible, flipped to "已添加".
     * The channel also gained the DELETE leg (both directions),
     * so a withdrawal or rejection bumps the counter too — the
     * audit D14 member-delete precedent on group_members.
     */
    @Test
    fun v2373_new_friends_live_refresh() {
        val root = mainSourceRoot()
        val screen = File(root, "ui/contacts/NewFriendsScreen.kt").readText()
        assertTrue(
            "the new-friends page must collect friendshipChanges (§136.1 F1)",
            screen.contains(
                "val friendshipChanges by app.chat.friendshipChanges.collectAsState()"
            ) &&
                screen.contains("LaunchedEffect(friendshipChanges)") &&
                screen.contains("if (friendshipChanges == 0) return@LaunchedEffect")
        )
        assertTrue(
            "a realtime reload must keep just-accepted rows visible as added (§136.1 F1)",
            screen.contains("it.otherId(myProfile.id) in justAccepted") &&
                screen.contains("incoming = incomingRows + acceptedRows")
        )
        val repo = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "the friend channel must subscribe to deletes in both directions (§136.1 F1)",
            repo.contains(
                "val friendDeletes = friendChannelRef.postgresChangeFlow<PostgresAction.Delete>(\"public\")"
            ) &&
                repo.contains(
                    "val friendDeletesMine = friendChannelRef.postgresChangeFlow<PostgresAction.Delete>(\"public\")"
                ) &&
                repo.contains("friendDeletes.collect {") &&
                repo.contains("friendDeletesMine.collect {")
        )
    }

    /**
     * §135.1 F1: a failed moments publish used to leave its
     * uploaded images / video behind as orphans — publishNow()
     * uploaded first and inserted last, with no cleanup on the
     * failure path. The repository now has a best-effort
     * deleteFiles, and the failure branch (the success path
     * already returned above it) calls it with every path that
     * went up.
     */
    @Test
    fun v2372_publish_failure_cleans_uploads() {
        val root = mainSourceRoot()
        val repo = File(root, "data/MomentsRepository.kt").readText()
        assertTrue(
            "MomentsRepository must have a best-effort deleteFiles (§135.1 F1)",
            repo.contains("suspend fun deleteFiles(paths: List<String>)") &&
                repo.contains("client.storage.from(BUCKET).delete(paths)")
        )
        val screen = File(root, "ui/discover/MomentsComposeScreen.kt").readText()
        assertTrue(
            "a failed publish must clean the uploaded paths and video (§135.1 F1)",
            screen.contains("app.moments.deleteFiles(paths + listOfNotNull(videoPath))")
        )
    }

    /**
     * §135.3 F2: clearing my status used to delete only the row
     * — the image then had no owner left to sweep it (the server
     * cron and the launch sweep both key off live rows, and the
     * 7-day media sweep excludes the status/ subdir), so it sat
     * in the bucket forever. clearMine now deletes the bucket
     * image and the local copies once the row delete succeeds.
     */
    @Test
    fun v2372_clear_status_cleans_image() {
        val root = mainSourceRoot()
        val repo = File(root, "data/StatusRepository.kt").readText()
        assertTrue(
            "clearMine must delete the bucket image once the row is gone (§135.3 F2)",
            repo.contains("client.storage.from(MomentsRepository.BUCKET).delete(listOf(imagePath))")
        )
        assertTrue(
            "clearMine must also drop the local copies (§135.3 F2)",
            repo.contains("deleteLocalCopy(me, imagePath)")
        )
        assertTrue(
            "the image cleanup must only run when the row delete succeeded (§135.3 F2)",
            repo.contains("if (!deleted) return false")
        )
    }

    /**
     * §135.3 F3: publishing a status used to insert a new row
     * every time and leave the old ones standing — they still
     * fired the 3-day image-deletion warning and interaction
     * ticks for a status nobody could see. publish() now prunes
     * the superseded rows (strictly older than the confirmed
     * live row, decided by the pure StatusPruneLogic) with their
     * bucket images and local copies, and skips the prune when
     * the new row could not be read back.
     */
    @Test
    fun v2372_publish_prunes_older_statuses() {
        val root = mainSourceRoot()
        val repo = File(root, "data/StatusRepository.kt").readText()
        assertTrue(
            "publish() must prune older rows once the new row is confirmed (§135.3 F3)",
            repo.contains("pruneOlderStatuses(confirmed)")
        )
        assertTrue(
            "the prune must delete rows by exact id and their bucket images (§135.3 F3)",
            repo.contains("filter { isIn(\"id\", stale.map { it.id }) }") &&
                repo.contains("client.storage.from(MomentsRepository.BUCKET).delete(paths)")
        )
        assertTrue(
            "the prune decision must be the pure staleRows, not inline date math (§135.3 F3)",
            repo.contains("StatusPruneLogic.staleRows(keep, rows)")
        )
        assertTrue(
            "the prune must be skipped when the new row could not be read back (§135.3 F3)",
            repo.contains("if (confirmed != null) {")
        )
    }

    /**
     * §134.2 F1: a failed approve/reject tap on the invite-link
     * page used to vanish — decide() collapsed every failure to
     * null and both callers only handled the non-null case, so
     * the request just sat there with no explanation. The
     * outcome now rides through whole and each failure class
     * says so: refused/unknown toasts its message, a missing
     * backend toasts the not-configured line, a missing schema
     * flips the page to the upgrade state.
     */
    @Test
    fun v2371_invite_decide_reports_failure() {
        val root = mainSourceRoot()
        val screen = File(root, "ui/groups/GroupInviteLinkScreens.kt").readText()
        assertTrue(
            "decide() must pass the whole outcome through, not collapse failures to null (§134.2 F1)",
            screen.contains("onDone: (GroupsOutcome<GroupRepository.JoinDecideResult>) -> Unit") &&
                screen.contains("onDone(app.groups.decideJoinRequest(requestId, approve))")
        )
        assertFalse(
            "the old null-collapse must be gone (§134.2 F1)",
            screen.contains("onDone(null)")
        )
        assertTrue(
            "both approve and reject must report through reportDecide (§134.2 F1)",
            screen.split("reportDecide(outcome)").size - 1 == 2
        )
        assertTrue(
            "reportDecide must toast a refused/unknown tap with its message (§134.2 F1)",
            screen.contains("is GroupsOutcome.Failed ->") &&
                screen.contains("Toast.makeText(context, outcome.message, Toast.LENGTH_SHORT)")
        )
        assertTrue(
            "reportDecide must toast a missing backend and flip a missing schema (§134.2 F1)",
            screen.contains("GroupsOutcome.NotConfigured ->") &&
                screen.contains("Toast.makeText(context, notConfiguredText, Toast.LENGTH_SHORT)") &&
                screen.contains("GroupsOutcome.NeedsUpgrade -> needsUpgrade = true")
        )
    }

    /**
     * §132.1 F1: the monthly chart reads the FILTERED ledger —
     * §121.4 says the chips, the chart, the months and the
     * export all read the filtered list, but the chart used to
     * take the raw ledger, so an active type filter left the
     * chart showing the filtered-out side as well.
     */
    @Test
    fun v2369_wallet_chart_follows_filter() {
        val root = mainSourceRoot()
        val screens = File(root, "ui/tcpay/TcpayScreens.kt").readText()
        assertTrue(
            "the monthly chart card takes the filtered ledger (§132.1 F1)",
            screens.contains("TcpayMonthChartCard(rows = filtered)")
        )
        assertFalse(
            "the monthly chart card must not take the raw ledger (§132.1 F1)",
            screens.contains("TcpayMonthChartCard(rows = current.ledger)")
        )
    }

    /**
     * §132.1 F2: a failed group-collection card retries from the
     * snapshot taken at creation — the live title/amount fields
     * stay editable above the retry card, so a retry that read
     * them could send a title or amount (even 0) that disagrees
     * with the server row. The transfer/packet pages fixed this
     * same class with snapshots in §88 F-T5.
     */
    @Test
    fun v2369_collection_retry_uses_snapshot() {
        val root = mainSourceRoot()
        val screens = File(root, "ui/tcpay/TcpayCollectionScreens.kt").readText()
        assertTrue(
            "the collection create screen snapshots the debited title and amount (§132.1 F2)",
            screens.contains("cardFailedTitle = title") &&
                screens.contains("cardFailedAmount = amount!!")
        )
        assertTrue(
            "the card retry sends the snapshot, never the live fields (§132.1 F2)",
            screens.contains("cardFailedTitle, cardFailedAmount")
        )
        assertFalse(
            "the card retry must not read the live title/amount (§132.1 F2)",
            screens.contains("title, amount ?: 0L")
        )
    }

    /**
     * §132.1 F3: a tier above the single-appreciation cap (up to
     * 10000 in settings, 1000 at pay time) leaves the pay button
     * disabled — the page says the limit out loud instead of
     * leaving the button dead with no explanation.
     */
    @Test
    fun v2369_appreciate_over_limit_hint() {
        val root = mainSourceRoot()
        val screens = File(root, "ui/tcpay/TcpayAppreciateScreens.kt").readText()
        assertTrue(
            "the pay page shows the limit line when the amount is over the single cap (§132.1 F3)",
            screens.contains("TcpayLogic.appreciationExceedsSingleCap(amount)") &&
                screens.contains("R.string.tcpay_appreciate_over_limit")
        )
    }

    /**
     * §132.1 F4: the ServerPending card's retry on both
     * appreciation screens reloads the page — it used to call
     * onBack(), so "retry" just left the page.
     */
    @Test
    fun v2369_appreciate_retry_reloads() {
        val root = mainSourceRoot()
        val screens = File(root, "ui/tcpay/TcpayAppreciateScreens.kt").readText()
        assertFalse(
            "no appreciation ServerPending retry may go back (§132.1 F4)",
            screens.contains("TcpayServerPendingCard(onRetry = { onBack() })")
        )
        assertTrue(
            "both appreciation loads key on reloadTick (§132.1 F4)",
            screens.contains("LaunchedEffect(myId, reloadTick)") &&
                screens.contains("LaunchedEffect(userId, reloadTick)")
        )
        assertTrue(
            "both appreciation retries reset the load and bump the tick (§132.1 F4)",
            screens.contains("onRetry = { loading = true; loadFailure = null; reloadTick++ }")
        )
    }

    /**
     * §132.2 F5: a focus loss only arms the auto-resume flag when
     * it actually pauses a playing song. The system's
     * LOSS_TRANSIENT is delivered asynchronously, so a call's loss
     * lands AFTER CallController's synchronous pause() already
     * cleared the flag — the 66 F1 fix was order-dependent and a
     * sub-60s call still auto-resumed the song.
     */
    @Test
    fun v2369_focus_loss_arms_only_when_playing() {
        val root = mainSourceRoot()
        val player = File(root, "util/MusicPlayer.kt").readText()
        assertTrue(
            "the focus listener arms the resume flag through armOnLoss (§132.2 F5)",
            player.contains("MusicFocusLogic.armOnLoss(") &&
                player.contains("_state.value.playing, MusicFocusLogic.Loss.TRANSIENT") &&
                player.contains("_state.value.playing, MusicFocusLogic.Loss.PERMANENT")
        )
        assertFalse(
            "the focus listener must not arm the flag unconditionally (§132.2 F5)",
            player.contains("focusLoss = MusicFocusLogic.Loss.TRANSIENT") ||
                player.contains("focusLoss = MusicFocusLogic.Loss.PERMANENT")
        )
    }

    /**
     * §132.2 F6: the fullscreen slider drags through
     * seekOrPlayFrom — after the ten-minute pause auto-stop the
     * player is gone (but the song is still current), so a bare
     * seekTo silently did nothing and the drag went nowhere.
     */
    @Test
    fun v2369_slider_uses_seek_or_play() {
        val root = mainSourceRoot()
        val screen = File(root, "ui/music/MusicPlayerScreen.kt").readText()
        assertTrue(
            "the fullscreen slider finishes a drag with seekOrPlayFrom (§132.2 F6)",
            screen.contains("app.musicPlayer.seekOrPlayFrom(")
        )
        assertFalse(
            "the fullscreen slider must not bare-seek on release (§132.2 F6)",
            screen.contains("app.musicPlayer.seekTo(shownPositionMs)")
        )
        val player = File(root, "util/MusicPlayer.kt").readText()
        assertTrue(
            "seekOrPlayFrom decides through MusicSeekLogic (§132.2 F6)",
            player.contains("MusicSeekLogic.seekInsteadOfPlay(")
        )
    }

    /**
     * §132.2 F7: deleting the song that is playing right now
     * stops the player — otherwise the cached file keeps playing
     * with no song left, and the notification opens a player
     * page that only says "load failed".
     */
    @Test
    fun v2369_delete_song_stops_playback() {
        val root = mainSourceRoot()
        val card = File(root, "ui/music/MusicSettingsCard.kt").readText()
        assertTrue(
            "a successful delete stops the player when it holds the deleted song (§132.2 F7)",
            card.contains("app.musicPlayer.stop()") &&
                card.contains("MusicLogic.songKey(")
        )
    }

    /**
     * §131.1: signing out clears the saved session snapshot —
     * the SDK's local-scope signOut only best-effort revokes
     * the refresh token, so an offline logout used to leave the
     * registry row live and the next cold start re-imported it
     * straight into Main. signOut must capture the uid BEFORE
     * the SDK call and then expire that row and blank its
     * sessionJson, so no live credential lingers on disk.
     */
    @Test
    fun v2368_logout_clears_snapshot() {
        val root = mainSourceRoot()
        val repo = File(root, "data/AuthRepository.kt").readText()
        assertTrue(
            "signOut captures the uid before the SDK signs out (§131.1)",
            repo.contains("val uid = Backend.client?.auth?.currentUserOrNull()?.id") &&
                repo.indexOf("val uid = Backend.client?.auth?.currentUserOrNull()?.id") <
                repo.indexOf("Backend.client?.auth?.signOut()")
        )
        assertTrue(
            "signOut invalidates the saved session for that uid (§131.1)",
            repo.contains("invalidateSavedSession(uid)")
        )
        assertTrue(
            "invalidateSavedSession expires the row and blanks its sessionJson (§131.1)",
            repo.contains("it.copy(expired = true, sessionJson = \"\")")
        )
        assertTrue(
            "the cold-start gate never imports an expired row, and a blank session decodes to NO_SESSION (§131.1)",
            File(root, "MainActivity.kt").readText()
                .contains("if (entry == null || entry.expired)") &&
                repo.contains("return SnapshotImportOutcome.NO_SESSION")
        )
    }

    /**
     * §131.2: removing an account takes ALL of its per-account
     * files — the four KeyVault files the list used to miss
     * (retired-key ring, key-birth stamp, 32-digit account code,
     * sealed login-code payload) are in deleteAccountFiles, and
     * each vault file name matches the name KeyVault itself uses
     * for the same account.
     */
    @Test
    fun v2368_account_files_include_vault() {
        val root = mainSourceRoot()
        val scope = File(root, "data/AccountScope.kt").readText()
        val four = listOf(
            "identity_ring_\$uid.txt",
            "identity_born_\$uid.txt",
            "identity_code_\$uid.txt",
            "identity_loginqr_\$uid.txt"
        )
        for (name in four) {
            assertTrue(
                "deleteAccountFiles must list $name (§131.2)",
                scope.contains("\"$name\"")
            )
        }
        val vaultFiles = listOf(
            "crypto/KeyVault.kt" to "identity_ring_\$it.txt",
            "crypto/KeyVault.kt" to "identity_born_\$it.txt",
            "crypto/KeyVault.kt" to "identity_code_\$it.txt",
            "crypto/KeyVault.kt" to "identity_loginqr_\$it.txt"
        )
        for ((path, name) in vaultFiles) {
            assertTrue(
                "$path must use the per-account file $name (§131.2)",
                File(root, path).readText().contains("\"$name\"")
            )
        }
    }

    /**
     * §130 F1: About opens on the newest changelog entry — the
     * default used to be a hardcoded "v2.1.3", so every version
     * since opened on an ancient log while the current one sat
     * folded. The default follows the list head now.
     */
    @Test
    fun v2367_about_expands_current() {
        val root = mainSourceRoot()
        val meScreens = File(root, "ui/me/MeScreens.kt").readText()
        assertTrue(
            "About expands the newest entry by default, never a hardcoded old version (§130 F1)",
            meScreens.contains("mutableStateOf(setOf(entries.first().first))") &&
                !meScreens.contains("setOf(\"v2.1.3\")")
        )
    }

    /**
     * §130 F2: the recent-status-emojis key is per-account like
     * its siblings — adopted on first bind, dropped on account
     * removal. It used to be missing from both lists, so the
     * "recently used" row reset on upgrade and the scoped key
     * survived account removal.
     */
    @Test
    fun v2367_recent_emojis_scoped() {
        val root = mainSourceRoot()
        val store = File(root, "settings/SettingsStore.kt").readText()
        assertTrue(
            "bindAccount adopts recent_status_emojis like every sibling key (§130 F2)",
            store.contains("adopt(prefs, KEY_RECENT_STATUS_EMOJIS, stringPreferencesKey(\"recent_status_emojis_\$uid\"))")
        )
        assertTrue(
            "forgetAccount drops the recent_status_emojis scoped key (§130 F2)",
            store.contains("prefs.remove(stringPreferencesKey(\"recent_status_emojis_\$uid\"))")
        )
    }

    /**
     * §130 F2: the dismissed-announcements set is global but
     * keyed "uid|hash" — removing an account must drop that
     * account's entries instead of leaving them orphaned.
     */
    @Test
    fun v2367_announcement_forget_filters_uid() {
        val root = mainSourceRoot()
        val store = File(root, "settings/SettingsStore.kt").readText()
        assertTrue(
            "forgetAccount filters the removed account out of announcementDismissed (§130 F2)",
            store.contains("!it.startsWith(\"\$uid|\")")
        )
    }

    /**
     * §128.1: deleting a video moment deletes its video file too —
     * the orphaned MP4 used to stay in the bucket forever, still
     * counting against the author's server quota.
     */
    @Test
    fun v2365_delete_moment_removes_video() {
        val root = mainSourceRoot()
        val repo = File(root, "data/MomentsRepository.kt").readText()
        assertTrue(
            "deleteMoment removes the video file best-effort, next to the images (§128.1)",
            repo.contains("if (moment.videoPath != null)") &&
                repo.contains("client.storage.from(BUCKET).delete(listOf(moment.videoPath))")
        )
    }

    /**
     * §128.2: the Discover dot and the entry-row avatar describe
     * the newest moment I may actually see — through the §29.4
     * permission gate and the §59.7 time range, the same two gates
     * the feed applies — not the raw newest row.
     */
    @Test
    fun v2365_latest_visible_moment() {
        val root = mainSourceRoot()
        val repo = File(root, "data/MomentsRepository.kt").readText()
        assertTrue(
            "latestVisibleMoment exists and picks through newestVisible (§128.2)",
            repo.contains("suspend fun latestVisibleMoment()") &&
                repo.contains("MomentsLogic.newestVisible(") &&
                repo.contains("limit(20)")
        )
        val logic = File(root, "data/MomentsLogic.kt").readText()
        assertTrue(
            "newestVisible gates on canSeeMoment and the author range (§128.2)",
            logic.contains("fun newestVisible(") &&
                logic.contains("fun isVisibleToMe(") &&
                logic.contains("MomentsRangeLogic.visible(")
        )
    }

    /**
     * §128.2: both MainScreen dot call sites use the gated
     * latestVisibleMoment — the raw latestMoment must not decide
     * the dot or the preview avatar anymore.
     */
    @Test
    fun v2365_discover_dot_gated() {
        val root = mainSourceRoot()
        val main = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the dot effect and the preview avatar use latestVisibleMoment (§128.2)",
            main.contains("val outcome = app.moments.latestVisibleMoment()")
        )
        assertFalse(
            "no MainScreen call site still uses the raw latestMoment (§128.2)",
            main.contains("app.moments.latestMoment()")
        )
    }

    /**
     * §128.2: the realtime moments trigger lights the dot only
     * for moments I may see — mayShowMoment gates the collect
     * before the watermark check.
     */
    @Test
    fun v2365_realtime_dot_gated() {
        val root = mainSourceRoot()
        val main = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "the realtime trigger gates on mayShowMoment (§128.2)",
            main.contains("app.moments.mayShowMoment(moment)")
        )
        val repo = File(root, "data/MomentsRepository.kt").readText()
        assertTrue(
            "mayShowMoment exists and applies both feed gates (§128.2)",
            repo.contains("suspend fun mayShowMoment(moment: Moment): Boolean") &&
                repo.contains("MomentsLogic.isVisibleToMe(")
        )
    }

    /**
     * §128.3: accepting a friend request is verified by re-read —
     * PostgREST answers success for a 0-row UPDATE, so a request
     * withdrawn just before the tap used to come back Ok with no
     * friendship behind it.
     */
    @Test
    fun v2365_accept_request_verified() {
        val root = mainSourceRoot()
        val repo = File(root, "data/FriendsRepository.kt").readText()
        assertTrue(
            "acceptRequest re-reads the pair and only reports success on an ACCEPTED row (§128.3)",
            repo.contains("FriendAcceptLogic.verifyAccepted(me, requesterId, loaded.value)") &&
                repo.contains("when (val loaded = loadFriendships())")
        )
        val logic = File(root, "data/FriendAcceptLogic.kt").readText()
        assertTrue(
            "verifyAccepted requires an ACCEPTED row between the two accounts (§128.3)",
            logic.contains("fun verifyAccepted(") &&
                logic.contains("it.status == Friendship.STATUS_ACCEPTED")
        )
    }

    /**
     * §128.4: add-friend search results show my remark, like the
     * main search page — the row used to render the plain nickname.
     */
    @Test
    fun v2365_addfriend_search_remark() {
        val root = mainSourceRoot()
        val screen = File(root, "ui/contacts/AddFriendScreen.kt").readText()
        assertTrue(
            "the add-friend search row maps hits through displayProfile (§128.4)",
            screen.contains("val shown = app.displayProfile(profile)") &&
                screen.contains("headlineContent = { Text(shown.shownName) }")
        )
    }

    /**
     * §128.11 (P1): the TCPay failure classifier is narrow now —
     * a 42883 "function ... does not exist" from inside a live
     * RPC (pgcrypto's crypt() under tcpay_set_pay_password) must
     * never read as a missing schema again, and no bare tcpay_*
     * function-name substring may map an error to RPC_MISSING —
     * every error carries the request URL, so a name alone proved
     * nothing. A genuinely missing RPC still reads as RPC_MISSING
     * through its PGRST202 / "could not find the function" wording.
     */
    @Test
    fun v2365_tcpay_classifier_narrowed() {
        val root = mainSourceRoot()
        val logic = File(root, "data/TcpayLogic.kt").readText()
        assertTrue(
            "isSchemaMissing trusts codes + table/relation wording, and excludes function-does-not-exist (§128.11)",
            logic.contains("errorCode == \"42P02\"") &&
                logic.contains("errorCode == \"42703\"") &&
                logic.contains("lower.contains(\"relation\") && lower.contains(\"does not exist\")") &&
                logic.contains("if (lower.contains(\"function\") && lower.contains(\"does not exist\")) return false")
        )
        assertFalse(
            "the old (tcpay && does not exist) branch is gone (§128.11)",
            logic.contains("(lower.contains(\"tcpay\") && lower.contains(\"does not exist\"))")
        )
        assertTrue(
            "a missing RPC is recognised by its not-found wording (§128.11)",
            logic.contains("raw.contains(\"could not find the function\")")
        )
        assertFalse(
            "no bare tcpay_* function-name substring maps to RPC_MISSING anymore (§128.11)",
            logic.contains("raw.contains(\"tcpay_pay_password\")") ||
                logic.contains("raw.contains(\"tcpay_appreciat\")") ||
                logic.contains("raw.contains(\"tcpay_open_wallet\")") ||
                logic.contains("raw.contains(\"tcpay_checkin\")")
        )
    }

    /**
     * §129.1: a call start pauses the music (a user pause, so no
     * auto-resume after the call). The controller fires its hook
     * at the end of enterCallAudioMode — the single funnel dial
     * and accept both pass through, share-only sessions never
     * reach — and the Application wires that hook to
     * musicPlayer.pause().
     */
    @Test
    fun v2366_call_pauses_music() {
        val root = mainSourceRoot()
        val controller = File(root, "data/CallController.kt").readText()
        assertTrue(
            "enterCallAudioMode fires onCallAudioStarted at the end (§129.1)",
            controller.contains("var onCallAudioStarted: (() -> Unit)? = null") &&
                controller.contains("runCatching { onCallAudioStarted?.invoke() }")
        )
        val app = File(root, "TuxunChatApp.kt").readText()
        assertTrue(
            "the Application wires onCallAudioStarted to musicPlayer.pause() (§129.1)",
            app.contains("callController.onCallAudioStarted = { runCatching { musicPlayer.pause() } }")
        )
        val player = File(root, "util/MusicPlayer.kt").readText()
        assertTrue(
            "pause() is a user pause: it clears the pending focus-loss resume (§129.1)",
            player.contains("fun pause() = userPause()") &&
                player.contains("private fun userPause() {\n        focusLoss = null\n        pauseInternal()\n    }")
        )
    }

    /**
     * §126.1: a burn-after-reading session has no multi-select
     * entry (§112.5⑥) — the menu item, the selectable set and
     * the entry function all consult BurnGates, on both screens,
     * so a burning session cannot be multi-selected into and a
     * row that is still burning stays unselectable even after
     * the timer was switched off.
     */
    @Test
    fun v2363_burn_multiselect_gated() {
        val root = mainSourceRoot()
        val gates = File(root, "data/BurnGates.kt").readText()
        assertTrue(
            "BurnGates owns isBurnRow / canMultiSelect / canFavorite (§126.1)",
            gates.contains("fun isBurnRow(burnSeconds: Int?): Boolean") &&
                gates.contains("fun canMultiSelect(burnSessionActive: Boolean, burnSeconds: Int?): Boolean") &&
                gates.contains("fun canFavorite(burnSeconds: Int?): Boolean")
        )
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "the 1:1 bubble hides the multi-select entry while burning (§126.1)",
            bubbles.contains("burnSessionActive: Boolean = false") &&
                bubbles.contains("BurnGates.canMultiSelect(") &&
                bubbles.contains("burnSessionActive, message.burnSeconds")
        )
        val chat = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "the 1:1 screen threads the session timer and gates entry + selection (§126.1)",
            chat.contains("burnSessionActive = burnSecs > 0") &&
                chat.contains("BurnGates.canMultiSelect(burnSecs > 0, message.burnSeconds)") &&
                chat.contains("BurnGates.isBurnRow(message.burnSeconds)") &&
                chat.contains("burnSessionActive = burnSessionActive")
        )
        val group = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the group screen mirrors the 1:1 burn gates (§126.1)",
            group.contains("burnSessionActive: Boolean = false") &&
                group.contains("BurnGates.canMultiSelect(") &&
                group.contains("burnSessionActive = burnSecs > 0") &&
                group.contains("BurnGates.canMultiSelect(burnSecs > 0, message.burnSeconds)") &&
                group.contains("BurnGates.isBurnRow(message.burnSeconds)") &&
                group.contains("burnSessionActive = burnSessionActive")
        )
    }

    /**
     * §126.2: a burning row must never be favorited — favorites
     * are a permanent local copy, so favoriting a burn row would
     * keep it alive past its burn. Both menu gates and both
     * favoriteOne entry points refuse burn rows.
     */
    @Test
    fun v2363_burn_favorite_blocked() {
        val root = mainSourceRoot()
        val bubbles = File(root, "ui/chats/ChatBubbles.kt").readText()
        assertTrue(
            "the 1:1 favorite menu hides for burning rows (§126.2)",
            bubbles.contains("BurnGates.canFavorite(message.burnSeconds)")
        )
        val chat = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "1:1 favoriteOne refuses burning rows (§126.2)",
            chat.contains("BurnGates.isBurnRow(message.burnSeconds)) return FavOutcome.SKIPPED")
        )
        val group = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the group favorite menu and favoriteOne refuse burning rows (§126.2)",
            group.contains("BurnGates.canFavorite(message.burnSeconds)") &&
                group.contains("BurnGates.isBurnRow(message.burnSeconds)) {")
        )
    }

    /**
     * §126.3: RecallNoteLogic.PRESETS was dead code — nothing
     * referenced it, and one preset was Traditional Chinese
     * while the settings UI reads the Simplified string
     * resources. It is gone; the live template API is untouched.
     */
    @Test
    fun v2363_recall_presets_dead_removed() {
        val root = mainSourceRoot()
        val recall = File(root, "data/RecallLogic.kt").readText()
        assertTrue(
            "the dead PRESETS constant is gone (§126.3)",
            !recall.contains("PRESETS")
        )
        assertTrue(
            "the live template API is untouched (§126.3)",
            recall.contains("fun segmentValid") &&
                recall.contains("fun templateValid") &&
                recall.contains("fun composeStored")
        )
    }

    /**
     * §127.2: voice and stickers are server media too — when the
     * media quota BLOCKEDs sending, they must be gated like images
     * and videos. All six send sites (voice + sticker on the 1:1,
     * group and temp screens) route through mediaGate; the Direct
     * bodies only ever run behind that gate (or from the >10 MB
     * dialog's deferred proceed, which voice/stickers never reach).
     */
    @Test
    fun v2364_media_gate_voice_sticker() {
        val root = mainSourceRoot()
        val chat = File(root, "ui/chats/ChatScreen.kt").readText()
        assertTrue(
            "1:1 voice and sticker send through mediaGate (§127.2)",
            chat.contains("fun sendVoiceBytesDirect(bytes: ByteArray, durationSec: Int)") &&
                chat.contains("if (!mediaGate(bytes.size) { sendVoiceBytesDirect(bytes, durationSec) }) return") &&
                chat.contains("fun sendStickerBytesDirect(bytes: ByteArray)") &&
                chat.contains("if (!mediaGate(bytes.size) { sendStickerBytesDirect(bytes) }) return")
        )
        val group = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "group voice and sticker send through mediaGate (§127.2)",
            group.contains("fun sendVoiceBytesDirect(bytes: ByteArray, durationSec: Int)") &&
                group.contains("if (!mediaGate(bytes.size) { sendVoiceBytesDirect(bytes, durationSec) }) return") &&
                group.contains("fun sendGroupStickerBytesDirect(bytes: ByteArray)") &&
                group.contains("if (!mediaGate(bytes.size) { sendGroupStickerBytesDirect(bytes) }) return")
        )
        val temp = File(root, "ui/chats/TempChatScreen.kt").readText()
        assertTrue(
            "temp-room voice and sticker send through mediaGate (§127.2)",
            temp.contains("fun sendVoiceBytesDirect(bytes: ByteArray, durationSec: Int)") &&
                temp.contains("if (!mediaGate(bytes.size) { sendVoiceBytesDirect(bytes, durationSec) }) return") &&
                temp.contains("fun sendStickerBytesDirect(bytes: ByteArray)") &&
                temp.contains("if (!mediaGate(bytes.size) { sendStickerBytesDirect(bytes) }) return")
        )
    }

    /**
     * §127.1: the shared key/login code scanner has a torch, like
     * the friend scanner (§27.1) — a login code is often scanned
     * in the dark. The torch state lives on the screen, the preview
     * holds the bound camera, and a decoded result switches the
     * torch off again.
     */
    @Test
    fun v2364_codescanner_torch() {
        val root = mainSourceRoot()
        val scanner = File(root, "ui/common/CodeScanner.kt").readText()
        assertTrue(
            "the code scanner has a torch toggle (§127.1)",
            scanner.contains("var torchOn by remember { mutableStateOf(false) }") &&
                scanner.contains("Icons.Filled.FlashlightOn") &&
                scanner.contains("torchOn = !torchOn")
        )
        assertTrue(
            "the torch drives the bound camera and goes off on decode (§127.1)",
            scanner.contains("boundCamera?.cameraControl?.enableTorch(torchOn)") &&
                scanner.contains("torchOn = false")
        )
    }

    /**
     * §127.0 P0: the payment-PIN builders must send the server's
     * parameter names — PostgREST matches arguments BY NAME, and
     * the short names p_old / p_new matched nothing, so every
     * set/change/reset came back 404 PGRST202 and the PIN page
     * showed the "server not ready yet" card. The unit test
     * (TcpayRpcTest) pinned the wrong names too, so only this
     * guard — which reads the names off the schema file's own
     * function signatures — would have caught the drift.
     */
    @Test
    fun v2364_pay_password_param_names() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val schema27 = File(projectRoot, "schema-v27.sql").readText()
        assertTrue(
            "the server wants p_old_password / p_new_password (§127.0)",
            schema27.contains("p_old_password text") &&
                schema27.contains("p_new_password text")
        )
        val rpc = File(root, "data/TcpayRpc.kt").readText()
        assertTrue(
            "setPayPassword sends the server names (§127.0)",
            rpc.contains("put(\"p_old_password\", oldPassword ?: \"\")") &&
                rpc.contains("put(\"p_new_password\", newPassword)")
        )
        assertTrue(
            "the short names p_old / p_new are gone from TcpayRpc (§127.0)",
            !rpc.contains("\"p_old\"") && !rpc.contains("\"p_new\"")
        )
    }

    /**
     * §127.9 ①: a brief transient focus loss auto-resumes on
     * gain, a long one (a call) does not, ducking only lowers
     * the volume — and the breakpoint survives a killed process
     * on disk, so the next tap resumes instead of restarting.
     */
    @Test
    fun v2364_music_focus_resume() {
        val root = mainSourceRoot()
        val player = File(root, "util/MusicPlayer.kt").readText()
        assertTrue(
            "focus gain resumes only a brief transient loss (§127.9 ①)",
            player.contains("MusicFocusLogic.shouldResumeOnGain(loss, lasted)") &&
                player.contains("AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK") &&
                player.contains("MusicFocusLogic.DUCK_VOLUME")
        )
        assertTrue(
            "a user pause clears any pending focus resume (§127.9 ①)",
            player.contains("private fun userPause()") &&
                player.contains("focusLoss = null")
        )
        assertTrue(
            "the breakpoint is persisted and read back on play (§127.9 ①)",
            player.contains("MusicResumeStore.save(appContext, song.key, pos)") &&
                player.contains("MusicResumeLogic.resumePositionMs(") &&
                player.contains("persistBreakpoint()")
        )
        assertTrue(
            "an explicit stop clears the breakpoint (§127.9 ①)",
            player.contains("MusicResumeStore.clear(appContext)")
        )
    }

    /**
     * §127.9 ②: the capsule's bottom progress bar is tappable —
     * a tap seeks (or starts the song at that spot), and the tap
     * is consumed inside the bar so it does not open the
     * fullscreen player like the rest of the capsule.
     */
    @Test
    fun v2364_capsule_tap_seek() {
        val root = mainSourceRoot()
        val capsule = File(root, "ui/music/MusicCapsule.kt").readText()
        assertTrue(
            "the capsule progress bar takes taps and seeks (§127.9 ②)",
            capsule.contains("detectTapGestures { offset ->") &&
                capsule.contains("seekOrPlayFrom(") &&
                capsule.contains("barWidthPx")
        )
        val player = File(root, "util/MusicPlayer.kt").readText()
        assertTrue(
            "seekOrPlayFrom seeks a loaded song, else starts it there (§127.9 ②)",
            player.contains("fun seekOrPlayFrom(song: MusicSong, source: MusicSource, positionMs: Long)")
        )
    }

    /**
     * §127.9 ③: the file name in the audio-naming editor is a
     * muted one-line caption — it used to be a full-size,
     * untruncated line directly above the title field (prefilled
     * with the same name), so the two ran together.
     */
    @Test
    fun v2364_music_title_no_overlap() {
        val root = mainSourceRoot()
        val card = File(root, "ui/music/MusicSettingsCard.kt").readText()
        assertTrue(
            "the editor file-name line is a truncated caption (§127.9 ③)",
            card.contains("§127.9 ③") &&
                card.contains("style = MaterialTheme.typography.bodySmall,") &&
                card.contains("maxLines = 1,") &&
                card.contains("overflow = TextOverflow.Ellipsis,")
        )
    }

    /**
     * §127.9 ④: Do Not Disturb access is declared in the
     * manifest (without it the app never appears in the system
     * list) and the strong-reminder row reads the real grant
     * state instead of always showing the button.
     */
    @Test
    fun v2364_dnd_access_declared() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val manifest = File(projectRoot, "app/src/main/AndroidManifest.xml").readText()
        assertTrue(
            "the manifest declares ACCESS_NOTIFICATION_POLICY (§127.9 ④)",
            manifest.contains("android.permission.ACCESS_NOTIFICATION_POLICY")
        )
        val me = File(root, "ui/me/MeScreens.kt").readText()
        assertTrue(
            "the row reads the grant and shows the granted state (§127.9 ④)",
            me.contains("isNotificationPolicyAccessGranted") &&
                me.contains("dndAccessGranted") &&
                me.contains("R.string.notif_strong_granted")
        )
    }

    /**
     * §127.9 ⑥: an in-player YouTube error (152 family — the
     * owner disabled embedding) is probed from the DOM like the
     * 153 probe, swaps the surface to the app's own fallback
     * with a "watch on YouTube" way out, and hides the title
     * overlay while it is up so nothing overlaps.
     */
    @Test
    fun v2364_video_embed_error() {
        val root = mainSourceRoot()
        val logic = File(root, "util/VideoLinkLogic.kt").readText()
        assertTrue(
            "the player-error probe reads .ytp-error and spares 153 (§127.9 ⑥)",
            logic.contains("fun embedPlayerErrorProbeJs()") &&
                logic.contains("fun playerErrorKind(code: String)") &&
                logic.contains("\"101\", \"150\", \"152\"")
        )
        val screen = File(root, "ui/videos/VideosScreen.kt").readText()
        assertTrue(
            "the player reports its error up and offers YouTube (§127.9 ⑥)",
            screen.contains("embedPlayerErrorProbeJs()") &&
                screen.contains("onPlayerError = { playerError = it }") &&
                screen.contains("R.string.videos_open_youtube") &&
                screen.contains("R.string.videos_play_embed_blocked")
        )
        assertTrue(
            "the title overlay hides while the error fallback is up (§127.9 ⑥)",
            screen.contains("if (playerError == null) {")
        )
    }

    /**
     * §125.1: a failed key-backup upload is never swallowed
     * silently — it is retried in the uploader, surfaced as a
     * notice when a key refresh outruns it, and reconciled on the
     * next ensureAccountCode call so a stranded era heals itself.
     * The keyring read is guarded too (§125.5): a damaged ring file
     * must not take down decryption of current-key messages.
     */
    @Test
    fun v2362_backup_upload_honest() {
        val root = mainSourceRoot()
        val auth = File(root, "data/AuthRepository.kt").readText()
        assertTrue(
            "uploadKeyBackup retries transient failures (§125.1)",
            auth.contains("repeat(3) { attempt ->") &&
                auth.contains("delay(400L)")
        )
        assertTrue(
            "refreshIdentity surfaces a notice when the backup upload fails (§125.1)",
            auth.contains("val uploaded = uploadKeyBackup(serialized)") &&
                auth.contains("refresh_backup_not_uploaded")
        )
        assertTrue(
            "ensureAccountCode reconciles a stranded era instead of early-returning (§125.1)",
            auth.contains("shouldReupload(tag, serverTags)") &&
                auth.contains("vault.backupBlob()?.let { uploadKeyBackup(it) }")
        )
        val sync = File(root, "crypto/KeyBackupSyncLogic.kt").readText()
        assertTrue(
            "the re-upload decision is the pure shouldReupload (§125.1)",
            sync.contains("fun shouldReupload(localTag: String?, serverTags: List<String?>)") &&
                sync.contains("serverTags.none { it == localTag }")
        )
        val dialog = File(root, "ui/me/AccountSecurityScreens.kt").readText()
        assertTrue(
            "the refresh dialog shows the upload notice under the new code (§125.1)",
            dialog.contains("refreshNotice = outcome.notice") &&
                dialog.contains("refreshNotice?.let { notice ->")
        )
        val vault = File(root, "crypto/KeyVault.kt").readText()
        assertTrue(
            "archivedPairs guards its ring-file read (§125.5)",
            vault.contains("runCatching { ringFile.readText() }.getOrNull()")
        )
    }

    /**
     * §125.2: opening a truncated TCEX1 export returns null — the
     * cipher shorter than the secretbox MAC never reaches the
     * plaintext array construction that used to throw.
     */
    @Test
    fun v2362_export_truncated_safe() {
        val root = mainSourceRoot()
        val crypto = File(root, "crypto/ChatExportCrypto.kt").readText()
        assertTrue(
            "open() refuses a cipher shorter than the MAC before building the plaintext array (§125.2)",
            crypto.contains("if (cipher.size < MAC_BYTES) return null")
        )
    }

    /**
     * §125.4: a key-generation failure inside ensureLocalIdentity
     * is a failed login, not a keyless sail-on.
     */
    @Test
    fun v2362_keygen_failure_honest() {
        val root = mainSourceRoot()
        val auth = File(root, "data/AuthRepository.kt").readText()
        val branch = auth.substringAfter("GENERATE_AND_PUBLISH -> {")
            .substringBefore("RecoveryLogic.IdentityDecision.NO_LOCAL_BUT_SERVER_HAS_KEY")
        assertTrue(
            "a generate() throw in the GENERATE_AND_PUBLISH branch fails the login (§125.4)",
            branch.contains("return EnsureResult.PUBLISH_FAILED") &&
                !branch.contains("return EnsureResult.OK")
        )
    }

    /**
     * §125.3: the location fix has a 15-second ceiling and both
     * picker entry points say so when no fix arrives.
     */
    @Test
    fun v2362_location_fix_timeout() {
        val root = mainSourceRoot()
        val helper = File(root, "util/LocationHelper.kt").readText()
        assertTrue(
            "getCurrentLocation is capped at 15 s (§125.3)",
            helper.contains("withTimeoutOrNull(15_000L)")
        )
        val picker = File(root, "ui/chats/LocationScreens.kt").readText()
        assertTrue(
            "the picker shows the fix-failed line on both no-fix paths (§125.3)",
            picker.contains("val fixFailedText = stringResource(R.string.loc_fix_failed)") &&
                Regex("showSnackbar\\(fixFailedText\\)").findAll(picker).count() == 2
        )
    }

    /**
     * §123.1: the legacy-send fallback is wired — a missing
     * `_pin` / `_pw` wrapper with a blank PIN falls back to the
     * v19 send RPC with the same token, and the confirm page
     * offers a plain pay button instead of the pending card when
     * the server predates the PIN.
     */
    @Test
    fun v2360_legacy_send_fallback() {
        val root = mainSourceRoot()
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "sendTransfer falls back to the legacy tcpay_transfer (§123.1)",
            repo.contains("TcpayLogic.fallbackToLegacySend(failure, payPassword, null)") &&
                repo.contains("\"tcpay_transfer\",")
        )
        assertTrue(
            "sendPacket falls back to the legacy tcpay_send_packet (§123.1)",
            repo.contains("\"tcpay_send_packet\",") &&
                repo.contains("sendPacketRpc(")
        )
        assertTrue(
            "a password packet never falls back — it returns through the _pw wrapper only (§123.1)",
            repo.contains("\"tcpay_send_packet_pw\",")
        )
        val logic = File(root, "data/TcpayLogic.kt").readText()
        assertTrue(
            "the fallback decision is the pure fallbackToLegacySend (§123.1)",
            logic.contains("fun fallbackToLegacySend(") &&
                logic.contains("failure == TcpayRepository.Failure.RPC_MISSING")
        )
        val confirm = File(root, "ui/tcpay/TcpayConfirmScreen.kt").readText()
        assertTrue(
            "the confirm page offers a plain pay button when the server predates the PIN (§123.1)",
            confirm.contains("onSend(\"\")") &&
                confirm.contains("R.string.tcpay_confirm_pay")
        )
    }

    /**
     * §124.1: the accept queue — a push-woken incoming call has no
     * offer yet, so the callee's tap waits for it instead of
     * failing the call. The controller holds the pending flag, the
     * offer-adopt branch takes the queued accept, teardown clears
     * the flag, and the incoming page shows "connecting" with its
     * accept button disabled (reject stays live).
     */
    @Test
    fun v2361_call_accept_queue() {
        val root = mainSourceRoot()
        val controller = File(root, "data/CallController.kt").readText()
        assertTrue(
            "the controller holds the queued-accept flag (§124.1)",
            controller.contains("private val _acceptPending = MutableStateFlow(false)") &&
                controller.contains("val acceptPending: StateFlow<Boolean> = _acceptPending")
        )
        assertTrue(
            "accept() queues instead of failing when the offer has not landed (§124.1)",
            controller.contains("CallAcceptLogic.waitForOffer(pendingOfferSdp)") &&
                controller.contains("_acceptPending.value = true")
        )
        assertTrue(
            "the adopted offer takes a queued accept (§124.1)",
            controller.contains("if (_acceptPending.value) {") &&
                controller.contains("accept()")
        )
        assertTrue(
            "teardown clears a queued accept (§124.1)",
            controller.contains("a queued accept dies with the call")
        )
        val logic = File(root, "data/CallLogic.kt").readText()
        assertTrue(
            "the queue decision is the pure waitForOffer (§124.1)",
            logic.contains("fun waitForOffer(offerSdp: String?)") &&
                logic.contains("offerSdp.isNullOrBlank()")
        )
        val page = File(root, "ui/call/CallScreens.kt").readText()
        assertTrue(
            "the incoming page shows the waiting line and disables accept while queued (§124.1)",
            page.contains("R.string.call_accept_waiting") &&
                page.contains("enabled = !acceptPending")
        )
        val resDir = File(root, "../../../../res").canonicalFile
        val zhCall = File(resDir, "values/strings_call.xml").readText()
        val enCall = File(resDir, "values-en/strings_call.xml").readText()
        assertTrue(
            "call_accept_waiting exists in both locales (§124.1)",
            zhCall.contains("name=\"call_accept_waiting\"") &&
                enCall.contains("name=\"call_accept_waiting\"")
        )
    }

    /**
     * §124.2: removing an account takes ALL of its per-account
     * files — the six the list used to miss (authorized peer-key
     * baseline, recalled texts, pending-transfer notes, fold
     * state, temp-room prefs, stored push token) are in
     * deleteAccountFiles, and each store's file name matches the
     * list's name for the same account.
     */
    @Test
    fun v2361_account_files_complete() {
        val root = mainSourceRoot()
        val scope = File(root, "data/AccountScope.kt").readText()
        val six = listOf(
            "peer_key_archive_\$uid.json",
            "recalled_\$uid.json",
            "pending_transfers_\$uid.json",
            "pinned_fold_\$uid.json",
            "temp_room_prefs_\$uid.json",
            "push_token_\$uid.json"
        )
        for (name in six) {
            assertTrue(
                "deleteAccountFiles must list $name (§124.2)",
                scope.contains("\"$name\"")
            )
        }
        val storeFiles = mapOf(
            "data/PeerKeyArchive.kt" to "peer_key_archive_\$uid.json",
            "data/RecalledTexts.kt" to "recalled_\$it.json",
            "data/PendingTransfersStore.kt" to "pending_transfers_\$it.json",
            "data/PinnedFoldStore.kt" to "pinned_fold_\$it.json",
            "data/TempRoomPrefsStore.kt" to "temp_room_prefs_\$it.json",
            "data/PushTokenStore.kt" to "push_token_\$it.json"
        )
        for ((path, name) in storeFiles) {
            assertTrue(
                "$path must use the per-account file $name (§124.2)",
                File(root, path).readText().contains("\"$name\"")
            )
        }
    }

    /**
     * §122: the conversation rows are WeChat-sized (48 dp avatar,
     * 10 dp vertical padding → 68 dp rows) and a muted row with
     * unread carries the small red dot on its avatar. The title
     * stays top-left, the pinned fold header and the bottom tabs
     * are untouched.
     */
    @Test
    fun v2359_muted_dot() {
        val root = mainSourceRoot()
        val main = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "no conversation row still uses the 52 dp avatar (§122.1)",
            !main.contains("size = 52")
        )
        assertTrue(
            "the group row uses the 48 dp collage avatar (§122.1)",
            main.contains("GroupAvatar(members = collageMembers, size = 48)")
        )
        assertTrue(
            "exactly the three conversation rows use 10 dp vertical padding (§122.1)",
            Regex("vertical = 10\\.dp").findAll(main).count() == 3
        )
        assertTrue(
            "the muted dot is wired in both the 1:1 row and the group row (§122.2)",
            Regex("MutedDotLogic\\.showDot\\(muted, summary\\.unread\\)")
                .findAll(main).count() == 2
        )
        assertTrue(
            "the dot composable exists (§122.2)",
            main.contains("private fun BoxScope.MutedUnreadDot()") &&
                main.contains("DOT_SIZE_DP.dp")
        )
        assertTrue(
            "the title stays top-left TuxunChat (§122.0)",
            main.contains("title = { Text(\"TuxunChat\") }")
        )
        assertTrue(
            "the pinned fold header keeps its 12 dp padding (§122.0)",
            main.contains(".padding(horizontal = 16.dp, vertical = 12.dp)")
        )
        val logic = File(root, "util/MutedDotLogic.kt").readText()
        assertTrue(
            "the dot shows only for muted rows with unread (§122.2)",
            logic.contains("muted && unread > 0") &&
                logic.contains("DOT_SIZE_DP = 8")
        )
    }

    /**
     * §168 P0: an ownership transfer landing on me must refresh
     * the cached group row before the membership tick, and both
     * already-open pages must follow — the management page
     * re-reads on the tick, the chat page follows the group
     * cache flow. Without this the new owner had the badge but
     * none of the owner surfaces.
     */
    @Test
    fun v2404_group_role_refresh() {
        val root = mainSourceRoot()
        val repo = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "member updates refresh the cached group row before the tick (§168 P0)",
            repo.contains("suspend fun refreshGroupRow(groupId: String)") &&
                repo.contains("GroupLogic.mergeRefreshedGroup(_myGroups.value, fresh)") &&
                repo.contains("runCatching { refreshGroupRow(row.groupId) }")
        )
        val manage = File(root, "ui/groups/GroupManageScreens.kt").readText()
        assertTrue(
            "the open management page re-reads on the membership tick (§168 P0)",
            manage.contains("app.groups.myMembershipChanged.collectAsState()") &&
                manage.contains("load(silent = true)")
        )
        val chat = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "the open group chat follows the group cache flow (§168 P0)",
            chat.contains("val groupsFlow by app.groups.myGroups.collectAsState()")
        )
        val chatRepo = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "one retry per row at a time on both sides (§168 F1, §175.8 Deferred on 1:1)",
            chatRepo.contains("retryDeferreds.getOrPut(local.id)") &&
                repo.contains("retryInFlight.add(local.id)")
        )
    }

    /**
     * §168 session pin: version 2.3.104 / vc156, the
     * schema-v19–v30 md5 pins (copied from v2403_session, not
     * from memory), the About log top, and the strings_v2404
     * bilingual keys.
     */
    @Test
    fun v2404_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        val pinnedMd5 = mapOf(
            "schema-v19.sql" to "621d7c6783062518aeba0f17b6c67038",
            "schema-v20.sql" to "77f686eabb2257c1e33888cea2c6d6a2",
            "schema-v21.sql" to "58d2f78bb53913e3a1ab05d2ae53c0de",
            "schema-v22.sql" to "e6a7325a2e833fb5f02b0e2e78e4851c",
            "schema-v23.sql" to "fb85e00e4a82a3c96979533769deb747",
            "schema-v24.sql" to "adaec838a6516c4680ebafe0e3e1a962",
            "schema-v25.sql" to "15077a456f851c47f2fc4e5ef038f4b9",
            "schema-v26.sql" to "f20c943325248cf1ffb78c2c33c49fe2",
            "schema-v27.sql" to "6c5c6041c6f647195161e5cbe0e3721b",
            "schema-v28.sql" to "bc372ecae760a63fefcd199f9fbe6d9c",
            "schema-v29.sql" to "1ec006fe96a742e3019b04273fb94924",
            "schema-v30.sql" to "e44fbac7c0b723fbb5ce44f5811fbb8b"
        )
        for ((name, md5) in pinnedMd5) {
            val file = File(projectRoot, name)
            assertTrue(
                "$name md5 is pinned (§133)",
                file.exists() && md5Hex(file) == md5
            )
        }

        val zh04 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2404.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en04 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2404.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2404 must exist in both locales with the same keys (§168)",
            zh04.isNotEmpty() && zh04 == en04 &&
                zh04.containsAll(
                    listOf(
                        "about_log_2404",
                        "main_summary_temp_invite",
                        "main_summary_burn_set"
                    )
                )
        )
    }

    /**
     * §169: the four diagnosis fixes stay wired — merchant-key
     * order creation, one idempotency token per order page,
     * server-first group management, uncertain-pay polling.
     */
    @Test
    fun v2405_diagnosis_fixes() {
        val root = mainSourceRoot()
        val rpc = File(root, "data/TcpayRpc.kt").readText()
        assertTrue(
            "createOrder carries merchant key + product id (§169.1)",
            rpc.contains("put(\"p_merchant_key\", merchantKey)") &&
                rpc.contains("put(\"p_product_id\", productId)")
        )
        val repo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "payOrder takes the caller token, orderStatus exists (§169.2/169.4)",
            repo.contains("clientToken: String,") &&
                repo.contains("suspend fun orderStatus(orderId: String)")
        )
        val pay = File(root, "ui/tcpay/TcpayOrderPayScreens.kt").readText()
        assertTrue(
            "one token per order, uncertain failures poll status (§169.2/169.4)",
            pay.contains("val payToken = remember(code)") &&
                pay.contains("app.tcpay.payOrder(code, payToken, enteredPin)") &&
                pay.contains("TcpayLogic.shouldPollOrderStatus(result.failure.name)") &&
                pay.contains("R.string.tcpay_order_pay_uncertain")
        )
        val manage = File(root, "ui/groups/GroupManageScreens.kt").readText()
        assertTrue(
            "management page refreshes the group row and polls (§169.3)",
            manage.contains("runCatching { app.groups.refreshGroupRow(groupId) }") &&
                manage.contains("kotlinx.coroutines.delay(30_000)")
        )
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        val schema = File(projectRoot.canonicalFile, "schema-v30.sql").readText()
        assertTrue(
            "schema-v30 merchant auth combo is in the file (§169.1)",
            schema.contains("api_key_hash") &&
                schema.contains("tcpay_merchant_products") &&
                schema.contains("extensions.digest(v_key, 'sha256')") &&
                schema.contains(">= 100") &&
                schema.contains("p_merchant_key text")
        )
    }

    /**
     * §169 session pin, shrunk in §170 (version/About pins moved
     * to v2406_session): strings_v2405 bilingual keys. Schema
     * md5 pins stay in v2404_session.
     */
    @Test
    fun v2405_session() {
        val root = mainSourceRoot()
        val resDir = File(root, "../../../../res").canonicalFile
        val zh05 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2405.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en05 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2405.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2405 must exist in both locales with the same keys (§169)",
            zh05.isNotEmpty() && zh05 == en05 &&
                zh05.containsAll(
                    listOf("about_log_2405", "tcpay_order_pay_uncertain")
                )
        )
    }

    /**
     * §170: TXBot stage one stays wired — Discover entry, intro
     * page, strict pairing parser before the friend parser,
     * in-memory bus, deep-link host, schema-v31 shape.
     */
    @Test
    fun v2406_txbot() {
        val root = mainSourceRoot()
        val main = File(root, "ui/main/MainScreen.kt").readText()
        assertTrue(
            "Discover TXBot entry after videos, bus consumed once (§170.1/170.3)",
            main.contains("R.string.txbot_entry_sub") &&
                main.contains("onOpenTxBot = onOpenTxBot") &&
                main.contains("txBotPairHandledSid")
        )
        val scan = File(root, "ui/contacts/ScanScreen.kt").readText()
        val txbotAt = scan.indexOf("TxBotQrContent.isOurs(content)")
        val friendAt = scan.indexOf("val identifier = QrContent.parseIdentifier(content)")
        assertTrue(
            "txbot scan branch sits before the friend parser (§170.3)",
            txbotAt >= 0 && friendAt > txbotAt &&
                scan.contains("ScanOutcome.TxBotInvalid") &&
                scan.contains("OpenTxBotPairBus.pending.value = pair")
        )
        val screen = File(root, "ui/discover/TxBotScreen.kt").readText()
        assertTrue(
            "intro + confirm pages, honest server-step state (§170.2/170.3)",
            screen.contains("fun TxBotScreen(") &&
                screen.contains("fun TxBotPairScreen(") &&
                screen.contains("R.string.txbot_status_server_step") &&
                screen.contains("R.string.txbot_pair_not_login") &&
                screen.contains("verticalScroll(rememberScrollState())")
        )
        val repo = File(root, "data/TxBotRepository.kt").readText()
        assertTrue(
            "owner RPCs + honest failure classes (§170.5)",
            repo.contains("\"txbot_status\"") &&
                repo.contains("\"txbot_pair_preview\"") &&
                repo.contains("\"txbot_pair_confirm\"") &&
                repo.contains("txbot: already_bound")
        )
        val rpc = File(root, "data/TxBotRpc.kt").readText()
        assertTrue(
            "builder parameter names pinned (§170.4)",
            rpc.contains("put(\"p_sid\", sid)") &&
                rpc.contains("put(\"p_code\", code)") &&
                rpc.contains("put(\"p_device_label\", deviceLabel)")
        )
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val manifest = File(
            projectRoot, "app/src/main/AndroidManifest.xml"
        ).readText()
        assertTrue(
            "deep-link host txbot registered (§170.3)",
            manifest.contains("android:host=\"txbot\"")
        )
        val schema = File(projectRoot, "schema-v31.sql").readText()
        assertTrue(
            "schema-v31 tables, RPCs, rate limit, order note (§170.4)",
            schema.contains("排在 schema-v30 之后跑") &&
                schema.contains("create table if not exists public.txbot_bots") &&
                schema.contains("txbot_pair_sessions") &&
                schema.contains("txbot_bindings") &&
                schema.contains("txbot_pair_attempts") &&
                schema.contains("txbot_rate_check") &&
                schema.contains("extensions.gen_random_bytes(32)") &&
                schema.contains("grant execute on function public.txbot_pair_confirm(uuid, text) to authenticated")
        )
        val readme = File(projectRoot, "README.md").readText()
        assertTrue(
            "README explains TXBot and the ZIP honestly (§170.6)",
            readme.contains("## TXBot：把你自己的 AI 接进 TuxunChat") &&
                readme.contains("ZIP 运行包已在发布页提供")
        )
    }

    /**
     * §170 session pin, shrunk in §171 (version/About/schema pins
     * moved to v2407_session): strings_v2406 bilingual keys.
     */
    @Test
    fun v2406_session() {
        val root = mainSourceRoot()
        val resDir = File(root, "../../../../res").canonicalFile
        val zh06 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2406.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en06 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2406.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2406 must exist in both locales with the same keys (§170)",
            zh06.isNotEmpty() && zh06 == en06 &&
                zh06.containsAll(
                    listOf(
                        "about_log_2406",
                        "txbot_entry_sub",
                        "txbot_pair_not_login",
                        "scan_txbot_invalid_title"
                    )
                )
        )
    }

    /**
     * §171: TXBot bridge ZIP stays wired — bridge tree, red
     * warning, reproducible packaging, register/self-status RPCs.
     */
    @Test
    fun v2407_txbot_bridge() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val bridge = File(projectRoot, "txbot-bridge")
        val aiReadme = File(bridge, "README-FOR-AI.md").readText()
        assertTrue(
            "README-FOR-AI red warning and runbook (§171.2)",
            aiReadme.contains("RED WARNING") &&
                aiReadme.contains("never paste the bot password") &&
                aiReadme.contains("scripts/pair.py") &&
                aiReadme.contains("Server not ready")
        )
        assertTrue(
            "bridge modules, scripts, tests, hooks present (§171.2)",
            File(bridge, "txbot_bridge/main.py").exists() &&
                File(bridge, "txbot_bridge/crypto.py").exists() &&
                File(bridge, "txbot_bridge/pairing.py").exists() &&
                File(bridge, "txbot_bridge/poller.py").exists() &&
                File(bridge, "txbot_bridge/sender.py").exists() &&
                File(bridge, "txbot_bridge/state.py").exists() &&
                File(bridge, "scripts/package_zip.py").exists() &&
                File(bridge, "tests/test_crypto_vectors.py").exists() &&
                File(bridge, "hooks/README.md").exists() &&
                File(bridge, "config.example.toml").exists()
        )
        val packager = File(bridge, "scripts/package_zip.py").readText()
        assertTrue(
            "packaging is reproducible and secret-free (§171.2)",
            packager.contains("FIXED_DATE") &&
                packager.contains("master.key") &&
                packager.contains("TuxunChat-TXBot-Bridge-")
        )
        val schema = File(projectRoot, "schema-v31.sql").readText()
        assertTrue(
            "register + self-status RPCs with grants (§171.1)",
            schema.contains("create or replace function public.txbot_register_bot()") &&
                schema.contains("create or replace function public.txbot_self_status()") &&
                schema.contains("grant execute on function public.txbot_register_bot() to authenticated") &&
                schema.contains("grant execute on function public.txbot_self_status() to authenticated")
        )
        val readme = File(projectRoot, "README.md").readText()
        assertTrue(
            "README says the ZIP is on the release page (§171.6)",
            readme.contains("TuxunChat-TXBot-Bridge-2.3.109.zip")
        )
    }

    /**
     * §171 session pin, shrunk in §172 (version/About/schema
     * pins moved to v2408_session): strings_v2407 keys.
     */
    @Test
    fun v2407_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile
        val zh07 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2407.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en07 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2407.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2407 must exist in both locales with the same keys (§171)",
            zh07.isNotEmpty() && zh07 == en07 &&
                zh07.contains("about_log_2407")
        )
    }


    /**
     * §172: TXBot group stage — owner bot-join switch, unbind
     * kick + pending key rotation, bot-join system line and
     * bot markers, scope upgrade wording, schema-v32.
     * (v2408_session with version/About pins is added by the
     * release finisher; this guard pins the feature wiring.)
     */
    @Test
    fun v2408_txbot_group() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val resDir = File(root, "../../../../res").canonicalFile

        val models = File(root, "data/Models.kt").readText()
        assertTrue(
            "GroupRow carries the v32 columns with defaults (§172.1/172.2)",
            models.contains(
                "@SerialName(\"bot_join_blocked\") " +
                    "val botJoinBlocked: Boolean = false"
            ) &&
                models.contains(
                    "@SerialName(\"key_rotation_pending\") " +
                        "val keyRotationPending: Boolean = false"
                )
        )

        val envelope = File(root, "data/TextEnvelope.kt").readText()
        assertTrue(
            "botjoin kind, bn field and encoder (§172.3)",
            envelope.contains("KIND_BOTJOIN = \"botjoin\"") &&
                envelope.contains("@SerialName(\"bn\")") &&
                envelope.contains("fun encodeBotJoin(") &&
                envelope.contains("val isBotJoin")
        )

        val rpc = File(root, "data/GroupRpc.kt").readText()
        assertTrue(
            "v32 RPC parameter names pinned in builders (§172)",
            rpc.contains("put(\"p_blocked\", blocked)") &&
                rpc.contains("fun botJoinBlocked(") &&
                rpc.contains("fun clearRotationPending(") &&
                rpc.contains("fun txbotIsBot(") &&
                rpc.contains("fun txbotGroupBots(") &&
                rpc.contains("RPC_MISSING")
        )

        val repo = File(root, "data/GroupRepository.kt").readText()
        assertTrue(
            "switch, notices, markers and rotation wired (§172.1-172.3)",
            repo.contains("suspend fun setBotJoinBlocked(") &&
                repo.contains("\"group_set_bot_join_blocked\"") &&
                repo.contains("suspend fun postBotJoinNotice(") &&
                repo.contains("\"txbot_is_bot\"") &&
                repo.contains("\"txbot_group_bots\"") &&
                repo.contains("fun botMembersOf(") &&
                repo.contains("private suspend fun rotateGroupKey(") &&
                repo.contains("suspend fun maybeRotatePendingKey(") &&
                repo.contains("\"group_clear_rotation_pending\"") &&
                repo.contains("isBotJoinBlocked") &&
                repo.contains("R.string.group_bot_join_blocked_notice")
        )

        val chat = File(root, "ui/groups/GroupChatScreen.kt").readText()
        assertTrue(
            "bot-join line and bot marker in group chat (§172.3)",
            chat.contains("decoded?.isBotJoin == true") &&
                chat.contains("R.string.group_bot_join_notice") &&
                chat.contains("senderIsBot") &&
                chat.contains("GroupBotBadge()")
        )

        val manage = File(
            root, "ui/groups/GroupManageScreens.kt"
        ).readText()
        assertTrue(
            "owner switch row, roster marker, rotation entry (§172)",
            manage.contains(".group_bot_join_blocked_title") &&
                manage.contains("checked = group.botJoinBlocked") &&
                manage.contains("enabled = iAmOwner") &&
                manage.contains("onToggleBotJoinBlocked") &&
                manage.contains("maybeRotatePendingKey(groupId)") &&
                manage.contains("GroupAdminFailure.RPC_MISSING") &&
                manage.contains("GroupBotBadge()")
        )

        val txbotRpc = File(root, "data/TxBotRpc.kt").readText()
        assertTrue(
            "scope words and p_scope builder (§172.0)",
            txbotRpc.contains(
                "SCOPE_OWNER_DM_AND_GROUP_MENTION"
            ) &&
                txbotRpc.contains("put(\"p_scope\", scope)") &&
                txbotRpc.contains("fun isGroupScope(")
        )

        val screen = File(root, "ui/discover/TxBotScreen.kt").readText()
        assertTrue(
            "group scope wording by binding scope (§172.5)",
            screen.contains("R.string.txbot_what_group") &&
                screen.contains("R.string.txbot_pair_scope_group") &&
                screen.contains(".txbot_status_scope_group") &&
                screen.contains("hasGroupScope") &&
                !screen.contains("R.string.txbot_what_2") &&
                !screen.contains("R.string.txbot_pair_scope)")
        )

        val zh08 = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2408.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en08Text = File(
            resDir, "values-en/strings_v2408.xml"
        ).readText()
        val en08 = Regex("name=\"([^\"]+)\"")
            .findAll(en08Text)
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2408 must exist in both locales, same keys (§172.5)",
            zh08.isNotEmpty() && zh08 == en08 &&
                zh08.containsAll(
                    listOf(
                        "group_bot_join_blocked_title",
                        "group_bot_join_notice",
                        "group_bot_badge",
                        "txbot_what_group",
                        "txbot_pair_scope_group"
                    )
                ) &&
                !en08Text.contains("'")
        )

        val schema32 = File(projectRoot, "schema-v32.sql")
        val schema = schema32.readText()
        assertTrue(
            "schema-v32 order, switch, guard, scope, rotation (§172)",
            schema.contains("v30 → v31 → v32") &&
                schema.contains(
                    "add column if not exists bot_join_blocked"
                ) &&
                schema.contains(
                    "add column if not exists key_rotation_pending"
                ) &&
                schema.contains("owner_dm_and_group_mention") &&
                schema.contains(
                    "drop function if exists " +
                        "public.txbot_pair_create(text)"
                ) &&
                schema.contains(
                    "p_scope text default " +
                        "'owner_dm_and_group_mention'"
                ) &&
                schema.contains("raise exception 'txbot: bot_join_blocked'") &&
                schema.contains("group_members_txbot_join_guard") &&
                schema.contains("groups_txbot_columns_guard") &&
                schema.contains(
                    "grant execute on function " +
                        "public.group_set_bot_join_blocked(uuid, boolean)"
                ) &&
                schema.contains(
                    "grant execute on function " +
                        "public.group_clear_rotation_pending(uuid)"
                ) &&
                schema.contains(
                    "grant execute on function " +
                        "public.txbot_is_bot(uuid) to authenticated"
                ) &&
                schema.contains(
                    "grant execute on function " +
                        "public.txbot_group_bots(uuid) to authenticated"
                )
        )
        assertTrue(
            "schema-v32 md5 is pinned, both copies identical (§172)",
            schema32.exists() &&
                md5Hex(schema32) ==
                "a757f7dd830c52df26771a23872893c7"
        )
    }

    /**
     * §172 session pin: version 2.3.108 / vc160, About top,
     * strings_v2408 about key, schema-v31/v32 md5 pins.
     */
    @Test
    fun v2408_session() {
        // §172 session pin, shrunk in §173 (version/About pins
        // moved to v2409_session; schema-v32 gained verification
        // comments, its md5 pin moved too): schema-v31 md5.
        var projectRoot = mainSourceRoot()
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        assertTrue(
            "schema-v31 md5 pinned (§172)",
            md5Hex(File(projectRoot, "schema-v31.sql")) ==
                "2be9f32938fc7e9694299da3249b6f78"
        )
    }

    /**
     * §173: diagnosis-queue batch one — realtime no-filter
     * rationale pinned, join-request poll, AppLog wiring on
     * the payment/group chains, delete-while-retrying guard,
     * key-missing text restore, already-rang dedupe.
     */
    @Test
    fun v2409_diag_batch() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val groupRepo = File(root, "data/GroupRepository.kt").readText()
        val chatRepo = File(root, "data/ChatRepository.kt").readText()
        val tcpayRepo = File(root, "data/TcpayRepository.kt").readText()
        assertTrue(
            "group_messages flows stay filter-free with the §173.1 rationale",
            groupRepo.contains("deliberately NO group_id filter") &&
                groupRepo.contains("table = \"group_messages\"") &&
                !groupRepo.contains("filter(\"group_id\"")
        )
        val schema3 = File(projectRoot, "schema-v3.sql").readText()
        assertTrue(
            "group_messages RLS limits realtime to members (§173.1)",
            schema3.contains("is_group_member(group_id)")
        )
        assertTrue(
            "join-request 20s poll stays wired (§173.2)",
            File(root, "data/GroupLogic.kt").readText()
                .contains("JOIN_REQUESTS_POLL_MS = 20_000L") &&
                File(root, "ui/groups/GroupInviteLinkScreens.kt").readText()
                    .contains("JOIN_REQUESTS_POLL_MS")
        )
        val schema32 = File(projectRoot, "schema-v32.sql").readText()
        assertTrue(
            "schema-v32 carries the join-request publication check (§173.2)",
            schema32.contains("tablename = 'group_join_requests'")
        )
        assertTrue(
            "AppLog wired on payment and group chains (§173.3)",
            tcpayRepo.contains("AppLog.record(\"tcpay\"") &&
                groupRepo.contains("AppLog.record(\"group-write\"") &&
                groupRepo.contains("AppLog.record(\"group-admin\"") &&
                groupRepo.contains("wrapFailure")
        )
        assertTrue(
            "delete-while-retrying never resurrects (§173.4)",
            chatRepo.contains("deleted while sending/retrying") &&
                groupRepo.contains("deleted while sending/retrying") &&
                File(root, "data/LocalChatStore.kt").readText()
                    .contains("do not resurrect the bubble")
        )
        assertTrue(
            "key-missing send restores typed text (§173.4)",
            File(root, "ui/chats/ChatScreen.kt").readText()
                .contains("a KEY failure queued nothing") &&
                File(root, "ui/groups/GroupChatScreen.kt").readText()
                    .contains("no key, nothing queued")
        )
        assertTrue(
            "duplicate delivery rings once (§173.4)",
            chatRepo.contains("alertedIds.firstTime(row.id)") &&
                groupRepo.contains("alertedIds.firstTime(row.id)")
        )
    }

    @Test
    fun v2409_session() {
        // §173 session pin, shrunk in §174 (version/About pins
        // moved to v2410_session): schema-v32 md5.
        var projectRoot = mainSourceRoot()
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        assertTrue(
            "schema-v32 md5 pinned (§173, verification comments only)",
            md5Hex(File(projectRoot, "schema-v32.sql")) ==
                "a757f7dd830c52df26771a23872893c7"
        )
    }

    /**
     * §174: swallow batch two (call + 1:1 chains), call/1:1
     * failure-branch deep scan, background read gate and
     * receipt reconcile.
     */
    @Test
    fun v2410_diag_batch2() {
        val root = mainSourceRoot()
        val call = File(root, "data/CallController.kt").readText()
        val chat = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "call generation guards SDP success callbacks (§174.2)",
            call.contains("callGeneration++") &&
                call.contains("generation != callGeneration")
        )
        assertTrue(
            "accept failure sends reject (§174.2)",
            call.split("critical = true").size >= 5
        )
        assertTrue(
            "mute/camera state follows the track (§174.2)",
            call.contains("AppLog.record(\"call-mute\"") &&
                call.contains("AppLog.record(\"call-camera\"")
        )
        assertTrue(
            "AppLog wired on call and 1:1 chains (§174.1)",
            call.contains("AppLog.record(\"call-signal-send\"") &&
                chat.contains("AppLog.record(\"chat-send\"") &&
                chat.contains("AppLog.record(\"chat-fetch\"")
        )
        assertTrue(
            "background chat page sends no read receipt (§174.4)",
            chat.contains("openPeerId == row.senderId && isForeground()") &&
                File(root, "ui/chats/ChatScreen.kt").readText()
                    .contains("foregroundNow()")
        )
        assertTrue(
            "lost receipt stamps reconcile on pull (§174.4)",
            chat.contains("reconcileReceipts(client, me, ownedRows, localStamps)")
        )
        assertTrue(
            "receipt switch fails closed (§174.3)",
            !chat.contains("it.sendReadReceipts.first() }.getOrDefault(true)")
        )
    }

    @Test
    fun v2410_session() {
        // §174 session pin, shrunk in §175 (version/About pins
        // moved to v2411_session): strings_v2410 bilingual keys.
        val root = mainSourceRoot()
        val resDir = File(root, "../../../../res").canonicalFile
        val zh = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2410.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2410.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2410 must exist in both locales with the same keys (§174)",
            zh.isNotEmpty() && zh == en && zh.contains("about_log_2410")
        )
    }

    /**
     * §175: call deep scan batch two (H3/H6-H10/H12), 1:1
     * per-peer send queue, typed outcome, retry Deferred,
     * swallow batch three.
     */
    @Test
    fun v2411_call_send_queue() {
        val root = mainSourceRoot()
        val call = File(root, "data/CallController.kt").readText()
        val chat = File(root, "data/ChatRepository.kt").readText()
        assertTrue(
            "signals leave through one serial queue (§175.1)",
            call.contains("signalQueue") && call.contains("ensureSignalPump")
        )
        assertTrue(
            "renegotiation rolls back on failure (§175.2)",
            call.contains("SessionDescription.Type.ROLLBACK") &&
                call.contains("renegotiatePending")
        )
        assertTrue(
            "share consent binds to its call (§175.3)",
            call.contains("screenConsentGeneration") &&
                call.contains("startScreenShareFor")
        )
        assertTrue(
            "observer identity is per-PC (§175.4)",
            call.contains("makePcObserver") && call.contains("isLivePc()")
        )
        assertTrue(
            "dialog callbacks check call identity (§175.5)",
            call.contains("fun acceptFor(peerId: String)") &&
                File(root, "ui/call/CallScreens.kt").readText()
                    .contains("acceptFor(state.peerId)")
        )
        assertTrue(
            "ICE disconnect has a deadline (§175.6)",
            call.contains("ICE_DISCONNECT_GRACE_MS") &&
                call.contains("MAX_QUEUED_CANDIDATES")
        )
        assertTrue(
            "foreground services guard startForeground (§175.7)",
            File(root, "data/CallForegroundService.kt").readText()
                .contains("AppLog.record(\"call-fgs\"") &&
                File(root, "data/ScreenShareService.kt").readText()
                    .contains("AppLog.record(\"share-fgs\"")
        )
        assertTrue(
            "per-peer send queue with typed outcome (§175.8)",
            chat.contains("peerSendMutexes") &&
                chat.contains("lastSendOutcomeFor") &&
                File(root, "data/SendFailure.kt").readText()
                    .contains("sealed interface SendOutcome")
        )
        assertTrue(
            "retry callers share one Deferred (§175.8)",
            chat.contains("retryDeferreds") &&
                !chat.contains("if (!retryInFlight.add(local.id)) return true")
        )
        assertTrue(
            "swallow batch three logs moments/profile (§175.9)",
            File(root, "data/MomentsRepository.kt").readText()
                .contains("AppLog.record(\"moments-watch-collect\"") &&
                File(root, "data/ProfileRepository.kt").readText()
                    .contains("AppLog.record(\"profile-download\"")
        )
    }

    @Test
    fun v2411_session() {
        val root = mainSourceRoot()
        var projectRoot = root
        repeat(7) { projectRoot = projectRoot.parentFile!! }
        projectRoot = projectRoot.canonicalFile
        val gradle = File(projectRoot, "app/build.gradle.kts").readText()
        assertTrue(
            "version is 2.3.111 / versionCode 163 (§175)",
            gradle.contains("versionCode = 163") &&
                gradle.contains("versionName = \"2.3.111\"")
        )
        val meScreens = File(root, "ui/me/MeScreens.kt").readText()
        assertTrue(
            "the About log must top at v2.3.111 with v2.3.110 as history (§175)",
            meScreens.contains("Triple(\"v2.3.111\", true, R.string.about_log_2411)") &&
                meScreens.contains("Triple(\"v2.3.110\", false, R.string.about_log_2410)")
        )
        val resDir = File(root, "../../../../res").canonicalFile
        val zh = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values/strings_v2411.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val en = Regex("name=\"([^\"]+)\"")
            .findAll(File(resDir, "values-en/strings_v2411.xml").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(
            "strings_v2411 must exist in both locales with the same keys (§175)",
            zh.isNotEmpty() && zh == en && zh.contains("about_log_2411")
        )
    }

}
