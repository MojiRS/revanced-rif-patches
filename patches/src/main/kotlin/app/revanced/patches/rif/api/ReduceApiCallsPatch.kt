package app.revanced.patches.rif.api

import app.revanced.patcher.extensions.ExternalLabel
import app.revanced.patcher.extensions.InstructionExtensions.addInstructions
import app.revanced.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.revanced.patcher.extensions.InstructionExtensions.getInstruction
import app.revanced.patcher.extensions.InstructionExtensions.instructions
import app.revanced.patcher.extensions.InstructionExtensions.replaceInstruction
import app.revanced.patcher.fingerprint
import app.revanced.patcher.patch.BytecodePatchContext
import app.revanced.patcher.patch.PatchException
import app.revanced.patcher.patch.bytecodePatch
import app.revanced.patcher.patch.resourcePatch
import app.revanced.patches.rif.settings.addRevancedPreferenceCategory
import app.revanced.patches.rif.settings.addStringArray
import app.revanced.patches.rif.settings.checkBoxPreference
import app.revanced.patches.rif.settings.listPreference
import app.revanced.patches.rif.settings.revancedSettingsPatch
import app.revanced.patches.rif.settings.revancedSettingsResourcePatch
import app.revanced.patches.rif.shared.RIF_COMPATIBILITY
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.AccessFlags

private const val EXTENSION = "Lapp/revanced/extension/rif/ReduceApiCalls;"

private const val CHECK_MAIL_SERVICE = "Lcom/andrewshu/android/reddit/mail/CheckMailService;"

private fun Method.callsCheckMail() = implementation?.instructions?.any {
    it.opcode == Opcode.INVOKE_STATIC && ((it as ReferenceInstruction).reference as? MethodReference)
        ?.let { m -> m.definingClass == CHECK_MAIL_SERVICE && m.name == "m" && m.parameterTypes.isEmpty() } == true
} == true

// The listing fragment's onLoadFinished `(Lo0/c;Ljava/util/List;)V` (free b5.r0.c7, Platinum c5.r0.R6):
// after a listing loads it starts the mail check (CheckMailService.m(), a kept class) when the list is
// a mail-aware one. The background job's own call is in CheckMailJob.doWork, which we leave alone.
internal val inAppMailCheckFingerprint = fingerprint {
    returns("V")
    parameters("Lo0/c;", "Ljava/util/List;")
    custom { method, classDef ->
        !classDef.type.endsWith("/CheckMailJob;") && method.callsCheckMail()
    }
}

// The request base's non-success handler `Y(Response, ResponseBody, signedIn, token)Object` (free h3.c,
// Platinum i3.c): on a 401/403 for a signed-in request it invalidates the token and retries once (flag
// `o`). Found by signature and the "com.reddit" account type, not by name: Patcheddit (Morphe) wraps
// it and moves the body to a `morpheOriginal_*` method; subclasses that override it lack the string.
internal val requestErrorHandlerFingerprint = fingerprint {
    returns("Ljava/lang/Object;")
    parameters("Lokhttp3/e0;", "Lokhttp3/f0;", "Z", "Ljava/lang/String;")
    custom { method, _ -> method.hasConstString("com.reddit") }
}

private fun Method.hasConstString(value: String) = implementation?.instructions?.any {
    it.opcode == Opcode.CONST_STRING && ((it as ReferenceInstruction).reference as StringReference).string == value
} == true

private const val SYNC_ERROR = "Error reading My reddits from JSON; not logged in?"
private const val ABOUT_ERROR = "Error reading a Reddit from JSON. Invalid subreddit?"

// The about loader's onPreExecute `()V` (free c4.n.s, Platinum d4.n.s): cancels the task for a null or special
// name (popular, all, random...) through `h0(String)Z`. The class is the one holding the about parser, found
// by its "Invalid subreddit?" string (a copy of the Reddit image hosting patch's shape, not imported from it).
internal val aboutLoaderStartFingerprint = fingerprint {
    returns("V")
    parameters()
    custom { method, classDef ->
        classDef.methods.any { it.hasConstString(ABOUT_ERROR) } && method.specialNameGate() >= 0
    }
}

// That class's response parser `(InputStream)RedditThing` (free c4.n.i0, Platinum d4.n.i0).
internal val aboutLoaderParserFingerprint = fingerprint {
    returns("Lcom/andrewshu/android/reddit/things/objects/RedditThing;")
    parameters("Ljava/io/InputStream;")
    custom { method, _ -> method.hasConstString(ABOUT_ERROR) }
}

/**
 * Index of the `if-eqz` that follows `invoke-static {name}, <this class>->h0(String)Z` and its `move-result`
 * in the about loader's start method, or -1.
 */
private fun Method.specialNameGate(): Int {
    val code = implementation?.instructions?.toList() ?: return -1
    for (i in 0 until code.size - 2) {
        val ref = (code[i] as? ReferenceInstruction)?.reference as? MethodReference ?: continue
        if (code[i].opcode == Opcode.INVOKE_STATIC && ref.definingClass == definingClass &&
            ref.returnType == "Z" && ref.parameterTypes.toList() == listOf("Ljava/lang/String;") &&
            code[i + 1].opcode == Opcode.MOVE_RESULT && code[i + 2].opcode == Opcode.IF_EQZ
        ) {
            return i + 2
        }
    }
    return -1
}

private const val RESET_SELECTION = "favorite IS NULL OR favorite=0"

private fun Method.callsContentResolver(name: String) = implementation?.instructions?.any { it.isContentResolverCall(name) } == true

private fun Instruction.isContentResolverCall(name: String) = opcode == Opcode.INVOKE_VIRTUAL &&
    ((this as ReferenceInstruction).reference as? MethodReference)
        ?.let { it.definingClass == "Landroid/content/ContentResolver;" && it.name == name } == true

private const val MAIN_ACTIVITY = "Lcom/andrewshu/android/reddit/MainActivity;"
private const val FRAGMENT = "Landroidx/fragment/app/Fragment;"

// MainActivity's intent dispatcher `()V` (free/Platinum l1): the only MainActivity method with both of these
// strings. Matched by shape, not name: Patcheddit (Morphe) wraps `l1` and moves the body to a
// `morpheOriginal_*` method, which keeps the strings (the wrapper has none).
internal val linkDispatchFingerprint = fingerprint {
    returns("V")
    parameters()
    custom { method, classDef ->
        classDef.type == MAIN_ACTIVITY && method.hasConstString("reddit url type %s") && method.hasConstString("thread_uri")
    }
}

/** A `FragmentTransaction.add(int, Fragment, String)` call (`invoke-virtual {tx, id, fragment, tag}`), or null. */
private fun Instruction.fragmentAdd(): MethodReference? {
    val ref = (this as? ReferenceInstruction)?.reference as? MethodReference ?: return null
    return ref.takeIf {
        opcode == Opcode.INVOKE_VIRTUAL && it.returnType == it.definingClass &&
            it.parameterTypes.toList() == listOf("I", FRAGMENT, "Ljava/lang/String;")
    }
}

private val GOTOS = setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32)

private const val USER_FRAGMENT = "Lcom/andrewshu/android/reddit/user/c;"
private const val GALLERY_THING = "Lcom/andrewshu/android/reddit/browser/redditgallery/GalleryThreadThing;"
private const val LOADER_MANAGER = "Landroidx/loader/app/a;"

/** The ids put in `const/4` or `const/16` instructions of the method. */
private fun Method.literals(): Set<Long> = implementation?.instructions?.mapNotNull {
    if (it.opcode == Opcode.CONST_4 || it.opcode == Opcode.CONST_16) (it as WideLiteralInstruction).wideLiteral else null
}?.toSet().orEmpty()

// The profile fragment's `()V` that restarts the about (loader 3) and trophies (loader 4) loaders: two calls on
// the LoaderManager (kept class `androidx.loader.app.a`) and the literals 3 and 4 (free `A8`, Platinum `p8`).
internal val profileRestartLoadersFingerprint = fingerprint {
    returns("V")
    parameters()
    custom { method, classDef ->
        classDef.type == USER_FRAGMENT && AccessFlags.PRIVATE.isSet(method.accessFlags) &&
            method.implementation?.instructions?.count {
                it.opcode == Opcode.INVOKE_VIRTUAL && ((it as ReferenceInstruction).reference as MethodReference).definingClass == LOADER_MANAGER
            } == 2 && method.literals().containsAll(listOf(3L, 4L))
    }
}

// The gallery task's result callback `(GalleryThreadThing)V` (free `h2.c$a.e0`, Platinum `i2.c$a.e0`): hands a
// non-null result to the outer LiveData's synthetic `(outer, Object)V` setter. Found by that call.
internal val galleryResultFingerprint = fingerprint {
    returns("V")
    parameters(GALLERY_THING)
    custom { method, classDef ->
        method.implementation?.instructions?.any {
            val ref = (it as? ReferenceInstruction)?.reference as? MethodReference
            it.opcode == Opcode.INVOKE_STATIC && ref != null && ref.definingClass != classDef.type &&
                ref.parameterTypes.toList() == listOf(ref.definingClass, "Ljava/lang/Object;") && ref.returnType == "V"
        } == true
    }
}

private const val OKHTTP_RESPONSE = "Lokhttp3/e0;"

/** The rif patches screen's "Reduce API calls" category. */
val reduceApiCallsSettingsResourcePatch = resourcePatch(
    description = "Adds the Reduce API calls settings.",
) {
    compatibleWith(*RIF_COMPATIBILITY)
    dependsOn(revancedSettingsResourcePatch)

    execute {
        addStringArray(
            "revanced_api_mail_check_entries",
            listOf("Every 5 minutes", "Every 15 minutes", "Every 30 minutes", "Every 1 hour"),
        )
        addStringArray("revanced_api_mail_check_values", listOf("5", "15", "30", "60"))

        addRevancedPreferenceCategory("Reduce API calls") { doc, category ->
            category.appendChild(
                doc.listPreference(
                    "API_MAIL_CHECK_MINUTES",
                    "Check mail in app",
                    "revanced_api_mail_check_entries",
                    "revanced_api_mail_check_values",
                    default = "15",
                    summary = "%s while rif is open",
                ),
            )
            category.appendChild(
                doc.checkBoxPreference(
                    "API_SUBSCRIPTIONS_HOURLY",
                    "Sync subscriptions hourly",
                    summary = "Subscriptions changed on other devices can take up to an hour to show.",
                    default = false,
                ),
            )
            category.appendChild(
                doc.checkBoxPreference(
                    "API_SUBREDDIT_INFO_30MIN",
                    "Reuse subreddit details",
                    summary = "Subscriber counts can be up to 30 minutes old.",
                ),
            )
            category.appendChild(
                doc.checkBoxPreference(
                    "API_LINK_FEED_ON_DEMAND",
                    "Load link subreddits on demand",
                    summary = "Posts opened from links don't preload their subreddit; the \u2190 arrow loads it.",
                ),
            )
            category.appendChild(doc.checkBoxPreference("API_SKIP_DUPLICATES", "Skip duplicate requests"))
        }
    }
}

@Suppress("unused")
val reduceApiCallsPatch = bytecodePatch(
    name = "Reduce API calls",
    description = "Makes rif send fewer requests to Reddit. For fewer, larger pages, use \"links per page\" in rif's reddit web preferences.",
) {
    compatibleWith(*RIF_COMPATIBILITY)
    dependsOn(reduceApiCallsSettingsResourcePatch, revancedSettingsPatch)
    extendWith("extensions/extension.rve")

    execute {
        reduceInAppMailChecks()
        skipBlockedRetries()
        throttleSubscriptionSync()
        reuseSubredditInfo()
        deferLinkFeed()
        loadProfilesOnce()
        cacheGalleries()
    }
}

/**
 * In-app mail check interval. The listing's onLoadFinished calls `CheckMailService.m()` at a branch
 * target (the `R7()`/`S7()` checks jump to it). The call is replaced by our gate and re-added after it
 * when allowed. The scratch register is the one the next `move-result-object` (after the loader call)
 * writes, so it's dead here.
 */

private fun BytecodePatchContext.reduceInAppMailChecks() {
    val method = inAppMailCheckFingerprint.method
    val code = method.implementation!!.instructions.toList()
    val calls = code.withIndex().filter { (_, insn) ->
        insn.opcode == Opcode.INVOKE_STATIC && ((insn as ReferenceInstruction).reference as? MethodReference)
            ?.let { it.definingClass == CHECK_MAIL_SERVICE && it.name == "m" } == true
    }
    val i = calls.singleOrNull()?.index
        ?: throw PatchException("expected one CheckMailService.m() call in ${method.definingClass}->${method.name}, found ${calls.size}")
    val loaderCall = code.getOrNull(i + 1)
    val move = code.getOrNull(i + 2)
    if (loaderCall?.opcode != Opcode.INVOKE_STATIC || move?.opcode != Opcode.MOVE_RESULT_OBJECT) {
        throw PatchException("unexpected code after CheckMailService.m() in ${method.definingClass}->${method.name}")
    }
    val scratch = (move as OneRegisterInstruction).registerA
    val loaderRegs = (loaderCall as FiveRegisterInstruction).let {
        listOf(it.registerC, it.registerD, it.registerE, it.registerF, it.registerG).take(it.registerCount)
    }
    if (scratch in loaderRegs) throw PatchException("scratch register v$scratch is read by the loader call in ${method.definingClass}->${method.name}")
    if (scratch > 15) throw PatchException("scratch register v$scratch is too high for if-eqz")
    val next = method.getInstruction(i + 1)
    method.replaceInstruction(i, "invoke-static {}, $EXTENSION->allowInAppMailCheck()Z")
    method.addInstructionsWithLabels(
        i + 1,
        """
            move-result v$scratch
            if-eqz v$scratch, :skip
            invoke-static {}, $CHECK_MAIL_SERVICE->m()V
        """,
        ExternalLabel("skip", next),
    )
}

/**
 * Reddit's permanent block page (HTML 403 on `/api/info`, `/by_id/`, `/api/morechildren`): rif then
 * invalidates a working token and sends the request again, which is blocked the same way. At the top of
 * the handler (`v0`-`v4` are free there), when the response is a 403 the extension may decide the
 * retry is pointless, and then we set rif's own "retry done" flag. rif skips the retry and throws the
 * same error it throws after the second 403. `p3` (signed in) is left alone.
 *
 * `okhttp3.Response` member names differ per build (code free `s()`, Platinum `r()`; header getter free
 * `z(String)`, Platinum `x(String)`), so both are read from the code: the code getter is what the
 * handler calls first on `p1`, the header getter is the class's only `(String)String` instance method.
 */
private fun BytecodePatchContext.skipBlockedRetries() {
    val method = requestErrorHandlerFingerprint.method
    val code = method.implementation!!.instructions.toList()
    val where = "${method.definingClass}->${method.name}"
    // The code getter is the first thing the handler calls on its Response parameter (p1). Another patch's
    // hook (Explain Reddit blocks' noteRequest) may already sit before it, so look for the call, not index 0.
    val responseRegister = method.implementation!!.registerCount - 4
    val codeGetter = code.firstNotNullOfOrNull { insn ->
        val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
        if (insn.opcode == Opcode.INVOKE_VIRTUAL && insn is FiveRegisterInstruction && insn.registerCount == 1 &&
            insn.registerC == responseRegister && ref != null && ref.definingClass == OKHTTP_RESPONSE &&
            ref.returnType == "I" && ref.parameterTypes.isEmpty()
        ) {
            ref
        } else {
            null
        }
    } ?: throw PatchException("response code getter not found in $where")
    val response = classes.firstOrNull { it.type == OKHTTP_RESPONSE }
        ?: throw PatchException("$OKHTTP_RESPONSE not found")
    val headerGetter = response.methods.singleOrNull {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Ljava/lang/String;" &&
            it.parameterTypes.toList() == listOf("Ljava/lang/String;")
    } ?: throw PatchException("header getter of $OKHTTP_RESPONSE not found")
    // The retry flag: the last boolean field written on `this` before the "com.reddit" account type is used.
    val accountType = code.indexOfFirst {
        it.opcode == Opcode.CONST_STRING && ((it as ReferenceInstruction).reference as StringReference).string == "com.reddit"
    }
    val flag = code.subList(0, accountType).lastOrNull { it.opcode == Opcode.IPUT_BOOLEAN }
        ?.let { (it as ReferenceInstruction).reference as? FieldReference }
        ?: throw PatchException("retry flag not found in $where")
    if (flag.definingClass != method.definingClass || flag.type != "Z") throw PatchException("unexpected retry flag ${flag.name} in $where")
    // Entry registers: the five ins (this + four parameters) are the last ones; v0 and v1 must be locals.
    if (method.implementation!!.registerCount - 5 < 2) throw PatchException("$where has no free registers v0/v1")

    method.addInstructionsWithLabels(
        0,
        """
            invoke-virtual { p1 }, $OKHTTP_RESPONSE->${codeGetter.name}()I
            move-result v0
            const/16 v1, 0x193
            if-ne v0, v1, :go
            const-string v0, "Content-Type"
            invoke-virtual { p1, v0 }, $OKHTTP_RESPONSE->${headerGetter.name}(Ljava/lang/String;)Ljava/lang/String;
            move-result-object v0
            const-string v1, "WWW-Authenticate"
            invoke-virtual { p1, v1 }, $OKHTTP_RESPONSE->${headerGetter.name}(Ljava/lang/String;)Ljava/lang/String;
            move-result-object v1
            invoke-static { p1, v0, v1 }, $EXTENSION->skipTokenRetry(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;)Z
            move-result v0
            if-eqz v0, :go
            iput-boolean v0, p0, ${flag.definingClass}->${flag.name}:Z
            :go
            nop
        """,
    )
}

/**
 * Subscription sync (`c4.x`, free; `d4.x` Platinum). Gate: in the picker fragment's `onViewCreated`
 * (the `(View, Bundle)V` method that does `new-instance <sync class>`), the `if-eqz` after rif's
 * "logged in" `move-result` gets that result passed through the extension. Stamp: the sync's one-argument
 * constructor (the one drawer, login, account switch and reset all use) tells the extension a sync started.
 */
private fun BytecodePatchContext.throttleSubscriptionSync() {
    val syncClass = classes.singleOrNull { c -> c.methods.any { it.hasConstString(SYNC_ERROR) } }
        ?: throw PatchException("subscription sync class not found")
    val constructor = proxy(syncClass).mutableClass.methods.singleOrNull {
        it.name == "<init>" && it.parameterTypes.toList() == listOf("Landroid/content/Context;")
    } ?: throw PatchException("${syncClass.type}.<init>(Context) not found")

    // The gate: new-instance <sync class> preceded by `move-result vX; if-eqz vX`.
    var gate: Pair<Method, Int>? = null
    for (c in classes) {
        for (m in c.methods) {
            if (m.returnType != "V" || m.parameterTypes.toList() != listOf("Landroid/view/View;", "Landroid/os/Bundle;")) continue
            val code = m.implementation?.instructions?.toList() ?: continue
            val n = code.indexOfFirst {
                it.opcode == Opcode.NEW_INSTANCE && ((it as ReferenceInstruction).reference as TypeReference).type == syncClass.type
            }
            if (n < 2) continue
            if (code[n - 1].opcode != Opcode.IF_EQZ || code[n - 2].opcode != Opcode.MOVE_RESULT) continue
            if (gate != null) throw PatchException("more than one subscription sync start found")
            gate = m to (n - 1)
        }
    }
    val (gateMethod, ifIndex) = gate ?: throw PatchException("subscription sync gate not found")
    val mutable = proxy(classes.first { it.type == gateMethod.definingClass }).mutableClass.methods.first {
        it.name == gateMethod.name && it.parameterTypes == gateMethod.parameterTypes
    }
    val register = (mutable.implementation!!.instructions.toList()[ifIndex] as OneRegisterInstruction).registerA
    mutable.addInstructions(
        ifIndex,
        """
            invoke-static { v$register }, $EXTENSION->allowSubscriptionSync(Z)Z
            move-result v$register
        """,
    )

    constructor.addInstructions(
        0,
        "invoke-static { p1 }, $EXTENSION->subscriptionSyncStarted(Landroid/content/Context;)V",
    )
}

/**
 * Subreddit about.json. rif's load cancels itself for special names; we add "fetched recently" to that test
 * (`skipAboutLoad(name)`, only when rif didn't cancel already), and note each reply the parser gets.
 */
private fun BytecodePatchContext.reuseSubredditInfo() {
    val start = aboutLoaderStartFingerprint.method
    val code = start.implementation!!.instructions.toList()
    val ifIndex = start.specialNameGate()
    val nameField = code.firstNotNullOfOrNull {
        ((it as? ReferenceInstruction)?.reference as? FieldReference)
            ?.takeIf { f -> it.opcode == Opcode.IGET_OBJECT && f.type == "Ljava/lang/String;" && f.definingClass == start.definingClass }
    } ?: throw PatchException("subreddit name field not found in ${start.definingClass}->${start.name}")
    // The gate's register holds h0's result; v0 is what the name was loaded into, which is dead after the call.
    val gateRegister = (code[ifIndex] as OneRegisterInstruction).registerA
    val originalGate = start.getInstruction(ifIndex)
    start.addInstructionsWithLabels(
        ifIndex,
        """
            if-nez v$gateRegister, :keep
            iget-object v$gateRegister, p0, ${nameField.definingClass}->${nameField.name}:Ljava/lang/String;
            invoke-static { v$gateRegister }, $EXTENSION->skipAboutLoad(Ljava/lang/String;)Z
            move-result v$gateRegister
        """,
        ExternalLabel("keep", originalGate),
    )

    val parser = aboutLoaderParserFingerprint.method
    // 5 registers, p0 = this: v0 is a local and free at entry.
    if (parser.implementation!!.registerCount - 3 < 1) throw PatchException("${parser.definingClass}->${parser.name} has no free v0")
    parser.addInstructions(
        0,
        """
            iget-object v0, p0, ${nameField.definingClass}->${nameField.name}:Ljava/lang/String;
            invoke-static { v0 }, $EXTENSION->aboutLoaded(Ljava/lang/String;)V
        """,
    )

    forgetSubredditInfo()
}

/**
 * An about load also adds the subreddit to rif's list and stores whether the account moderates it, so what's been
 * loaded is forgotten right after rif removes either: "Reset subreddits" / "Delete all" (free `c4.u.A`, Platinum
 * `d4.u.A`, found by its selection string), Remove in the picker (`c4.q$b.c` / `d4.q$b.c`, a dialog's click
 * handler) and logout, which zeroes the moderator flags (`h3.d.j` / `i3.d.j`). The last two are found by the
 * subreddit table's Uri getter, which the first one uses.
 */
private fun BytecodePatchContext.forgetSubredditInfo() {
    fun only(what: String, test: (Method) -> Boolean): Method {
        val found = classes.flatMap { it.methods }.filter(test)
        return found.singleOrNull() ?: throw PatchException("expected one $what method, found ${found.size}")
    }

    val reset = only("subreddit reset") { it.hasConstString(RESET_SELECTION) && it.callsContentResolver("delete") }
    val table = reset.implementation!!.instructions.firstNotNullOfOrNull { insn ->
        ((insn as? ReferenceInstruction)?.reference as? MethodReference)?.takeIf {
            insn.opcode == Opcode.INVOKE_STATIC && it.returnType == "Landroid/net/Uri;" && it.parameterTypes.isEmpty()
        }
    } ?: throw PatchException("subreddit table not found in ${reset.definingClass}->${reset.name}")
    fun Method.usesTable() = implementation?.instructions?.any {
        it.opcode == Opcode.INVOKE_STATIC && ((it as ReferenceInstruction).reference as? MethodReference)
            ?.let { ref -> ref.definingClass == table.definingClass && ref.name == table.name && ref.parameterTypes.isEmpty() } == true
    } == true
    val remove = only("subreddit remove") {
        it.parameterTypes.toList() == listOf("Landroid/content/DialogInterface;", "I") &&
            it.callsContentResolver("delete") && it.usesTable()
    }
    val logout = only("moderator flag reset") {
        AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" && it.parameterTypes.isEmpty() &&
            it.hasConstString("moderator") && it.callsContentResolver("update") && it.usesTable()
    }

    for ((target, call) in listOf(reset to "delete", remove to "delete", logout to "update")) {
        val method = proxy(classes.first { it.type == target.definingClass }).mutableClass.methods.first {
            it.name == target.name && it.parameterTypes == target.parameterTypes && it.returnType == target.returnType
        }
        val i = method.implementation!!.instructions.indexOfFirst { it.isContentResolverCall(call) }
        // Its result (a row count) is unused, so nothing has to stay next to the call.
        if (method.getInstruction(i + 1).opcode == Opcode.MOVE_RESULT) {
            throw PatchException("unexpected use of the row count in ${method.definingClass}->${method.name}")
        }
        method.addInstructions(i + 1, "invoke-static { }, $EXTENSION->forgetAbouts()V")
    }
}

/**
 * The feed behind a post opened from a link. `MainActivity.l1`'s COMMENTS case builds one transaction that adds the
 * subreddit feed (`threads` frame) and then the post (`comments`): `tx.add(a, feed, tag)` whose result is the
 * receiver of the next `add`. In front of the first add the extension may say "defer": then we continue with the
 * transaction as if the feed had been added (`vR = vT`) and jump to the second add. The feed fragment, built just
 * before, is never attached, so it never loads. The Up arrow builds a missing feed itself.
 *
 * The scratch register for the extension's answer must be dead: everything from the hook to the first `goto` (which
 * must lead to a `return-void`) is scanned, and a register that appears nowhere in it is used.
 */
private fun BytecodePatchContext.deferLinkFeed() {
    val method = linkDispatchFingerprint.method
    val code = method.implementation!!.instructions.toList()
    val where = "${method.definingClass}->${method.name}"
    var first = -1
    for (i in 0 until code.size - 2) {
        val a = code[i]
        val b = code[i + 1]
        val c = code[i + 2]
        if (a.fragmentAdd() == null || b.opcode != Opcode.MOVE_RESULT_OBJECT || c.fragmentAdd() == null) continue
        if ((c as FiveRegisterInstruction).registerC != (b as OneRegisterInstruction).registerA) continue
        if (first >= 0) throw PatchException("more than one chained fragment add in $where")
        first = i
    }
    if (first < 0) throw PatchException("chained fragment add (feed, then comments) not found in $where")
    val firstAdd = code[first] as FiveRegisterInstruction
    val result = (code[first + 1] as OneRegisterInstruction).registerA
    val receiver = firstAdd.registerC

    // The tail after the hook: up to the first goto, which has to end in a return-void.
    val addresses = IntArray(code.size + 1)
    for (i in code.indices) addresses[i + 1] = addresses[i] + code[i].codeUnits
    val gotoIndex = (first until code.size).firstOrNull { code[it] is OffsetInstruction && code[it].opcode in GOTOS }
        ?: throw PatchException("no goto after the fragment adds in $where")
    val target = addresses[gotoIndex] + (code[gotoIndex] as OffsetInstruction).codeOffset
    if (code.indices.firstOrNull { addresses[it] == target }?.let { code[it].opcode } != Opcode.RETURN_VOID) {
        throw PatchException("the goto after the fragment adds doesn't end the method in $where")
    }
    val used = code.subList(first, gotoIndex + 1).flatMap { it.registersUsed() }.toSet()
    val scratch = (0 until method.implementation!!.registerCount).firstOrNull { it !in used }
        ?: throw PatchException("no free register for the feed hook in $where")

    val commentsAdd = method.getInstruction(first + 2)
    method.addInstructionsWithLabels(
        first,
        """
            invoke-static { p0 }, $EXTENSION->deferLinkFeed(Landroid/app/Activity;)Z
            move-result v$scratch
            if-eqz v$scratch, :keep
            move-object v$result, v$receiver
            goto :comments
            :keep
            nop
        """,
        ExternalLabel("comments", commentsAdd),
    )
}

private fun Instruction.registersUsed(): List<Int> = when (this) {
    is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
    is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
    is ThreeRegisterInstruction -> listOf(registerA, registerB, registerC)
    is TwoRegisterInstruction -> listOf(registerA, registerB)
    is OneRegisterInstruction -> listOf(registerA)
    else -> emptyList()
}

/**
 * Profile page: when the listing (loader 0) finishes before the about (3) and trophies (4) loaders, rif's
 * onLoadFinished restarts both ("restartLoader" throws their pending results away and asks again). The restart
 * method notes when it ran for this fragment; at the onLoadFinished call, the extension says "skip" when that was
 * under 30 seconds ago. The call is a branch target (the null checks jump to it), so it's replaced by our first
 * instruction. `v2` is free there (reloaded before it's read).
 */
private fun BytecodePatchContext.loadProfilesOnce() {
    val restart = profileRestartLoadersFingerprint.method
    val restartRef = restart.let { Triple(it.definingClass, it.name, it.returnType) }
    val onFinished = proxy(classes.first { it.type == USER_FRAGMENT }).mutableClass.methods.singleOrNull { m ->
        m.returnType == "V" && m.parameterTypes.size == 2 && m.parameterTypes[1] == "Ljava/util/List;" &&
            m.implementation?.instructions?.any { insn ->
                val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                insn.opcode == Opcode.INVOKE_DIRECT && ref != null && ref.definingClass == restartRef.first && ref.name == restartRef.second
            } == true
    } ?: throw PatchException("profile listing callback not found in $USER_FRAGMENT")
    val code = onFinished.implementation!!.instructions.toList()
    val calls = code.withIndex().filter { (_, insn) ->
        val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
        insn.opcode == Opcode.INVOKE_DIRECT && ref != null && ref.definingClass == restartRef.first && ref.name == restartRef.second
    }
    val i = calls.singleOrNull()?.index ?: throw PatchException("expected one restart call in ${onFinished.name}, found ${calls.size}")
    // The register the result goes to: the first one the code writes after the call, before reading it.
    val following = code.drop(i + 1)
    val scratch = following.firstNotNullOfOrNull { insn ->
        if (insn is OneRegisterInstruction && insn.opcode.setsRegister()) insn.registerA else null
    } ?: throw PatchException("no register to reuse after the restart call in ${onFinished.name}")
    val readFirst = following.takeWhile { !(it is OneRegisterInstruction && it.opcode.setsRegister() && it.registerA == scratch) }
        .any { scratch in it.registersUsed() }
    if (readFirst || scratch > 15) throw PatchException("register v$scratch is read before it is written after the restart call")
    val next = onFinished.getInstruction(i + 1)
    onFinished.replaceInstruction(i, "invoke-static { p0 }, $EXTENSION->skipProfileReload(Ljava/lang/Object;)Z")
    onFinished.addInstructionsWithLabels(
        i + 1,
        """
            move-result v$scratch
            if-nez v$scratch, :after
            invoke-direct { p0 }, ${restartRef.first}->${restartRef.second}()V
        """,
        ExternalLabel("after", next),
    )

    restart.addInstructions(0, "invoke-static { p0 }, $EXTENSION->profileLoadsStarted(Ljava/lang/Object;)V")
}

/**
 * Gallery info: the gallery fragment's LiveData asks Reddit for the post each time it's opened. Its `v()` (private
 * `()V`: `new <task>(this, uri)`, then run) first asks the extension for a result from the last 10 minutes and, when
 * there is one, delivers it the way the task would (the synthetic setter the task's result callback uses) and
 * returns. The task's result callback hands each non-null result to the extension to keep. The same parsed object
 * is shown again; nothing after the parse changes it. The gallery page's `(refresh)V` load method (free `h2.b.u6`,
 * Platinum `i2.b.j6`; found by its call of the LiveData's `(String)Bundle` helper) first drops the kept result on a
 * refresh.
 */
private fun BytecodePatchContext.cacheGalleries() {
    val result = galleryResultFingerprint.method
    val where = "${result.definingClass}->${result.name}"
    val code = result.implementation!!.instructions.toList()
    val setter = code.firstNotNullOf { insn ->
        val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
        if (insn.opcode == Opcode.INVOKE_STATIC && ref != null && ref.definingClass != result.definingClass &&
            ref.parameterTypes.toList() == listOf(ref.definingClass, "Ljava/lang/Object;") && ref.returnType == "V"
        ) ref else null
    }
    val outer = setter.definingClass
    val outerField = code.firstNotNullOfOrNull {
        ((it as? ReferenceInstruction)?.reference as? FieldReference)
            ?.takeIf { f -> it.opcode == Opcode.IGET_OBJECT && f.type == outer && f.definingClass == result.definingClass }
    } ?: throw PatchException("outer gallery object field not found in $where")

    val outerClass = classes.firstOrNull { it.type == outer } ?: throw PatchException("$outer not found")
    val start = proxy(outerClass).mutableClass.methods.singleOrNull { m ->
        AccessFlags.PRIVATE.isSet(m.accessFlags) && m.returnType == "V" && m.parameterTypes.isEmpty() &&
            m.implementation?.instructions?.any {
                it.opcode == Opcode.NEW_INSTANCE && ((it as ReferenceInstruction).reference as TypeReference).type == result.definingClass
            } == true
    } ?: throw PatchException("gallery start method not found in $outer")
    val idField = start.implementation!!.instructions.firstNotNullOfOrNull {
        ((it as? ReferenceInstruction)?.reference as? FieldReference)
            ?.takeIf { f -> it.opcode == Opcode.IGET_OBJECT && f.type == "Ljava/lang/String;" && f.definingClass == outer }
    } ?: throw PatchException("gallery id field not found in $outer->${start.name}")
    // The id field is private; the task class (a separate class) reads it in our result hook, so open it up.
    proxy(outerClass).mutableClass.fields.first { it.name == idField.name && it.type == "Ljava/lang/String;" }.let {
        it.accessFlags = (it.accessFlags and AccessFlags.PRIVATE.value.inv()) or AccessFlags.PUBLIC.value
    }
    // v() has 3 registers: v0 and v1 are locals, p0 = v2.
    if (start.implementation!!.registerCount - 1 < 2) throw PatchException("$outer->${start.name} has no free v0/v1")

    val originalFirst = start.getInstruction(0)
    start.addInstructionsWithLabels(
        0,
        """
            iget-object v0, p0, ${idField.definingClass}->${idField.name}:Ljava/lang/String;
            invoke-static { v0 }, $EXTENSION->cachedGallery(Ljava/lang/String;)Ljava/lang/Object;
            move-result-object v0
            if-eqz v0, :load
            invoke-static { p0, v0 }, ${setter.definingClass}->${setter.name}(${setter.definingClass}Ljava/lang/Object;)V
            return-void
            :load
            nop
        """,
    )

    val opens = classes.flatMap { it.methods }.filter { m ->
        m.returnType == "V" && m.parameterTypes.toList() == listOf("Z") && m.implementation?.instructions?.any {
            val ref = (it as? ReferenceInstruction)?.reference as? MethodReference
            it.opcode == Opcode.INVOKE_STATIC && ref != null && ref.definingClass == outer &&
                ref.parameterTypes.toList() == listOf("Ljava/lang/String;") && ref.returnType == "Landroid/os/Bundle;"
        } == true
    }
    val open = opens.singleOrNull() ?: throw PatchException("expected one gallery page load method, found ${opens.size}")
    val first = open.implementation!!.instructions.first()
    val pageId = ((first as? ReferenceInstruction)?.reference as? FieldReference)
        ?.takeIf { first.opcode == Opcode.IGET_OBJECT && it.type == "Ljava/lang/String;" }
        ?: throw PatchException("gallery id field not found in ${open.definingClass}->${open.name}")
    // The register rif's own first instruction loads the id into, so it's free before it.
    val idRegister = (first as TwoRegisterInstruction).registerA
    proxy(classes.first { it.type == open.definingClass }).mutableClass.methods.first {
        it.name == open.name && it.parameterTypes == open.parameterTypes
    }.addInstructions(
        0,
        """
            iget-object v$idRegister, p0, ${pageId.definingClass}->${pageId.name}:Ljava/lang/String;
            invoke-static { v$idRegister, p1 }, $EXTENSION->galleryOpened(Ljava/lang/String;Z)V
        """,
    )

    // The result callback has 3 registers (v0 local, p0 = v1, p1 = v2).
    if (result.implementation!!.registerCount - 2 < 1) throw PatchException("$where has no free v0")
    proxy(classes.first { it.type == result.definingClass }).mutableClass.methods.first {
        it.name == result.name && it.parameterTypes == result.parameterTypes
    }.addInstructions(
        0,
        """
            iget-object v0, p0, ${outerField.definingClass}->${outerField.name}:$outer
            iget-object v0, v0, ${idField.definingClass}->${idField.name}:Ljava/lang/String;
            invoke-static { v0, p1 }, $EXTENSION->galleryLoaded(Ljava/lang/String;Ljava/lang/Object;)V
        """,
    )
}
