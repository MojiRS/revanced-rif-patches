package app.revanced.patches.rif.api

import app.revanced.patcher.extensions.ExternalLabel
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
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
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
            category.appendChild(doc.checkBoxPreference("API_SKIP_DUPLICATES", "Skip duplicate requests"))
        }
    }
}

@Suppress("unused")
val reduceApiCallsPatch = bytecodePatch(
    name = "Reduce API calls",
    description = "Makes rif send fewer requests to Reddit.",
) {
    compatibleWith(*RIF_COMPATIBILITY)
    dependsOn(reduceApiCallsSettingsResourcePatch, revancedSettingsPatch)
    extendWith("extensions/extension.rve")

    execute {
        reduceInAppMailChecks()
        skipBlockedRetries()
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
