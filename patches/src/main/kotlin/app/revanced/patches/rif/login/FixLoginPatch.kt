package app.revanced.patches.rif.login

import app.revanced.patcher.extensions.InstructionExtensions.addInstruction
import app.revanced.patcher.extensions.InstructionExtensions.instructions
import app.revanced.patcher.fingerprint
import app.revanced.patcher.patch.bytecodePatch
import app.revanced.patches.rif.ads.platinumAdSlotFixPatch
import app.revanced.patches.rif.shared.OAUTH2_ACTIVITY
import app.revanced.patches.rif.shared.RIF_COMPATIBILITY
import app.revanced.patches.rif.shared.SET_UA
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction

private const val EXTENSION = "Lapp/revanced/extension/rif/LoginWebView;"

private fun Instruction.isSetUserAgent() =
    opcode == Opcode.INVOKE_VIRTUAL && (this as ReferenceInstruction).reference.toString() == SET_UA

/** OAuth2Activity's WebSettings setup (free M0, Platinum N0): the only method in it that sets a user agent. */
internal val loginWebViewSetupFingerprint = fingerprint {
    returns("V")
    parameters()
    custom { method, classDef ->
        classDef.type == OAUTH2_ACTIVITY &&
            method.implementation?.instructions?.any { it.isSetUserAgent() } == true
    }
}

@Suppress("unused")
val fixLoginPatch = bytecodePatch(
    name = "Fix login",
    description = "Fixes logins failing with \"You've been blocked by network security\".",
) {
    compatibleWith(*RIF_COMPATIBILITY)
    dependsOn(platinumAdSlotFixPatch)
    extendWith("extensions/extension.rve")

    execute {
        // rif gives the login page its API user agent, which Reddit's website blocks. rif's own call
        // stays (rifUserAgentMethod() finds the user agent through it); ours right after it overrides it.
        val method = loginWebViewSetupFingerprint.method
        val index = method.instructions.indexOfFirst { it.isSetUserAgent() }
        val settings = (method.instructions[index] as FiveRegisterInstruction).registerC
        method.addInstruction(
            index + 1,
            "invoke-static { v$settings }, $EXTENSION->useBrowserUserAgent(Landroid/webkit/WebSettings;)V",
        )
    }
}
