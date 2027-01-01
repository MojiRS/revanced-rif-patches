package app.revanced.patches.rif.shared

import app.revanced.patcher.fingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction

private fun ClassDef.constStrings(): Set<String> =
    methods.flatMap { m ->
        m.implementation?.instructions
            ?.filter { it.opcode == Opcode.CONST_STRING }
            ?.map { (it as ReferenceInstruction).reference.toString() }
            .orEmpty()
    }.toSet()

// rif's link router (free l3.g.q / Platinum m3.g.q): public static
// q(String url, String, NoOpenType, String, String, boolean, WhitelistStatus,
//   FragmentManager, Context, BackStackSource) -> void. Every link tap in rif ends here. Matched by
// shape, in the class holding both "ACTION_COPY_URL" and "com.android.browser.application_id"
// (a pair unique to the router class in both builds).
internal val linkRouterFingerprint = fingerprint {
    custom { method, classDef ->
        AccessFlags.PUBLIC.isSet(method.accessFlags) &&
            AccessFlags.STATIC.isSet(method.accessFlags) &&
            method.returnType == "V" &&
            method.parameterTypes.size == 10 &&
            method.parameterTypes[0].toString() == "Ljava/lang/String;" &&
            method.parameterTypes[7].toString() == "Landroidx/fragment/app/FragmentManager;" &&
            method.parameterTypes[8].toString() == "Landroid/content/Context;" &&
            classDef.constStrings().let {
                "com.andrewshu.android.reddit.ACTION_COPY_URL" in it &&
                    "com.android.browser.application_id" in it
            }
    }
}
