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
import app.revanced.patches.rif.settings.listPreference
import app.revanced.patches.rif.settings.revancedSettingsPatch
import app.revanced.patches.rif.settings.revancedSettingsResourcePatch
import app.revanced.patches.rif.shared.RIF_COMPATIBILITY
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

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
